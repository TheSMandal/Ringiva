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
}
