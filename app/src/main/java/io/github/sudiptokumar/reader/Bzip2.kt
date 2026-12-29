package io.github.sudiptokumar.reader

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * bzip2 decompression, written for Reader from the format's public description.
 *
 * The platform has no bzip2 reader, and the libraries that do are either GPL or
 * carry a native half. This is the whole of what a .tar.bz2 and a bzip2-packed
 * 7z folder need: the block Huffman code, the move-to-front list, the inverse
 * Burrows-Wheeler transform and the run-length layer over it. The randomised
 * blocks bzip2 0.1 wrote in the nineties are refused rather than guessed at;
 * nothing has written one since. Concatenated streams, as pbzip2 makes, are
 * read as one.
 */
internal class Bzip2InputStream(private val source: InputStream) : InputStream() {

    private var buffer = ByteArray(0)
    private var at = 0
    private var ended = false
    private var started = false

    /** Bits not yet used, in the low [bitCount] bits of [bitBuffer], read MSB first. */
    private var bitBuffer = 0
    private var bitCount = 0
    private var sourceEnded = false

    override fun read(): Int {
        if (!fill()) return -1
        return buffer[at++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        if (!fill()) return -1
        val n = minOf(len, buffer.size - at)
        System.arraycopy(buffer, at, b, off, n)
        at += n
        return n
    }

    override fun close() = source.close()

    /** Makes sure [buffer] holds unread bytes, decoding a block if it does not. */
    private fun fill(): Boolean {
        while (at >= buffer.size) {
            if (ended) return false
            buffer = nextBlock() ?: run {
                ended = true
                return false
            }
            at = 0
        }
        return true
    }

    private fun nextByte(): Int {
        val b = source.read()
        if (b < 0) sourceEnded = true
        return b
    }

    private fun bits(count: Int): Int {
        var value = 0
        var wanted = count
        while (wanted > 0) {
            if (bitCount == 0) {
                val b = nextByte()
                if (b < 0) throw IOException("bzip2 stream ends early")
                bitBuffer = b
                bitCount = 8
            }
            val take = minOf(wanted, bitCount)
            value = (value shl take) or
                ((bitBuffer ushr (bitCount - take)) and ((1 shl take) - 1))
            bitCount -= take
            wanted -= take
        }
        return value
    }

    /**
     * One decoded block, or null at the end of the last stream. An empty block
     * answers an empty array and [fill] asks again.
     */
    private fun nextBlock(): ByteArray? {
        if (!started) {
            started = true
            readStreamHeader()
        }
        while (true) {
            val magic = (bits(24).toLong() shl 24) or bits(24).toLong()
            when (magic) {
                END_MAGIC -> {
                    bits(32) // combined CRC; the block CRCs below are the check that matters
                    // A following stream starts on the next byte boundary.
                    bitCount = 0
                    val first = nextByte()
                    if (first < 0) return null
                    readStreamHeader(first)
                }
                BLOCK_MAGIC -> return decodeBlock()
                else -> throw IOException("not a bzip2 block")
            }
        }
    }

    private fun readStreamHeader() {
        val first = nextByte()
        if (first < 0) throw IOException("empty bzip2 stream")
        readStreamHeader(first)
    }

    private fun readStreamHeader(first: Int) {
        val rest = IntArray(3) { nextByte() }
        if (first != 'B'.code || rest[0] != 'Z'.code || rest[1] != 'h'.code ||
            rest[2] !in '1'.code..'9'.code
        ) {
            throw IOException("not a bzip2 stream")
        }
        bitCount = 0
    }

    private fun decodeBlock(): ByteArray {
        val blockCrc = bits(32)
        if (bits(1) != 0) throw IOException("randomised bzip2 blocks are not read")
        val origPtr = bits(24)

        val usedGroups = BooleanArray(16) { bits(1) != 0 }
        val used = ArrayList<Int>()
        for (group in 0 until 16) {
            if (!usedGroups[group]) continue
            for (i in 0 until 16) if (bits(1) != 0) used += group * 16 + i
        }
        if (used.isEmpty()) throw IOException("bzip2 block uses no symbols")
        val alphaSize = used.size + 2
        val nGroups = bits(3)
        if (nGroups !in 2..6) throw IOException("bad bzip2 group count")
        val nSelectors = bits(15)
        if (nSelectors == 0) throw IOException("bzip2 block has no selectors")
        val selectors = IntArray(nSelectors)
        val groupOrder = (0 until nGroups).toMutableList()
        for (i in 0 until nSelectors) {
            var j = 0
            while (bits(1) != 0) {
                j++
                if (j >= nGroups) throw IOException("bad bzip2 selector")
            }
            val group = groupOrder.removeAt(j)
            groupOrder.add(0, group)
            selectors[i] = group
        }

        val tables = Array(nGroups) { decodeTable(alphaSize) }

        // The Huffman symbols: 0 and 1 are run lengths of the front symbol,
        // 2..used.size are move-to-front indexes, used.size + 1 ends the block.
        val front = used.toMutableList()
        val lastColumn = ByteArrayOutputStream()
        var selector = 0
        var inGroup = 0
        var table = tables[selectors[0]]
        var run = 0
        var runWeight = 1
        while (true) {
            if (inGroup == 50) {
                inGroup = 0
                selector++
                if (selector >= nSelectors) throw IOException("bzip2 block overruns its selectors")
                table = tables[selectors[selector]]
            }
            inGroup++
            val symbol = table.decode()
            when {
                symbol <= 1 -> {
                    if (run == 0) runWeight = 1
                    run += (symbol + 1) * runWeight
                    runWeight *= 2
                    if (run > MAX_BLOCK_SYMBOLS) throw IOException("bzip2 block is too large")
                }
                else -> {
                    if (run > 0) {
                        repeat(run) { lastColumn.write(front[0]) }
                        run = 0
                    }
                    if (symbol == used.size + 1) break
                    val index = symbol - 1
                    if (index !in front.indices) throw IOException("bad bzip2 symbol")
                    val byte = front.removeAt(index)
                    front.add(0, byte)
                    lastColumn.write(byte)
                }
            }
            if (lastColumn.size() > MAX_BLOCK_SYMBOLS) throw IOException("bzip2 block is too large")
        }
        if (run > 0) repeat(run) { lastColumn.write(front[0]) }

        val column = lastColumn.toByteArray()
        if (origPtr !in column.indices && column.isNotEmpty()) {
            throw IOException("bad bzip2 block pointer")
        }
        val out = inverseBwtAndRle(column, origPtr)
        if (bzipCrc(out) != blockCrc) throw IOException("bzip2 block checksum does not match")
        return out
    }

    /** A canonical Huffman table, decoded a bit at a time from this stream. */
    private inner class Table(private val lengths: IntArray) {
        private val maxLength = lengths.max()
        private val symbolsByCode = HashMap<Int, Int>()

        init {
            val counts = IntArray(maxLength + 1)
            lengths.forEach { counts[it]++ }
            val nextCode = IntArray(maxLength + 1)
            var code = 0
            for (length in 1..maxLength) {
                code = (code + counts[length - 1]) shl 1
                nextCode[length] = code
            }
            lengths.forEachIndexed { symbol, length ->
                if (length > 0) symbolsByCode[(length shl 24) or nextCode[length]++] = symbol
            }
        }

        fun decode(): Int {
            var code = 0
            for (length in 1..maxLength) {
                code = (code shl 1) or bits(1)
                symbolsByCode[(length shl 24) or code]?.let { return it }
            }
            throw IOException("bad bzip2 Huffman code")
        }
    }

    private fun decodeTable(alphaSize: Int): Table {
        val lengths = IntArray(alphaSize)
        var current = bits(5)
        for (i in 0 until alphaSize) {
            while (bits(1) != 0) {
                current += if (bits(1) != 0) -1 else 1
                if (current !in 1..20) throw IOException("bad bzip2 code length")
            }
            lengths[i] = current
        }
        return Table(lengths)
    }

    private fun inverseBwtAndRle(column: ByteArray, origPtr: Int): ByteArray {
        if (column.isEmpty()) return column
        val counts = IntArray(256)
        column.forEach { counts[it.toInt() and 0xFF]++ }
        val starts = IntArray(256)
        var sum = 0
        for (i in 0 until 256) {
            starts[i] = sum
            sum += counts[i]
        }
        val next = IntArray(column.size)
        val seen = IntArray(256)
        for (i in column.indices) {
            val c = column[i].toInt() and 0xFF
            next[starts[c] + seen[c]++] = i
        }
        val out = ByteArrayOutputStream(column.size)
        var index = origPtr
        var runByte = -1
        var runLength = 0
        var i = 0
        while (i < column.size) {
            index = next[index]
            val byte = column[index].toInt() and 0xFF
            i++
            if (byte == runByte && runLength < 4) {
                runLength++
                out.write(byte)
                if (runLength == 4) {
                    // The next symbol is a count of further copies, not data.
                    if (i >= column.size) throw IOException("bzip2 run ends early")
                    index = next[index]
                    val extra = column[index].toInt() and 0xFF
                    i++
                    repeat(extra) { out.write(byte) }
                    runByte = -1
                    runLength = 0
                }
            } else {
                runByte = byte
                runLength = 1
                out.write(byte)
            }
        }
        return out.toByteArray()
    }

    private companion object {
        const val BLOCK_MAGIC = 0x314159265359L
        const val END_MAGIC = 0x177245385090L

        /** A 900k block holds at most this many symbols; a run claiming more is damage. */
        const val MAX_BLOCK_SYMBOLS = 900_000

        private val CRC_TABLE = IntArray(256) { i ->
            var crc = i shl 24
            repeat(8) {
                crc = if (crc < 0) (crc shl 1) xor 0x04C11DB7 else crc shl 1
            }
            crc
        }

        /** bzip2's CRC: the usual polynomial, not reflected, no final complement. */
        fun bzipCrc(bytes: ByteArray): Int {
            var crc = -1
            for (byte in bytes) {
                crc = (crc shl 8) xor CRC_TABLE[((crc ushr 24) xor byte.toInt()) and 0xFF]
            }
            return crc.inv()
        }
    }
}
