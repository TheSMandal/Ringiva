package app.netlify.ringiva.sip

import android.net.ConnectivityManager
import android.net.DnsResolver
import android.net.Network
import android.os.Build
import android.os.CancellationSignal
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.IDN
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

/**
 * App-side RFC 3263 DNS SRV + address-family resolution (v1.1.26,
 * audit R-13 remainder; hardened v1.1.27, audit findings 1/2/8).
 *
 * Adapted from DialDuo by Nazim U. Naeem (GPL-3.0), SipDnsResolver
 * (upstream Dec 2026). PJSIP only does SRV lookups when
 * UaConfig.nameserver is set, which Ringiva deliberately leaves
 * empty so Android system/VPN/carrier DNS stays authoritative
 * across handovers. Resolving _sip._udp / _sip._tcp / _sips._tcp
 * here lets SRV-hosted domains route to the right host:port instead
 * of timing out, while a missing SRV record falls back to exactly
 * today's registrar host:port behaviour.
 *
 * Private DNS / VPN (v1.1.27): on Android 10+ (API 29+) the SRV
 * query goes through the system resolver
 * (android.net.DnsResolver.rawQuery), which honours Private DNS
 * (DoT), VPN DNS and the network's own servers. The raw-UDP path
 * remains only as a pre-API-29 fallback and for the case where the
 * system resolver itself is unavailable; it queries ONLY the
 * network's assigned DNS servers (the old public 1.1.1.1/8.8.8.8
 * fallback is gone — it bypassed Private DNS/VPN and leaked the
 * registrar domain). Honest limit: on the raw-UDP fallback the
 * query still does not get Private DNS encryption; the response
 * is, however, fully verified (below) and any failure falls back
 * to the direct registrar host:port, which PJSIP resolves through
 * the system resolver as before.
 *
 * Response verification (v1.1.27): full-entropy 16-bit transaction
 * id, connected UDP socket (source address/port filtered by the
 * OS) plus an explicit source check, QR bit set, opcode 0,
 * question section exactly matching the query (name, SRV type,
 * IN class), answer owner matching the query name or its CNAME
 * chain, IN class, and SRV targets validated as real hostnames
 * before they can reach a SIP URI. Truncated (TC) UDP answers are
 * retried over TCP. Malformed packets never desync the answer
 * walk and never throw.
 *
 * All network work is blocking-with-timeouts on caller IO threads;
 * the PJSIP thread only ever reads the cache. Address-family
 * lookups are bounded by a timeout wrapper (a stuck getAllByName
 * can no longer stall registration indefinitely) and failures are
 * negative-cached briefly. Caches are keyed by network handle so a
 * handover never serves the previous network's answer, and capped
 * so they cannot grow without bound.
 */
object SipDnsResolver {
    private const val TAG = "SipDnsResolver"
    private const val DNS_PORT = 53
    private const val QTYPE_SRV = 33
    private const val QTYPE_CNAME = 5
    private const val QCLASS_IN = 1
    private const val CACHE_TTL_MS = 60_000L
    private const val NEGATIVE_CACHE_TTL_MS = 15_000L
    private const val MAX_CACHE_ENTRIES = 64
    private const val FAMILY_LOOKUP_TIMEOUT_MS = 1_200L
    private const val MAX_CONCURRENT_FAMILY_LOOKUPS = 4

    data class SrvRecord(
        val priority: Int,
        val weight: Int,
        val port: Int,
        val target: String
    )

    data class HostAddressFamily(
        val hasIpv4: Boolean,
        val hasIpv6: Boolean,
        val ipv4Address: String? = null
    ) {
        val isIpv6Only: Boolean get() = hasIpv6 && !hasIpv4
        val isDualStack: Boolean get() = hasIpv4 && hasIpv6
        /** Negative-cache marker: the lookup ran and found nothing. */
        val isEmpty: Boolean get() = !hasIpv4 && !hasIpv6
    }

    /**
     * Outcome of an SRV resolution. [serviceUnavailable] is the
     * RFC 2782 "." target: the domain explicitly says the service
     * is not available there, which must NOT silently fall back to
     * the direct host:port the way a missing SRV record does.
     */
    data class SrvResolution(
        val records: List<SrvRecord> = emptyList(),
        val serviceUnavailable: Boolean = false
    )

    private data class CachedSrvEntry(
        val resolution: SrvResolution,
        val expiresAtMs: Long,
        val storedAtMs: Long,
        val sequence: Long
    )

    private data class CachedFamilyEntry(
        val family: HostAddressFamily,
        val expiresAtMs: Long,
        val storedAtMs: Long,
        val sequence: Long
    )

    /** Monotonic store order for deterministic cache eviction. */
    private val cacheSequence = java.util.concurrent.atomic.AtomicLong(0)

    private val srvCache = ConcurrentHashMap<String, CachedSrvEntry>()
    private val addressFamilyCache = ConcurrentHashMap<String, CachedFamilyEntry>()
    private val familyLookupPermits = Semaphore(MAX_CONCURRENT_FAMILY_LOOKUPS)
    private val secureRandom = SecureRandom()

    /** SRV query name for [domain]/[transport], null for IP literals/invalid. */
    fun buildSrvQueryName(domain: String, transport: String): String? {
        val clean = domain.trim().trimEnd('.')
        if (clean.isBlank() || Nat64Policy.isIpAddressLiteral(clean)) return null
        // The domain part must be a real hostname (IDN allowed,
        // converted at packet-build time); anything with URI or
        // whitespace characters never becomes a query.
        val ascii = toAsciiHostname(clean) ?: return null
        if (!Nat64Policy.isValidDnsHostname(ascii)) return null
        val prefix = when (transport.uppercase()) {
            "TCP" -> "_sip._tcp."
            "TLS" -> "_sips._tcp."
            else -> "_sip._udp."
        }
        return "$prefix$ascii"
    }

    /** IDN → ASCII (punycode) hostname, or null when unconvertible. */
    internal fun toAsciiHostname(host: String): String? = try {
        IDN.toASCII(host.trim().trimEnd('.'), IDN.ALLOW_UNASSIGNED)
            .takeIf { it.isNotBlank() }
    } catch (_: Throwable) {
        null
    }

    /**
     * A target safe to interpolate into a SIP proxy URI: a valid
     * hostname or IPv4 literal. Rejects ";", "@", whitespace,
     * controls, slashes, brackets, ports and every other
     * URI-breaking shape (audit finding 2). "." is handled
     * separately (RFC 2782 service-unavailable).
     */
    fun isValidSrvTarget(target: String): Boolean {
        val clean = target.trim().trimEnd('.')
        if (clean.isEmpty() || clean == ".") return false
        if (Nat64Policy.isIpv4Literal(clean)) return true
        val ascii = toAsciiHostname(clean) ?: return false
        return Nat64Policy.isValidDnsHostname(ascii)
    }

    private fun normalizedSrvTarget(target: String): String? {
        val clean = target.trim().trimEnd('.')
        if (!isValidSrvTarget(clean)) return null
        return if (Nat64Policy.isIpv4Literal(clean)) {
            clean
        } else {
            toAsciiHostname(clean)?.lowercase()
        }
    }

    fun getCachedSrvResolution(
        domain: String,
        transport: String,
        networkHandle: Long = 0L
    ): SrvResolution? {
        val key = cacheKey(domain, transport, networkHandle)
        val entry = srvCache[key] ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            srvCache.remove(key, entry)
            return null
        }
        return entry.resolution
    }

    fun getCachedSrvTargets(
        domain: String,
        transport: String,
        networkHandle: Long = 0L
    ): List<SrvRecord> =
        getCachedSrvResolution(domain, transport, networkHandle)?.records.orEmpty()

    /** True when the cached SRV answer was the RFC 2782 "." target. */
    fun isSrvServiceUnavailable(
        domain: String,
        transport: String,
        networkHandle: Long = 0L
    ): Boolean =
        getCachedSrvResolution(domain, transport, networkHandle)
            ?.serviceUnavailable == true

    /**
     * Cached SRV target for this attempt. Retries walk the record
     * list in order; an attempt index at or past the end of the
     * list returns null, meaning "fall back to the direct
     * registrar host:port" — a dead SRV target can no longer pin
     * registration forever (audit finding 1). The walk does not
     * wrap back to the first SRV target.
     */
    fun selectSrvTarget(
        domain: String,
        transport: String,
        networkHandle: Long = 0L,
        attemptIndex: Int = 0
    ): SrvRecord? {
        val targets = getCachedSrvTargets(domain, transport, networkHandle)
        val index = attemptIndex.coerceAtLeast(0)
        if (index >= targets.size) return null
        return targets[index]
    }

    private fun familyKey(host: String, networkHandle: Long): String =
        "$networkHandle|${host.trim().removePrefix("[").removeSuffix("]")
            .trimEnd('.').lowercase()}"

    fun getHostAddressFamily(
        host: String,
        networkHandle: Long = 0L
    ): HostAddressFamily? {
        val clean = host.trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (clean.isBlank()) return null
        if (Nat64Policy.isIpv6Literal(clean)) {
            return HostAddressFamily(hasIpv4 = false, hasIpv6 = true)
        }
        if (Nat64Policy.isIpv4Literal(clean)) {
            return HostAddressFamily(hasIpv4 = true, hasIpv6 = false, ipv4Address = clean)
        }
        val key = familyKey(clean, networkHandle)
        val entry = addressFamilyCache[key]
            ?: if (networkHandle != 0L) {
                // A snapshot taken before the handle was known may
                // still serve; a snapshot from a *different* known
                // network never does (keys differ).
                addressFamilyCache[familyKey(clean, 0L)]
            } else {
                null
            }
            ?: return null
        if (System.currentTimeMillis() > entry.expiresAtMs) {
            addressFamilyCache.remove(key, entry)
            return null
        }
        return entry.family
    }

    fun hasFamilyCache(host: String, networkHandle: Long = 0L): Boolean =
        getHostAddressFamily(host, networkHandle) != null

    fun isHostIpv6Only(host: String, networkHandle: Long = 0L): Boolean =
        getHostAddressFamily(host, networkHandle)?.isIpv6Only == true

    fun isHostDualStack(host: String, networkHandle: Long = 0L): Boolean =
        getHostAddressFamily(host, networkHandle)?.isDualStack == true

    fun getCachedIpv4Address(host: String, networkHandle: Long = 0L): String? {
        val clean = host.trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (clean.isBlank()) return null
        if (Nat64Policy.isIpv4Literal(clean)) return clean
        return getHostAddressFamily(clean, networkHandle)?.ipv4Address
    }

    /** Drop cached answers so a retry re-resolves on the new network. */
    fun invalidateForRetry(domain: String, transport: String, extraHosts: List<String> = emptyList()) {
        val cleanDomain = domain.trim().removePrefix("[").removeSuffix("]")
            .trimEnd('.').lowercase()
        if (cleanDomain.isNotEmpty()) {
            val suffix = "|${transport.uppercase()}|$cleanDomain"
            srvCache.keys.filter { it.endsWith(suffix) }.forEach { srvCache.remove(it) }
            addressFamilyCache.keys
                .filter { it.endsWith("|$cleanDomain") }
                .forEach { addressFamilyCache.remove(it) }
        }
        extraHosts.forEach { host ->
            val clean = host.trim().removePrefix("[").removeSuffix("]")
                .trimEnd('.').lowercase()
            if (clean.isNotEmpty()) {
                addressFamilyCache.keys
                    .filter { it.endsWith("|$clean") }
                    .forEach { addressFamilyCache.remove(it) }
            }
        }
    }

    fun clearCaches() {
        srvCache.clear()
        addressFamilyCache.clear()
    }

    internal fun cacheSrvRecords(
        domain: String,
        transport: String,
        records: List<SrvRecord>,
        networkHandle: Long = 0L,
        serviceUnavailable: Boolean = false,
        random: Random = Random.Default
    ) {
        // Only validated targets ever enter the cache, in RFC 2782
        // order: priority ascending, weighted-random within a
        // priority (the retry walk then tries them in that order).
        val valid = records.mapNotNull { record ->
            val target = normalizedSrvTarget(record.target) ?: return@mapNotNull null
            if (record.port !in 1..65535) return@mapNotNull null
            record.copy(target = target)
        }
        val ordered = orderSrvRecords(valid, random)
        val now = System.currentTimeMillis()
        srvCache[cacheKey(domain, transport, networkHandle)] = CachedSrvEntry(
            resolution = SrvResolution(
                records = ordered,
                serviceUnavailable = serviceUnavailable && ordered.isEmpty()
            ),
            expiresAtMs = now + CACHE_TTL_MS,
            storedAtMs = now,
            sequence = cacheSequence.incrementAndGet()
        )
        trimCache(srvCache) { Triple(it.expiresAtMs, it.storedAtMs, it.sequence) }
    }

    /**
     * RFC 2782 ordering: lowest priority first; within a priority,
     * weighted-random selection (weight 0 keeps a small chance, as
     * the RFC requires, instead of none).
     */
    internal fun orderSrvRecords(
        records: List<SrvRecord>,
        random: Random = Random.Default
    ): List<SrvRecord> {
        if (records.size <= 1) return records
        val out = mutableListOf<SrvRecord>()
        for ((_, group) in records.groupBy { it.priority }.toSortedMap()) {
            val remaining = group.toMutableList()
            while (remaining.size > 1) {
                val totalWeight = remaining.sumOf { it.weight.coerceAtLeast(0) + 1 }
                var pick = random.nextInt(totalWeight)
                var chosen = remaining.last()
                for (candidate in remaining) {
                    pick -= candidate.weight.coerceAtLeast(0) + 1
                    if (pick < 0) {
                        chosen = candidate
                        break
                    }
                }
                out.add(chosen)
                remaining.remove(chosen)
            }
            out.addAll(remaining)
        }
        return out
    }

    internal fun recordAddressFamilyResult(
        host: String,
        addresses: Array<out InetAddress>,
        networkHandle: Long = 0L
    ) {
        val clean = host.trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (clean.isBlank() || Nat64Policy.isIpAddressLiteral(clean)) return
        val firstV4 = addresses.firstOrNull { it is Inet4Address }?.hostAddress
        val family = HostAddressFamily(
            hasIpv4 = firstV4 != null,
            hasIpv6 = addresses.any { it is Inet6Address },
            ipv4Address = firstV4
        )
        storeFamily(clean, family, networkHandle)
    }

    private fun storeFamily(
        host: String,
        family: HostAddressFamily,
        networkHandle: Long
    ) {
        val now = System.currentTimeMillis()
        val ttl = if (family.isEmpty) NEGATIVE_CACHE_TTL_MS else CACHE_TTL_MS
        addressFamilyCache[familyKey(host, networkHandle)] = CachedFamilyEntry(
            family = family,
            expiresAtMs = now + ttl,
            storedAtMs = now,
            sequence = cacheSequence.incrementAndGet()
        )
        trimCache(addressFamilyCache) {
            Triple(it.expiresAtMs, it.storedAtMs, it.sequence)
        }
    }

    /** Evict expired entries, then oldest, until within the cap. */
    private fun <V> trimCache(
        cache: ConcurrentHashMap<String, V>,
        times: (V) -> Triple<Long, Long, Long>
    ) {
        if (cache.size <= MAX_CACHE_ENTRIES) return
        val now = System.currentTimeMillis()
        cache.entries
            .filter { times(it.value).first <= now }
            .forEach { cache.remove(it.key, it.value) }
        while (cache.size > MAX_CACHE_ENTRIES) {
            val oldest = cache.entries.minWithOrNull(
                compareBy(
                    { times(it.value).second },
                    { times(it.value).third }
                )
            ) ?: break
            cache.remove(oldest.key, oldest.value)
        }
    }

    /**
     * Bounded getAllByName (audit finding 8): the platform call has
     * no timeout and can block for tens of seconds on a dead
     * network. Runs on a daemon thread with a hard wait bound and
     * a concurrency cap, so stuck lookups neither stall the caller
     * nor pile up unboundedly. Returns null on timeout/failure.
     * Blocking — call only off the main/PJSIP threads.
     */
    internal fun getAllByNameBounded(
        host: String,
        network: Network? = null,
        timeoutMs: Long = FAMILY_LOOKUP_TIMEOUT_MS
    ): Array<out InetAddress>? =
        getAllByNameBoundedResult(host, network, timeoutMs).addresses

    internal data class BoundedLookupResult(
        val addresses: Array<out InetAddress>?,
        /** True when the concurrency cap, not DNS, refused the lookup. */
        val permitExhausted: Boolean = false
    )

    internal fun getAllByNameBoundedResult(
        host: String,
        network: Network? = null,
        timeoutMs: Long = FAMILY_LOOKUP_TIMEOUT_MS
    ): BoundedLookupResult {
        val clean = host.trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (clean.isBlank()) return BoundedLookupResult(null)
        if (!familyLookupPermits.tryAcquire()) {
            return BoundedLookupResult(null, permitExhausted = true)
        }
        val executor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ringiva-dns-family").apply { isDaemon = true }
        }
        return try {
            val future = executor.submit<Array<out InetAddress>> {
                if (network != null) {
                    network.getAllByName(clean)
                } else {
                    InetAddress.getAllByName(clean)
                }
            }
            try {
                BoundedLookupResult(
                    future.get(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
                )
            } catch (_: Throwable) {
                future.cancel(true)
                BoundedLookupResult(null)
            }
        } catch (_: Throwable) {
            BoundedLookupResult(null)
        } finally {
            executor.shutdownNow()
            familyLookupPermits.release()
        }
    }

    private fun networkHandleOf(network: Network?): Long = try {
        network?.networkHandle ?: 0L
    } catch (_: Throwable) {
        0L
    }

    /**
     * Resolve + cache SRV for [domain] and the address families of
     * the top targets (and of [domain] itself, for NAT64 synthesis).
     * Returns the primary SRV record, or null when none exists —
     * caller then uses the plain registrar host:port, as before.
     * Bounded overall; blocking — call only off the main/PJSIP
     * threads (addAccount pre-resolve guards this).
     */
    fun resolveAndCacheSrv(
        domain: String,
        transport: String,
        cm: ConnectivityManager? = null,
        network: Network? = null,
        timeoutMs: Int = 800
    ): SrvRecord? {
        val srvName = buildSrvQueryName(domain, transport) ?: return null
        val netHandle = networkHandleOf(network)
        val key = cacheKey(domain, transport, netHandle)
        val cached = srvCache[key]
        if (cached != null && System.currentTimeMillis() <= cached.expiresAtMs) {
            return cached.resolution.records.firstOrNull()
        }

        // Family of the domain itself (NAT64 synthesis + IPv6
        // preference need it even when SRV exists) runs in
        // parallel with the SRV query under the same bound, so
        // cold-start pre-resolve pays one DNS wait, not two
        // sequential ones. Failure is negative-cached so a dead
        // network is not re-probed on every attempt.
        val familyExecutor = Executors.newSingleThreadExecutor { runnable ->
            Thread(runnable, "ringiva-dns-domain-family").apply { isDaemon = true }
        }
        val resolution = try {
            val familyFuture = familyExecutor.submit {
                resolveAndCacheFamily(domain, network)
            }
            val queried = querySrvRecords(
                srvName = srvName,
                cm = cm,
                network = network,
                timeoutMs = timeoutMs
            )
            try {
                familyFuture.get(FAMILY_LOOKUP_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
                familyFuture.cancel(true)
            }
            queried
        } finally {
            familyExecutor.shutdownNow()
        }
        // Top targets' families, in parallel under one bound —
        // not three sequential unbounded lookups.
        val targets = resolution.records.take(3)
        if (targets.isNotEmpty()) {
            val executor = Executors.newFixedThreadPool(targets.size) { runnable ->
                Thread(runnable, "ringiva-dns-srv-family").apply { isDaemon = true }
            }
            try {
                val futures = targets.map { record ->
                    executor.submit { resolveAndCacheFamily(record.target, network) }
                }
                val deadline = System.currentTimeMillis() + FAMILY_LOOKUP_TIMEOUT_MS
                for (future in futures) {
                    val remaining = deadline - System.currentTimeMillis()
                    if (remaining <= 0) break
                    try {
                        future.get(remaining, TimeUnit.MILLISECONDS)
                    } catch (_: Throwable) {
                        future.cancel(true)
                    }
                }
            } catch (_: Throwable) {
                // Family data is an optimisation; SRV routing stands.
            } finally {
                executor.shutdownNow()
            }
        }
        val primary = resolution.records.firstOrNull()
        if (primary != null) {
            SipLogger.log(
                TAG,
                "Resolved SRV $srvName -> ${primary.target}:${primary.port} " +
                    "(${resolution.records.size} record(s))"
            )
        } else if (resolution.serviceUnavailable) {
            SipLogger.log(
                TAG,
                "SRV $srvName target is \".\" — service explicitly " +
                    "unavailable at this domain (RFC 2782)",
                true
            )
        }
        cacheSrvRecords(
            domain, transport, resolution.records, netHandle,
            serviceUnavailable = resolution.serviceUnavailable
        )
        return primary
    }

    /** Resolve + cache only the address family of [host]. Blocking, bounded. */
    fun resolveAndCacheFamily(host: String, network: Network? = null) {
        val clean = host.trim().removePrefix("[").removeSuffix("]").trimEnd('.')
        if (clean.isBlank() || Nat64Policy.isIpAddressLiteral(clean)) return
        val netHandle = networkHandleOf(network)
        if (getHostAddressFamily(clean, netHandle) != null) return
        val result = getAllByNameBoundedResult(clean, network)
        val addresses = result.addresses
        if (addresses != null && addresses.isNotEmpty()) {
            recordAddressFamilyResult(clean, addresses, netHandle)
        } else if (result.permitExhausted) {
            // Refused by our own concurrency cap, not by DNS:
            // do not negative-cache a lookup that never ran.
            return
        } else {
            // Negative-cache the failure briefly: without this,
            // every cold start re-paid the full DNS timeout for
            // the same dead host (audit finding 8).
            storeFamily(clean, HostAddressFamily(false, false), netHandle)
        }
    }

    private fun resolveDnsServers(cm: ConnectivityManager?, network: Network?): List<InetAddress> {
        // ONLY the network's assigned servers. The old public
        // 1.1.1.1/8.8.8.8 fallback bypassed Private DNS and VPN
        // DNS and leaked the registrar domain (audit finding 2);
        // with no assigned servers the honest answer is "no SRV",
        // and registration falls back to the direct host:port
        // resolved by the system.
        return try {
            val target = network ?: cm?.activeNetwork
            if (cm != null && target != null) {
                cm.getLinkProperties(target)?.dnsServers.orEmpty()
            } else {
                emptyList()
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun querySrvRecords(
        srvName: String,
        cm: ConnectivityManager?,
        network: Network?,
        timeoutMs: Int
    ): SrvResolution {
        // Preferred: system resolver (Private DNS / VPN aware).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val viaSystem = querySrvViaSystemResolver(srvName, network, timeoutMs)
            if (viaSystem != null) return viaSystem
            // null = system resolver unavailable (not a DNS error
            // answer); only then may the raw path run.
        }
        val servers = resolveDnsServers(cm, network)
        if (servers.isEmpty()) return SrvResolution()
        val txId = secureRandom.nextInt(0x10000)
        val query = buildDnsQueryPacket(srvName, QTYPE_SRV, txId)
        if (query.isEmpty()) return SrvResolution()
        for (server in servers.take(2)) {
            val udp = querySrvViaUdp(srvName, query, txId, server, network, timeoutMs)
            if (udp != null) {
                return if (udp.truncated) {
                    // TC bit: the answer did not fit; retry over
                    // TCP against the same server (RFC 1035).
                    querySrvViaTcp(srvName, query, txId, server, network, timeoutMs)
                        ?: SrvResolution()
                } else {
                    udp.resolution
                }
            }
        }
        return SrvResolution()
    }

    /**
     * SRV through android.net.DnsResolver.rawQuery (API 29+):
     * honours Private DNS, VPN DNS and per-network servers.
     * Returns the resolution (possibly empty on a DNS error
     * answer such as NXDOMAIN — that answer is authoritative and
     * must not be bypassed), or null when the system resolver
     * path itself is unavailable/timed out.
     */
    private fun querySrvViaSystemResolver(
        srvName: String,
        network: Network?,
        timeoutMs: Int
    ): SrvResolution? {
        val answer = AtomicReference<ByteArray?>()
        val errorCode = AtomicReference<Int?>()
        val latch = CountDownLatch(1)
        val cancellation = CancellationSignal()
        // Direct executor: the callback only stores bytes and
        // counts down; no work worth a thread hop.
        val executor = java.util.concurrent.Executor { runnable -> runnable.run() }
        return try {
            DnsResolver.getInstance().rawQuery(
                network,
                srvName,
                QTYPE_SRV,
                QCLASS_IN,
                DnsResolver.FLAG_EMPTY,
                executor,
                cancellation,
                object : DnsResolver.Callback<ByteArray> {
                    override fun onAnswer(result: ByteArray, rcode: Int) {
                        answer.set(result)
                        latch.countDown()
                    }

                    override fun onError(error: DnsResolver.DnsException) {
                        errorCode.set(error.code)
                        latch.countDown()
                    }
                }
            )
            val waitMs = (timeoutMs * 2L).coerceIn(800L, 3_000L)
            if (!latch.await(waitMs, TimeUnit.MILLISECONDS)) {
                cancellation.cancel()
                SipLogger.log(TAG, "System SRV query timed out for $srvName", false)
                return null
            }
            val packet = answer.get()
            if (packet != null) {
                // The system builds the query, so there is no
                // caller txid to check; QR + question + answer
                // verification still apply in full.
                parseSrvResponse(srvName, packet, expectedTxId = null).resolution
            } else {
                // A DNS-level error from the system resolver
                // (NXDOMAIN/NODATA class) is an authoritative
                // "no SRV" — never bypass it with raw UDP. Only a
                // parse/system failure of the API itself falls
                // through to the raw path.
                when (errorCode.get()) {
                    DnsResolver.ERROR_PARSE, DnsResolver.ERROR_SYSTEM -> null
                    else -> SrvResolution()
                }
            }
        } catch (t: Throwable) {
            SipLogger.log(
                TAG,
                "System SRV query unavailable for $srvName: ${t.message}",
                false
            )
            null
        }
    }

    private data class UdpResult(
        val resolution: SrvResolution,
        val truncated: Boolean
    )

    private fun querySrvViaUdp(
        srvName: String,
        query: ByteArray,
        txId: Int,
        server: InetAddress,
        network: Network?,
        timeoutMs: Int
    ): UdpResult? {
        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket()
            if (network != null) {
                try {
                    network.bindSocket(socket)
                } catch (t: Throwable) {
                    // Never send on the wrong network silently:
                    // an unbound socket could egress via another
                    // interface and leak/bypass that network's DNS.
                    SipLogger.log(
                        TAG,
                        "bindSocket failed for SRV query $srvName: ${t.message}",
                        true
                    )
                    return null
                }
            }
            // Connected UDP: the OS drops datagrams from any
            // other source address/port.
            socket.connect(server, DNS_PORT)
            socket.send(DatagramPacket(query, query.size, server, DNS_PORT))
            val deadline = System.currentTimeMillis() + timeoutMs.coerceAtLeast(1)
            val buf = ByteArray(4096)
            while (true) {
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) return null
                socket.soTimeout = remaining.toInt().coerceAtLeast(1)
                val response = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(response)
                } catch (_: Throwable) {
                    return null
                }
                // Explicit source verification on top of connect().
                if (response.address != server || response.port != DNS_PORT) {
                    continue
                }
                val parsed = parseSrvResponse(
                    srvName, buf.copyOf(response.length), expectedTxId = txId
                )
                if (!parsed.verified) {
                    // Spoofed/stale packet: keep waiting for the
                    // real answer until the deadline instead of
                    // accepting the first datagram that arrives.
                    continue
                }
                return UdpResult(parsed.resolution, parsed.truncated)
            }
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { socket?.close() }
        }
    }

    private fun querySrvViaTcp(
        srvName: String,
        query: ByteArray,
        txId: Int,
        server: InetAddress,
        network: Network?,
        timeoutMs: Int
    ): SrvResolution? {
        var socket: Socket? = null
        try {
            socket = Socket()
            if (network != null) {
                try {
                    network.bindSocket(socket)
                } catch (t: Throwable) {
                    SipLogger.log(
                        TAG,
                        "bindSocket (TCP) failed for SRV query $srvName: ${t.message}",
                        true
                    )
                    return null
                }
            }
            val bound = timeoutMs.coerceAtLeast(1)
            socket.connect(java.net.InetSocketAddress(server, DNS_PORT), bound)
            socket.soTimeout = bound
            val out = socket.getOutputStream()
            out.write((query.size shr 8) and 0xFF)
            out.write(query.size and 0xFF)
            out.write(query)
            out.flush()
            val input = socket.getInputStream()
            val hi = input.read()
            val lo = input.read()
            if (hi < 0 || lo < 0) return null
            val length = (hi shl 8) or lo
            if (length !in 12..65535) return null
            val packet = ByteArray(length)
            var read = 0
            while (read < length) {
                val n = input.read(packet, read, length - read)
                if (n < 0) return null
                read += n
            }
            val parsed = parseSrvResponse(srvName, packet, expectedTxId = txId)
            return if (parsed.verified) parsed.resolution else null
        } catch (_: Throwable) {
            return null
        } finally {
            runCatching { socket?.close() }
        }
    }

    /**
     * DNS query packet, or an empty array when the name cannot be
     * encoded honestly: labels are IDN-converted, must be 1–63
     * bytes (never silently truncated — truncation queries a
     * different name), total name ≤ 255 bytes, no empty labels or
     * control/URI characters.
     */
    internal fun buildDnsQueryPacket(
        domainName: String,
        qType: Int = QTYPE_SRV,
        transactionId: Int = 1
    ): ByteArray {
        val ascii = toAsciiHostname(domainName.trim().trimEnd('.')) ?: return ByteArray(0)
        if (!Nat64Policy.isValidDnsHostname(ascii, allowUnderscoreLabels = true)) {
            return ByteArray(0)
        }
        val labels = ascii.split('.')
        val labelBytes = labels.map { it.toByteArray(Charsets.US_ASCII) }
        if (labelBytes.any { it.isEmpty() || it.size > 63 }) return ByteArray(0)
        if (labelBytes.sumOf { it.size + 1 } + 1 > 255) return ByteArray(0)
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.writeShort(transactionId and 0xFFFF)
        data.writeShort(0x0100) // standard query, recursion desired
        data.writeShort(1)      // QDCOUNT
        data.writeShort(0)      // ANCOUNT
        data.writeShort(0)      // NSCOUNT
        data.writeShort(0)      // ARCOUNT
        labelBytes.forEach { bytes ->
            data.writeByte(bytes.size)
            data.write(bytes)
        }
        data.writeByte(0)
        data.writeShort(qType and 0xFFFF)
        data.writeShort(QCLASS_IN)
        data.flush()
        return out.toByteArray()
    }

    internal data class ParsedSrvResponse(
        val resolution: SrvResolution,
        /** QR/opcode/question/txid all verified for our query. */
        val verified: Boolean,
        val truncated: Boolean = false
    )

    /**
     * Compatibility wrapper for the old signature: records only.
     * Verification uses the packet's own question as the expected
     * name when no query name is supplied by the caller path.
     */
    internal fun parseSrvResponsePacket(
        packet: ByteArray,
        expectedTxId: Int? = null
    ): List<SrvRecord> {
        val questionName = extractQuestionName(packet) ?: return emptyList()
        return parseSrvResponse(questionName, packet, expectedTxId)
            .resolution.records
    }

    private fun extractQuestionName(packet: ByteArray): String? {
        if (packet.size < 12) return null
        if (readU16(packet, 4) < 1) return null
        return readDnsName(packet, 12)?.first?.trimEnd('.')
    }

    /**
     * Parse + verify an SRV response for [expectedQueryName].
     * Unverified packets (wrong txid, QR clear, wrong opcode,
     * question mismatch) yield `verified=false` so the UDP loop
     * can keep waiting for the genuine answer. A verified packet
     * with an error rcode (NXDOMAIN etc.) yields an empty
     * resolution: authoritative "no SRV", direct fallback.
     */
    internal fun parseSrvResponse(
        expectedQueryName: String,
        packet: ByteArray,
        expectedTxId: Int? = null
    ): ParsedSrvResponse {
        val unverified = ParsedSrvResponse(SrvResolution(), verified = false)
        if (packet.size < 12) return unverified
        val txId = readU16(packet, 0)
        if (expectedTxId != null && txId != (expectedTxId and 0xFFFF)) {
            return unverified
        }
        val flags = readU16(packet, 2)
        val isResponse = (flags and 0x8000) != 0
        val opcode = (flags shr 11) and 0x0F
        val truncated = (flags and 0x0200) != 0
        val rcode = flags and 0x000F
        if (!isResponse || opcode != 0) return unverified
        val qdCount = readU16(packet, 4)
        val anCount = readU16(packet, 6)
        if (qdCount < 1) return unverified

        var offset = 12
        // Question section must match the query exactly (name
        // case-insensitively, SRV type, IN class). Extra questions
        // are skipped with bounds checks.
        repeat(qdCount) { index ->
            val (name, afterName) = readDnsName(packet, offset) ?: return unverified
            if (afterName + 4 > packet.size) return unverified
            val qType = readU16(packet, afterName)
            val qClass = readU16(packet, afterName + 2)
            if (index == 0) {
                val expected = expectedQueryName.trim().trimEnd('.')
                if (!name.trimEnd('.').equals(expected, ignoreCase = true) ||
                    qType != QTYPE_SRV || qClass != QCLASS_IN
                ) {
                    return unverified
                }
            }
            offset = afterName + 4
        }
        if (rcode != 0) {
            return ParsedSrvResponse(SrvResolution(), verified = true, truncated)
        }
        if (anCount <= 0) {
            return ParsedSrvResponse(SrvResolution(), verified = true, truncated)
        }

        val expectedOwner = expectedQueryName.trim().trimEnd('.').lowercase()
        // Owners reachable from the query name via CNAMEs in this
        // answer; SRV records for any other owner are ignored
        // (cache-poisoning shape).
        val validOwners = mutableSetOf(expectedOwner)
        val answers = mutableListOf<RawAnswer>()
        repeat(anCount) {
            val (owner, afterName) = readDnsName(packet, offset)
                ?: return ParsedSrvResponse(
                    SrvResolution(), verified = true, truncated
                )
            if (afterName + 10 > packet.size) {
                return ParsedSrvResponse(SrvResolution(), verified = true, truncated)
            }
            val type = readU16(packet, afterName)
            val rrClass = readU16(packet, afterName + 2)
            val rdLength = readU16(packet, afterName + 8)
            val rdataStart = afterName + 10
            val rdataEnd = rdataStart + rdLength
            if (rdataEnd > packet.size) {
                // Cannot resynchronise past a bogus length; stop
                // the walk rather than desync into garbage.
                return ParsedSrvResponse(
                    collectSrv(packet, answers, validOwners),
                    verified = true,
                    truncated = truncated
                )
            }
            // Always advance by rdLength, even for records we skip
            // or reject — the old walk desynced here and lost (or
            // misread) every later record.
            offset = rdataEnd
            if (rrClass != QCLASS_IN) return@repeat
            answers.add(
                RawAnswer(owner.trimEnd('.').lowercase(), type, rdataStart, rdataEnd)
            )
        }
        // Resolve the CNAME chain (bounded hops, each record once).
        val processedCnames = mutableSetOf<RawAnswer>()
        repeat(8) {
            val next = answers.firstOrNull {
                it.type == QTYPE_CNAME && it.owner in validOwners &&
                    it !in processedCnames
            } ?: return@repeat
            processedCnames.add(next)
            val target = readDnsName(packet, next.rdataStart)?.first
                ?.trimEnd('.')?.lowercase()
            if (!target.isNullOrEmpty()) validOwners.add(target)
        }
        return ParsedSrvResponse(
            resolution = collectSrv(packet, answers, validOwners),
            verified = true,
            truncated = truncated
        )
    }

    private data class RawAnswer(
        val owner: String,
        val type: Int,
        val rdataStart: Int,
        val rdataEnd: Int
    )

    private fun collectSrv(
        packet: ByteArray,
        answers: List<RawAnswer>,
        validOwners: Set<String>
    ): SrvResolution {
        val raw = answers
        val results = mutableListOf<SrvRecord>()
        var sawDotTarget = false
        for (answer in raw) {
            if (answer.type != QTYPE_SRV) continue
            if (answer.owner !in validOwners) continue
            val rdLength = answer.rdataEnd - answer.rdataStart
            if (rdLength <= 6) continue
            val priority = readU16(packet, answer.rdataStart)
            val weight = readU16(packet, answer.rdataStart + 2)
            val port = readU16(packet, answer.rdataStart + 4)
            val (targetRaw, targetEnd) =
                readDnsName(packet, answer.rdataStart + 6) ?: continue
            // The target name must live inside this record's rdata
            // (compression pointers into the packet are legal DNS,
            // but the encoded name in rdata must terminate there).
            if (targetEnd > answer.rdataEnd) continue
            val target = targetRaw.trimEnd('.')
            if (target.isEmpty() || target == ".") {
                sawDotTarget = true
                continue
            }
            val normalized = normalizedSrvTarget(target) ?: continue
            if (port !in 1..65535) continue
            results.add(SrvRecord(priority, weight, port, normalized))
        }
        val sorted = results.sortedWith(
            compareBy<SrvRecord> { it.priority }.thenByDescending { it.weight }
        )
        return SrvResolution(
            records = sorted,
            // "." only means unavailable when no usable target
            // exists alongside it.
            serviceUnavailable = sawDotTarget && sorted.isEmpty()
        )
    }

    private fun readU16(data: ByteArray, offset: Int): Int =
        ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)

    /**
     * Read a (possibly compressed) DNS name. Returns the dotted
     * name and the offset just past its encoding at [startOffset].
     * Strict: labels ≤ 63, total ≤ 255, no reserved label types
     * (01/10), compression pointers in-bounds and strictly
     * backwards-progressing via a jump cap, no controls.
     */
    private fun readDnsName(packet: ByteArray, startOffset: Int): Pair<String, Int>? {
        val sb = StringBuilder()
        var offset = startOffset
        var jumped = false
        var endOffset = -1
        var jumps = 0
        var totalLength = 0
        while (true) {
            if (offset >= packet.size) return null
            val len = packet[offset].toInt() and 0xFF
            when {
                len == 0 -> {
                    if (!jumped) endOffset = offset + 1
                    return sb.toString() to endOffset
                }
                (len and 0xC0) == 0xC0 -> {
                    if (offset + 1 >= packet.size) return null
                    if (++jumps > 16) return null
                    val ptr = ((len and 0x3F) shl 8) or
                        (packet[offset + 1].toInt() and 0xFF)
                    if (ptr >= packet.size) return null
                    if (!jumped) endOffset = offset + 2
                    jumped = true
                    offset = ptr
                }
                (len and 0xC0) != 0 -> return null // reserved label type
                else -> {
                    if (len > 63) return null
                    val labelStart = offset + 1
                    val labelEnd = labelStart + len
                    if (labelEnd > packet.size) return null
                    totalLength += len + 1
                    if (totalLength > 255) return null
                    for (i in labelStart until labelEnd) {
                        val b = packet[i].toInt() and 0xFF
                        if (b < 0x21 || b == 0x7F) return null
                    }
                    if (sb.isNotEmpty()) sb.append('.')
                    sb.append(String(packet, labelStart, len, Charsets.UTF_8))
                    offset = labelEnd
                }
            }
        }
    }

    private fun cacheKey(domain: String, transport: String, networkHandle: Long): String =
        "$networkHandle|${transport.uppercase()}|" +
            domain.trim().trimEnd('.').lowercase()
}
