package dev.nezha.nook.importer

/**
 * Firefox "mozLz4" container: magic "mozLz40\0", 4-byte little-endian decompressed size, then one raw LZ4 block.
 * The block decoder is the plain LZ4 block format (token, literals, 2-byte offset, match), no frame headers.
 */
fun decodeMozLz4(bytes: ByteArray): ByteArray {
    val magic = "mozLz40\u0000".toByteArray(Charsets.ISO_8859_1)
    require(bytes.size >= 12 && bytes.copyOfRange(0, 8).contentEquals(magic)) { "Not a mozLz4 file" }
    val size = (bytes[8].toInt() and 0xFF) or ((bytes[9].toInt() and 0xFF) shl 8) or
        ((bytes[10].toInt() and 0xFF) shl 16) or ((bytes[11].toInt() and 0xFF) shl 24)
    require(size in 0..(256 shl 20)) { "Implausible size $size" }
    return lz4Block(bytes, 12, size)
}

private fun lz4Block(src: ByteArray, start: Int, outSize: Int): ByteArray {
    val out = ByteArray(outSize)
    var s = start
    var o = 0
    fun len(base: Int): Int {
        var n = base
        if (n == 15) while (true) { val b = src[s++].toInt() and 0xFF; n += b; if (b != 255) break }
        return n
    }
    while (s < src.size) {
        val token = src[s++].toInt() and 0xFF
        val lit = len(token ushr 4)
        System.arraycopy(src, s, out, o, lit)
        s += lit; o += lit
        if (s >= src.size) break // last sequence has literals only
        val offset = (src[s].toInt() and 0xFF) or ((src[s + 1].toInt() and 0xFF) shl 8)
        s += 2
        require(offset in 1..o) { "Corrupt LZ4 data" }
        val match = len(token and 0x0F) + 4
        for (i in 0 until match) { out[o] = out[o - offset]; o++ } // byte-wise: matches may overlap
    }
    require(o == outSize) { "Decompressed $o bytes, expected $outSize" }
    return out
}
