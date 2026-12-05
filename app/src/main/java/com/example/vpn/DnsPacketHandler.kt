package com.example.vpn

data class ParsedDnsPacket(
    val isIpv6: Boolean,
    val protocol: Int,
    val ihl: Int,
    val srcPort: Int,
    val dstPort: Int,
    val dnsPayload: ByteArray?,
    val queryDomain: String?,
    val isTcpSyn: Boolean
)

object DnsPacketHandler {

    const val PROTO_TCP = 6
    const val PROTO_UDP = 17
    const val DNS_PORT = 53
    const val DOT_PORT = 853

    fun inspectPacket(packet: ByteArray, length: Int): ParsedDnsPacket? {
        if (length < 20) return null
        val version = (packet[0].toInt() ushr 4) and 0x0F

        return when (version) {
            4 -> inspectIpv4(packet, length)
            6 -> inspectIpv6(packet, length)
            else -> null
        }
    }

    private fun inspectIpv4(packet: ByteArray, length: Int): ParsedDnsPacket? {
        val ihl = (packet[0].toInt() and 0x0F) * 4
        if (ihl < 20 || length < ihl + 8) return null
        val protocol = packet[9].toInt() and 0xFF
        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)

        return when (protocol) {
            PROTO_UDP -> {
                if (dstPort != DNS_PORT) return null
                val dnsOffset = ihl + 8
                val dnsLen = length - dnsOffset
                if (dnsLen < 12) return null
                val payload = packet.copyOfRange(dnsOffset, length)
                val qname = extractDnsQueryName(payload)
                ParsedDnsPacket(
                    isIpv6 = false,
                    protocol = protocol,
                    ihl = ihl,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    dnsPayload = payload,
                    queryDomain = qname,
                    isTcpSyn = false
                )
            }
            PROTO_TCP -> {
                if (length < ihl + 20) return null
                val flags = packet[ihl + 13].toInt() and 0xFF
                val isSyn = (flags and 0x02) != 0 && (flags and 0x10) == 0
                ParsedDnsPacket(
                    isIpv6 = false,
                    protocol = protocol,
                    ihl = ihl,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    dnsPayload = null,
                    queryDomain = null,
                    isTcpSyn = isSyn
                )
            }
            else -> null
        }
    }

    private fun inspectIpv6(packet: ByteArray, length: Int): ParsedDnsPacket? {
        val ihl = 40
        if (length < ihl + 8) return null
        val nextHeader = packet[6].toInt() and 0xFF
        val srcPort = readU16(packet, ihl)
        val dstPort = readU16(packet, ihl + 2)

        return when (nextHeader) {
            PROTO_UDP -> {
                if (dstPort != DNS_PORT) return null
                val dnsOffset = ihl + 8
                val dnsLen = length - dnsOffset
                if (dnsLen < 12) return null
                val payload = packet.copyOfRange(dnsOffset, length)
                val qname = extractDnsQueryName(payload)
                ParsedDnsPacket(
                    isIpv6 = true,
                    protocol = nextHeader,
                    ihl = ihl,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    dnsPayload = payload,
                    queryDomain = qname,
                    isTcpSyn = false
                )
            }
            PROTO_TCP -> {
                if (length < ihl + 20) return null
                val flags = packet[ihl + 13].toInt() and 0xFF
                val isSyn = (flags and 0x02) != 0 && (flags and 0x10) == 0
                ParsedDnsPacket(
                    isIpv6 = true,
                    protocol = nextHeader,
                    ihl = ihl,
                    srcPort = srcPort,
                    dstPort = dstPort,
                    dnsPayload = null,
                    queryDomain = null,
                    isTcpSyn = isSyn
                )
            }
            else -> null
        }
    }

    fun extractDnsQueryName(dns: ByteArray): String? {
        if (dns.size < 13) return null
        var idx = 12
        val sb = StringBuilder()
        var steps = 0
        while (idx < dns.size && steps++ < 64) {
            val labelLen = dns[idx].toInt() and 0xFF
            idx++
            if (labelLen == 0) break
            // Reject compression pointers in question section
            if ((labelLen and 0xC0) != 0 || idx + labelLen > dns.size) {
                return null
            }
            if (sb.isNotEmpty()) sb.append('.')
            for (i in 0 until labelLen) {
                sb.append((dns[idx + i].toInt() and 0xFF).toChar())
            }
            idx += labelLen
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    /**
     * Builds an immediate NXDOMAIN (RCODE=3) DNS response echoing the original question section
     * with 0 answers so WebView / Android netd aborts the web request immediately.
     */
    fun buildNxDomainDnsPayload(queryDns: ByteArray): ByteArray? {
        if (queryDns.size < 13) return null
        var qEnd = 12
        var steps = 0
        while (qEnd < queryDns.size && steps++ < 64) {
            val len = queryDns[qEnd].toInt() and 0xFF
            qEnd++
            if (len == 0) break
            if ((len and 0xC0) != 0 || qEnd + len > queryDns.size) return null
            qEnd += len
        }
        // Include QTYPE (2) + QCLASS (2) if present
        val questionEnd = (qEnd + 4).coerceAtMost(queryDns.size)
        val resp = ByteArray(questionEnd)
        System.arraycopy(queryDns, 0, resp, 0, questionEnd)

        // Flags: QR=1, Opcode=0, AA=0, TC=0, RD=copied; RA=1, Z=0, RCODE=3 (NXDOMAIN)
        val rdBit = queryDns[2].toInt() and 0x01
        resp[2] = (0x80 or rdBit).toByte()
        resp[3] = 0x83.toByte() // RA=1, RCODE=3
        // QDCOUNT = 1, ANCOUNT = 0, NSCOUNT = 0, ARCOUNT = 0
        resp[4] = 0
        resp[5] = 1
        resp[6] = 0
        resp[7] = 0
        resp[8] = 0
        resp[9] = 0
        resp[10] = 0
        resp[11] = 0
        return resp
    }

    fun buildUdpResponsePacket(
        requestPacket: ByteArray,
        parsed: ParsedDnsPacket,
        dnsResponsePayload: ByteArray
    ): ByteArray {
        val ipHeaderLen = if (parsed.isIpv6) 40 else 20
        val udpLen = 8 + dnsResponsePayload.size
        val totalLen = ipHeaderLen + udpLen
        val out = ByteArray(totalLen)

        if (parsed.isIpv6) {
            // IPv6 header (40 bytes)
            out[0] = 0x60.toByte()
            writeU16(out, 4, udpLen)
            out[6] = PROTO_UDP.toByte()
            out[7] = 64 // Hop limit
            // Swap src (8..23) <-> dst (24..39)
            System.arraycopy(requestPacket, 24, out, 8, 16)
            System.arraycopy(requestPacket, 8, out, 24, 16)
        } else {
            // IPv4 header (20 bytes)
            out[0] = 0x45.toByte()
            out[1] = 0
            writeU16(out, 2, totalLen)
            writeU16(out, 4, (requestPacket[4].toInt() shl 8) or (requestPacket[5].toInt() and 0xFF))
            out[6] = 0x40.toByte() // DF
            out[7] = 0
            out[8] = 64 // TTL
            out[9] = PROTO_UDP.toByte()
            // Swap src (12..15) <-> dst (16..19)
            System.arraycopy(requestPacket, 16, out, 12, 4)
            System.arraycopy(requestPacket, 12, out, 16, 4)
            writeU16(out, 10, computeIpChecksum(out, 0, 20))
        }

        // UDP header (8 bytes)
        writeU16(out, ipHeaderLen, parsed.dstPort)
        writeU16(out, ipHeaderLen + 2, parsed.srcPort)
        writeU16(out, ipHeaderLen + 4, udpLen)
        writeU16(out, ipHeaderLen + 6, 0)
        System.arraycopy(dnsResponsePayload, 0, out, ipHeaderLen + 8, dnsResponsePayload.size)

        val udpChecksum = computeTransportChecksum(
            packet = out,
            isIpv6 = parsed.isIpv6,
            protocol = PROTO_UDP,
            transportOffset = ipHeaderLen,
            transportLength = udpLen
        )
        val finalChecksum = if (parsed.isIpv6 && udpChecksum == 0) 0xFFFF else udpChecksum
        writeU16(out, ipHeaderLen + 6, finalChecksum)
        return out
    }

    /**
     * Immediately sends TCP RST+ACK for DoT (port 853) probes so Android Opportunistic Private DNS
     * falls back to standard DNS (UDP 53) in < 1ms without waiting for a TCP SYN timeout.
     */
    fun buildTcpRstAckResponse(
        requestPacket: ByteArray,
        parsed: ParsedDnsPacket
    ): ByteArray {
        val ipHeaderLen = if (parsed.isIpv6) 40 else 20
        val tcpLen = 20
        val totalLen = ipHeaderLen + tcpLen
        val out = ByteArray(totalLen)

        if (parsed.isIpv6) {
            out[0] = 0x60.toByte()
            writeU16(out, 4, tcpLen)
            out[6] = PROTO_TCP.toByte()
            out[7] = 64
            System.arraycopy(requestPacket, 24, out, 8, 16)
            System.arraycopy(requestPacket, 8, out, 24, 16)
        } else {
            out[0] = 0x45.toByte()
            writeU16(out, 2, totalLen)
            out[6] = 0x40.toByte()
            out[8] = 64
            out[9] = PROTO_TCP.toByte()
            System.arraycopy(requestPacket, 16, out, 12, 4)
            System.arraycopy(requestPacket, 12, out, 16, 4)
            writeU16(out, 10, computeIpChecksum(out, 0, 20))
        }

        val reqTcpOffset = parsed.ihl
        val clientSeq = readU32(requestPacket, reqTcpOffset + 4)

        writeU16(out, ipHeaderLen, parsed.dstPort)
        writeU16(out, ipHeaderLen + 2, parsed.srcPort)
        writeU32(out, ipHeaderLen + 4, 0L) // SEQ = 0
        writeU32(out, ipHeaderLen + 8, (clientSeq + 1L) and 0xFFFF_FFFFL) // ACK = seq + 1
        out[ipHeaderLen + 12] = 0x50.toByte() // Data offset = 5 words (20 bytes)
        out[ipHeaderLen + 13] = 0x14.toByte() // RST (0x04) | ACK (0x10)
        writeU16(out, ipHeaderLen + 14, 0) // Window = 0

        val tcpChecksum = computeTransportChecksum(
            packet = out,
            isIpv6 = parsed.isIpv6,
            protocol = PROTO_TCP,
            transportOffset = ipHeaderLen,
            transportLength = tcpLen
        )
        writeU16(out, ipHeaderLen + 16, tcpChecksum)
        return out
    }

    private fun computeIpChecksum(buf: ByteArray, offset: Int, len: Int): Int {
        var sum = 0L
        var i = offset
        while (i < offset + len) {
            if (i != offset + 10) {
                sum += ((buf[i].toInt() and 0xFF) shl 8) or (buf[i + 1].toInt() and 0xFF)
            }
            i += 2
        }
        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun computeTransportChecksum(
        packet: ByteArray,
        isIpv6: Boolean,
        protocol: Int,
        transportOffset: Int,
        transportLength: Int
    ): Int {
        var sum = 0L

        if (isIpv6) {
            // src (8..23) + dst (24..39)
            for (i in 8 until 40 step 2) {
                sum += ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            }
            sum += (transportLength ushr 16) and 0xFFFF
            sum += transportLength and 0xFFFF
            sum += protocol
        } else {
            // src (12..15) + dst (16..19)
            for (i in 12 until 20 step 2) {
                sum += ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            }
            sum += protocol
            sum += transportLength
        }

        var i = transportOffset
        val end = transportOffset + transportLength
        while (i + 1 < end) {
            sum += ((packet[i].toInt() and 0xFF) shl 8) or (packet[i + 1].toInt() and 0xFF)
            i += 2
        }
        if (i < end) {
            sum += (packet[i].toInt() and 0xFF) shl 8
        }

        while ((sum ushr 16) != 0L) {
            sum = (sum and 0xFFFFL) + (sum ushr 16)
        }
        return (sum.inv() and 0xFFFFL).toInt()
    }

    private fun readU16(buf: ByteArray, offset: Int): Int {
        return ((buf[offset].toInt() and 0xFF) shl 8) or (buf[offset + 1].toInt() and 0xFF)
    }

    private fun readU32(buf: ByteArray, offset: Int): Long {
        return ((buf[offset].toLong() and 0xFFL) shl 24) or
            ((buf[offset + 1].toLong() and 0xFFL) shl 16) or
            ((buf[offset + 2].toLong() and 0xFFL) shl 8) or
            (buf[offset + 3].toLong() and 0xFFL)
    }

    private fun writeU16(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 1] = (value and 0xFF).toByte()
    }

    private fun writeU32(buf: ByteArray, offset: Int, value: Long) {
        buf[offset] = ((value ushr 24) and 0xFF).toByte()
        buf[offset + 1] = ((value ushr 16) and 0xFF).toByte()
        buf[offset + 2] = ((value ushr 8) and 0xFF).toByte()
        buf[offset + 3] = (value and 0xFF).toByte()
    }
}
