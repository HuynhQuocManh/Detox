package com.example

import com.example.vpn.DnsPacketHandler
import com.example.vpn.WebDomainPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebFilterPolicyAndDnsTest {

    @Test
    fun blocksGoogleAndNewsWhileAllowingZaloAndFcm() {
        assertFalse(WebDomainPolicy.isDomainAllowed("google.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("www.google.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("m.google.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("search.google.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("google.com.vn"))
        assertFalse(WebDomainPolicy.isDomainAllowed("www.google.com.vn"))
        assertFalse(WebDomainPolicy.isDomainAllowed("vnexpress.net"))
        assertFalse(WebDomainPolicy.isDomainAllowed("youtube.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("tiktok.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("www.facebook.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("l.facebook.com"))
        assertFalse(WebDomainPolicy.isDomainAllowed("news.zing.vn"))
        assertFalse(WebDomainPolicy.isDomainAllowed("random-blog-site.xyz"))

        assertTrue(WebDomainPolicy.isDomainAllowed("zalo.me"))
        assertTrue(WebDomainPolicy.isDomainAllowed("chat.zalo.me"))
        assertTrue(WebDomainPolicy.isDomainAllowed("s120-ava-talk.zadn.vn"))
        assertTrue(WebDomainPolicy.isDomainAllowed("f10-zpc.zdn.vn"))
        assertTrue(WebDomainPolicy.isDomainAllowed("mtalk.google.com"))
        assertTrue(WebDomainPolicy.isDomainAllowed("clients3.google.com"))
        assertTrue(WebDomainPolicy.isDomainAllowed("fcm.googleapis.com"))
        assertTrue(WebDomainPolicy.isDomainAllowed("mqtt-mini.facebook.com"))
    }

    @Test
    fun zaloNeverBypassesVpnWhileBankingAppsDoBypass() {
        assertFalse(WebDomainPolicy.shouldBypassVpnForPackage("com.zing.zalo"))
        assertTrue(WebDomainPolicy.shouldBypassVpnForPackage("com.VCB"))
        assertTrue(WebDomainPolicy.shouldBypassVpnForPackage("vn.com.techcombank.bb.app"))
        assertTrue(WebDomainPolicy.shouldBypassVpnForPackage("com.mbmobile"))
        assertTrue(WebDomainPolicy.shouldBypassVpnForPackage("com.mservice.momotransfer"))
    }

    @Test
    fun resolvesOnlySelectedInstalledWebAppsAndBrowsers() {
        val ownPkg = "com.aistudio.tinhdetox.mkrxvn"
        val installed = setOf(
            ownPkg,
            "com.zing.zalo",
            "com.facebook.orca",
            "com.android.chrome",
            "com.google.android.gm",
            "com.Slack",
            "com.VCB",
            "com.shopee.vn"
        )
        val browsers = setOf("com.android.chrome", "org.mozilla.firefox")

        val targets = WebDomainPolicy.resolveVpnTargetPackages(
            ownPackage = ownPkg,
            configuredWebFilterPackages = WebDomainPolicy.DEFAULT_WEB_FILTER_PACKAGES + "com.VCB",
            installedPackages = installed,
            browserPackages = browsers
        )

        assertTrue("com.zing.zalo" in targets)
        assertTrue("com.facebook.orca" in targets)
        assertTrue("com.android.chrome" in targets)
        assertFalse(ownPkg in targets)
        assertFalse("com.VCB" in targets)
        assertFalse("org.mozilla.firefox" in targets)
        assertFalse("com.google.android.gm" in targets)
        assertFalse("com.Slack" in targets)
        assertFalse("com.shopee.vn" in targets)
    }

    @Test
    fun parsesIpv4UdpDnsQueryAndBuildsNxDomainResponse() {
        val dnsQuery = buildDnsQuery("google.com")
        val packet = wrapIpv4Udp(srcPort = 54321, dstPort = 53, payload = dnsQuery)

        val parsed = DnsPacketHandler.inspectPacket(packet, packet.size)
        assertNotNull(parsed)
        assertEquals("google.com", parsed!!.queryDomain)
        assertFalse(parsed.isIpv6)

        val nxDns = DnsPacketHandler.buildNxDomainDnsPayload(parsed.dnsPayload!!)
        assertNotNull(nxDns)
        assertEquals(0x83.toByte(), nxDns!![3]) // RA=1, RCODE=3 (NXDOMAIN)

        val respPacket = DnsPacketHandler.buildUdpResponsePacket(packet, parsed, nxDns)
        assertEquals(20 + 8 + nxDns.size, respPacket.size)
        // Verify swapped ports (53 -> 54321)
        assertEquals(53, ((respPacket[20].toInt() and 0xFF) shl 8) or (respPacket[21].toInt() and 0xFF))
        assertEquals(54321, ((respPacket[22].toInt() and 0xFF) shl 8) or (respPacket[23].toInt() and 0xFF))
    }

    @Test
    fun buildsTcpRstAckForDoTPort853Probe() {
        val synPacket = ByteArray(40)
        synPacket[0] = 0x45.toByte()
        synPacket[2] = 0
        synPacket[3] = 40
        synPacket[9] = 6 // TCP
        synPacket[12] = 10; synPacket[13] = 10; synPacket[14] = 10; synPacket[15] = 1
        synPacket[16] = 10; synPacket[17] = 10; synPacket[18] = 10; synPacket[19] = 2
        // srcPort = 40000, dstPort = 853
        synPacket[20] = (40000 ushr 8).toByte(); synPacket[21] = (40000 and 0xFF).toByte()
        synPacket[22] = (853 ushr 8).toByte(); synPacket[23] = (853 and 0xFF).toByte()
        synPacket[32] = 0x50.toByte()
        synPacket[33] = 0x02.toByte() // SYN

        val parsed = DnsPacketHandler.inspectPacket(synPacket, synPacket.size)
        assertNotNull(parsed)
        assertTrue(parsed!!.isTcpSyn)
        assertEquals(853, parsed.dstPort)

        val rst = DnsPacketHandler.buildTcpRstAckResponse(synPacket, parsed)
        assertEquals(40, rst.size)
        assertEquals(0x14.toByte(), rst[33]) // RST | ACK
    }

    private fun buildDnsQuery(domain: String): ByteArray {
        val labels = domain.split(".")
        val qnameLen = labels.sumOf { 1 + it.length } + 1
        val out = ByteArray(12 + qnameLen + 4)
        out[0] = 0x12; out[1] = 0x34 // Transaction ID
        out[2] = 0x01; out[3] = 0x00 // RD=1
        out[5] = 1 // QDCOUNT = 1
        var idx = 12
        for (label in labels) {
            out[idx++] = label.length.toByte()
            for (ch in label) {
                out[idx++] = ch.code.toByte()
            }
        }
        out[idx++] = 0
        out[idx++] = 0; out[idx++] = 1 // QTYPE A
        out[idx++] = 0; out[idx] = 1   // QCLASS IN
        return out
    }

    private fun wrapIpv4Udp(srcPort: Int, dstPort: Int, payload: ByteArray): ByteArray {
        val udpLen = 8 + payload.size
        val total = 20 + udpLen
        val out = ByteArray(total)
        out[0] = 0x45.toByte()
        out[2] = (total ushr 8).toByte(); out[3] = (total and 0xFF).toByte()
        out[9] = 17
        out[12] = 10; out[13] = 10; out[14] = 10; out[15] = 1
        out[16] = 10; out[17] = 10; out[18] = 10; out[19] = 2
        out[20] = (srcPort ushr 8).toByte(); out[21] = (srcPort and 0xFF).toByte()
        out[22] = (dstPort ushr 8).toByte(); out[23] = (dstPort and 0xFF).toByte()
        out[24] = (udpLen ushr 8).toByte(); out[25] = (udpLen and 0xFF).toByte()
        System.arraycopy(payload, 0, out, 28, payload.size)
        return out
    }
}
