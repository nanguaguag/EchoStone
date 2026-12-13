package com.melonhu.echovault.ui

import kotlin.math.min

/**
 * Minimal pure-Kotlin QR Code generator (ISO/IEC 18004, Byte mode, ECC Level L, Versions 1..10)
 * for offline BIP-39 recovery phrase display without adding external library bloat.
 */
internal object OfflineQrMatrix {
    private data class VersionSpec(val version: Int, val size: Int, val dataCodewords: Int, val ecPerBlock: Int, val blocks: Int)

    // ISO/IEC 18004 Table 9 — ECC Level L capacities (up to 271 bytes, easily covering 24 BIP-39 English words ~170B).
    private val specs = listOf(
        VersionSpec(1, 21, 19, 7, 1),
        VersionSpec(2, 25, 34, 10, 1),
        VersionSpec(3, 29, 55, 15, 1),
        VersionSpec(4, 33, 80, 20, 1),
        VersionSpec(5, 37, 108, 26, 1),
        VersionSpec(6, 41, 136, 18, 2),
        VersionSpec(7, 45, 156, 20, 2),
        VersionSpec(8, 49, 194, 24, 2),
        VersionSpec(9, 53, 232, 30, 2),
        VersionSpec(10, 57, 274, 18, 4)
    )

    private val alignmentCenters = arrayOf(
        intArrayOf(),
        intArrayOf(6, 18),
        intArrayOf(6, 22),
        intArrayOf(6, 26),
        intArrayOf(6, 30),
        intArrayOf(6, 34),
        intArrayOf(6, 22, 38),
        intArrayOf(6, 24, 42),
        intArrayOf(6, 26, 46),
        intArrayOf(6, 28, 50)
    )

    private val gfExp = IntArray(512)
    private val gfLog = IntArray(256)

    init {
        var x = 1
        for (i in 0 until 255) {
            gfExp[i] = x
            gfLog[x] = i
            x = x shl 1
            if (x and 0x100 != 0) x = x xor 0x11D
        }
        for (i in 255 until 512) gfExp[i] = gfExp[i - 255]
    }

    private fun gfMul(a: Int, b: Int): Int = if (a == 0 || b == 0) 0 else gfExp[gfLog[a] + gfLog[b]]

    private fun rsGenerator(degree: Int): IntArray {
        var poly = intArrayOf(1)
        for (i in 0 until degree) {
            val next = IntArray(poly.size + 1)
            val factor = gfExp[i]
            for (j in poly.indices) {
                next[j] = next[j] xor poly[j]
                next[j + 1] = next[j + 1] xor gfMul(poly[j], factor)
            }
            poly = next
        }
        return poly
    }

    private fun rsCompute(data: ByteArray, offset: Int, length: Int, ecLen: Int): ByteArray {
        val gen = rsGenerator(ecLen)
        val rem = IntArray(ecLen)
        for (i in 0 until length) {
            val factor = (data[offset + i].toInt() and 0xFF) xor rem[0]
            System.arraycopy(rem, 1, rem, 0, ecLen - 1)
            rem[ecLen - 1] = 0
            for (j in 0 until ecLen) {
                rem[j] = rem[j] xor gfMul(gen[j + 1], factor)
            }
        }
        return ByteArray(ecLen) { rem[it].toByte() }
    }

    fun encode(text: String): Array<BooleanArray> {
        val payload = text.toByteArray(Charsets.UTF_8)
        require(payload.isNotEmpty() && payload.size <= 270) { "QR payload out of supported range" }
        val spec = specs.first { spec ->
            val lenBits = if (spec.version <= 9) 8 else 16
            4 + lenBits + payload.size * 8 <= spec.dataCodewords * 8
        }
        val bits = ArrayList<Int>(spec.dataCodewords * 8)
        fun pushBits(value: Int, count: Int) {
            for (i in count - 1 downTo 0) bits.add((value ushr i) and 1)
        }
        pushBits(0b0100, 4) // Byte mode
        pushBits(payload.size, if (spec.version <= 9) 8 else 16)
        for (b in payload) pushBits(b.toInt() and 0xFF, 8)
        val totalDataBits = spec.dataCodewords * 8
        pushBits(0, min(4, totalDataBits - bits.size))
        while (bits.size % 8 != 0) bits.add(0)
        var padIdx = 0
        while (bits.size < totalDataBits) {
            pushBits(if (padIdx++ % 2 == 0) 0xEC else 0x11, 8)
        }
        val dataBytes = ByteArray(spec.dataCodewords) { idx ->
            var v = 0
            for (b in 0 until 8) v = (v shl 1) or bits[idx * 8 + b]
            v.toByte()
        }

        // Split into RS blocks and interleave.
        val shortBlocks = spec.blocks - (spec.dataCodewords % spec.blocks)
        val shortLen = spec.dataCodewords / spec.blocks
        val dataBlocks = ArrayList<ByteArray>(spec.blocks)
        val ecBlocks = ArrayList<ByteArray>(spec.blocks)
        var pos = 0
        for (b in 0 until spec.blocks) {
            val len = shortLen + if (b >= shortBlocks) 1 else 0
            val block = dataBytes.copyOfRange(pos, pos + len)
            dataBlocks.add(block)
            ecBlocks.add(rsCompute(block, 0, len, spec.ecPerBlock))
            pos += len
        }
        val maxDataLen = shortLen + if (shortBlocks < spec.blocks) 1 else 0
        val stream = ArrayList<Byte>(spec.dataCodewords + spec.blocks * spec.ecPerBlock)
        for (i in 0 until maxDataLen) {
            for (block in dataBlocks) if (i < block.size) stream.add(block[i])
        }
        for (i in 0 until spec.ecPerBlock) {
            for (ec in ecBlocks) stream.add(ec[i])
        }

        val n = spec.size
        val modules = Array(n) { BooleanArray(n) }
        val isFunction = Array(n) { BooleanArray(n) }

        fun setFunc(r: Int, c: Int, dark: Boolean) {
            modules[r][c] = dark
            isFunction[r][c] = true
        }

        fun drawFinder(top: Int, left: Int) {
            for (dr in -1..7) for (dc in -1..7) {
                val r = top + dr
                val c = left + dc
                if (r !in 0 until n || c !in 0 until n) continue
                val dark = dr in 0..6 && dc in 0..6 &&
                    (dr == 0 || dr == 6 || dc == 0 || dc == 6 || (dr in 2..4 && dc in 2..4))
                setFunc(r, c, dark)
            }
        }
        drawFinder(0, 0)
        drawFinder(0, n - 7)
        drawFinder(n - 7, 0)

        for (i in 8 until n - 8) {
            setFunc(6, i, i % 2 == 0)
            setFunc(i, 6, i % 2 == 0)
        }
        val centers = alignmentCenters[spec.version - 1]
        for (rCenter in centers) for (cCenter in centers) {
            if (isFunction[rCenter][cCenter]) continue
            for (dr in -2..2) for (dc in -2..2) {
                val dark = maxOf(kotlin.math.abs(dr), kotlin.math.abs(dc)) != 1
                setFunc(rCenter + dr, cCenter + dc, dark)
            }
        }
        // Reserve format info + dark module.
        for (i in 0..8) {
            if (i != 6) {
                setFunc(8, i, false)
                setFunc(i, 8, false)
            }
        }
        for (i in 0..7) {
            setFunc(8, n - 1 - i, false)
            setFunc(n - 1 - i, 8, false)
        }
        setFunc(n - 8, 8, true)

        // Reserve version info for Version >= 7.
        if (spec.version >= 7) {
            var rem = spec.version
            repeat(12) { rem = (rem shl 1) xor ((rem ushr 11) * 0x1F25) }
            val vBits = (spec.version shl 12) or rem
            for (i in 0 until 18) {
                val dark = ((vBits ushr i) and 1) != 0
                val a = n - 11 + (i % 3)
                val b = i / 3
                setFunc(a, b, dark)
                setFunc(b, a, dark)
            }
        }

        // Place data bits with mask pattern 0 ((r + c) % 2 == 0).
        var bitIndex = 0
        val totalBits = stream.size * 8
        var upward = true
        var col = n - 1
        while (col > 0) {
            if (col == 6) col--
            for (step in 0 until n) {
                val r = if (upward) n - 1 - step else step
                for (dx in 0..1) {
                    val c = col - dx
                    if (!isFunction[r][c]) {
                        val bit = if (bitIndex < totalBits) {
                            ((stream[bitIndex / 8].toInt() ushr (7 - (bitIndex % 8))) and 1) != 0
                        } else false
                        bitIndex++
                        val masked = if ((r + c) % 2 == 0) !bit else bit
                        modules[r][c] = masked
                    }
                }
            }
            upward = !upward
            col -= 2
        }

        // Write format information for ECC Level L (01) + Mask 0 (000) -> 0b01000 = 8.
        val formatData = 0b01000
        var rem = formatData
        repeat(10) { rem = (rem shl 1) xor ((rem ushr 9) * 0x537) }
        val fBits = ((formatData shl 10) or rem) xor 0x5412
        for (i in 0..5) setFunc(8, i, ((fBits ushr (14 - i)) and 1) != 0)
        setFunc(8, 7, ((fBits ushr 8) and 1) != 0)
        setFunc(8, 8, ((fBits ushr 7) and 1) != 0)
        setFunc(7, 8, ((fBits ushr 6) and 1) != 0)
        for (i in 9..14) setFunc(14 - i, 8, ((fBits ushr (14 - i)) and 1) != 0)
        for (i in 0..7) setFunc(8, n - 1 - i, ((fBits ushr i) and 1) != 0)
        for (i in 0..6) setFunc(n - 1 - i, 8, ((fBits ushr (14 - i)) and 1) != 0)

        return modules
    }
}
