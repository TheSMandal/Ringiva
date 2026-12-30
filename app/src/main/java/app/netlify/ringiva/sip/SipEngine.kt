package app.netlify.ringiva.sip

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.telecom.DisconnectCause
import android.util.Log
import app.netlify.ringiva.BuildConfig
import app.netlify.ringiva.DeveloperConfig
import app.netlify.ringiva.data.AccountConfigPolicy
import app.netlify.ringiva.data.RingivaDatabase
import app.netlify.ringiva.data.entity.CallRecordEntity
import app.netlify.ringiva.data.entity.SipAccountEntity
import app.netlify.ringiva.data.security.KeystoreHelper
import app.netlify.ringiva.service.VoipConnectionService
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.pjsip.pjsua2.*
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class TestRegistrationReport(
    val success: Boolean,
    val statusCode: Int,
    val reasonPhrase: String,
    val rttMs: Long,
    val resolvedIp: String,
    val serverBanner: String,
    val transport: String,
    val errorMessage: String? = null,
    // FIX (1.1.17): the registrar URI the attempt actually registered to
    // (single resolver — see SipRegistrar). Shown in the test dialog so a
    // stale/wrong host is visible without logcat.
    val registrarUri: String = ""
)

object SipEngine {

    private const val TAG = "RingivaSipEngine"

    /**
     * PJSIP software echo-canceller tails, in milliseconds. The
     * canceller is the Speex AEC: the only software EC compiled into
     * libpjsua2.so (no WebRTC AEC in this build, verified from the
     * .so's strings).
     *
     * FIX (1.1.23): the full 200 ms tail everywhere, running on top of
     * the phone HAL's own AEC/NS/AGC (MODE_IN_COMMUNICATION),
     * double-processed the TX path: the remote party heard Samim's
     * voice garbled/cut/tangled on both earpiece and loudspeaker.
     * v1.1.23 turned software EC off by default; Samim's phone test
     * confirmed clear speech but a slight echo, and he ordered echo
     * cancellation ON by default. FIX (1.1.24): AEC is ON by default
     * with a route-aware tail — full 200 ms only on the loudspeaker,
     * gentle 80 ms on earpiece/wired/Bluetooth (see
     * EchoCancellationPolicy). The Settings toggle stays: OFF turns
     * software EC fully off on all routes.
     */
    const val EC_TAIL_SPEAKER_MS =
        app.netlify.ringiva.data.preferences.EchoCancellationPolicy.EC_TAIL_SPEAKER_MS

    /** Tail length last applied via AudDevManager.setEcOptions, or null if
     *  never applied in this process. Used so applyEchoCancellation only
     *  re-applies when the desired state changes — setEcOptions restarts
     *  the sound device, so it must never be called repeatedly. NOT reset
     *  on disconnect (FIX 1.1.23): the guard also reads the device's
     *  actual ecTail, so a per-call re-apply is a no-op when the state
     *  already matches instead of restarting the device every call. */
    @Volatile
    private var lastAppliedEcTailMs: Long? = null

    private var pjsipThread: HandlerThread? = null
    private var pjsipHandler: Handler? = null
    internal val pjsipLock = Any()
    private val initLock = Any()

    @Volatile
    internal var endpoint: Endpoint? = null
    private var isLibraryLoaded = false
    private var isInitialized = false

    lateinit var appContext: Context
        private set
    lateinit var audioManager: AudioManager
        internal set
    var audioRouter: SipAudioRouter? = null
        internal set

    /**
     * The route the user explicitly chose for the current call (FIX
     * 1.1.23, DialDuo 9a6e550), set from AudioRouteManager.setRoute —
     * the single choke point for toggle, chooser and programmatic
     * sets. SipAudioRouter.routeAudioToDefault honours it, so an
     * explicit earpiece choice is no longer overridden by
     * auto-Bluetooth when the call connects. Cleared on disconnect so
     * the next call starts from the default again.
     */
    @Volatile
    var preferredAudioRoute: app.netlify.ringiva.audio.AudioDeviceRoute? = null
        private set

    fun setPreferredAudioRoute(route: app.netlify.ringiva.audio.AudioDeviceRoute?) {
        preferredAudioRoute = route
    }

    /** True only when the native endpoint and Android audio manager are
     *  both ready for an incoming-call delegate to be created safely. */
    internal fun isReadyForIncomingCall(): Boolean =
        endpoint != null && ::audioManager.isInitialized

    internal val accountMap = ConcurrentHashMap<Long, SipAccountDelegate>()
    internal val accountConfigs = ConcurrentHashMap<Long, SipAccountEntity>()
    internal val callMap = ConcurrentHashMap<Int, SipCallDelegate>()
    private val transportManager = SipTransportManager()
    private val registeredThreads = java.util.Collections.synchronizedSet(mutableSetOf<Long>())

    private val _activeCall = MutableStateFlow<ActiveCallSession?>(null)
    val activeCall: StateFlow<ActiveCallSession?> = _activeCall.asStateFlow()

    private val _incomingCall = MutableStateFlow<ActiveCallSession?>(null)
    val incomingCall: StateFlow<ActiveCallSession?> = _incomingCall.asStateFlow()

    private val _accountStatuses = MutableStateFlow<Map<Long, String>>(emptyMap())
    val accountStatuses: StateFlow<Map<Long, String>> = _accountStatuses.asStateFlow()

    /**
     * Per-account registration attempt epochs (FIX 1.1.17). `testRegistration`
     * used to read the pre-existing `accountStatuses` map entry — which
     * belonged to the OLD delegate it had just deleted — and exited in ~20 ms
     * reporting the STALE failure as the current test's result ("Handshake
     * RTT 20 ms"). Each `addAccount` that creates a new delegate now bumps
     * the epoch and records an initial "Registering" event; `onRegState`
     * stamps its event with the current epoch; the test waits for an event
     * carrying the epoch of ITS attempt only.
     */
    // NB: internal (not private) because the internal regEventFor()
    // exposes it as its return type.
    internal data class RegEvent(val epoch: Int, val status: String, val code: Int, val atMs: Long)
    private val regEpoch = ConcurrentHashMap<Long, Int>()
    private val regEvents = ConcurrentHashMap<Long, RegEvent>()

    /**
     * FIX (1.1.25, R-05): process network binding held across a
     * network-switch rebuild until registration answers or a timeout
     * — the old code unbound in a finally block before the async
     * REGISTER necessarily egressed on the new interface.
     * [boundNetworkGeneration] invalidates stale timeout releases.
     */
    private val boundNetworkGeneration = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile
    private var processBoundToNetwork: Boolean = false

    private fun releaseProcessNetworkBinding(generation: Int) {
        if (boundNetworkGeneration.get() != generation) return
        if (!processBoundToNetwork) return
        processBoundToNetwork = false
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                as? ConnectivityManager
            cm?.bindProcessToNetwork(null)
            SipLogger.log(TAG, "Released process network binding (gen=$generation)", false)
        } catch (_: Throwable) {}
    }

    /** True while any call is live, ringing, or still tearing down
     *  natively (callMap entry present). Account delegate
     *  delete+recreate must never run in this state (v1.1.27,
     *  audit finding 5): the delete is the disconnect /
     *  native use-after-delete class, and try/catch cannot stop a
     *  native crash. */
    private fun hasLiveCall(): Boolean =
        _activeCall.value != null || _incomingCall.value != null ||
            callMap.isNotEmpty()

    private fun generationOf(accountId: Long): Int =
        accountGeneration[accountId] ?: 0

    /**
     * The account row a pending recreate may re-add, or null when
     * it must not: deleted from the DB, disabled ("Stay
     * registered" OFF), or no longer loaded in the engine.
     * Re-read from the DB so a delete/disable that happened while
     * the recreate was delayed cannot be resurrected by the
     * captured config (v1.1.27, audit finding 6). A DB read
     * failure falls back to the in-memory config, which
     * removeAccount clears synchronously.
     */
    private suspend fun freshEnabledAccount(
        accountId: Long,
        captured: SipAccountEntity?
    ): SipAccountEntity? {
        if (captured != null && !captured.isEnabled) return null
        if (accountId > 0 && ::appContext.isInitialized) {
            try {
                val row = RingivaDatabase.getInstance(appContext)
                    .sipAccountDao().getAccountById(accountId)
                return row?.takeIf { it.isEnabled }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                // Fall through to the in-memory check below.
            }
        }
        return accountConfigs[accountId]?.takeIf { it.isEnabled }
    }

    /**
     * Schedule one guarded account recreate (NAT64 upgrade,
     * NAT64 revert, or SRV/caller-ID route fallback). Every path
     * re-checks, after the delay and again after any blocking
     * DNS work: generation (not removed since scheduling), no
     * live call, account still exists and is enabled. If a call
     * is live the pending flag for the reason stays set and
     * schedulePendingNat64Upgrades resumes it when the call ends.
     * The final delete+create is additionally re-checked on the
     * PJSIP thread itself (guardLiveCall in addAccountInternal),
     * closing the race where a call starts between the IO check
     * and the native delete. Exception-safe: nothing escapes the
     * coroutine (audit finding 10).
     */
    private fun scheduleGuardedRecreate(
        accountId: Long,
        reason: RecreateReason,
        delayMs: Long = 1500L,
        stillWanted: () -> Boolean = { true },
        prepare: (SipAccountEntity) -> Unit = {}
    ) {
        val generation = generationOf(accountId)
        pendingRecreateJobs.remove(accountId)?.cancel()
        val job = engineScope.launch {
            try {
                // Let the current REGISTER transaction settle first.
                delay(delayMs)
                if (generationOf(accountId) != generation) return@launch
                if (!stillWanted()) return@launch
                if (hasLiveCall()) {
                    SipLogger.log(
                        TAG,
                        "Deferring $reason recreate for $accountId until call ends",
                        false
                    )
                    return@launch
                }
                val captured = accountConfigs[accountId]
                val cfg = freshEnabledAccount(accountId, captured)
                if (cfg == null) {
                    SipLogger.log(
                        TAG,
                        "$reason recreate for $accountId dropped: account " +
                            "deleted or disabled",
                        false
                    )
                    clearPendingRecreate(accountId, reason)
                    return@launch
                }
                prepare(cfg)
                // Re-check everything after blocking DNS work.
                if (generationOf(accountId) != generation) return@launch
                if (!stillWanted()) return@launch
                if (hasLiveCall()) {
                    SipLogger.log(
                        TAG,
                        "Deferring $reason recreate for $accountId: call " +
                            "started during preparation",
                        false
                    )
                    return@launch
                }
                val fresh = freshEnabledAccount(accountId, cfg) ?: run {
                    clearPendingRecreate(accountId, reason)
                    return@launch
                }
                if (generationOf(accountId) != generation) return@launch
                addAccountInternal(
                    fresh,
                    guardLiveCall = true,
                    expectedGeneration = generation
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                SipLogger.log(
                    TAG,
                    "$reason recreate failed for $accountId: ${e.message}",
                    true
                )
            } finally {
                // Only clear our own registration; a newer job for
                // the same account must not be deregistered.
                if (pendingRecreateJobs[accountId] === coroutineContext[Job]) {
                    pendingRecreateJobs.remove(accountId)
                    pendingRecreateReasons.remove(accountId)
                }
            }
        }
        pendingRecreateJobs[accountId] = job
        pendingRecreateReasons[accountId] = reason
    }

    private fun clearPendingRecreate(accountId: Long, reason: RecreateReason) {
        when (reason) {
            RecreateReason.NAT64_UPGRADE -> accountForceNat64Ipv6.remove(accountId)
            RecreateReason.NAT64_REVERT -> accountNat64RevertPending.remove(accountId)
            RecreateReason.ROUTE_FALLBACK -> accountRouteFallbackPending.remove(accountId)
        }
    }

    /** Called by SipAccountDelegate.onRegState after setAccountStatus. */
    internal fun recordRegEvent(accountId: Long, status: String, code: Int) {
        val epoch = regEpoch[accountId] ?: 0
        regEvents[accountId] = RegEvent(epoch, status, code, System.currentTimeMillis())
        // Registration answered on the new interface: the binding
        // has done its job (R-05).
        if (processBoundToNetwork && status != "Registering") {
            releaseProcessNetworkBinding(boundNetworkGeneration.get())
        }
        when {
            status == "Registered" -> {
                regRetryAttempt.remove(accountId)
                accountRouteFallbackPending.remove(accountId)
                accountNat64RevertPending.remove(accountId)
                // A pending fallback/revert is moot once registered;
                // a pending NAT64 upgrade is not (it is triggered
                // by this very response's rewrite detection).
                val reason = pendingRecreateReasons[accountId]
                if (reason == RecreateReason.ROUTE_FALLBACK ||
                    reason == RecreateReason.NAT64_REVERT
                ) {
                    pendingRecreateJobs.remove(accountId)?.cancel()
                    pendingRecreateReasons.remove(accountId)
                }
                // A deferred NAT64 upgrade whose job was superseded
                // by a fallback/revert job resumes here instead of
                // waiting for a call that may never happen.
                if (accountId in accountForceNat64Ipv6 &&
                    accountUsingIpv6[accountId] != true &&
                    accountConfigs[accountId]?.isEnabled == true &&
                    !hasLiveCall()
                ) {
                    triggerNat64UpgradeAsync(accountId)
                }
            }
            Nat64Policy.isRouteAdvancingRegistrationFailure(status, code) -> {
                // Stray event for a deleted/disabled account: never
                // resurrect bookkeeping (or the account) from it.
                if (!accountConfigs.containsKey(accountId)) return
                // v1.1.27 (audit finding 4): timeouts (code 0 /
                // "Unregistered", 408) now actually advance the
                // counter and revert a forced-IPv6 NAT64 upgrade;
                // the old status == "Registration Failed" check
                // was unreachable. Auth failures never advance.
                val newRetry = (regRetryAttempt[accountId] ?: 0) + 1
                regRetryAttempt[accountId] = newRetry
                if (accountUsingIpv6[accountId] == true &&
                    accountForceNat64Ipv6.remove(accountId)
                ) {
                    SipLogger.log(
                        TAG,
                        "NAT64 forced IPv6 registration failed for $accountId " +
                            "($status/$code); reverting to IPv4 CLAT for this network",
                        true
                    )
                    accountNat64RevertPending.add(accountId)
                    scheduleGuardedRecreate(
                        accountId,
                        RecreateReason.NAT64_REVERT,
                        stillWanted = { accountId in accountNat64RevertPending }
                    )
                    return
                }
                // v1.1.27 (audit finding 1): walk to the next route
                // (next SRV target, then direct host:port, then
                // direct without caller-ID headers) instead of
                // leaving PJSIP retrying the same pinned route.
                val route = accountRouteInfo[accountId]
                if (route != null && Nat64Policy.shouldScheduleRouteFallback(
                        newRetryAttempt = newRetry,
                        srvTargetCount = route.srvTargetCount,
                        callerIdHeadersSent = route.callerIdHeadersSent,
                        dualFamilyFlipAvailable = route.dualFamilyFlipAvailable
                    )
                ) {
                    SipLogger.log(
                        TAG,
                        "Registration failed for $accountId ($status/$code); " +
                            "walking to next route (attempt $newRetry)",
                        true
                    )
                    accountRouteFallbackPending.add(accountId)
                    scheduleGuardedRecreate(
                        accountId,
                        RecreateReason.ROUTE_FALLBACK,
                        stillWanted = { accountId in accountRouteFallbackPending }
                    )
                }
            }
        }
    }

    /**
     * NAT64/SIP-ALG rewrite detected in a REGISTER response
     * (v1.1.26, DialDuo 1cfa1dcf adapted): upgrade the account to a
     * native IPv6 NAT64 transport + media, once per network. If a
     * call is live the upgrade is deferred until it ends (the force
     * flag stays set; schedulePendingNat64Upgrades resumes it from
     * the call-disconnect path).
     */
    internal fun onNat64RewriteDetected(accountId: Long, rawMessage: String) {
        if (accountUsingIpv6[accountId] == true) return
        val cfg = accountConfigs[accountId] ?: return
        if (!cfg.isEnabled) return
        val matched = Nat64Policy.detectNat64Ipv6Rewrite(
            rawMessage, accountNat64Prefix[accountId]
        ) ?: return
        if (!accountNat64UpgradeAttempted.add(accountId)) return
        accountForceNat64Ipv6.add(accountId)
        SipLogger.log(
            TAG,
            "NAT64 SIP-ALG rewrite detected for $accountId (matched=$matched) " +
                "while on IPv4 — upgrading to native IPv6 NAT64 transport + media",
            false
        )
        if (!hasLiveCall()) {
            triggerNat64UpgradeAsync(accountId)
        } else {
            SipLogger.log(
                TAG,
                "Deferring NAT64 IPv6 upgrade for $accountId until active call ends",
                false
            )
        }
    }

    private fun triggerNat64UpgradeAsync(accountId: Long) {
        scheduleGuardedRecreate(
            accountId,
            RecreateReason.NAT64_UPGRADE,
            stillWanted = {
                accountId in accountForceNat64Ipv6 &&
                    accountUsingIpv6[accountId] != true
            },
            prepare = { cfg ->
                // Fresh family data is required for NAT64 synthesis.
                // One DNS pass only: resolveAndCacheSrv also caches
                // the domain family (the old code resolved both).
                val host = SipRegistrar.resolveRegistrarHost(cfg)
                SipDnsResolver.invalidateForRetry(host, cfg.transport)
                val cm = try {
                    appContext.getSystemService(Context.CONNECTIVITY_SERVICE)
                        as? ConnectivityManager
                } catch (_: Throwable) {
                    null
                }
                val net = try { cm?.activeNetwork } catch (_: Throwable) { null }
                val writtenPort = SipRegistrar.registrarPort(cfg)
                val defaultPort = if (cfg.transport.uppercase() == "TLS") 5061 else 5060
                val srvApplicable = cfg.dnsSrv &&
                    SipRegistrar.proxyUri(cfg) == null &&
                    (writtenPort == 5060 || writtenPort == defaultPort) &&
                    !Nat64Policy.isIpAddressLiteral(host)
                if (srvApplicable) {
                    SipDnsResolver.resolveAndCacheSrv(host, cfg.transport, cm, net)
                } else {
                    SipDnsResolver.resolveAndCacheFamily(host, net)
                }
            }
        )
    }

    /**
     * Run deferred recreates (NAT64 upgrades, NAT64 reverts and
     * route fallbacks) after a call ends. Safe to call while a
     * call is still tearing down: each job re-checks hasLiveCall
     * after its delay and again on the PJSIP thread, and the
     * pending flag survives a deferral.
     */
    internal fun schedulePendingNat64Upgrades() {
        accountForceNat64Ipv6
            .filter { accId ->
                accountUsingIpv6[accId] != true &&
                    accountConfigs[accId]?.isEnabled == true
            }
            .forEach { accId ->
                SipLogger.log(TAG, "Running deferred NAT64 IPv6 upgrade for $accId", false)
                triggerNat64UpgradeAsync(accId)
            }
        accountNat64RevertPending
            .filter { accId -> accountConfigs[accId]?.isEnabled == true }
            .forEach { accId ->
                scheduleGuardedRecreate(
                    accId,
                    RecreateReason.NAT64_REVERT,
                    stillWanted = { accId in accountNat64RevertPending }
                )
            }
        accountRouteFallbackPending
            .filter { accId -> accountConfigs[accId]?.isEnabled == true }
            .forEach { accId ->
                scheduleGuardedRecreate(
                    accId,
                    RecreateReason.ROUTE_FALLBACK,
                    stillWanted = { accId in accountRouteFallbackPending }
                )
            }
    }

    // ---- Endpoint STUN opt-in cache (M-18, hardened v1.1.27) ----
    // Own prefs file: read synchronously at engine init before any
    // DB load, written when an ICE account is added/removed. The
    // cache is per-account (audit finding 7): one account can no
    // longer clobber another's opt-in, removing an account removes
    // its entry, and only validated server values are ever handed
    // to libInit.
    private val iceStunLock = Any()

    private fun iceStunPrefs() = appContext.getSharedPreferences(
        "ringiva_engine_nat", Context.MODE_PRIVATE
    )

    private fun readIceStunByAccount(): MutableMap<Long, String> {
        val out = mutableMapOf<Long, String>()
        try {
            if (!::appContext.isInitialized) return out
            val entries = iceStunPrefs()
                .getStringSet("ice_stun_by_account", emptySet()).orEmpty()
            for (entry in entries) {
                val id = entry.substringBefore('\t').toLongOrNull() ?: continue
                val server = entry.substringAfter('\t', "").trim()
                if (server.isNotEmpty()) out[id] = server
            }
        } catch (_: Throwable) {}
        return out
    }

    private fun writeIceStunByAccount(byAccount: Map<Long, String>) {
        try {
            if (!::appContext.isInitialized) return
            val entries = byAccount.entries
                .filter { Nat64Policy.isValidStunServer(it.value) }
                .map { "${it.key}\t${it.value.trim()}" }
                .toSet()
            iceStunPrefs().edit()
                .putStringSet("ice_stun_by_account", entries)
                // The legacy single-value key is superseded; never
                // leave an unowned value behind to stall a start.
                .remove("ice_stun_server")
                .apply()
        } catch (_: Throwable) {}
    }

    /**
     * Validated endpoint STUN servers for libInit. A legacy
     * single-value cache (pre-v1.1.27, owner unknown) is honoured
     * only when valid, and is reconciled against the real
     * accounts as soon as they load (loadAndRegisterDatabaseAccounts)
     * so a deleted ICE account stalls at most that one start and
     * never again. An invalid cached value is dropped, never
     * handed to PJSIP.
     */
    private fun cachedIceStunServers(): List<String> = try {
        if (!::appContext.isInitialized) {
            emptyList()
        } else {
            val byAccount = synchronized(iceStunLock) { readIceStunByAccount() }
            if (byAccount.isNotEmpty()) {
                Nat64Policy.selectEndpointStunServers(byAccount)
            } else {
                val legacy = iceStunPrefs().getString("ice_stun_server", null)
                    ?.trim()?.takeIf { it.isNotBlank() }
                when {
                    legacy == null -> emptyList()
                    Nat64Policy.isValidStunServer(legacy) -> listOf(legacy)
                    else -> {
                        SipLogger.log(
                            TAG,
                            "Dropping invalid cached ICE STUN server value",
                            true
                        )
                        synchronized(iceStunLock) { writeIceStunByAccount(emptyMap()) }
                        emptyList()
                    }
                }
            }
        }
    } catch (_: Throwable) {
        emptyList()
    }

    private fun updateIceStunCacheForAccount(accountId: Long, server: String?) {
        synchronized(iceStunLock) {
            val byAccount = readIceStunByAccount()
            if (server != null && Nat64Policy.isValidStunServer(server)) {
                byAccount[accountId] = server.trim()
            } else {
                byAccount.remove(accountId)
            }
            writeIceStunByAccount(byAccount)
        }
    }

    /** Rebuild the cache from the real enabled accounts (DB truth). */
    private fun reconcileIceStunCache(accounts: List<SipAccountEntity>) {
        synchronized(iceStunLock) {
            val byAccount = accounts
                .filter { it.isEnabled && it.iceEnabled }
                .associate { it.id to it.stunServer.trim() }
            writeIceStunByAccount(byAccount)
        }
    }

    internal fun currentRegEpoch(accountId: Long): Int = regEpoch[accountId] ?: 0

    internal fun regEventFor(accountId: Long, epoch: Int): RegEvent? {
        val event = regEvents[accountId]
        return if (event != null && event.epoch == epoch) event else null
    }

    @Volatile
    var lastCallError: String? = null
        internal set

    /**
     * NAT64/IPv6 state (v1.1.26, DialDuo 10290358 + 1cfa1dcf adapted).
     * Per account: whether the live delegate sits on an IPv6
     * transport, the link's NAT64 prefix, a forced-NAT64 upgrade
     * request (set when a carrier middlebox rewrite is detected in a
     * REGISTER response), and whether that upgrade was already
     * attempted on this network (once per network, never a loop).
     * All cleared when the default network handle changes.
     */
    private val accountUsingIpv6 = ConcurrentHashMap<Long, Boolean>()
    private val accountNat64Prefix = ConcurrentHashMap<Long, String>()
    private val accountForceNat64Ipv6 =
        java.util.Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    private val accountNat64UpgradeAttempted =
        java.util.Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    @Volatile
    private var lastNat64NetworkHandle: Long = 0L

    /** Registration retry counter per account (SRV target walk +
     *  Dual-stack family alternation). Reset on success. */
    private val regRetryAttempt = ConcurrentHashMap<Long, Int>()

    /** Route the live delegate was created with, for the
     *  failure-driven route walk (v1.1.27, audit finding 1). */
    private data class AccountRouteInfo(
        val srvTargetCount: Int,
        val callerIdHeadersSent: Boolean,
        val dualFamilyFlipAvailable: Boolean
    )
    private val accountRouteInfo = ConcurrentHashMap<Long, AccountRouteInfo>()

    private enum class RecreateReason { NAT64_UPGRADE, NAT64_REVERT, ROUTE_FALLBACK }

    /** Deferred recreates waiting for a call to end / next attempt. */
    private val accountNat64RevertPending =
        java.util.Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    private val accountRouteFallbackPending =
        java.util.Collections.newSetFromMap(ConcurrentHashMap<Long, Boolean>())
    private val pendingRecreateJobs = ConcurrentHashMap<Long, Job>()
    private val pendingRecreateReasons =
        ConcurrentHashMap<Long, RecreateReason>()

    /** Bumped by removeAccount so any recreate scheduled before
     *  the removal can never re-add the account (finding 6). */
    private val accountGeneration = ConcurrentHashMap<Long, Int>()

    // v1.1.27 (audit finding 10): an uncaught exception in any
    // engine coroutine is logged, never a process crash. Jobs
    // still guard their own bodies; this is the last line.
    private val engineScope = CoroutineScope(
        Dispatchers.IO + SupervisorJob() +
            CoroutineExceptionHandler { _, e ->
                SipLogger.log(TAG, "Engine coroutine failed: ${e.message}", true)
            }
    )
    private var durationJob: Job? = null
    private var wakeLockManager: SipWakeLockManager? = null
    @Volatile
    private var lastActiveSessionForHistory: ActiveCallSession? = null
    private val recordedCallHistoryKeys = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /** Exactly-once history claim shared by disconnect handling,
     *  user reject, and caller-gone-before-ring setup aborts. */
    internal fun claimCallHistoryRecord(key: String): Boolean =
        recordedCallHistoryKeys.add(key)

    /** Observed-state liveness for main/service alert paths. Native
     *  state is checked separately on the PJSIP thread during setup. */
    internal fun isIncomingCallAlive(callId: String?): Boolean {
        val callIdInt = callId?.toIntOrNull() ?: return false
        return callMap[callIdInt]?.isAliveForIncomingRing(checkNativeState = false) == true
    }

    /** Drop a published incoming session whose delegate is already
     *  gone (defence in depth; disconnect normally clears it first). */
    internal fun clearIncomingCallIfStale(callId: String): Boolean {
        if (_incomingCall.value?.callId != callId || isIncomingCallAlive(callId)) {
            return false
        }
        _incomingCall.value = null
        // Keep lastActiveSessionForHistory: disconnect handling may
        // not have run yet and still needs it to record this call
        // Missed exactly once.
        releaseIncomingWakeLock()
        return true
    }

    fun acquireIncomingWakeLock() {
        try {
            wakeLockManager?.acquireIncomingWakeLock(60_000L)
        } catch (_: Throwable) {}
    }

    fun releaseIncomingWakeLock() {
        try {
            wakeLockManager?.releaseIncomingWakeLock()
        } catch (_: Throwable) {}
    }

    // For backwards compatibility with calls to SipEngine.getInstance(context)
    fun getInstance(context: Context): SipEngine {
        if (!::appContext.isInitialized) {
            init(context.applicationContext)
        }
        return this
    }

    internal fun runOnPjsipThread(block: () -> Unit) {
        val h = pjsipHandler
        if (h != null) {
            h.post(block)
        } else {
            try { block() } catch (e: Throwable) {
                SipLogger.log(TAG, "runOnPjsipThread (no thread): ${e.message}", true)
            }
        }
    }

    internal fun <T> runOnPjsipThreadAndWait(block: () -> T): T? {
        val h = pjsipHandler ?: return try { block() } catch (e: Throwable) {
            SipLogger.log(TAG, "runOnPjsipThreadAndWait error: ${e.message}", true)
            null
        }
        if (Thread.currentThread() === pjsipThread) {
            return try { block() } catch (e: Throwable) { null }
        }
        val latch = java.util.concurrent.CountDownLatch(1)
        var result: T? = null
        h.post {
            try {
                result = block()
            } catch (e: Throwable) {
                SipLogger.log(TAG, "runOnPjsipThreadAndWait block error: ${e.message}", true)
            } finally {
                latch.countDown()
            }
        }
        try {
            latch.await(10, java.util.concurrent.TimeUnit.SECONDS)
        } catch (_: InterruptedException) {}
        return result
    }

    // FIX (1.1.23, DialDuo 6ee2d6b): guard thread creation — the old
    // unsynchronised check-then-create let two concurrent init() callers
    // create two HandlerThreads and orphan one while pjsipHandler
    // pointed at the other.
    private val pjsipThreadLock = Any()

    private fun ensurePjsipThread() {
        synchronized(pjsipThreadLock) {
            if (pjsipThread != null && pjsipThread?.isAlive == true && pjsipHandler != null) return
            val t = HandlerThread("RingivaPjsipThread").apply { start() }
            pjsipThread = t
            pjsipHandler = Handler(t.looper)
            pjsipHandler?.post {
                registerCurrentThreadEx()
                SipLogger.log(TAG, "PJSIP worker thread ready: ${Thread.currentThread().name}")
            }
        }
    }

    internal fun registerCurrentThreadEx() {
        val ep = endpoint ?: run {
            SipLogger.log(TAG, "[PJSIP-THREAD] registerCurrentThreadEx skipped: Endpoint is null", false)
            return
        }
        val currentThread = Thread.currentThread()
        try {
            val isRegistered = try { ep.libIsThreadRegistered() } catch (t: Throwable) { false }
            if (isRegistered) {
                return
            }
            val threadName = currentThread.name.take(16).ifBlank { "PjsipCaller" }
            ep.libRegisterThread(threadName)
            SipLogger.log(TAG, "[PJSIP-THREAD] Successfully registered thread '$threadName' (id=${currentThread.id}) in native pjlib")
        } catch (e: Throwable) {
            val msg = e.message ?: ""
            if (msg.contains("already registered", ignoreCase = true)) {
                // Harmless native notification
            } else {
                SipLogger.log(TAG, "[PJSIP-THREAD] Thread registration failed for '${currentThread.name}': $msg", true)
            }
        }
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioRouter = SipAudioRouter(appContext, audioManager)
        try {
            wakeLockManager = SipWakeLockManager(appContext)
        } catch (_: Throwable) {}

        if (endpoint != null || isInitialized) return

        ensurePjsipThread()
        pjsipHandler?.post {
            doInitLocked(appContext)
        }
    }

    private fun doInitLocked(context: Context) {
        registerCurrentThreadEx()
        synchronized(initLock) {
            if (endpoint != null) return

            // FIX (1.1.23, DialDuo 1f34fea): track the created native
            // endpoint so a failure after libCreate() cleans it up
            // instead of leaking a half-initialised native endpoint
            // that a later init() would retry on top of.
            var createdEndpoint: Endpoint? = null
            try {
                if (!isLibraryLoaded) {
                    try {
                        System.loadLibrary("pjsua2")
                        isLibraryLoaded = true
                        SipLogger.log(TAG, "Native library pjsua2 loaded successfully")
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to load native pjsua2: ${e.message}", true)
                    }
                }

                if (!isLibraryLoaded) {
                    SipLogger.log(TAG, "PJSIP native library is not loaded; operating in safe mode", true)
                    return
                }

                val ep = Endpoint()
                createdEndpoint = ep
                ep.libCreate()

                val epCfg = EpConfig().apply {
                    logConfig.level = 4
                    logConfig.consoleLevel = 4

                    medConfig.apply {
                        clockRate = 16000
                        sndClockRate = 48000
                        // Echo cancellation: medConfig ecTailLen stays
                        // 0 at endpoint creation so the device never
                        // starts in the 200 ms state (FIX 1.1.23/1.1.24).
                        // The per-call policy applies the route-aware
                        // tail before bridging (AEC ON by default since
                        // 1.1.24: 200 ms loudspeaker, gentle 80 ms
                        // earpiece/wired/Bluetooth; Settings toggle OFF
                        // = software EC fully off). ecOptions 0 =
                        // PJMEDIA_ECHO_DEFAULT; this PJSIP generation
                        // has no flag to disable the Speex
                        // preprocess/suppressor separately.
                        ecOptions = 0
                        ecTailLen = 0
                        noVad = true
                        // DialDuo parity (FIX 1.1.23): quality 8,
                        // jbMaxPre 200 (was unset = PJSIP default).
                        quality = 8
                        channelCount = 1
                        audioFramePtime = 20
                        jbInit = 60
                        jbMinPre = 60
                        jbMaxPre = 200
                        jbMax = 400
                    }

                    uaConfig.apply {
                        // Real app version from the build (was a hardcoded "Ringiva/2.0").
                        userAgent = "Ringiva/${BuildConfig.VERSION_NAME} (Android; Kotlin)"
                        // FIX (1.1.25, R-04): one live call + one
                        // being busy-rejected is all the single call
                        // UI can own; 4 let orphaned calls pile up.
                        maxCalls = 2
                        // FIX (1.1.23, DialDuo 5363a0d): NO endpoint
                        // STUN servers by default. PJSIP probes
                        // uaConfig STUN servers synchronously during
                        // libInit(), stalling the PJSIP thread 10–16+ s
                        // on networks that drop UDP STUN and timing
                        // out engine init / account setup. Signalling
                        // STUN stays disabled per account (sipStunUse).
                        // FIX (1.1.26, M-18): the ONE exception is an
                        // account that explicitly enabled ICE — media
                        // STUN (srflx candidates) reads this endpoint
                        // list, there is no per-account STUN field in
                        // pjsua2, and the user opted into NAT
                        // traversal knowingly. The server is cached
                        // in prefs when such an account is saved/
                        // loaded, so init stays synchronous and
                        // DB-free; it takes effect from the next
                        // engine start. stunIgnoreFailure keeps a
                        // dead STUN server from failing init.
                        // v1.1.27 (audit finding 7): per-account
                        // cache, validated values only, capped.
                        // An invalid or orphaned cached value can
                        // no longer stall or brick every start.
                        val iceStunServers = cachedIceStunServers()
                        if (iceStunServers.isNotEmpty()) {
                            iceStunServers.forEach { stunServer.add(it) }
                            stunIgnoreFailure = true
                            SipLogger.log(
                                TAG,
                                "Endpoint STUN enabled for ICE opt-in " +
                                    "account(s): $iceStunServers",
                                false
                            )
                        }
                    }
                }

                ep.libInit(epCfg)
                ep.libStart()

                // Configure standard audio device defaults
                try {
                    val adm = ep.audDevManager()
                    adm.setCaptureDev(-1)
                    adm.setPlaybackDev(-1)
                } catch (_: Throwable) {}

                endpoint = ep
                isInitialized = true
                SipLogger.log(TAG, "Ringiva PJSIP Endpoint started successfully")

                // FIX (1.1.15, hardening): register the main thread with
                // pjlib now that an endpoint exists, so any future pjsua2
                // call from the main thread no longer trips the pjlib
                // thread-registration assertion. This is hardening only —
                // the recorder calls are routed through the PJSIP thread.
                Handler(Looper.getMainLooper()).post { registerCurrentThreadEx() }

                // Apply the persisted codec enable/disable state to the engine
                // (codecs the engine does not report get no toggle).
                try {
                    applyCodecPriorities()
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Applying codec priorities after init failed: ${e.message}", true)
                }

                // Auto-register any active enabled accounts from Room database
                engineScope.launch {
                    loadAndRegisterDatabaseAccounts()
                }

            } catch (e: Throwable) {
                SipLogger.log(TAG, "PJSIP Endpoint initialization failed: ${e.message}", true)
                // Clean up the half-created native endpoint (see above)
                // so a later init() starts from a clean state — but
                // only if it never became the live endpoint. If
                // `endpoint` was already assigned, init effectively
                // succeeded and the live endpoint must be left alone.
                val failed = createdEndpoint
                if (failed != null && endpoint !== failed) {
                    try { failed.libDestroy() } catch (_: Throwable) {}
                    try { failed.delete() } catch (_: Throwable) {}
                }
            }
        }
    }

    /**
     * FIX (1.1.17): boot validation. A stored row that cannot be registered
     * (no registrar host, no username, or an undecryptable stored password)
     * is NOT silently registered to a wrong host — it is marked
     * "Needs Attention" with the reason, so the user sees what to fix
     * instead of a bare timeout. Valid rows are normalised first (blank
     * server filled from the domain, port repaired) and the normalised row
     * is persisted back only when it changed.
     */
    private suspend fun loadAndRegisterDatabaseAccounts() {
        try {
            val db = RingivaDatabase.getInstance(appContext)
            val accounts = db.sipAccountDao().getEnabledAccounts()
            // v1.1.27 (audit finding 7): the endpoint-STUN cache
            // is reconciled against DB truth on every boot, so a
            // deleted/disabled ICE account's server is dropped
            // instead of stalling every future cold start.
            reconcileIceStunCache(accounts)
            for (raw in accounts) {
                val acc = SipRegistrar.normalised(raw)
                if (acc != raw) {
                    try {
                        db.sipAccountDao().updateAccount(acc)
                    } catch (_: Throwable) {}
                }
                val problem = SipRegistrar.validationProblem(acc)
                    ?: if (acc.passwordEncrypted.isNotBlank() &&
                        KeystoreHelper.decryptResult(acc.passwordEncrypted).isFailure
                    ) {
                        "Stored password unreadable — please re-enter it."
                    } else null
                if (problem != null) {
                    SipLogger.log(TAG, "Account ${acc.id} needs attention: $problem", true)
                    setAccountStatus(acc.id, "Needs Attention")
                    try {
                        db.sipAccountDao().updateRegistrationStatus(
                            acc.id, "Needs Attention", problem, 0, System.currentTimeMillis()
                        )
                    } catch (_: Throwable) {}
                    continue
                }
                // FIX (1.1.19): honest badge across restarts. Until this
                // account's delegate reports its real outcome, the badge
                // must not show a stale "Registered" left in the DB by a
                // previous process. onRegState overwrites this as soon as
                // the fresh REGISTER is answered.
                setAccountStatus(acc.id, "Registering")
                try {
                    db.sipAccountDao().updateRegistrationStatus(
                        acc.id, "Registering", "", 0, System.currentTimeMillis()
                    )
                } catch (_: Throwable) {}
                addAccount(acc)
            }
        } catch (e: Exception) {
            SipLogger.log(TAG, "Failed to load database accounts: ${e.message}", true)
        }
    }

    fun addAccount(account: SipAccountEntity, overridePassword: String? = null): Boolean =
        addAccountInternal(account, overridePassword, guardLiveCall = false)

    /**
     * Work done on the caller's (IO) thread so the PJSIP thread
     * never blocks on it: decrypted passwords and the active
     * link snapshot (getLinkProperties is a Binder IPC). Null
     * fields mean "compute on the PJSIP thread as before" — the
     * network-change rebuild path, which already runs there.
     */
    private data class PrecomputedAccountData(
        val password: String?,
        val turnPassword: String?,
        val networkHandle: Long,
        val linkAddressHosts: List<String>,
        val advertisedNat64Prefix: String?,
        val hasLinkSnapshot: Boolean
    )

    private fun computeLinkSnapshot(): PrecomputedAccountData {
        var handle = 0L
        var hosts = emptyList<String>()
        var prefix: String? = null
        var ok = false
        try {
            if (::appContext.isInitialized) {
                val cm = appContext.getSystemService(
                    Context.CONNECTIVITY_SERVICE
                ) as? ConnectivityManager
                val net = try { cm?.activeNetwork } catch (_: Throwable) { null }
                handle = try { net?.networkHandle ?: 0L } catch (_: Throwable) { 0L }
                val link = try {
                    if (cm != null && net != null) cm.getLinkProperties(net) else null
                } catch (_: Throwable) {
                    null
                }
                hosts = link?.linkAddresses
                    ?.mapNotNull { it.address?.hostAddress }
                    .orEmpty()
                prefix = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    try {
                        link?.nat64Prefix?.let { p ->
                            val addr = p.address.hostAddress
                            if (!addr.isNullOrBlank()) "$addr/${p.prefixLength}" else null
                        }
                    } catch (_: Throwable) {
                        null
                    }
                } else {
                    null
                }
                ok = true
            }
        } catch (_: Throwable) {}
        return PrecomputedAccountData(null, null, handle, hosts, prefix, ok)
    }

    private fun addAccountInternal(
        account: SipAccountEntity,
        overridePassword: String? = null,
        guardLiveCall: Boolean = false,
        expectedGeneration: Int? = null
    ): Boolean {
        // A guarded recreate scheduled before a removeAccount must
        // never re-add the account, even if the removal landed
        // after the job's own checks (audit finding 6).
        if (expectedGeneration != null &&
            generationOf(account.id) != expectedGeneration
        ) {
            SipLogger.log(
                TAG,
                "addAccount ${account.id}: dropped, account removed " +
                    "since recreate was scheduled",
                false
            )
            return false
        }
        SipLogger.log(TAG, "addAccount: id=${account.id} user=${account.sipUsername} registrar=${SipRegistrar.registrarUri(account)}")
        // Validate + decrypt on the caller's thread (IO for every
        // verified caller) before touching the old delegate, so a
        // keystore failure keeps the last-good delegate and the
        // PJSIP thread never blocks on Keystore (v1.1.27).
        val normalised = SipRegistrar.normalised(account)
        val problem = SipRegistrar.validationProblem(normalised)
        if (problem != null) {
            lastCallError = problem
            SipLogger.log(TAG, "addAccount ${normalised.id}: $problem; keeping last-good delegate", true)
            setAccountStatus(normalised.id, "Needs Attention")
            return false
        }
        val password: String = if (!overridePassword.isNullOrBlank()) {
            overridePassword
        } else {
            val result = KeystoreHelper.decryptResult(normalised.passwordEncrypted)
            if (result.isFailure) {
                val msg = "Stored password unreadable — please re-enter it."
                lastCallError = msg
                SipLogger.log(TAG, "addAccount ${normalised.id}: stored password could not be decrypted; keeping last-good delegate", true)
                setAccountStatus(normalised.id, "Password Unreadable")
                if (::appContext.isInitialized) {
                    engineScope.launch {
                        try {
                            RingivaDatabase.getInstance(appContext).sipAccountDao()
                                .updateRegistrationStatus(normalised.id, "Password Unreadable", msg, 0, System.currentTimeMillis())
                        } catch (_: Throwable) {}
                    }
                }
                return false
            }
            result.getOrDefault("")
        }
        val turnPassword: String? = if (
            normalised.turnUsername.isNotBlank() &&
            normalised.turnPasswordEncrypted.isNotBlank()
        ) {
            KeystoreHelper.decryptResult(normalised.turnPasswordEncrypted)
                .getOrDefault("")
        } else {
            null
        }
        val precomputed = computeLinkSnapshot().copy(
            password = password,
            turnPassword = turnPassword
        )
        // v1.1.26: bounded SRV + address-family pre-resolution on
        // the caller's thread (all callers are on IO — verified:
        // loadAndRegisterDatabaseAccounts engineScope, ViewModel
        // save/setDefault Dispatchers.IO, testRegistration IO). The
        // PJSIP thread only reads the cache. Skipped on the main
        // thread and when the cache is already warm; failure leaves
        // the cache cold and registration proceeds exactly as before
        // (direct registrar host:port).
        try {
            if (Looper.myLooper() != Looper.getMainLooper() &&
                ::appContext.isInitialized
            ) {
                val host = SipRegistrar.resolveRegistrarHost(account)
                if (host.isNotBlank() && !Nat64Policy.isIpAddressLiteral(host)) {
                    val cm = appContext.getSystemService(
                        Context.CONNECTIVITY_SERVICE
                    ) as? ConnectivityManager
                    val net = cm?.activeNetwork
                    val handle = precomputed.networkHandle
                    // v1.1.27: an explicit non-default port pins
                    // the target (RFC 3263) — do not even query
                    // SRV for it (pre-resolve previously ignored
                    // the pinned port and wasted/poisoned cache).
                    val writtenPort = SipRegistrar.registrarPort(account)
                    val defaultPort =
                        if (account.transport.uppercase() == "TLS") 5061 else 5060
                    val srvApplicable = account.dnsSrv &&
                        SipRegistrar.proxyUri(account) == null &&
                        (writtenPort == 5060 || writtenPort == defaultPort)
                    // A cached resolution — including an empty
                    // "no SRV" answer — is honoured until expiry;
                    // the route walk needs a stable target list,
                    // so retries never invalidate/reorder it.
                    if (srvApplicable &&
                        SipDnsResolver.getCachedSrvResolution(
                            host, account.transport, handle
                        ) == null
                    ) {
                        SipDnsResolver.resolveAndCacheSrv(
                            host, account.transport, cm, net
                        )
                    }
                    if (!SipDnsResolver.hasFamilyCache(host, handle)) {
                        SipDnsResolver.resolveAndCacheFamily(host, net)
                    }
                }
            }
        } catch (t: Throwable) {
            SipLogger.log(TAG, "addAccount DNS pre-resolve skipped: ${t.message}", false)
        }
        val result = runOnPjsipThreadAndWait {
            addAccountOnPjsipThread(
                account, overridePassword, guardLiveCall, precomputed,
                expectedGeneration
            )
        }
        if (result == null) {
            // FIX (1.1.23, DialDuo 10a8b87): a busy/timed-out PJSIP
            // thread used to return false silently and leave whatever
            // stale badge was already showing. Say so honestly. Do
            // not overwrite a more specific status the worker may have
            // set before timing out (Password Unreadable / Needs
            // Attention / Authentication Failed).
            val currentStatus = _accountStatuses.value[account.id]
            val msg = "SIP engine busy — account update timed out. Please try again."
            lastCallError = msg
            SipLogger.log(TAG, "addAccount ${account.id}: PJSIP thread busy/timed out", true)
            if (currentStatus != "Password Unreadable" &&
                currentStatus != "Needs Attention" &&
                currentStatus != "Authentication Failed"
            ) {
                setAccountStatus(account.id, "Engine Busy")
                if (::appContext.isInitialized) {
                    engineScope.launch {
                        try {
                            RingivaDatabase.getInstance(appContext).sipAccountDao()
                                .updateRegistrationStatus(
                                    account.id, "Engine Busy", msg, 0,
                                    System.currentTimeMillis()
                                )
                        } catch (_: Throwable) {}
                    }
                }
            }
            return false
        }
        return result
    }

    private fun addAccountOnPjsipThread(
        account: SipAccountEntity,
        overridePassword: String? = null,
        guardLiveCall: Boolean = false,
        precomputed: PrecomputedAccountData? = null,
        expectedGeneration: Int? = null
    ): Boolean {
        registerCurrentThreadEx()
        val ep = endpoint ?: run {
            SipLogger.log(TAG, "addAccount failed: endpoint is null", true)
            lastCallError = "PJSIP engine is not initialized."
            return false
        }

        // FIX (1.1.17): normalise the row in memory first, so every field
        // below (host, port, proxy) comes from one consistent state.
        val acc = SipRegistrar.normalised(account)

        // FIX (1.1.23, DialDuo 5363a0d): validate at entry, before
        // touching the old delegate. Boot load already marks unusable
        // rows "Needs Attention"; this is defence in depth for the
        // save/test paths — fail cleanly with the honest reason
        // instead of creating a broken account that times out.
        val problem = SipRegistrar.validationProblem(acc)
        if (problem != null) {
            lastCallError = problem
            SipLogger.log(TAG, "addAccount ${acc.id}: $problem; keeping last-good delegate", true)
            setAccountStatus(acc.id, "Needs Attention")
            return false
        }

        // FIX (1.1.17): validate the stored password BEFORE deleting the old
        // delegate. Before this fix the check ran after the delete, so a
        // keystore failure stranded the account: the last-good delegate was
        // already gone and PJSIP's own 30 s retry died with it.
        // Normally decrypted on the caller's IO thread
        // (addAccountInternal); the network-change rebuild path
        // runs here directly and decrypts as before.
        val password: String = if (precomputed?.password != null) {
            precomputed.password
        } else if (!overridePassword.isNullOrBlank()) {
            overridePassword
        } else {
            val result = KeystoreHelper.decryptResult(acc.passwordEncrypted)
            if (result.isFailure) {
                val msg = "Stored password unreadable — please re-enter it."
                lastCallError = msg
                SipLogger.log(TAG, "addAccount ${acc.id}: stored password could not be decrypted; keeping last-good delegate", true)
                setAccountStatus(acc.id, "Password Unreadable")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(acc.id, "Password Unreadable", msg, 0, System.currentTimeMillis())
                    } catch (_: Throwable) {}
                }
                return false
            }
            result.getOrDefault("")
        }

        try {
            // ---- Address family / SRV / NAT64 resolution (v1.1.26) ----
            // Cache-only reads here (PJSIP thread never blocks on
            // DNS); addAccount() pre-resolves SRV + family on IO.
            val cleanDomainEarly = SipRegistrar.resolveRegistrarHost(acc)
            // Link snapshot normally computed on the caller's IO
            // thread (getLinkProperties is a Binder IPC and must
            // not block the PJSIP thread); the network-change
            // rebuild path computes it here as before.
            val snapshot = if (precomputed?.hasLinkSnapshot == true) {
                precomputed
            } else {
                computeLinkSnapshot()
            }
            val activeNetHandle = snapshot.networkHandle
            if (activeNetHandle != 0L && lastNat64NetworkHandle != 0L &&
                activeNetHandle != lastNat64NetworkHandle
            ) {
                // New network: yesterday's NAT64 verdicts are void.
                // Only network-scoped verdicts are cleared here —
                // other accounts' live-transport state
                // (accountUsingIpv6/prefix) stays truthful until
                // each account is actually re-added on the new
                // network (v1.1.27; clearing it globally made the
                // state lie for still-live delegates).
                accountForceNat64Ipv6.clear()
                accountNat64UpgradeAttempted.clear()
                accountNat64RevertPending.clear()
                accountRouteFallbackPending.clear()
                regRetryAttempt.clear()
                SipDnsResolver.clearCaches()
            }
            if (activeNetHandle != 0L) lastNat64NetworkHandle = activeNetHandle
            val linkAddressHosts = snapshot.linkAddressHosts
            val advertisedNat64Prefix = snapshot.advertisedNat64Prefix
            val isNat64OrClatNetwork = Nat64Policy.isNat64OrClatLink(
                linkAddressHosts = linkAddressHosts,
                hasNat64Prefix = advertisedNat64Prefix != null
            ) || acc.id in accountForceNat64Ipv6
            val effectiveNat64Prefix = advertisedNat64Prefix
                ?: if (isNat64OrClatNetwork) "64:ff9b::/96" else null
            if (effectiveNat64Prefix != null) {
                accountNat64Prefix[acc.id] = effectiveNat64Prefix
            }

            // SRV routing only when the user left DNS SRV on, wrote
            // the transport-default port (RFC 3263: an explicit port
            // pins the target), and configured no outbound proxy.
            val writtenPort = SipRegistrar.registrarPort(acc)
            val defaultPort = if (acc.transport.uppercase() == "TLS") 5061 else 5060
            val srvApplicable = acc.dnsSrv &&
                SipRegistrar.proxyUri(acc) == null &&
                (writtenPort == 5060 || writtenPort == defaultPort) &&
                !Nat64Policy.isIpAddressLiteral(cleanDomainEarly)
            val retryAttempt = regRetryAttempt[acc.id] ?: 0
            val srvResolution = if (srvApplicable) {
                SipDnsResolver.getCachedSrvResolution(
                    cleanDomainEarly, acc.transport, activeNetHandle
                ) ?: if (activeNetHandle != 0L) {
                    SipDnsResolver.getCachedSrvResolution(
                        cleanDomainEarly, acc.transport, 0L
                    )
                } else {
                    null
                }
            } else {
                null
            }
            if (srvResolution?.serviceUnavailable == true) {
                // RFC 2782 "." target: the domain explicitly says
                // SIP is not available there. Honest failure,
                // last-good delegate kept, no silent direct
                // fallback (turning DNS SRV off in the account
                // settings is the user's override).
                val msg = "SIP service unavailable at $cleanDomainEarly " +
                    "(DNS SRV target \".\")"
                lastCallError = msg
                SipLogger.log(TAG, "addAccount ${acc.id}: $msg; keeping last-good delegate", true)
                setAccountStatus(acc.id, "Registration Failed")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(
                                acc.id, "Registration Failed", msg, 0,
                                System.currentTimeMillis()
                            )
                    } catch (_: Throwable) {}
                }
                return false
            }
            val srvTargets = srvResolution?.records.orEmpty()
            // Attempt walk: SRV targets in order, then direct
            // host:port (selectSrvTarget returns null past the
            // end). Targets were validated before caching and are
            // re-validated here before any URI is built from them
            // (audit findings 1/2) — an invalid target drops to
            // the direct route, never into a proxy URI.
            val cachedSrv = if (srvApplicable) {
                SipDnsResolver.selectSrvTarget(
                    cleanDomainEarly, acc.transport, activeNetHandle, retryAttempt
                ) ?: if (activeNetHandle != 0L) {
                    SipDnsResolver.selectSrvTarget(
                        cleanDomainEarly, acc.transport, 0L, retryAttempt
                    )
                } else {
                    null
                }
            } else {
                null
            }?.takeIf { SipDnsResolver.isValidSrvTarget(it.target) }
            val effectiveTargetHost = cachedSrv?.target
                ?: cleanDomainEarly.removePrefix("[").removeSuffix("]")
            val isTargetIpv6Literal = Nat64Policy.isIpv6Literal(effectiveTargetHost)
            val isTargetIpv6Only =
                SipDnsResolver.isHostIpv6Only(effectiveTargetHost, activeNetHandle)
            val isTargetDualStack =
                SipDnsResolver.isHostDualStack(effectiveTargetHost, activeNetHandle)
            val nat64FallbackIpv4 = if (
                SipRegistrar.proxyUri(acc) == null &&
                !isTargetIpv6Literal && !isTargetIpv6Only && !isTargetDualStack &&
                effectiveNat64Prefix != null
            ) {
                SipDnsResolver.getCachedIpv4Address(effectiveTargetHost, activeNetHandle)
            } else {
                null
            }
            val nat64FallbackIp = if (nat64FallbackIpv4 != null &&
                effectiveNat64Prefix != null
            ) {
                Nat64Policy.synthesizeNat64Ipv6(effectiveNat64Prefix, nat64FallbackIpv4)
            } else {
                null
            }
            val forceNat64Ipv6 = acc.id in accountForceNat64Ipv6 &&
                nat64FallbackIp != null
            // Normalised setting (unknown -> IPv4), consistent
            // with AccountConfigPolicy.normalizeIpVersion; the raw
            // stored value previously sent unknown values down the
            // Dual path (audit finding 11).
            val normalizedIpVersion =
                app.netlify.ringiva.data.AccountConfigPolicy
                    .normalizeIpVersion(acc.ipVersion)
            val preferIpv6 = Nat64Policy.shouldPreferIpv6(
                ipVersionSetting = normalizedIpVersion,
                isIpv6Literal = isTargetIpv6Literal,
                isIpv6Only = isTargetIpv6Only,
                isDualStack = isTargetDualStack,
                retryAttempt = retryAttempt,
                hasNat64Fallback = nat64FallbackIp != null,
                forceNat64Ipv6 = forceNat64Ipv6
            )

            // FIX (1.1.25, m-10): create + pin the transport BEFORE
            // deleting the old delegate. If the transport cannot be
            // created (e.g. TLS CA bundle unavailable), fail honestly
            // and keep the last-good delegate — the old code left the
            // account unpinned and PJSIP could register it over a
            // different (plaintext) transport. v1.1.26: family-aware,
            // with IPv4 fallback when the IPv6 transport cannot be
            // created. Only an IPv6-literal registrar blocks the
            // fallback (an IPv4 transport cannot reach it, and the
            // last-good delegate is worth more than a doomed
            // recreate); an AAAA-only snapshot never disables it
            // (v1.1.27, audit finding 3).
            var usingIpv6Transport = false
            var tpId = transportManager.createTransport(
                ep, acc.transport, appContext,
                { msg, isErr -> SipLogger.log(TAG, msg, isErr) },
                ipv6 = preferIpv6
            )
            if (tpId >= 0) {
                usingIpv6Transport = preferIpv6
            } else if (preferIpv6 && !isTargetIpv6Literal) {
                SipLogger.log(
                    TAG,
                    "addAccount ${acc.id}: IPv6 transport unavailable, falling back to IPv4",
                    true
                )
                tpId = transportManager.createTransport(
                    ep, acc.transport, appContext,
                    { msg, isErr -> SipLogger.log(TAG, msg, isErr) },
                    ipv6 = false
                )
            }
            if (tpId < 0) {
                val msg = "Could not create ${acc.transport.uppercase()} transport — account not registered."
                lastCallError = msg
                SipLogger.log(TAG, "addAccount ${acc.id}: $msg Keeping last-good delegate", true)
                setAccountStatus(acc.id, "Transport Failed")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(acc.id, "Transport Failed", msg, 0, System.currentTimeMillis())
                    } catch (_: Throwable) {}
                }
                return false
            }

            val cleanUsername = acc.sipUsername.trim()
            // FIX (1.1.17): ONE resolver for the registrar host (SipRegistrar).
            // The old code registered to sipDomain-first here while
            // testRegistration resolved sipServer-first, so a drifted row
            // sent REGISTER to a stale host while the test showed the other.
            val cleanDomain = SipRegistrar.resolveRegistrarHost(acc)
            val registrarUri = SipRegistrar.registrarUri(acc)
            if (acc.sipDomain.isNotBlank() && acc.sipServer.isNotBlank() &&
                SipRegistrar.cleanHost(acc.sipDomain) != SipRegistrar.cleanHost(acc.sipServer)
            ) {
                SipLogger.log(
                    TAG,
                    "addAccount ${acc.id}: sipDomain '${acc.sipDomain}' differs from sipServer '${acc.sipServer}'; registering to sipServer ($registrarUri)",
                    true
                )
            }
            // FIX (1.1.23): one sanitised proxy URI from SipRegistrar
            // (scheme/userinfo/whitespace stripped, no duplicate
            // ;transport=). Null = no proxy configured.
            val proxyUri = SipRegistrar.proxyUri(acc)

            // FIX (1.1.25, M-22): idUri domain is the account's SIP
            // domain when present, not the registrar host — split
            // domain/registrar providers 403/mis-bill otherwise. For
            // Alliance (domain == server) this is a no-op.
            val idDomain = SipRegistrar.cleanHost(acc.sipDomain).ifBlank { cleanDomain }
            // FIX (1.1.25, R-13): saved Advanced settings reach PJSIP
            // via AccountConfigPolicy (expiry/keep-alive/display name),
            // clamped, current defaults preserved.
            val effective = app.netlify.ringiva.data.AccountConfigPolicy.effective(
                acc, idDomain, BuildConfig.VERSION_NAME
            )
            val callerIdHeadersSent = effective.callerId.isNotBlank() &&
                !Nat64Policy.callerIdHeadersSuppressed(retryAttempt, srvTargets.size)
            val acfg = AccountConfig().apply {
                idUri = effective.idUri

                regConfig.registrarUri = registrarUri

                regConfig.timeoutSec = effective.timeoutSec.toLong()
                regConfig.retryIntervalSec = effective.retryIntervalSec.toLong()
                regConfig.firstRetryIntervalSec = effective.firstRetryIntervalSec.toLong()
                regConfig.delayBeforeRefreshSec = effective.delayBeforeRefreshSec.toLong()

                // FIX (1.1.26, R-13): Outbound Caller ID is sent as
                // P-Asserted-Identity + Remote-Party-ID headers only
                // when the user actually set it (sanitised in
                // AccountConfigPolicy; blank = no headers, exactly
                // pre-v1.1.26). The identity user is never
                // substituted, so registration/auth are untouched;
                // providers that honour PAI/RPID present the CLI,
                // others ignore the headers. v1.1.27: if every
                // route with headers failed, the final walk attempt
                // omits them so a provider rejecting PAI/RPID still
                // registers (audit finding 11).
                if (callerIdHeadersSent) {
                    val pai = SipHeader().apply {
                        hName = "P-Asserted-Identity"
                        hValue = "<sip:${effective.callerId}@$idDomain>"
                    }
                    regConfig.headers.add(pai)
                    val rpid = SipHeader().apply {
                        hName = "Remote-Party-ID"
                        hValue = "<sip:${effective.callerId}@$idDomain>;party=calling;privacy=off"
                    }
                    regConfig.headers.add(rpid)
                }

                // Media family + SRTP + RTP ports (v1.1.26, M-18;
                // defaults restored v1.1.27, audit finding 11).
                // Untouched accounts keep the exact pre-v1.1.26
                // PJSIP defaults: ipv6Use/srtpUse/
                // srtpSecureSignaling and the RTP port range are
                // only written when the user actually configured
                // something non-default (or the transport family
                // requires it).
                when (Nat64Policy.mediaIpv6UseAction(
                    usingIpv6Transport, normalizedIpVersion
                )) {
                    Nat64Policy.MediaIpv6UseAction.ENABLE ->
                        mediaConfig.ipv6Use =
                            pjsua_ipv6_use.PJSUA_IPV6_ENABLED
                    Nat64Policy.MediaIpv6UseAction.DISABLE ->
                        mediaConfig.ipv6Use =
                            pjsua_ipv6_use.PJSUA_IPV6_DISABLED
                    Nat64Policy.MediaIpv6UseAction.LEAVE_UNSET -> Unit
                }
                when (effective.srtpMode) {
                    "Optional" ->
                        mediaConfig.srtpUse =
                            pjmedia_srtp_use.PJMEDIA_SRTP_OPTIONAL
                    "Mandatory" ->
                        mediaConfig.srtpUse =
                            pjmedia_srtp_use.PJMEDIA_SRTP_MANDATORY
                    else -> Unit // Off: leave unset, as pre-v1.1.26.
                }
                if (Nat64Policy.shouldSetSrtpSecureSignaling(effective.srtpMode)) {
                    // SRTP over plain UDP signalling must be allowed
                    // or Optional/Mandatory could never negotiate
                    // outside TLS; 0 = secure signalling not required.
                    mediaConfig.srtpSecureSignaling = 0
                }
                Nat64Policy.rtpPortRangeOrNull(acc.rtpPortStart, acc.rtpPortEnd)
                    ?.let { (rtpPort, rtpRange) ->
                        mediaConfig.transportConfig.port = rtpPort
                        mediaConfig.transportConfig.portRange = rtpRange
                    }

                try {
                    // FIX (1.1.17, DialDuo parity): do NOT use STUN for SIP
                    // signalling. PJSIP's default resolves the account's
                    // public (CGNAT) address via STUN and puts it in Via /
                    // Contact; a private 10.x SBC may then fail to route
                    // the 401 back. Rely on Via received/rport +
                    // contactRewrite instead, exactly as DialDuo does.
                    natConfig.sipStunUse = pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                    // v1.1.26: stored SIP Outbound (RFC 5626) flag
                    // wired; default false = previous behaviour.
                    natConfig.sipOutboundUse = if (acc.sipOutbound) 1 else 0
                    natConfig.udpKaIntervalSec = effective.udpKeepAliveIntervalSec
                    natConfig.contactRewriteUse = 1
                    natConfig.contactUseSrcPort = 1
                    // v1.1.27 (audit finding 9): via-rewrite is off
                    // only when this account actually runs on an
                    // IPv6 transport over a NAT64/CLAT link. An
                    // IPv4 account on a PREF64/CLAT (or merely
                    // NAT64-advertising dual-stack) link keeps 1,
                    // the proven pre-v1.1.26 value.
                    natConfig.viaRewriteUse = Nat64Policy.viaRewriteUse(
                        isNat64OrClatNetwork, usingIpv6Transport
                    )
                    natConfig.sdpNatRewriteUse = 1
                    // FIX (1.1.23): wire the account's ICE/TURN fields,
                    // which were stored but never reached PJSIP.
                    // FIX (1.1.25, M-18): ICE is set explicitly both
                    // ways (the old code only ever set true, so an
                    // account that once enabled ICE could never turn
                    // it off), media STUN follows ICE, and TURN is
                    // validated + given its real connection type.
                    // Naming a TURN server is an explicit opt-in to
                    // relayed media, which in PJSIP requires ICE, so
                    // it implies ICE on. An invalid TURN value disables
                    // TURN honestly (logged) instead of breaking calls.
                    // FIX (1.1.26, M-18): TURN username/password are
                    // real account fields now (password Keystore-
                    // encrypted at rest) and reach PJSIP; an
                    // authenticated TURN server can finally allocate.
                    val turnRaw = acc.turnServer.trim()
                    val turn = if (turnRaw.isBlank()) null else TurnServerPolicy.parse(turnRaw)
                    if (turnRaw.isNotBlank() && turn == null) {
                        SipLogger.log(
                            TAG,
                            "addAccount ${acc.id}: invalid TURN server value; TURN disabled",
                            true
                        )
                    }
                    val iceOn = acc.iceEnabled || turn != null
                    natConfig.iceEnabled = iceOn
                    natConfig.mediaStunUse = if (iceOn) {
                        pjsua_stun_use.PJSUA_STUN_USE_DEFAULT
                    } else {
                        pjsua_stun_use.PJSUA_STUN_USE_DISABLED
                    }
                    if (turn != null) {
                        natConfig.turnEnabled = true
                        natConfig.turnServer = "${turn.host}:${turn.port}"
                        natConfig.turnConnType = when (turn.transport) {
                            "tcp" -> pj_turn_tp_type.PJ_TURN_TP_TCP
                            "tls" -> pj_turn_tp_type.PJ_TURN_TP_TLS
                            else -> pj_turn_tp_type.PJ_TURN_TP_UDP
                        }
                        if (acc.turnUsername.isNotBlank()) {
                            natConfig.turnUserName = acc.turnUsername.trim()
                            val turnPassword = precomputed?.turnPassword
                                ?: if (acc.turnPasswordEncrypted.isNotBlank()) {
                                    KeystoreHelper.decryptResult(
                                        acc.turnPasswordEncrypted
                                    ).getOrDefault("")
                                } else {
                                    ""
                                }
                            natConfig.turnPassword = turnPassword
                            // 0 = plain password (pjsua2 cred data type).
                            natConfig.turnPasswordType = 0
                        }
                    } else {
                        natConfig.turnEnabled = false
                    }
                } catch (_: Throwable) {}

                val authUser = acc.authUsername.ifBlank { cleanUsername }
                val cred = AuthCredInfo("digest", "*", authUser, 0, password)
                sipConfig.authCreds.add(cred)

                // Routing precedence (v1.1.26): the user's own
                // outbound proxy always wins. Otherwise, on an IPv6
                // transport with a NAT64-synthesized registrar
                // address, route via that literal (the registrar URI
                // keeps the domain for identity/auth). Otherwise a
                // DNS SRV target routes via loose-route proxy URI.
                // None of these = direct registrar host:port, exactly
                // as before.
                val transportSuffix = when (acc.transport.uppercase()) {
                    "TCP" -> ";transport=tcp"
                    "TLS" -> ";transport=tls"
                    else -> ""
                }
                when {
                    proxyUri != null -> sipConfig.proxies.add(proxyUri)
                    usingIpv6Transport && nat64FallbackIp != null -> {
                        val targetPort = cachedSrv?.port ?: defaultPort
                        val scheme =
                            if (acc.transport.uppercase() == "TLS") "sips" else "sip"
                        val nat64ProxyUri =
                            "$scheme:[$nat64FallbackIp]:$targetPort$transportSuffix;lr"
                        sipConfig.proxies.add(nat64ProxyUri)
                        SipLogger.log(
                            TAG,
                            "addAccount ${acc.id}: routing via NAT64 IPv6 " +
                                "proxy $nat64ProxyUri (prefix=$effectiveNat64Prefix)",
                            false
                        )
                    }
                    cachedSrv != null -> {
                        val srvHost = Nat64Policy.formatHostForUri(cachedSrv.target)
                        val scheme =
                            if (acc.transport.uppercase() == "TLS") "sips" else "sip"
                        val srvProxyUri =
                            "$scheme:$srvHost:${cachedSrv.port}$transportSuffix;lr"
                        sipConfig.proxies.add(srvProxyUri)
                        SipLogger.log(
                            TAG,
                            "addAccount ${acc.id}: routing via DNS SRV target $srvProxyUri",
                            false
                        )
                    }
                }

                // Pin the account to its transport (created and
                // verified above, m-10) instead of letting PJSIP pick
                // one (wrong pick = REGISTER out over TCP/TLS to a
                // UDP-only server, i.e. no response at all).
                sipConfig.transportId = tpId
            }

            // v1.1.27 (audit findings 2/5): the new config is
            // fully built and validated (password, transport, SRV
            // target, proxy URIs) BEFORE the old delegate is
            // touched, so a failure above leaves the last-good
            // registration running. For guarded recreates (NAT64
            // upgrade/revert, route fallback) the live-call check
            // is repeated here, on the PJSIP thread, at the exact
            // moment of delete — closing the race where a call
            // starts between the IO-thread check and the delete.
            // All account delete/create runs on this single PJSIP
            // thread, so delete and create are serialised with
            // respect to each other and to registration callbacks
            // dispatched here; pjsua2 offers no stronger quiesce.
            if (expectedGeneration != null &&
                generationOf(acc.id) != expectedGeneration
            ) {
                SipLogger.log(
                    TAG,
                    "addAccount ${acc.id}: dropped at delete time, " +
                        "account removed since recreate was scheduled",
                    false
                )
                return false
            }
            if (guardLiveCall && hasLiveCall()) {
                SipLogger.log(
                    TAG,
                    "addAccount ${acc.id}: guarded recreate deferred, " +
                        "call live at delete time; keeping last-good delegate",
                    false
                )
                return false
            }
            val oldDelegate = accountMap.remove(acc.id)
            if (oldDelegate != null) {
                try { oldDelegate.delete() } catch (_: Throwable) {}
            }

            val delegate = SipAccountDelegate(
                accountId = acc.id,
                accountEntity = acc,
                appContext = appContext,
                callMap = callMap
            ) { msg, isErr ->
                SipLogger.log(TAG, msg, isErr)
            }

            // FIX (1.1.17): bump the registration epoch BEFORE creating the
            // delegate, so any onRegState — even a fast one during create —
            // is stamped with THIS attempt's epoch and testRegistration waits
            // for it instead of a stale status from the old delegate.
            val newEpoch = (regEpoch[acc.id] ?: 0) + 1
            regEpoch[acc.id] = newEpoch
            regEvents[acc.id] = RegEvent(newEpoch, "Registering", 0, System.currentTimeMillis())

            // v1.1.27: publish state BEFORE create, so a fast
            // onRegState during create already sees this attempt's
            // config/family/route instead of the previous
            // delegate's (state-after-create race). Rolled back
            // below if create fails.
            accountMap[acc.id] = delegate
            accountConfigs[acc.id] = acc
            accountUsingIpv6[acc.id] = usingIpv6Transport
            accountRouteInfo[acc.id] = AccountRouteInfo(
                srvTargetCount = srvTargets.size,
                callerIdHeadersSent = callerIdHeadersSent,
                dualFamilyFlipAvailable =
                    normalizedIpVersion == "Dual" &&
                        (isTargetDualStack || nat64FallbackIp != null)
            )
            try {
                delegate.create(acfg)
            } catch (e: Throwable) {
                // Roll back the pre-published state; the account is
                // honestly unregistered now (old delegate already
                // deleted), so say so and, when an SRV route was in
                // use, walk straight to the direct route instead of
                // staying pinned to a route that cannot even be
                // created (audit findings 1/2).
                if (accountMap[acc.id] === delegate) accountMap.remove(acc.id)
                // accountRouteInfo is kept: it describes the route
                // that just failed, and the fallback walk (direct,
                // then no-caller-ID) keys off it.
                SipLogger.log(
                    TAG,
                    "Failed to create account ${acc.id}: ${e.message}",
                    true
                )
                lastCallError = "Could not create SIP account: ${e.message}"
                setAccountStatus(acc.id, "Registration Failed")
                if (cachedSrv != null && srvTargets.isNotEmpty()) {
                    regRetryAttempt[acc.id] = srvTargets.size
                    accountRouteFallbackPending.add(acc.id)
                    scheduleGuardedRecreate(
                        acc.id,
                        RecreateReason.ROUTE_FALLBACK,
                        stillWanted = { acc.id in accountRouteFallbackPending }
                    )
                }
                return false
            }
            // This attempt is the pending recreate, now running.
            accountRouteFallbackPending.remove(acc.id)
            accountNat64RevertPending.remove(acc.id)
            if (acc.id in accountForceNat64Ipv6 && !usingIpv6Transport) {
                // The upgrade was attempted but could not land on
                // IPv6 (no NAT64 synthesis data, or IPv6 transport
                // unavailable and IPv4 fallback taken). Clear the
                // force flag so registration success does not
                // retrigger the upgrade in a recreate loop; the
                // once-per-network attempted flag already prevents
                // re-detection until the network changes.
                accountForceNat64Ipv6.remove(acc.id)
                SipLogger.log(
                    TAG,
                    "NAT64 upgrade for ${acc.id} could not use IPv6; " +
                        "staying on IPv4 for this network",
                    true
                )
            }
            // Cache the ICE STUN opt-in for the next engine start
            // (endpoint-global list; see doInitLocked), per account
            // so accounts cannot clobber each other (finding 7).
            updateIceStunCacheForAccount(
                acc.id,
                if (effective.iceEnabled) effective.stunServer else null
            )

            SipLogger.log(TAG, "Account ${acc.id} added and registering to ${acfg.regConfig.registrarUri}" +
                if (proxyUri != null) " via outbound proxy $proxyUri" else "")
            return true
        } catch (e: Throwable) {
            SipLogger.log(TAG, "Failed to create account ${acc.id}: ${e.message}", true)
            return false
        }
    }

    fun removeAccount(accountId: Long) {
        // v1.1.27 (audit findings 6/7): invalidate pending
        // recreates and drop in-memory state synchronously, so a
        // delayed NAT64 upgrade/revert/fallback can never
        // resurrect a deleted/disabled account, and the endpoint
        // STUN cache entry dies with the account. The native
        // delete itself stays serialised on the PJSIP thread.
        accountGeneration[accountId] = generationOf(accountId) + 1
        pendingRecreateJobs.remove(accountId)?.cancel()
        pendingRecreateReasons.remove(accountId)
        accountConfigs.remove(accountId)
        accountRouteInfo.remove(accountId)
        accountUsingIpv6.remove(accountId)
        accountNat64Prefix.remove(accountId)
        accountForceNat64Ipv6.remove(accountId)
        accountNat64UpgradeAttempted.remove(accountId)
        accountNat64RevertPending.remove(accountId)
        accountRouteFallbackPending.remove(accountId)
        regRetryAttempt.remove(accountId)
        updateIceStunCacheForAccount(accountId, null)
        runOnPjsipThread {
            registerCurrentThreadEx()
            accountMap.remove(accountId)?.let { delegate ->
                try {
                    delegate.delete()
                    SipLogger.log(TAG, "Account $accountId removed from PJSIP")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Error removing account $accountId: ${e.message}", true)
                }
            }
            // An add that was already queued ahead of this removal
            // may have re-published state; the removal wins.
            accountConfigs.remove(accountId)
            accountRouteInfo.remove(accountId)
            accountUsingIpv6.remove(accountId)
            accountNat64Prefix.remove(accountId)
            accountForceNat64Ipv6.remove(accountId)
            accountNat64UpgradeAttempted.remove(accountId)
            accountNat64RevertPending.remove(accountId)
            accountRouteFallbackPending.remove(accountId)
            regRetryAttempt.remove(accountId)
        }
    }

    fun reRegisterAllAccounts() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            accountMap.forEach { (id, delegate) ->
                try {
                    delegate.setRegistration(true)
                    SipLogger.log(TAG, "Re-registration requested for account $id")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Re-registration failed for account $id: ${e.message}", true)
                }
            }
        }
    }

    /**
     * Last onRegState event time (ms) for an account, or null when no
     * registration event has been seen in this process. Read by the
     * foreground refresh so a stale registration can be detected
     * without trusting the DB badge.
     */
    internal fun lastRegEventMs(accountId: Long): Long? = regEvents[accountId]?.atMs

    /** Last onRegState status for an account, or null when unseen. */
    internal fun lastRegStatus(accountId: Long): String? = regEvents[accountId]?.status

    /**
     * FIX (1.1.22): re-register SIP on every foreground when the
     * registration is stale. Called from MainActivity.onResume().
     *
     * The diagnosis (ringiva-v1121-DOZE-DIAGNOSIS.md) proved why
     * opening the app did not fix dead incoming calls: onResume
     * re-registered only the Telecom account, SipEngine.init()
     * early-returns when the endpoint exists, and
     * reRegisterAllAccounts() had no caller on foreground — while the
     * DB badge kept saying "Registered" from a previous process.
     * Only an outgoing call repaired the path (its outbound UDP
     * INVITE re-created the NAT binding).
     *
     * This is the repair trigger that was missing: for every loaded
     * (enabled — "Stay registered" ON) account whose last onRegState
     * is stale per RegistrationHealthPolicy (or never happened in
     * this process), force a re-REGISTER. The badge is first written
     * "Registering" — in memory and in the DB — so it never shows a
     * stale "Registered" while the fresh REGISTER is unanswered;
     * onRegState overwrites it with the real outcome as soon as the
     * server answers. Accounts with a fresh event, or with a
     * REGISTER already in flight, are left alone (PJSIP's own 90 s
     * refresh is running for them). No-op when the engine has no
     * accounts loaded. Safe to call on any thread; runs on the
     * PJSIP thread.
     */
    fun refreshRegistrationOnForeground() {
        runOnPjsipThread {
            registerCurrentThreadEx()
            val now = System.currentTimeMillis()
            accountMap.forEach { (id, delegate) ->
                var event = regEvents[id]
                // FIX (1.1.23, DialDuo 10a8b87): reconcile with the
                // live native account state before deciding. The last
                // callback can be stale while PJSIP itself already
                // knows the truth (registered, or auth-failed). A
                // reconciled error is stamped like a real onRegState
                // event under the current epoch, so the auth-failed
                // no-auto-retry rule and testRegistration see the same
                // truth. A reconciled "Registered" is NOT stamped:
                // native state alone does not prove the NAT binding is
                // fresh, so a stale event still triggers the existing
                // foreground repair below.
                try {
                    val ai = delegate.info
                    if (ai != null) {
                        val nativeCode = try { ai.regStatus?.swigValue() ?: 0 } catch (_: Throwable) { 0 }
                        val nativeStatus = app.netlify.ringiva.service.RegistrationHealthPolicy
                            .statusForRegistration(ai.regIsActive, nativeCode)
                        if (nativeStatus != "Registered" && nativeStatus != "Registering" &&
                            nativeStatus != event?.status
                        ) {
                            setAccountStatus(id, nativeStatus)
                            recordRegEvent(id, nativeStatus, nativeCode)
                            event = regEvents[id]
                            SipLogger.log(
                                TAG,
                                "Foreground refresh: reconciled account $id to native status $nativeStatus ($nativeCode)",
                                true
                            )
                        }
                    }
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Foreground refresh: native reconcile failed for account $id: ${e.message}", true)
                }
                if (!app.netlify.ringiva.service.RegistrationHealthPolicy
                        .needsNetworkRecovery(event?.atMs, event?.status, now, isLiveInEngine = true)
                ) {
                    return@forEach
                }
                // Honest badge first: never keep showing a stale
                // "Registered" while the fresh REGISTER is unanswered.
                setAccountStatus(id, "Registering")
                engineScope.launch {
                    try {
                        RingivaDatabase.getInstance(appContext).sipAccountDao()
                            .updateRegistrationStatus(id, "Registering", "", 0, now)
                    } catch (_: Throwable) {}
                }
                try {
                    delegate.setRegistration(true)
                    SipLogger.log(TAG, "Foreground refresh: re-registration requested for account $id (last event ${event?.status} @ ${event?.atMs})")
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Foreground refresh failed for account $id: ${e.message}", true)
                }
            }
        }
    }

    /**
     * Full engine rebuild after a network-interface switch (Wi-Fi <->
     * cellular). A bare re-REGISTER is not enough: the transports stay
     * bound to the old interface/IP, so registration can die after a
     * switch. Ported from DialDuo's reconnectOnNetworkChange, adapted to
     * Ringiva's types. Removes all accounts, closes + recreates the
     * transports, re-adds all accounts. Optionally binds the process to
     * the new network while doing it (like DialDuo) so the new REGISTER
     * goes out on the new interface.
     *
     * If a call is active, the full rebuild is NOT done — tearing down
     * accounts under a live call is worse than the switch itself. The
     * lighter handleIpChange (re-register + media repair) runs instead.
     * Runs on the PJSIP thread.
     */
    fun reconnectOnNetworkChange(network: Network? = null) {
        runOnPjsipThread {
            registerCurrentThreadEx()
            // FIX (1.1.25, R-05): guard ringing calls too — the old
            // guard covered only the active call, so a network switch
            // while ringing deleted the account under the INVITE.
            if (_activeCall.value != null || _incomingCall.value != null) {
                SipLogger.log(TAG, "reconnectOnNetworkChange: call live/ringing, using handleIpChange instead of full rebuild", false)
                handleIpChangeLocked()
                return@runOnPjsipThread
            }
            val ep = endpoint ?: return@runOnPjsipThread
            SipLogger.log(TAG, "reconnectOnNetworkChange: rebuilding engine for new network", false)
            val savedConfigs = accountConfigs.values.toList()
            // Remove all accounts first — their transports are bound to
            // the old interface. accountConfigs is kept: re-add reads it.
            accountMap.keys.toList().forEach { accId ->
                try {
                    accountMap[accId]?.delete()
                } catch (_: Throwable) {}
                accountMap.remove(accId)
            }
            val cm = try {
                appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            } catch (_: Throwable) {
                null
            }
            val boundToNetwork = if (network != null &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && cm != null
            ) {
                try {
                    cm.bindProcessToNetwork(network)
                    SipLogger.log(TAG, "Bound process to network: $network", false)
                    true
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "bindProcessToNetwork failed: ${e.message}", true)
                    false
                }
            } else false
            // FIX (1.1.25, R-05): hold the binding until registration
            // answers (recordRegEvent releases it) or a 15 s timeout,
            // instead of unbinding in a finally before the async
            // REGISTER egresses on the new interface.
            val bindGeneration = if (boundToNetwork) {
                processBoundToNetwork = true
                val gen = boundNetworkGeneration.incrementAndGet()
                engineScope.launch {
                    delay(15_000L)
                    releaseProcessNetworkBinding(gen)
                }
                gen
            } else -1
            try {
                transportManager.recreateTransports(ep, appContext) { msg, isErr ->
                    SipLogger.log(TAG, msg, isErr)
                }
                savedConfigs.forEach { config ->
                    try {
                        addAccountOnPjsipThread(config)
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to re-add account ${config.id} after network change: ${e.message}", true)
                    }
                }
                if (savedConfigs.isEmpty() && bindGeneration >= 0) {
                    // Nothing will register: do not hold the binding.
                    releaseProcessNetworkBinding(bindGeneration)
                }
            } catch (e: Throwable) {
                SipLogger.log(TAG, "reconnectOnNetworkChange rebuild failed: ${e.message}", true)
                if (bindGeneration >= 0) releaseProcessNetworkBinding(bindGeneration)
            }
        }
    }

    /**
     * Local IP changed (e.g. Wi-Fi -> cellular). Re-registers all accounts
     * and re-establishes the media bridge for any in-progress call so a
     * switch doesn't leave audio one-way or silent. Ported from DialDuo's
     * handleIpChange (which notes pjsua 2.5 has no IpChangeParam API).
     * Does NOT remove accounts — safe to call mid-call.
     */
    fun handleIpChange() {
        runOnPjsipThread { handleIpChangeLocked() }
    }

    /** The actual IP-change repair. Must run on the PJSIP thread. */
    private fun handleIpChangeLocked() {
        registerCurrentThreadEx()
        if (endpoint == null) return
        try {
            SipLogger.log(TAG, "handleIpChange: re-registering accounts", false)
            accountMap.values.forEach { acc ->
                try {
                    acc.setRegistration(true)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "handleIpChange: re-register failed: ${e.message}", true)
                }
            }
            // FIX (1.1.25, R-06): a mid-call network switch must
            // re-INVITE with the new contact/SDP — re-registering and
            // rebuilding the local bridge alone left the remote
            // sending RTP to the dead IP (one-way/no audio while the
            // UI showed Connected). Confirmed, non-held calls get a
            // re-INVITE with UPDATE_CONTACT; if the SBC rejects the
            // re-INVITE, an UPDATE is tried; if both fail the call is
            // kept (never torn down) and the failure is logged
            // honestly. Held calls skip: their unhold re-INVITE
            // renegotiates with the then-current address.
            val liveSession = _activeCall.value
            if (liveSession != null && liveSession.state == CallState.CONNECTED &&
                !liveSession.isOnHold
            ) {
                val liveCallId = liveSession.callId.toIntOrNull()
                val liveCall = liveCallId?.let { callMap[it] }
                if (liveCall != null) {
                    val reinvited = try {
                        val prm = CallOpParam(true).apply {
                            opt.flag = pjsua_call_flag.PJSUA_CALL_UPDATE_CONTACT
                                .swigValue().toLong()
                        }
                        liveCall.reinvite(prm)
                        SipLogger.log(TAG, "handleIpChange: re-INVITE sent for callId=$liveCallId", false)
                        true
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "handleIpChange: re-INVITE failed for callId=$liveCallId: ${e.message}; trying UPDATE", true)
                        false
                    }
                    if (!reinvited) {
                        try {
                            val prm = CallOpParam(true).apply {
                                opt.flag = pjsua_call_flag.PJSUA_CALL_UPDATE_CONTACT
                                    .swigValue().toLong()
                            }
                            liveCall.update(prm)
                            SipLogger.log(TAG, "handleIpChange: UPDATE sent for callId=$liveCallId", false)
                        } catch (e: Throwable) {
                            SipLogger.log(
                                TAG,
                                "handleIpChange: UPDATE also failed for callId=$liveCallId: ${e.message}; " +
                                    "call kept, media may stay one-way until renegotiation",
                                true
                            )
                            lastCallError =
                                "Network changed during the call and the server refused " +
                                    "renegotiation; audio may be one-way."
                        }
                    }
                }
            }
            // Re-establish media for any in-progress call. Final
            // upstream form (FIX 1.1.23): reopen only missing devices,
            // EC applied before bridging, bridge rebuilt — a healthy
            // device is never restarted (restarting tears bridges).
            callMap.keys.toList().forEach { callId ->
                try {
                    reopenAndBridgeCallAudio(callId, "ip-change")
                    SipLogger.log(TAG, "handleIpChange: reconnected audio for active callId=$callId", false)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "handleIpChange: failed to reconnect audio for callId=$callId: ${e.message}", true)
                }
            }
        } catch (e: Throwable) {
            SipLogger.log(TAG, "handleIpChange failed: ${e.message}", true)
        }
    }

    /**
     * Capture device media, or null when the capture device is not
     * open (FIX 1.1.23, DialDuo f69d4fc safe accessors). The raw
     * getter can throw or hand back a media with an invalid port when
     * no device is open; both mean "missing".
     */
    private fun safeCaptureDevMedia(adm: AudDevManager): AudioMedia? = try {
        adm.captureDevMedia?.takeIf { it.portId >= 0 }
    } catch (_: Throwable) {
        null
    }

    /** Playback twin of [safeCaptureDevMedia]. */
    private fun safePlaybackDevMedia(adm: AudDevManager): AudioMedia? = try {
        adm.playbackDevMedia?.takeIf { it.portId >= 0 }
    } catch (_: Throwable) {
        null
    }

    /**
     * Reopens the sound device ONLY if capture or playback media is
     * missing, applies the EC preference before bridging, then
     * rebuilds the call audio bridge (FIX 1.1.23 — DialDuo 64434ec in
     * its final f69d4fc form, with Ringiva's EC policy: the guarded
     * [applyEchoCancellationLocked], never a hardcoded setEcOptions).
     *
     * The old code restarted the device unconditionally on IP change
     * and re-applied EC after bridging on every call — restarting
     * tears down startTransmit bridges and disturbs the TX path. A
     * healthy live stream is now never restarted.
     *
     * Audio focus is requested outside [pjsipLock] (it can block on
     * some OEMs); DTMF flush runs after the lock. Safe to call from
     * any thread (posts to the PJSIP thread). Callers: call CONFIRMED,
     * un-hold, IP change, route change.
     */
    fun reopenAndBridgeCallAudio(callId: Int, reason: String) {
        try {
            audioRouter?.requestAudioFocus()
        } catch (_: Throwable) {}
        runOnPjsipThread {
            registerCurrentThreadEx()
            synchronized(pjsipLock) {
                try {
                    val adm = endpoint?.audDevManager() ?: return@runOnPjsipThread
                    val hasCapture = safeCaptureDevMedia(adm) != null
                    val hasPlayback = safePlaybackDevMedia(adm) != null
                    if (AudioReopenPolicy.shouldRestartAudioDevices(hasCapture, hasPlayback)) {
                        SipLogger.log(
                            TAG,
                            "reopenAndBridgeCallAudio($reason): reopening missing device(s) " +
                                "capture=${!hasCapture} playback=${!hasPlayback}",
                            false
                        )
                        if (!hasCapture) {
                            try { adm.setCaptureDev(-1) } catch (e: Throwable) {
                                SipLogger.log(TAG, "setCaptureDev failed: ${e.message}", true)
                            }
                        }
                        if (!hasPlayback) {
                            try { adm.setPlaybackDev(-1) } catch (e: Throwable) {
                                SipLogger.log(TAG, "setPlaybackDev failed: ${e.message}", true)
                            }
                        }
                        // A reopened device needs the EC state re-applied
                        // before bridging (forget the last-applied tail
                        // so the guard compares against reality).
                        lastAppliedEcTailMs = null
                    }
                    // EC before bridge, once, guarded: a no-op (no device
                    // restart) when the tail already matches.
                    applyEchoCancellationLocked()
                    rebuildBridgeLocked(callId)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "reopenAndBridgeCallAudio($reason) failed for callId=$callId: ${e.message}", true)
                }
            }
            // Media is ACTIVE again — flush any DTMF keyed while the
            // path was down (after the lock, DialDuo 64434ec).
            SipAudioController.flushPendingDtmf()
        }
    }

    /**
     * Rebuilds the bidirectional bridge (device -> call, call ->
     * device) for an active call, re-applies gains (mute-aware) and
     * re-attaches the recorder if active. Must run on the PJSIP
     * thread under [pjsipLock].
     */
    private fun rebuildBridgeLocked(callId: Int) {
        val call = callMap[callId] ?: return
        val ci = call.info
        val adm = endpoint?.audDevManager() ?: return
        val captureMedia = safeCaptureDevMedia(adm) ?: return
        val playbackMedia = safePlaybackDevMedia(adm) ?: return
        for (i in 0 until ci.media.size.toInt()) {
            val mi = ci.media.get(i)
            if (mi.type != pjmedia_type.PJMEDIA_TYPE_AUDIO) continue
            if (mi.status != pjsua_call_media_status.PJSUA_CALL_MEDIA_ACTIVE) continue
            // Null-safe typecast (FIX 1.1.23).
            val aud = AudioMedia.typecastFromMedia(call.getMedia(mi.index.toLong()))
                ?: continue
            // Correct PJSIP directions: RX = call media ->
            // playback (speaker); TX = capture (mic) -> call.
            aud.startTransmit(playbackMedia)
            captureMedia.startTransmit(aud)
            // Re-apply gains, mute-aware (FIX 1.1.24): on the call
            // port adjustRxLevel = mic -> remote (0 while muted, so
            // mute survives route switch / unhold rebuilds) and
            // adjustTxLevel = remote -> us (listening level). The old
            // mapping was swapped — see CallAudioLevelPolicy.
            val session = _activeCall.value
            aud.adjustRxLevel(
                CallAudioLevelPolicy.micToRemoteLevel(
                    session?.isMuted == true,
                    SipAudioController.MIC_GAIN_REAL
                )
            )
            aud.adjustTxLevel(
                CallAudioLevelPolicy.remoteToUsLevel(
                    SipAudioController.callVolumeToPjsipLevel(SipAudioController.DEFAULT_RX_VOLUME)
                )
            )
            // Recording: bridge both directions into the
            // recorder again if it is active.
            if (RecordingManager.isRecordingActive()) {
                RecordingManager.attachCallAudio(aud, captureMedia)
            }
            SipLogger.log(TAG, "rebuildBridgeLocked: re-established audio path for callId=$callId stream=$i", false)
        }
    }

    /**
     * Re-establishes the bidirectional audio path for an active call.
     * Kept for existing callers; delegates to
     * [reopenAndBridgeCallAudio] (final upstream form, FIX 1.1.23).
     * Safe to call from any thread.
     */
    fun reconnectAudioPathForCall(callId: Int) {
        reopenAndBridgeCallAudio(callId, "reconnect")
    }

    fun startOutgoingCall(
        targetNumberOrUri: String,
        targetName: String = "",
        account: SipAccountEntity? = null
    ): Boolean {
        val dest = targetNumberOrUri.trim()
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 1/6] startOutgoingCall invoked: dest='$dest', targetName='$targetName', accountArg=${account?.accountName ?: "null"}")

        if (dest.isBlank()) {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW] Target number or URI is blank", false)
            lastCallError = "Please enter a phone number or SIP URI."
            return false
        }

        // FIX (1.1.25, R-04): dialling during a live/ringing call
        // orphaned the first call exactly like a second INVITE did.
        if (!CallBusyPolicy.canStartOutgoing(
                _activeCall.value?.callId, _incomingCall.value?.callId
            )
        ) {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW] Refused: another call is in progress", true)
            lastCallError = "Another call is in progress. End it before dialling."
            return false
        }
        // Buffered DTMF belongs to the previous call, never this one.
        SipAudioController.clearPendingDtmf()

        // FIX (1.1.25, M-22): default-account-first fallback. The
        // Telecom path passes no account, so the old
        // ConcurrentHashMap-first pick could send a system-dialer
        // call out on the wrong account/number.
        val chosenAcc = account ?: run {
            val choiceId = OutgoingAccountPolicy.chooseId(
                explicitId = null,
                choices = accountConfigs.values.map {
                    OutgoingAccountChoice(it.id, it.isDefault, it.isEnabled)
                }
            )
            choiceId?.let { accountConfigs[it] }
        } ?: run {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW-ERR] Cannot place call: No SIP account configured in accountConfigs. Total: ${accountConfigs.size}", true)
            lastCallError = "No SIP account found. Please configure your SIP account in Settings -> SIP Accounts."
            return false
        }
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 2/6] Selected account: id=${chosenAcc.id}, name='${chosenAcc.accountName}', server='${chosenAcc.sipServer}'")

        // Determine destination SIP URI via the pure SipDialPolicy
        // (FIX 1.1.23, DialDuo d1d539e): whitespace + control chars
        // stripped (history stores display-formatted numbers like
        // "+91 97756 63225"), explicit URI passthrough, plain numbers
        // addressed to the single-resolver registrar host (FIX 1.1.17).
        // FIX (1.1.25, M-22): plain numbers are addressed to the
        // account's SIP domain when present (registrar host is only
        // the fallback), matching the idUri domain.
        val dialHost = SipRegistrar.cleanHost(chosenAcc.sipDomain)
            .ifBlank { SipRegistrar.resolveRegistrarHost(chosenAcc) }
        val destinationUri = SipDialPolicy.formatDialUri(dest, dialHost)
        if (!SipDialPolicy.hasDialableUserPart(destinationUri)) {
            SipLogger.log(TAG, "[OUTGOING-CALL-FLOW-ERR] Destination has no dialable user part: '$destinationUri'", true)
            lastCallError = "Please enter a valid phone number or SIP URI."
            return false
        }
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 3/6] Resolved destinationUri: '$destinationUri'")

        val callerThread = Thread.currentThread()
        SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 4/6] Dispatching JNI call to PJSIP thread (called from '${callerThread.name}' id=${callerThread.id})")

        return runOnPjsipThreadAndWait {
            val workerThread = Thread.currentThread()
            SipLogger.log(TAG, "[JNI-DIAGNOSTIC][1/5] Inside PJSIP worker thread: '${workerThread.name}' (id=${workerThread.id})")
            registerCurrentThreadEx()

            val ep = endpoint
            if (ep == null) {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-ERR] PJSIP Endpoint is null! Engine uninitialized or native library failed to load", true)
                return@runOnPjsipThreadAndWait false
            }

            val isThreadRegistered = try { ep.libIsThreadRegistered() } catch (t: Throwable) { false }
            SipLogger.log(TAG, "[JNI-DIAGNOSTIC][2/5] Native thread check: libIsThreadRegistered=$isThreadRegistered")
            if (!isThreadRegistered) {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Current thread was NOT registered in pjlib! Registering now before JNI invocation...", true)
                try {
                    ep.libRegisterThread(workerThread.name.take(16).ifBlank { "PjsipWorker" })
                } catch (t: Throwable) {
                    SipLogger.log(TAG, "[JNI-DIAGNOSTIC-ERR] Emergency libRegisterThread failed: ${t.message}", true)
                }
            }

            val delegate = accountMap[chosenAcc.id]
            if (delegate == null) {
                // No fake dialing screen: without a live PJSIP account delegate
                // there is no call. Fail so the UI shows the error toast.
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Account delegate for ${chosenAcc.id} not found in PJSIP accountMap (size=${accountMap.size}). Refusing to place call", true)
                lastCallError = "SIP account is not registered. Please verify your credentials in Settings -> SIP Accounts."
                return@runOnPjsipThreadAndWait false
            }

            val isAccValid = try { delegate.isValid } catch (t: Throwable) { false }
            val accId = try { delegate.id } catch (t: Throwable) { -1 }
            SipLogger.log(TAG, "[JNI-DIAGNOSTIC][3/5] Target account delegate verified: nativeAccId=$accId, isValid=$isAccValid")

            if (!isAccValid || accId < 0) {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] Target account delegate is invalid in PJSIP (accId=$accId, isValid=$isAccValid). Aborting native call to avoid memory crash", true)
                lastCallError = "SIP account is not registered. Please verify your credentials in Settings -> SIP Accounts."
                return@runOnPjsipThreadAndWait false
            }

            var call: SipCallDelegate? = null
            try {
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC][4/5] Instantiating native SipCallDelegate wrapper...")
                call = SipCallDelegate(
                    acct = delegate,
                    callId = -1,
                    callMap = callMap,
                    audioManager = audioManager
                ) { msg, isErr ->
                    SipLogger.log(TAG, msg, isErr)
                }

                val prm = CallOpParam(true).apply {
                    opt.audioCount = 1
                    opt.videoCount = 0
                }
                // FIX (1.1.26, R-13): Outbound Caller ID on the
                // INVITE as P-Asserted-Identity + Remote-Party-ID
                // (same headers as REGISTER). Sanitised in
                // AccountConfigPolicy; empty = no headers, exactly
                // as before. Identity user is never substituted.
                val cli = AccountConfigPolicy.sanitizeCallerId(chosenAcc.callerId)
                if (cli.isNotBlank()) {
                    val cliDomain = SipRegistrar.cleanHost(chosenAcc.sipDomain)
                        .ifBlank { SipRegistrar.resolveRegistrarHost(chosenAcc) }
                    try {
                        val pai = SipHeader().apply {
                            hName = "P-Asserted-Identity"
                            hValue = "<sip:$cli@$cliDomain>"
                        }
                        prm.txOption.headers.add(pai)
                        val rpid = SipHeader().apply {
                            hName = "Remote-Party-ID"
                            hValue = "<sip:$cli@$cliDomain>;party=calling;privacy=off"
                        }
                        prm.txOption.headers.add(rpid)
                    } catch (t: Throwable) {
                        SipLogger.log(TAG, "CLI header attach failed: ${t.message}", true)
                    }
                }
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC][5/5] Invoking native call.makeCall('$destinationUri', audioCount=1, videoCount=0)...")
                call.makeCall(destinationUri, prm)

                val callId = try { call.id } catch (t: Throwable) {
                    SipLogger.log(TAG, "[JNI-DIAGNOSTIC-WARN] call.getId() threw: ${t.message}", true)
                    0
                }
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-SUCCESS] Native makeCall completed successfully! Allocated callId=$callId")
                callMap[callId] = call

                val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                // FIX (1.1.19): exact match only. The loose resolver can
                // return a last-7 / PhoneNumberUtils.compare match for a
                // partial dial, which would put a contact's name on a call
                // to a different (shorter) number. makeCall already
                // validates the name, so this fallback only fills a name
                // when none was passed at all.
                val matched = if (targetName.isNotBlank()) null else resolver.resolveExact(dest)
                val resolvedName = targetName.ifBlank { matched?.name ?: "" }
                val identity = app.netlify.ringiva.data.SipUriUtils.buildIdentity(
                    rawName = resolvedName,
                    rawNumberOrUri = dest,
                    accountName = chosenAcc.accountName,
                    resolvedContactName = resolvedName.takeIf { it.isNotBlank() }
                )

                val session = ActiveCallSession(
                    callId = callId.toString(),
                    remoteName = identity.displayName,
                    remoteNumber = identity.displayNumber.ifBlank { identity.displayName },
                    remoteSipUri = destinationUri,
                    accountName = chosenAcc.accountName,
                    isIncoming = false,
                    state = CallState.DIALING,
                    startTimeMs = System.currentTimeMillis(),
                    stats = CallQualityStats(
                        // Nothing is measured yet: codec is still negotiating
                        // and the numeric fields are null ("—" in the UI)
                        // until the stats poll fills them with live RTCP
                        // values once media is active. Network/audio route
                        // are read from the system here, not assumed.
                        codec = "Negotiating...",
                        packetLossPct = null,
                        jitterMs = null,
                        rttMs = null,
                        rtpStatus = "Dialing...",
                        networkType = currentNetworkType(),
                        audioRoute = currentAudioRouteName(),
                        isEncrypted = null,
                        encryptionType = null,
                        rating = CallQualityRating.UNAVAILABLE
                    )
                )

                Handler(Looper.getMainLooper()).post {
                    _activeCall.value = session
                    startCallTimer()
                }

                SipLogger.log(TAG, "[OUTGOING-CALL-FLOW][Step 6/6] Active call session established: callId=$callId")
                lastCallError = null
                true
            } catch (e: Throwable) {
                val errorDetails = if (e is org.pjsip.pjsua2.Error) {
                    "PJSIP Native Error: status=${e.status}, title='${e.title}', reason='${e.reason}', src='${e.srcFile}:${e.srcLine}', info='${e.info()}'"
                } else {
                    "Exception: ${e.javaClass.simpleName} - ${e.message}"
                }
                // Native PJSIP errors surface through JNI as
                // java.lang.RuntimeException whose message is the native
                // Error.info() text ("Title: pjsua_call_make_call(...)\n
                // Reason: ..."), so the org.pjsip.pjsua2.Error branch below
                // never fires for them. Never show that native signature to
                // the user: show the human-readable Reason line instead
                // (DialDuo shows only a plain message, never the native text).
                val userFacingError = if (e is org.pjsip.pjsua2.Error) {
                    "SIP Error (${e.status}): ${e.reason.ifBlank { e.title }}"
                } else {
                    val reason = e.message
                        ?.lines()
                        ?.firstOrNull { it.trim().startsWith("Reason:", ignoreCase = true) }
                        ?.substringAfter(":", "")
                        ?.trim()
                        .orEmpty()
                    if (reason.isNotBlank()) "Call failed: $reason"
                    else "Call setup failed. Please check the number and your SIP account."
                }
                lastCallError = userFacingError
                SipLogger.log(TAG, "[JNI-DIAGNOSTIC-CRASH-SOURCE] Native makeCall failed! $errorDetails", true)
                Log.e(TAG, "[JNI-DIAGNOSTIC-CRASH-SOURCE] Stacktrace:", e)

                // Clean up partially instantiated native call to avoid memory/pointer leaks
                try {
                    call?.delete()
                } catch (delErr: Throwable) {
                    SipLogger.log(TAG, "[JNI-DIAGNOSTIC-CLEANUP] Failed to cleanup aborted call: ${delErr.message}", true)
                }
                false
            }
        } ?: false
    }

    fun answerIncomingCall() {
        val incoming = _incomingCall.value ?: return
        val callIdInt = incoming.callId.toIntOrNull() ?: return
        // FIX (1.1.25, R-04): never overwrite a live active session
        // by answering (second calls are busy-rejected at INVITE
        // time; this is defence in depth).
        val active = _activeCall.value
        if (active != null && active.callId != incoming.callId) {
            SipLogger.log(TAG, "answerIncomingCall refused: call ${active.callId} already active", true)
            lastCallError = "Another call is in progress."
            return
        }
        SipLogger.log(TAG, "answerIncomingCall: callId=$callIdInt")

        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null && !call.isAliveForIncomingRing(checkNativeState = true)) {
                // Caller hung up before the tap was processed. Do
                // not answer a dead invite or publish an active
                // phantom; disconnect handling records it Missed.
                SipLogger.log(TAG, "answerIncomingCall refused: call $callIdInt already ended", true)
                Handler(Looper.getMainLooper()).post {
                    if (_incomingCall.value?.callId == incoming.callId) {
                        _incomingCall.value = null
                    }
                    releaseIncomingWakeLock()
                }
                return@runOnPjsipThread
            }
            if (call != null) {
                try {
                    val prm = CallOpParam().apply {
                        statusCode = pjsip_status_code.PJSIP_SC_OK
                    }
                    call.answer(prm)
                    Handler(Looper.getMainLooper()).post {
                        val connectedSession = incoming.copy(
                            state = CallState.CONNECTED,
                            connectTimeMs = System.currentTimeMillis()
                        )
                        _activeCall.value = connectedSession
                        _incomingCall.value = null
                        startCallTimer()
                        // The user may have answered from the in-app
                        // screen, which bypasses the Telecom
                        // Connection — tell Telecom the call is now
                        // active so the system stops showing it as
                        // ringing. No-op when answered from the
                        // system UI (already active there).
                        VoipConnectionService.markConnectionActive(callIdInt)
                    }
                    audioRouter?.routeAudioToDefault()
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "Failed to answer call $callIdInt: ${e.message}", true)
                }
            }
        }
    }

    fun rejectIncomingCall() {
        // FIX (1.1.25, m-10): reject only the current ringing
        // session. The lastActiveSessionForHistory fallback could
        // write a Rejected record for a stale prior call.
        val incoming = _incomingCall.value
        if (incoming != null && !isIncomingCallAlive(incoming.callId)) {
            // Caller already hung up: this is a Missed call for
            // disconnect handling to record, not a user Rejected
            // record written against a dead invite.
            _incomingCall.value = null
            releaseIncomingWakeLock()
            return
        }
        if (incoming != null) {
            val key = "${incoming.callId}-${incoming.startTimeMs}"
            if (claimCallHistoryRecord(key)) {
                val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                // Never store a raw SIP URI as the caller name (PJSIP
                // hands the URI in bracketed/unbracketed forms) and
                // never store the number twice as name + number.
                val finalName = app.netlify.ringiva.data.SipUriUtils.historyStoreName(
                    incoming.remoteName,
                    incoming.remoteNumber,
                    resolver.resolve(incoming.remoteNumber)?.name
                )
                val record = CallRecordEntity(
                    callerName = finalName,
                    callerNumber = incoming.remoteNumber,
                    sipUri = incoming.remoteSipUri,
                    accountName = incoming.accountName,
                    callType = "Rejected",
                    timestamp = incoming.startTimeMs,
                    durationSeconds = 0,
                    sipResponse = "603 Declined by user",
                    transport = transportForAccount(incoming.accountName),
                    codec = incoming.stats.codec ?: "Unknown",
                    networkType = incoming.stats.networkType
                )
                engineScope.launch(Dispatchers.IO) {
                    try {
                        if (::appContext.isInitialized) {
                            RingivaDatabase.getInstance(appContext).callRecordDao().insertCall(record)
                            SipLogger.log(TAG, "Persisted rejected incoming call record for ${record.callerNumber}")
                        }
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to persist rejected call: ${e.message}", true)
                    }
                }
            }
        }
        releaseIncomingWakeLock()
        val incomingSession = _incomingCall.value ?: return
        val callIdInt = incomingSession.callId.toIntOrNull() ?: return
        SipLogger.log(TAG, "rejectIncomingCall: callId=$callIdInt")

        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null) {
                try {
                    val prm = CallOpParam().apply {
                        statusCode = pjsip_status_code.PJSIP_SC_DECLINE
                    }
                    call.hangup(prm)
                } catch (_: Throwable) {}
            }
            Handler(Looper.getMainLooper()).post {
                _incomingCall.value = null
                // Decline from the in-app screen bypasses the Telecom
                // Connection — drop the system-side connection too,
                // or it keeps showing a ringing call.
                VoipConnectionService.disconnectConnection(callIdInt, DisconnectCause.REJECTED)
            }
        }
    }

    fun endCall() {
        val session = _activeCall.value ?: _incomingCall.value ?: lastActiveSessionForHistory ?: return
        lastActiveSessionForHistory = session
        val callIdInt = session.callId.toIntOrNull() ?: return
        SipLogger.log(TAG, "endCall: callId=$callIdInt")

        runOnPjsipThread {
            registerCurrentThreadEx()
            val call = callMap[callIdInt]
            if (call != null) {
                try {
                    val prm = CallOpParam(true)
                    call.hangup(prm)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "call.hangup error: ${e.message}", true)
                }
            }
            stopCallTimer()
            if (::appContext.isInitialized && RecordingManager.isRecordingActive()) {
                RecordingManager.stopRecording(appContext)
            }
            audioRouter?.restoreAudio()
        }
        // Dismiss the call screen IMMEDIATELY: the hangup is already
        // queued on the PJSIP thread above. Waiting 600 ms here made
        // the End button look late — the screen lingered after the
        // tap. History is safe: lastActiveSessionForHistory is set
        // above, and onCallDisconnectedInternal records from it.
        _activeCall.value = null
        _incomingCall.value = null
        // v1.1.27 (audit finding 5): a deferred NAT64 upgrade /
        // revert / route fallback may be scheduled now, but it
        // must not delete+recreate the account while the native
        // call is still tearing down. The scheduled job re-checks
        // hasLiveCall (callMap included) after its delay and
        // again on the PJSIP thread at delete time; if teardown
        // outlasts the delay, onCallDisconnectedInternal
        // reschedules from the disconnect callback.
        schedulePendingNat64Upgrades()
    }

    /**
     * Absolute mute set (FIX 1.1.25, R-02): system/Bluetooth/car
     * mute and the in-app button all land here with a desired state,
     * never a toggle that can invert against another surface.
     */
    fun setMuteAbsolute(muted: Boolean) {
        updateActiveCallSession { it.copy(isMuted = muted) }
        // A system/BT mute tapped while still ringing must survive
        // the answer (the connected session is copied from the
        // incoming one).
        _incomingCall.update { current -> current?.copy(isMuted = muted) }
        SipAudioController.setMute(muted)
    }

    fun toggleMute(): Boolean {
        val newMute = !(_activeCall.value?.isMuted ?: false)
        // Optimistic UI: show the new state on this tap, immediately.
        // The engine confirms it below, and SipAudioController
        // reverts this if the engine call fails.
        setMuteAbsolute(newMute)
        return newMute
    }

    /** Returns the ACHIEVED speaker state (M-19), not the request. */
    fun toggleSpeaker(): Boolean {
        val current = _activeCall.value?.isSpeakerOn ?: false
        val newSpeaker = !current
        val ok = audioRouter?.routeAudioToSpeaker(newSpeaker) ?: false
        return if (ok) newSpeaker else current
    }

    /** Absolute hold set (FIX 1.1.25, M-20) — Telecom onHold/onUnhold
     *  and the in-app button share this; neither toggles. */
    fun setHoldAbsolute(hold: Boolean) {
        updateActiveCallSession { it.copy(isOnHold = hold) }
        SipAudioController.setHold(hold)
    }

    fun toggleHold(): Boolean {
        val newHold = !(_activeCall.value?.isOnHold ?: false)
        setHoldAbsolute(newHold)
        return newHold
    }

    fun sendDtmf(digit: Char) {
        SipAudioController.dialDtmf(digit.toString())
    }

    fun sendDtmf(digit: String) {
        SipAudioController.dialDtmf(digit)
    }

    fun toggleRecording(): Boolean {
        val active = _activeCall.value ?: return false
        return if (!RecordingManager.isRecordingActive()) {
            // FIX (1.1.15): create the native recorder on the registered
            // PJSIP thread, never on the calling (main) thread — pjlib
            // aborts the process when called from an unregistered thread,
            // which is what killed the app on every Record tap. Every
            // other in-call action already routes through this thread.
            val recorder = runOnPjsipThreadAndWait {
                registerCurrentThreadEx()
                RecordingManager.startRecording(
                    appContext,
                    active.callId,
                    active.remoteNumber,
                    active.remoteName
                )
            }
            val success = recorder != null
            if (success) {
                // The media bridge was built when the call connected —
                // before the user tapped Record — so connect the
                // recorder to the live call now (onCallMediaState will
                // not fire again). Runs on the PJSIP thread: it reads
                // call media. If the media is not up yet, the
                // media-state hook attaches when it connects.
                runOnPjsipThread {
                    registerCurrentThreadEx()
                    RecordingManager.attachToActiveCall()
                }
            }
            updateActiveCallSession { it.copy(isRecording = success) }
            success
        } else {
            // FIX (1.1.15): stop the native recorder on the registered
            // PJSIP thread too — deleting it from the main thread trips
            // the same pjlib thread-registration assertion.
            runOnPjsipThreadAndWait {
                registerCurrentThreadEx()
                RecordingManager.stopRecording(appContext)
            }
            updateActiveCallSession { it.copy(isRecording = false) }
            false
        }
    }

    internal fun updateActiveCallSession(block: (ActiveCallSession) -> ActiveCallSession) {
        // FIX (1.1.23, DialDuo 5b41acd principle): atomic update — the
        // old read-modify-write could lose a concurrent update from
        // another thread (PJSIP callbacks vs UI actions).
        _activeCall.update { current -> current?.let(block) }
    }

    internal fun setIncomingCallSession(session: ActiveCallSession?) {
        _incomingCall.value = session
        if (session != null) {
            lastActiveSessionForHistory = session
            // FIX (1.1.25, M-12): a DND-silenced call must not wake
            // the screen. The delegate already skips its acquire for
            // silenced calls, but this unconditional acquire undid
            // it — FULL_WAKE_LOCK + ACQUIRE_CAUSES_WAKEUP lit the
            // display, the exact opposite of DND.
            if (!session.isDndSilenced) {
                acquireIncomingWakeLock()
            }
        }
    }

    internal fun setAccountStatus(accountId: Long, status: String) {
        // Atomic (see updateActiveCallSession).
        _accountStatuses.update { it + (accountId to status) }
    }

    internal fun onCallDisconnectedInternal(callId: Int, statusCode: Int, reasonMsg: String) {
        // Only this call's own session may be recorded/cleared. The
        // old any-session fallback could record a previous call when
        // a caller hung up before incoming setup published a session.
        val disconnectedCallId = callId.toString()
        val activeSession = _activeCall.value?.takeIf {
            IncomingCallLivenessPolicy.isSessionForDisconnect(disconnectedCallId, it.callId)
        }
        val incomingSession = _incomingCall.value?.takeIf {
            IncomingCallLivenessPolicy.isSessionForDisconnect(disconnectedCallId, it.callId)
        }
        val session = activeSession ?: incomingSession
            ?: lastActiveSessionForHistory?.takeIf {
                IncomingCallLivenessPolicy.isSessionForDisconnect(disconnectedCallId, it.callId)
            }
        SipAudioController.clearPendingDtmf(callId)
        if (session == null) {
            // Caller hung up before a session was published (or a
            // busy/blocked call ended): setup already recorded it
            // where required. Do not stop another live call's
            // timer/recording/audio or release its wake lock.
            VoipConnectionService.disconnectConnection(callId, DisconnectCause.REMOTE)
            schedulePendingNat64Upgrades()
            return
        }

        stopCallTimer()
        // Next call starts from the default route again (FIX 1.1.23).
        preferredAudioRoute = null
        releaseIncomingWakeLock()
        if (::appContext.isInitialized && RecordingManager.isRecordingActive()) {
            RecordingManager.stopRecording(appContext)
        }
        // Delayed + guarded reset (FIX 1.1.23): 486/487 get a longer
        // delay so the busy tone is not cut off.
        audioRouter?.restoreAudio(statusCode)

        if (incomingSession != null) {
            // Caller hung up while ringing: clear NOW so ringtone,
            // vibration, notification and full-screen UI stop at
            // once. The old shared 1.2 s delay kept all of them
            // alive after the call was already gone. (An answered
            // call keeps its short disconnected display below.)
            _incomingCall.value = null
            if (lastActiveSessionForHistory?.callId == disconnectedCallId) {
                lastActiveSessionForHistory = null
            }
        }
        // The SIP call ended without the Telecom Connection being
        // told — e.g. the caller hung up while still ringing, or the
        // user answered/declined from the in-app screen. Drop the
        // system-side connection too, or the system keeps a stale
        // ringing/ongoing call. No-op when no connection exists
        // (outgoing calls are driven by VoipConnectionService's own
        // tracker, and onDisconnect already removed its connection).
        val disconnectCause = if (session?.isIncoming == true && session.state == CallState.INCOMING) {
            DisconnectCause.MISSED
        } else {
            DisconnectCause.REMOTE
        }
        VoipConnectionService.disconnectConnection(callId, disconnectCause)
        if (session != null) {
            val key = "${session.callId}-${session.startTimeMs}"
            if (claimCallHistoryRecord(key)) {
                val now = System.currentTimeMillis()
                val duration = if (session.connectTimeMs > 0L) {
                    ((now - session.connectTimeMs) / 1000L).coerceAtLeast(0L)
                } else {
                    session.durationSeconds
                }

                val callType = when {
                    session.isIncoming && duration > 0L -> "Incoming"
                    session.isIncoming && (statusCode == 603 || statusCode == 486) -> "Rejected"
                    session.isIncoming -> "Missed"
                    !session.isIncoming && duration > 0L -> "Outgoing"
                    !session.isIncoming && (statusCode == 603 || duration == 0L) -> "Cancelled"
                    else -> "Failed"
                }

                val resolver = app.netlify.ringiva.data.CallerIdResolver.getInstance(appContext)
                // Never store a raw SIP URI as the caller name (see
                // historyStoreName) and never store the number twice.
                // FIX (1.1.19): exact match only — a partial dial must
                // never store a contact's name against the partial number.
                val finalName = app.netlify.ringiva.data.SipUriUtils.historyStoreName(
                    session.remoteName,
                    session.remoteNumber,
                    resolver.resolveExact(session.remoteNumber)?.name
                )
                val record = CallRecordEntity(
                    callerName = finalName,
                    callerNumber = session.remoteNumber,
                    sipUri = session.remoteSipUri,
                    accountName = session.accountName,
                    callType = callType,
                    timestamp = session.startTimeMs,
                    durationSeconds = duration,
                    // Real SIP status from the disconnect, never "200 OK"
                    // synthesised from the call duration.
                    sipResponse = if (statusCode > 0) "$statusCode $reasonMsg" else reasonMsg,
                    transport = transportForAccount(session.accountName),
                    codec = session.stats.codec ?: "Unknown",
                    networkType = session.stats.networkType
                )

                engineScope.launch(Dispatchers.IO) {
                    try {
                        if (::appContext.isInitialized) {
                            val db = RingivaDatabase.getInstance(appContext)
                            db.callRecordDao().insertCall(record)
                            SipLogger.log(TAG, "Persisted call history record: $callType for ${record.callerNumber} ($duration s)")
                        }
                    } catch (e: Throwable) {
                        SipLogger.log(TAG, "Failed to persist call history: ${e.message}", true)
                    }
                }
            }
        }

        // v1.1.27: deferred recreates resume from the real
        // disconnect (remote hangup / reject included, not only
        // local endCall). The job's delay + hasLiveCall re-checks
        // cover the session-clearing handler below.
        schedulePendingNat64Upgrades()

        Handler(Looper.getMainLooper()).postDelayed({
            if (_activeCall.value?.callId == disconnectedCallId) {
                _activeCall.value = null
            }
            if (_incomingCall.value?.callId == disconnectedCallId) {
                _incomingCall.value = null
            }
            // Only this call's history snapshot: an unconditional
            // clear could erase a newer call's snapshot.
            if (lastActiveSessionForHistory?.callId == disconnectedCallId) {
                lastActiveSessionForHistory = null
            }
        }, 1200L)
    }

    private fun startCallTimer() {
        durationJob?.cancel()
        durationJob = engineScope.launch {
            while (isActive) {
                delay(1000L)
                val session = _activeCall.value ?: break
                if (session.state == CallState.CONNECTED) {
                    val connectTime = if (session.connectTimeMs > 0L) session.connectTimeMs else System.currentTimeMillis()
                    val dur = ((System.currentTimeMillis() - connectTime) / 1000L).coerceAtLeast(0L)
                    _activeCall.value = session.copy(
                        durationSeconds = dur,
                        // FIX (1.1.18): the in-call screen shows a live
                        // recording timer under Stop Rec. The field
                        // existed on the session but was never written,
                        // so it always read 0. Fill it from the
                        // recorder's real start time on the same 1 s
                        // tick as the call timer; 0 when not recording.
                        recordingDurationMs = if (session.isRecording) RecordingManager.recordingElapsedMs() else 0L
                    )
                }
            }
        }
    }

    private fun stopCallTimer() {
        durationJob?.cancel()
        durationJob = null
    }

    fun setRecording(isRecording: Boolean) {
        updateActiveCallSession { it.copy(isRecording = isRecording) }
    }

    /**
     * Executes a real SIP registration test for [account], returns detailed report.
     * Every reported field is measured, never fabricated: the IP comes from a
     * real DNS lookup, the status code is the one PJSIP's onRegState reported
     * for THIS attempt, and there is no server banner because PJSIP does not
     * expose one (the dialog hides the banner row when it is blank).
     *
     * FIX (1.1.17): the host is resolved with the same single resolver as
     * registration (SipRegistrar), the report carries the real registrar URI,
     * and the wait is epoch-tracked — it waits for the NEW delegate's
     * onRegState, never for a stale status left by the old delegate. If no
     * response arrives within 3 s the report says so ("Registering") instead
     * of dressing a stale failure up as this test's result.
     */
    suspend fun testRegistration(
        account: SipAccountEntity,
        overridePassword: String? = null
    ): TestRegistrationReport =
        withContext(Dispatchers.IO) {
            val host = SipRegistrar.resolveRegistrarHost(account)
            val uri = SipRegistrar.registrarUri(account)
            if (host.isBlank()) {
                return@withContext TestRegistrationReport(
                    success = false,
                    statusCode = 0,
                    reasonPhrase = "Configuration Error",
                    rttMs = 0,
                    resolvedIp = "None",
                    serverBanner = "",
                    transport = account.transport,
                    errorMessage = "SIP Server/Domain is empty",
                    registrarUri = uri
                )
            }

            // Real DNS resolution (was: the hostname string reported as the IP).
            val dns = DnsResolver.resolve(host)
            val resolvedIp = dns.ipv4Addresses.firstOrNull()
                ?: dns.ipv6Addresses.firstOrNull()
                ?: "Unresolved"

            val startMs = System.currentTimeMillis()
            val added = addAccount(account, overridePassword)
            if (!added) {
                // addAccount already set the specific status (e.g. "Password
                // Unreadable") and lastCallError on its failure path; report
                // that, never a generic string and never a stale map entry.
                val finalStatus = accountStatuses.value[account.id]
                    ?.takeIf { it == "Password Unreadable" } ?: "Failed"
                return@withContext TestRegistrationReport(
                    success = false,
                    statusCode = 0,
                    reasonPhrase = finalStatus,
                    rttMs = System.currentTimeMillis() - startMs,
                    resolvedIp = resolvedIp,
                    serverBanner = "",
                    transport = account.transport,
                    errorMessage = lastCallError ?: "Registration ended in state: $finalStatus",
                    registrarUri = uri
                )
            }

            // Wait up to 3 seconds for THIS attempt's onRegState, tracked by
            // epoch — never the stale map entry of a deleted delegate.
            val epoch = currentRegEpoch(account.id)
            var event = regEventFor(account.id, epoch)
            var checks = 0
            while (checks < 6 && (event == null || event.status == "Registering" || event.status == "Unregistered")) {
                delay(500L)
                event = regEventFor(account.id, epoch)
                checks++
            }
            val rtt = System.currentTimeMillis() - startMs
            val finalStatus = event?.status ?: "Registering"
            val isSuccess = finalStatus == "Registered"
            val realCode = event?.code ?: 0

            TestRegistrationReport(
                success = isSuccess,
                statusCode = realCode,
                reasonPhrase = finalStatus,
                rttMs = rtt,
                resolvedIp = resolvedIp,
                serverBanner = "",
                transport = account.transport,
                errorMessage = if (isSuccess) {
                    null
                } else if (finalStatus == "Registering") {
                    "No SIP response yet — registration still in progress; the account keeps retrying."
                } else if (dns.error != null && resolvedIp == "Unresolved") {
                    "DNS resolution failed for $host: ${dns.error}"
                } else {
                    "Registration ended in state: $finalStatus"
                },
                registrarUri = uri
            )
        }

    /**
     * The account's actual transport for call-history records ("Unknown" when
     * the account is not loaded — never a hardcoded "UDP").
     */
    internal fun transportForAccount(accountName: String): String =
        accountConfigs.values.firstOrNull { it.accountName == accountName }
            ?.transport?.uppercase()?.takeIf { it.isNotBlank() } ?: "Unknown"

    /**
     * Real current network transport from the system (Wi-Fi / Mobile Data /
     * Ethernet), "—" when there is no active network. Used for call stats so
     * the value is measured, not assumed.
     */
    internal fun currentNetworkType(): String {
        if (!::appContext.isInitialized) return "—"
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            val caps = cm?.getNetworkCapabilities(cm.activeNetwork) ?: return "—"
            when {
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile Data"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
                else -> "—"
            }
        } catch (_: Throwable) {
            "—"
        }
    }

    /**
     * Real current audio route from AudioManager (Speaker / Bluetooth /
     * Earpiece), "—" when it cannot be determined.
     */
    internal fun currentAudioRouteName(): String {
        if (!::audioManager.isInitialized) return "—"
        return try {
            when {
                audioManager.isSpeakerphoneOn -> "Speaker"
                audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .any { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO } -> "Bluetooth"
                else -> "Earpiece"
            }
        } catch (_: Throwable) {
            "—"
        }
    }

    /**
     * Lists ONLY the codecs the PJSIP engine actually reports via
     * [Endpoint.codecEnum], applies an explicit priority to EVERY
     * reported codec via [Endpoint.codecSetPriority] (see
     * [CodecRegistry.enginePriority]; 0 = disabled), and returns the
     * applied list of codecs that have registry metadata (what the
     * Settings screen shows). Returns null when the endpoint is not
     * running. A metadata codec whose priority cannot be applied is
     * left out of the returned list (its toggle disappears) and the
     * failure is logged.
     */
    fun getEngineCodecs(): List<SipCodec>? {
        return runOnPjsipThreadAndWait<List<SipCodec>?> {
            registerCurrentThreadEx()
            val ep = endpoint ?: return@runOnPjsipThreadAndWait null
            val disabled = try {
                app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(appContext).getDisabledCodecIds()
            } catch (_: Throwable) {
                emptySet()
            }
            val reported = try {
                val vec = ep.codecEnum()
                // NOTE: CodecInfoVector extends java.util.AbstractList, so
                // Kotlin exposes `size` as a property, not a method:
                // vec.size() fails ("expression 'size' of type 'Int' cannot
                // be invoked as a function"). Use the property / operator.
                val count = try { vec.size } catch (_: Throwable) { 0 }
                val ids = (0 until count).mapNotNull { i ->
                    try { vec[i]?.codecId } catch (_: Throwable) { null }
                }.filter { it.isNotBlank() }
                ids
            } catch (e: Throwable) {
                SipLogger.log(TAG, "codecEnum failed: ${e.message}", true)
                return@runOnPjsipThreadAndWait null
            }
            // FIX (1.1.23): explicit priority for EVERY reported codec.
            // Codecs without registry metadata (Speex, G7221, L16,
            // telephone-event) used to be left at the engine-default
            // priority; now telephone-event is enabled for DTMF and the
            // rest are explicitly disabled. They still get no Settings
            // toggle (not in the returned list) — UI unchanged.
            val pairs = mutableListOf<Pair<SipCodec, String>>()
            for (engineId in reported) {
                val meta = CodecRegistry.metadataForEngineCodec(engineId)
                val baseId = CodecRegistry.engineCodecBaseId(engineId)
                val userDisabled = meta != null && disabled.contains(meta.id)
                val priority = CodecRegistry.enginePriority(baseId, userDisabled)
                try {
                    ep.codecSetPriority(engineId, priority)
                } catch (e: Throwable) {
                    SipLogger.log(TAG, "codecSetPriority failed for $engineId: ${e.message}" +
                        if (meta != null) "; removing its toggle" else "", true)
                    continue
                }
                if (meta != null) {
                    pairs.add(meta to engineId)
                }
            }
            val out = pairs
                .sortedBy { (meta, _) -> meta.priority }
                .map { (meta, _) -> meta.copy(isEnabled = !disabled.contains(meta.id)) }
            out
        }
    }

    /**
     * Re-applies the persisted codec enable/disable state to the engine.
     * Call after endpoint init and whenever the toggles change.
     */
    fun applyCodecPriorities() {
        getEngineCodecs()
    }

    /**
     * The user's echo-cancellation preference (default ON since 1.1.24,
     * route-aware tail). Read from SharedPreferences; true when the
     * engine has never been configured.
     */
    fun isEchoCancellationEnabled(): Boolean = try {
        app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(appContext).isEchoCancellationEnabled()
    } catch (_: Throwable) {
        true
    }

    /**
     * Applies the user's AEC preference to the running engine via
     * AudDevManager.setEcOptions(tail, options). Runs on the PJSIP thread.
     * Only calls setEcOptions when the desired tail differs from the
     * device's ACTUAL current tail (adm.ecTail, DialDuo's Dec 16 guard)
     * — setEcOptions restarts the sound device, so calling it when the
     * state already matches would restart the device for nothing (the
     * old code did that once per call). Callers: setEchoCancellation
     * (preference change), SipCallDelegate.onCallMediaState (before
     * bridging, so a needed restart cannot tear live bridges),
     * handleIpChangeLocked (before re-bridging).
     */
    fun applyEchoCancellation() {
        // Thread-aware: callers on the PJSIP thread (handleIpChange,
        // onCallMediaState) need the EC applied BEFORE the next step
        // (bridge re-establishment), not queued behind it.
        if (Thread.currentThread() === pjsipThread) {
            applyEchoCancellationLocked()
        } else {
            runOnPjsipThread { applyEchoCancellationLocked() }
        }
    }

    /** The actual setEcOptions call. Must run on the PJSIP thread. */
    private fun applyEchoCancellationLocked() {
        registerCurrentThreadEx()
        val enabled = isEchoCancellationEnabled()
        // Route-aware tail (FIX 1.1.24): full 200 ms only on the
        // loudspeaker, gentle 80 ms elsewhere, 0 when the toggle is
        // off. preferredAudioRoute is the reliable route source
        // (currentAudioRouteName reports Bluetooth if any SCO device
        // merely exists).
        val tail = app.netlify.ringiva.data.preferences.EchoCancellationPolicy
            .desiredTailMs(enabled, preferredAudioRoute)
        try {
            val adm = endpoint?.audDevManager() ?: return
            // FIX (1.1.23): compare against the device's ACTUAL tail.
            // When it already matches, setEcOptions is never called and
            // the sound device is never restarted for EC. Falls back to
            // the last-applied value if the readback fails.
            val currentTail = try { adm.ecTail } catch (_: Throwable) { lastAppliedEcTailMs }
            if (!app.netlify.ringiva.data.preferences.EchoCancellationPolicy
                    .shouldApply(tail, currentTail)
            ) {
                lastAppliedEcTailMs = tail
                return
            }
            adm.setEcOptions(tail, 0)
            lastAppliedEcTailMs = tail
            SipLogger.log(
                TAG,
                if (enabled) "Echo cancellation enabled (Speex AEC, ${tail}ms tail, route=$preferredAudioRoute)"
                else "Echo cancellation disabled by user preference",
                false
            )
        } catch (e: Throwable) {
            SipLogger.log(TAG, "setEcOptions failed: ${e.message}", true)
        }
    }

    /**
     * Sets the AEC preference and applies it to the running engine
     * immediately. Called by the Settings → Call Quality toggle.
     */
    fun setEchoCancellation(enabled: Boolean) {
        try {
            app.netlify.ringiva.data.preferences.RingivaPreferences.getInstance(appContext)
                .setEchoCancellationEnabled(enabled)
        } catch (_: Throwable) {}
        applyEchoCancellation()
    }
}
