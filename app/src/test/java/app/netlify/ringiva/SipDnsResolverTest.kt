package app.netlify.ringiva

import app.netlify.ringiva.sip.SipDnsResolver
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** v1.1.26 R-13: app-side DNS SRV resolution (packet + cache). */
class SipDnsResolverTest {

    @Before
    fun clear() {
        SipDnsResolver.clearCaches()
    }

    @Test
    fun srvQueryNames() {
        assertEquals(
            "_sip._udp.provider.example",
            SipDnsResolver.buildSrvQueryName("provider.example", "UDP")
        )
        assertEquals(
            "_sip._tcp.provider.example",
            SipDnsResolver.buildSrvQueryName("provider.example.", "tcp")
        )
        assertEquals(
            "_sips._tcp.provider.example",
            SipDnsResolver.buildSrvQueryName("provider.example", "TLS")
        )
        // IP literals never get SRV queries.
        assertNull(SipDnsResolver.buildSrvQueryName("192.168.1.1", "UDP"))
        assertNull(SipDnsResolver.buildSrvQueryName("2001:db8::1", "UDP"))
        assertNull(SipDnsResolver.buildSrvQueryName("", "UDP"))
    }

    @Test
    fun queryPacketShape() {
        val packet = SipDnsResolver.buildDnsQueryPacket(
            "_sip._udp.provider.example", transactionId = 0x1234
        )
        assertEquals(0x12, packet[0].toInt() and 0xFF)
        assertEquals(0x34, packet[1].toInt() and 0xFF)
        // QTYPE SRV (33) + QCLASS IN (1) at the tail.
        val n = packet.size
        assertEquals(33, ((packet[n - 4].toInt() and 0xFF) shl 8) or
            (packet[n - 3].toInt() and 0xFF))
        assertEquals(1, ((packet[n - 2].toInt() and 0xFF) shl 8) or
            (packet[n - 1].toInt() and 0xFF))
    }

    private fun srvResponsePacket(): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.writeShort(0x1234) // tx id
        data.writeShort(0x8180) // response, no error
        data.writeShort(1)      // QDCOUNT
        data.writeShort(2)      // ANCOUNT
        data.writeShort(0)
        data.writeShort(0)
        // Question: _sip._udp.provider.example SRV IN
        listOf("_sip", "_udp", "provider", "example").forEach { label ->
            data.writeByte(label.length)
            data.writeBytes(label)
        }
        data.writeByte(0)
        data.writeShort(33)
        data.writeShort(1)
        // Answer 1: priority 20, weight 0, port 5060, sip2.provider.example
        data.writeShort(0xC00C) // name pointer to question
        data.writeShort(33)
        data.writeShort(1)
        data.writeInt(300)      // TTL
        val rdata1 = ByteArrayOutputStream()
        val rd1 = DataOutputStream(rdata1)
        rd1.writeShort(20); rd1.writeShort(0); rd1.writeShort(5060)
        listOf("sip2", "provider", "example").forEach { label ->
            rd1.writeByte(label.length); rd1.writeBytes(label)
        }
        rd1.writeByte(0)
        data.writeShort(rdata1.size())
        data.write(rdata1.toByteArray())
        // Answer 2: priority 10, weight 5, port 5070, sip1.provider.example
        data.writeShort(0xC00C)
        data.writeShort(33)
        data.writeShort(1)
        data.writeInt(300)
        val rdata2 = ByteArrayOutputStream()
        val rd2 = DataOutputStream(rdata2)
        rd2.writeShort(10); rd2.writeShort(5); rd2.writeShort(5070)
        listOf("sip1", "provider", "example").forEach { label ->
            rd2.writeByte(label.length); rd2.writeBytes(label)
        }
        rd2.writeByte(0)
        data.writeShort(rdata2.size())
        data.write(rdata2.toByteArray())
        data.flush()
        return out.toByteArray()
    }

    @Test
    fun parseSrvResponseSortedByPriority() {
        val records = SipDnsResolver.parseSrvResponsePacket(
            srvResponsePacket(), expectedTxId = 0x1234
        )
        assertEquals(2, records.size)
        assertEquals("sip1.provider.example", records[0].target)
        assertEquals(5070, records[0].port)
        assertEquals("sip2.provider.example", records[1].target)
        assertEquals(5060, records[1].port)
        // Wrong transaction id = not our answer.
        assertTrue(
            SipDnsResolver.parseSrvResponsePacket(
                srvResponsePacket(), expectedTxId = 0x9999
            ).isEmpty()
        )
        // Garbage never crashes.
        assertTrue(SipDnsResolver.parseSrvResponsePacket(ByteArray(4)).isEmpty())
        assertTrue(SipDnsResolver.parseSrvResponsePacket(ByteArray(64)).isEmpty())
    }

    @Test
    fun cacheSelectWalksOnRetry() {
        val records = listOf(
            SipDnsResolver.SrvRecord(10, 5, 5070, "sip1.provider.example"),
            SipDnsResolver.SrvRecord(20, 0, 5060, "sip2.provider.example")
        )
        SipDnsResolver.cacheSrvRecords("provider.example", "UDP", records, 7L)
        assertEquals(
            "sip1.provider.example",
            SipDnsResolver.selectSrvTarget("provider.example", "UDP", 7L, 0)?.target
        )
        assertEquals(
            "sip2.provider.example",
            SipDnsResolver.selectSrvTarget("provider.example", "UDP", 7L, 1)?.target
        )
        // Past the end of the walk = direct host:port fallback,
        // never a wrap back to the first (dead) SRV target.
        assertNull(SipDnsResolver.selectSrvTarget("provider.example", "UDP", 7L, 2))
        assertNull(SipDnsResolver.selectSrvTarget("provider.example", "UDP", 7L, 99))
        // Different network handle = no stale answer.
        assertNull(SipDnsResolver.selectSrvTarget("provider.example", "UDP", 8L, 0))
        SipDnsResolver.invalidateForRetry("provider.example", "UDP")
        assertNull(SipDnsResolver.selectSrvTarget("provider.example", "UDP", 7L, 0))
    }

    @Test
    fun familyCache() {
        assertFalse(SipDnsResolver.isHostIpv6Only("unknown.example"))
        assertFalse(SipDnsResolver.hasFamilyCache("unknown.example"))
        // Literals answer without cache.
        assertTrue(SipDnsResolver.isHostIpv6Only("2001:db8::1"))
        assertEquals("192.0.2.1", SipDnsResolver.getCachedIpv4Address("192.0.2.1"))
    }

    // ---- v1.1.27 hardening (audit findings 1/2/8) ----

    private fun nameBytes(name: String): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        if (name == ".") {
            data.writeByte(0)
        } else {
            name.trimEnd('.').split('.').filter { it.isNotEmpty() }
                .forEach { label ->
                    data.writeByte(label.length)
                    data.writeBytes(label)
                }
            data.writeByte(0)
        }
        data.flush()
        return out.toByteArray()
    }

    private fun srvRdata(
        priority: Int, weight: Int, port: Int, target: String
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.writeShort(priority); data.writeShort(weight); data.writeShort(port)
        data.write(nameBytes(target))
        data.flush()
        return out.toByteArray()
    }

    /** Answer: owner name (null = pointer to question), type, class, rdata. */
    private data class TestAnswer(
        val owner: String?,
        val type: Int,
        val rdata: ByteArray,
        val rrClass: Int = 1
    )

    private fun dnsPacket(
        flags: Int = 0x8180,
        txId: Int = 0x1234,
        questionName: String = "_sip._udp.provider.example",
        questionType: Int = 33,
        questionClass: Int = 1,
        answers: List<TestAnswer> = emptyList()
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val data = DataOutputStream(out)
        data.writeShort(txId)
        data.writeShort(flags)
        data.writeShort(1)
        data.writeShort(answers.size)
        data.writeShort(0)
        data.writeShort(0)
        data.write(nameBytes(questionName))
        data.writeShort(questionType)
        data.writeShort(questionClass)
        for (answer in answers) {
            if (answer.owner == null) {
                data.writeShort(0xC00C)
            } else {
                data.write(nameBytes(answer.owner))
            }
            data.writeShort(answer.type)
            data.writeShort(answer.rrClass)
            data.writeInt(300)
            data.writeShort(answer.rdata.size)
            data.write(answer.rdata)
        }
        data.flush()
        return out.toByteArray()
    }

    private fun srvAnswer(
        target: String, port: Int = 5060, priority: Int = 10,
        owner: String? = null
    ) = TestAnswer(owner, 33, srvRdata(priority, 0, port, target))

    @Test
    fun srvTargetValidation() {
        assertTrue(SipDnsResolver.isValidSrvTarget("sip1.provider.example"))
        assertTrue(SipDnsResolver.isValidSrvTarget("192.0.2.10"))
        assertTrue(SipDnsResolver.isValidSrvTarget("sip1.provider.example."))
        assertFalse(SipDnsResolver.isValidSrvTarget("."))
        assertFalse(SipDnsResolver.isValidSrvTarget(""))
        assertFalse(SipDnsResolver.isValidSrvTarget("sip;transport=tcp.example"))
        assertFalse(SipDnsResolver.isValidSrvTarget("user@sip.example"))
        assertFalse(SipDnsResolver.isValidSrvTarget("sip example.com"))
        assertFalse(SipDnsResolver.isValidSrvTarget("sip.example\r\nX: y"))
        assertFalse(SipDnsResolver.isValidSrvTarget("sip.example:5060"))
        assertFalse(SipDnsResolver.isValidSrvTarget("[2001:db8::1]"))
        assertFalse(SipDnsResolver.isValidSrvTarget("_sip.example"))
        assertFalse(SipDnsResolver.isValidSrvTarget("sip..example"))
        // Invalid targets never enter the cache.
        SipDnsResolver.cacheSrvRecords(
            "provider.example", "UDP",
            listOf(
                SipDnsResolver.SrvRecord(10, 0, 5060, "evil;lr.example"),
                SipDnsResolver.SrvRecord(20, 0, 5060, "good.provider.example")
            ), 7L
        )
        val cached = SipDnsResolver.getCachedSrvTargets("provider.example", "UDP", 7L)
        assertEquals(1, cached.size)
        assertEquals("good.provider.example", cached[0].target)
    }

    @Test
    fun srvServiceUnavailableDotTarget() {
        // RFC 2782 "." alone = service unavailable, not fallback.
        val dotPacket = dnsPacket(answers = listOf(srvAnswer(".")))
        val parsed = SipDnsResolver.parseSrvResponse(
            "_sip._udp.provider.example", dotPacket, expectedTxId = 0x1234
        )
        assertTrue(parsed.verified)
        assertTrue(parsed.resolution.records.isEmpty())
        assertTrue(parsed.resolution.serviceUnavailable)
        // "." alongside a usable target: usable target wins.
        val mixed = dnsPacket(
            answers = listOf(srvAnswer("."), srvAnswer("sip1.provider.example"))
        )
        val mixedParsed = SipDnsResolver.parseSrvResponse(
            "_sip._udp.provider.example", mixed, expectedTxId = 0x1234
        )
        assertEquals(1, mixedParsed.resolution.records.size)
        assertFalse(mixedParsed.resolution.serviceUnavailable)
        // Cached unavailable state is visible to the engine.
        SipDnsResolver.cacheSrvRecords(
            "provider.example", "UDP", emptyList(), 7L,
            serviceUnavailable = true
        )
        assertTrue(SipDnsResolver.isSrvServiceUnavailable("provider.example", "UDP", 7L))
        assertNull(SipDnsResolver.selectSrvTarget("provider.example", "UDP", 7L, 0))
    }

    @Test
    fun parseVerifiesResponseShape() {
        val good = dnsPacket(answers = listOf(srvAnswer("sip1.provider.example")))
        assertTrue(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", good, 0x1234
            ).verified
        )
        // Wrong transaction id.
        assertFalse(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", good, 0x9999
            ).verified
        )
        // QR bit clear (a query, not a response).
        val query = dnsPacket(
            flags = 0x0100,
            answers = listOf(srvAnswer("sip1.provider.example"))
        )
        assertFalse(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", query, 0x1234
            ).verified
        )
        // Question name mismatch (spoofed / stale answer).
        val wrongQuestion = dnsPacket(
            questionName = "_sip._udp.other.example",
            answers = listOf(srvAnswer("sip1.provider.example"))
        )
        assertFalse(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", wrongQuestion, 0x1234
            ).verified
        )
        // Question type / class mismatch.
        assertFalse(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example",
                dnsPacket(questionType = 1, answers = listOf(srvAnswer("sip1.provider.example"))),
                0x1234
            ).verified
        )
        assertFalse(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example",
                dnsPacket(questionClass = 3, answers = listOf(srvAnswer("sip1.provider.example"))),
                0x1234
            ).verified
        )
        // Truncated packet: unverified, never throws.
        assertFalse(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", good.copyOf(20), 0x1234
            ).verified
        )
        assertTrue(
            SipDnsResolver.parseSrvResponsePacket(good.copyOf(20), 0x1234).isEmpty()
        )
        // Error rcode (NXDOMAIN): verified empty = direct fallback.
        val nxdomain = dnsPacket(flags = 0x8183)
        val nxParsed = SipDnsResolver.parseSrvResponse(
            "_sip._udp.provider.example", nxdomain, 0x1234
        )
        assertTrue(nxParsed.verified)
        assertTrue(nxParsed.resolution.records.isEmpty())
        assertFalse(nxParsed.resolution.serviceUnavailable)
    }

    @Test
    fun parseTruncatedFlagAndDesyncRecovery() {
        // TC bit set: verified + truncated (caller retries TCP).
        val tc = dnsPacket(
            flags = 0x8380,
            answers = listOf(srvAnswer("sip1.provider.example"))
        )
        val tcParsed = SipDnsResolver.parseSrvResponse(
            "_sip._udp.provider.example", tc, 0x1234
        )
        assertTrue(tcParsed.verified)
        assertTrue(tcParsed.truncated)
        // A junk answer first must not desync the walk: the valid
        // SRV record after it is still found.
        val junk = TestAnswer(null, 16, byteArrayOf(3, 97, 98, 99)) // TXT
        val badTarget = srvAnswer("evil;lr.example", priority = 5)
        val good = srvAnswer("sip1.provider.example", priority = 10)
        val packet = dnsPacket(answers = listOf(junk, badTarget, good))
        val parsed = SipDnsResolver.parseSrvResponse(
            "_sip._udp.provider.example", packet, 0x1234
        )
        assertEquals(1, parsed.resolution.records.size)
        assertEquals("sip1.provider.example", parsed.resolution.records[0].target)
        // Answer for an unrelated owner is ignored (poisoning).
        val poisoned = dnsPacket(
            answers = listOf(
                srvAnswer("attacker.example", owner = "_sip._udp.victim.example")
            )
        )
        assertTrue(
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", poisoned, 0x1234
            ).resolution.records.isEmpty()
        )
        // CNAME chain owner is accepted.
        val cname = TestAnswer(null, 5, nameBytes("sip-alias.provider.example"))
        val viaCname = dnsPacket(
            answers = listOf(
                cname,
                srvAnswer("sip1.provider.example", owner = "sip-alias.provider.example")
            )
        )
        assertEquals(
            1,
            SipDnsResolver.parseSrvResponse(
                "_sip._udp.provider.example", viaCname, 0x1234
            ).resolution.records.size
        )
    }

    @Test
    fun queryPacketValidationAndIdn() {
        // Over-long label: empty packet, never truncated into a
        // query for a different name.
        val longLabel = "a".repeat(64) + ".example"
        assertEquals(
            0,
            SipDnsResolver.buildDnsQueryPacket("_sip._udp.$longLabel").size
        )
        assertNull(SipDnsResolver.buildSrvQueryName(longLabel, "UDP"))
        assertNull(SipDnsResolver.buildSrvQueryName("bad;name.example", "UDP"))
        assertNull(SipDnsResolver.buildSrvQueryName("bad name.example", "UDP"))
        // IDN domain converts to punycode instead of raw UTF-8 labels.
        val idnQuery = SipDnsResolver.buildSrvQueryName("münchen.example", "UDP")
        assertNotNull(idnQuery)
        assertTrue(idnQuery!!.contains("xn--"))
        assertTrue(SipDnsResolver.buildDnsQueryPacket(idnQuery).isNotEmpty())
    }

    @Test
    fun srvOrderingPriorityAndWeight() {
        val records = listOf(
            SipDnsResolver.SrvRecord(20, 0, 5060, "low.provider.example"),
            SipDnsResolver.SrvRecord(10, 0, 5060, "a.provider.example"),
            SipDnsResolver.SrvRecord(10, 100, 5060, "b.provider.example"),
            SipDnsResolver.SrvRecord(10, 0, 5060, "c.provider.example")
        )
        val ordered = SipDnsResolver.orderSrvRecords(
            records, kotlin.random.Random(42)
        )
        // Permutation, priority groups preserved, lowest last.
        assertEquals(records.toSet(), ordered.toSet())
        assertEquals("low.provider.example", ordered.last().target)
        assertTrue(ordered.take(3).all { it.priority == 10 })
    }

    @Test
    fun familyCacheNetworkKeyedTrailingDotAndNegative() {
        val v4 = java.net.InetAddress.getByName("192.0.2.1")
        SipDnsResolver.recordAddressFamilyResult(
            "sip.provider.example", arrayOf(v4), networkHandle = 7L
        )
        assertTrue(SipDnsResolver.hasFamilyCache("sip.provider.example.", 7L))
        assertEquals(
            "192.0.2.1",
            SipDnsResolver.getCachedIpv4Address("SIP.PROVIDER.EXAMPLE", 7L)
        )
        // A different network never serves this snapshot.
        assertFalse(SipDnsResolver.hasFamilyCache("sip.provider.example", 8L))
        // Negative result is cached (bounded re-probing) and is
        // neither IPv6-only nor dual-stack.
        SipDnsResolver.recordAddressFamilyResult(
            "dead.provider.example", emptyArray(), networkHandle = 7L
        )
        assertTrue(SipDnsResolver.hasFamilyCache("dead.provider.example", 7L))
        assertFalse(SipDnsResolver.isHostIpv6Only("dead.provider.example", 7L))
        assertFalse(SipDnsResolver.isHostDualStack("dead.provider.example", 7L))
    }

    @Test
    fun srvCacheEvictionCap() {
        repeat(70) { i ->
            SipDnsResolver.cacheSrvRecords(
                "provider$i.example", "UDP",
                listOf(
                    SipDnsResolver.SrvRecord(10, 0, 5060, "sip.provider$i.example")
                ), 7L
            )
        }
        // Oldest evicted past the cap; newest still served.
        assertNull(SipDnsResolver.selectSrvTarget("provider0.example", "UDP", 7L, 0))
        assertNotNull(SipDnsResolver.selectSrvTarget("provider69.example", "UDP", 7L, 0))
    }
}
