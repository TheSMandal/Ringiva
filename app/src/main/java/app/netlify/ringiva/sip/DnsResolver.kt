package app.netlify.ringiva.sip

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.Inet4Address
import java.net.Inet6Address

data class DnsResult(
    val domain: String,
    val ipv4Addresses: List<String>,
    val ipv6Addresses: List<String>,
    val lookupTimeMs: Long,
    val error: String? = null
)

object DnsResolver {
    suspend fun resolve(domain: String): DnsResult = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        try {
            // v1.1.27 (audit finding 8): bounded — a stuck
            // getAllByName must not hang the registration test.
            val addresses = SipDnsResolver.getAllByNameBounded(domain, null, 3_000L)
                ?: throw java.net.UnknownHostException(
                    "DNS lookup timed out for $domain"
                )
            val ipv4 = addresses.filterIsInstance<Inet4Address>().map { it.hostAddress ?: "" }.filter { it.isNotEmpty() }
            val ipv6 = addresses.filterIsInstance<Inet6Address>().map { it.hostAddress ?: "" }.filter { it.isNotEmpty() }
            val time = System.currentTimeMillis() - start
            DnsResult(
                domain = domain,
                ipv4Addresses = ipv4,
                ipv6Addresses = ipv6,
                lookupTimeMs = time
            )
        } catch (e: Exception) {
            DnsResult(
                domain = domain,
                ipv4Addresses = emptyList(),
                ipv6Addresses = emptyList(),
                lookupTimeMs = System.currentTimeMillis() - start,
                error = e.localizedMessage ?: "DNS resolution failed"
            )
        }
    }
}
