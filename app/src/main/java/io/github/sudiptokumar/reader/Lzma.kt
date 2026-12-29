package io.github.sudiptokumar.reader

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.CRC32
import java.util.zip.ZipException

/**
 * LZMA, LZMA2 and xz, decoded by Reader's own code from the formats' public
 * descriptions, with the Delta and x86 BCJ filters xz and 7z wrap around
 * them. 7z folders and .tar.xz both come through here.
 */

/** A byte reader over a stream, counting what it took, with an optional end. */
internal class ByteSource(private val input: InputStream) {
    private val buffer = ByteArray(64 * 1024)
    private var at = 0
    private var filled = 0
    private var ended = false

    /** Bytes handed out so far. */
    var taken = 0L
        private set

    /** Where handing out stops, in [taken] terms, or -1 for no end. */
    var limit = -1L

    private var pushedBack = -1

    fun readByte(): Int {
        if (limit >= 0 && taken >= limit) return 0
        val value = nextByte()
        if (value >= 0) taken++
        return value
    }

    /** The next byte without taking it, or -1 at the end. */
    fun peekByte(): Int {
        if (pushedBack < 0) pushedBack = nextByte()
        return pushedBack
    }

    private fun nextByte(): Int {
        if (pushedBack >= 0) {
            val value = pushedBack
            pushedBack = -1
            return value
        }
        if (at >= filled) {
            if (ended) return -1
            filled = input.read(buffer)
            at = 0
            if (filled < 0) {
                ended = true
                filled = 0
                return -1
            }
        }
        return buffer[at++].toInt() and 0xFF
    }

    fun readFully(count: Int): ByteArray {
        val out = ByteArray(count)
        for (i in 0 until count) {
            val value = readByte()
            if (value < 0) throw EOFException("archive ends early")
            out[i] = value.toByte()
        }
        return out
    }

    fun skipTo(position: Long) {
        while (taken < position) {
            if (readByte() < 0) throw EOFException("archive ends early")
        }
    }

    fun close() = input.close()
}

/** A [ByteSource] as a stream, optionally stopping after [count] bytes. */
internal class ByteSourceInputStream(
    private val source: ByteSource,
    private val count: Long = -1,
) : InputStream() {
    private var left = count

    override fun read(): Int {
        if (left == 0L) return -1
        val value = source.readByte()
        if (value >= 0 && left > 0) left--
        return value
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        val first = read()
        if (first < 0) return -1
        bytes[offset] = first.toByte()
        var done = 1
        while (done < length) {
            val value = read()
            if (value < 0) break
            bytes[offset + done] = value.toByte()
            done++
        }
        return done
    }
}

/** A stream that stops after [count] bytes however much is under it. */
internal class LimitedCountInputStream(
    private val input: InputStream,
    private val count: Long,
) : InputStream() {
    private var left = count

    override fun read(): Int {
        if (left <= 0) return -1
        val value = input.read()
        if (value >= 0) left--
        return value
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (left <= 0) return -1
        val read = input.read(bytes, offset, minOf(length.toLong(), left).toInt())
        if (read > 0) left -= read
        return read
    }

    override fun close() = input.close()
}

private const val MAX_DICTIONARY = 64 * 1024 * 1024

/** LZMA's range coder, reading from a [ByteSource]. */
private class RangeDecoder(private val source: ByteSource) {
    private var range = 0xFFFFFFFFL
    private var code = 0L

    init {
        repeat(5) { code = (code shl 8) or next() }
    }

    private fun next(): Long {
        val value = source.readByte()
        return if (value < 0) 0 else value.toLong()
    }

    private fun normalize() {
        if (range < 0x01000000L) {
            range = (range shl 8) and 0xFFFFFFFFL
            code = ((code shl 8) or next()) and 0xFFFFFFFFL
        }
    }

    fun bit(probs: IntArray, index: Int): Int {
        var prob = probs[index]
        val bound = (range ushr 11) * prob
        val bit: Int
        if (code < bound) {
            range = bound
            prob += (2048 - prob) ushr 5
            bit = 0
        } else {
            code -= bound
            range -= bound
            prob -= prob ushr 5
            bit = 1
        }
        probs[index] = prob
        normalize()
        return bit
    }

    fun directBits(count: Int): Long {
        var value = 0L
        repeat(count) {
            range = range ushr 1
            value = value shl 1
            if (code >= range) {
                code -= range
                value = value or 1
            }
            normalize()
        }
        return value
    }
}

private fun probs(count: Int) = IntArray(count) { 1024 }

private fun bitTree(rd: RangeDecoder, probs: IntArray, offset: Int, bits: Int): Int {
    var model = 1
    repeat(bits) { model = (model shl 1) or rd.bit(probs, offset + model) }
    return model - (1 shl bits)
}

private fun reverseBitTree(rd: RangeDecoder, probs: IntArray, offset: Int, bits: Int): Int {
    var model = 1
    var value = 0
    for (i in 0 until bits) {
        val bit = rd.bit(probs, offset + model)
        model = (model shl 1) or bit
        value = value or (bit shl i)
    }
    return value
}

/**
 * One LZMA stream's state: probabilities, the dictionary, and the queue of
 * decoded bytes waiting to be read. A chunk of an LZMA2 stream is decoded by
 * [decodeChunk] with its own range coder; the state carries over as the
 * chunk's reset level says.
 */
internal class LzmaCore(dictSize: Long) {
    var lc = 3
    var lp = 0
    var pb = 2

    private val dictionary = ByteArray(minOf(maxOf(dictSize, 4096), MAX_DICTIONARY.toLong()).toInt())
    private var dictAt = 0
    var produced = 0L
        private set
    private var prevByte = 0
    private var state = 0
    private val reps = LongArray(4)
    private var afterMatch = false

    private var isMatch = probs(0)
    private var isRep = probs(0)
    private var isRepG0 = probs(0)
    private var isRepG1 = probs(0)
    private var isRepG2 = probs(0)
    private var isRepLong = probs(0)
    private var posSlot = probs(0)
    private var specPos = probs(0)
    private var align = probs(0)
    private var literal = probs(0)

    private class LengthCoder {
        val choice = probs(1)
        val choice2 = probs(1)
        val low = probs(64)
        val mid = probs(64)
        val high = probs(256)
    }

    private var lenCoder = LengthCoder()
    private var repLenCoder = LengthCoder()

    val queue = ByteArrayOutputStream()

    init {
        resetState()
    }

    fun setProps(props: ByteArray) {
        if (props.isEmpty()) throw ZipException("bad LZMA properties")
        setPropsByte(props[0].toInt() and 0xFF)
    }

    fun setPropsByte(value: Int) {
        if (value > 224) throw ZipException("bad LZMA properties")
        lc = value % 9
        val rest = value / 9
        lp = rest % 5
        pb = rest / 5
        if (lc + lp > 4) throw ZipException("bad LZMA properties")
    }

    fun resetState() {
        state = 0
        reps.fill(0)
        afterMatch = false
        val posStates = 1 shl pb
        isMatch = probs(12 * posStates)
        isRep = probs(12)
        isRepG0 = probs(12)
        isRepG1 = probs(12)
        isRepG2 = probs(12)
        isRepLong = probs(12 * posStates)
        posSlot = probs(4 * 64)
        specPos = probs(114)
        align = probs(16)
        lenCoder = LengthCoder()
        repLenCoder = LengthCoder()
        literal = probs(0x300 * (1 shl (lc + lp)))
    }

    fun resetDictionary() {
        dictAt = 0
        produced = 0
        prevByte = 0
        afterMatch = false
    }

    /** A byte written straight into the dictionary, as an LZMA2 stored chunk does. */
    fun emitStored(value: Int) = emit(value)

    private fun emit(value: Int) {
        queue.write(value)
        dictionary[dictAt] = value.toByte()
        dictAt = (dictAt + 1) % dictionary.size
        prevByte = value
        produced++
    }

    private fun dictByte(distance: Long): Int {
        if (distance >= produced || distance >= dictionary.size) {
            throw ZipException("LZMA distance reaches before the start")
        }
        val at = (dictAt - 1 - distance.toInt()).mod(dictionary.size)
        return dictionary[at].toInt() and 0xFF
    }

    private fun decodeLength(rd: RangeDecoder, coder: LengthCoder, posState: Int): Int {
        if (rd.bit(coder.choice, 0) == 0) return bitTree(rd, coder.low, posState * 8, 3)
        if (rd.bit(coder.choice2, 0) == 0) return 8 + bitTree(rd, coder.mid, posState * 8, 3)
        return 16 + bitTree(rd, coder.high, 0, 8)
    }

    /**
     * Decodes from [source] until [count] more bytes are out, or the end
     * marker where [count] is negative. Answers whether the end marker was
     * met.
     */
    fun decodeChunk(source: ByteSource, count: Long): Boolean {
        val rd = RangeDecoder(source)
        val posMask = (1 shl pb) - 1
        val litMask = (1 shl lp) - 1
        var made = 0L
        while (count < 0 || made < count) {
            val posState = (produced and posMask.toLong()).toInt()
            val statePos = (state shl pb) + posState
            if (rd.bit(isMatch, statePos) == 0) {
                val litState = (((produced and litMask.toLong()).toInt()) shl lc) +
                    if (lc == 0) 0 else prevByte ushr (8 - lc)
                val base = litState * 0x300
                var symbol: Int
                if (afterMatch) {
                    var matchByte = dictByte(reps[0])
                    symbol = 1
                    while (true) {
                        val matchBit = (matchByte ushr 7) and 1
                        matchByte = (matchByte shl 1) and 0xFF
                        val bit = rd.bit(literal, base + 0x100 + (matchBit shl 8) + symbol)
                        symbol = (symbol shl 1) or bit
                        if (matchBit != bit || symbol >= 0x100) break
                    }
                    while (symbol < 0x100) {
                        symbol = (symbol shl 1) or rd.bit(literal, base + symbol)
                    }
                } else {
                    symbol = 1
                    while (symbol < 0x100) {
                        symbol = (symbol shl 1) or rd.bit(literal, base + symbol)
                    }
                }
                emit(symbol and 0xFF)
                made++
                afterMatch = false
                state = when {
                    state < 4 -> 0
                    state < 10 -> state - 3
                    else -> state - 6
                }
                continue
            }
            var length: Int
            if (rd.bit(isRep, state) == 1) {
                if (produced == 0L) throw ZipException("LZMA repeat at the start")
                if (rd.bit(isRepG0, state) == 0) {
                    if (rd.bit(isRepLong, statePos) == 0) {
                        state = if (state < 7) 9 else 11
                        emit(dictByte(reps[0]))
                        made++
                        afterMatch = true
                        continue
                    }
                } else {
                    val distance: Long
                    if (rd.bit(isRepG1, state) == 0) {
                        distance = reps[1]
                    } else {
                        if (rd.bit(isRepG2, state) == 0) {
                            distance = reps[2]
                        } else {
                            distance = reps[3]
                            reps[3] = reps[2]
                        }
                        reps[2] = reps[1]
                    }
                    reps[1] = reps[0]
                    reps[0] = distance
                }
                length = decodeLength(rd, repLenCoder, posState)
                state = if (state < 7) 8 else 11
            } else {
                reps[3] = reps[2]
                reps[2] = reps[1]
                reps[1] = reps[0]
                length = decodeLength(rd, lenCoder, posState)
                state = if (state < 7) 7 else 10
                val slot = bitTree(rd, posSlot, minOf(length, 3) * 64, 6)
                var distance: Long
                if (slot < 4) {
                    distance = slot.toLong()
                } else {
                    val direct = (slot ushr 1) - 1
                    distance = (2L or (slot and 1).toLong()) shl direct
                    if (slot < 14) {
                        distance += reverseBitTree(
                            rd, specPos, (distance - slot - 1).toInt(), direct,
                        )
                    } else {
                        distance += rd.directBits(direct - 4) shl 4
                        distance += reverseBitTree(rd, align, 0, 4)
                    }
                }
                reps[0] = distance
                if (distance == 0xFFFFFFFFL) return true
            }
            length += 2
            val distance = reps[0]
            var copied = 0
            while (copied < length && (count < 0 || made < count)) {
                emit(dictByte(distance))
                made++
                copied++
            }
            afterMatch = true
        }
        return false
    }

    fun truncateQueue(count: Int) {
        val bytes = queue.toByteArray()
        queue.reset()
        if (count > 0) queue.write(bytes, 0, minOf(count, bytes.size))
    }
}

/** Raw LZMA with its five property bytes, as a 7z folder carries it. */
internal class LzmaInputStream(
    input: InputStream,
    props: ByteArray,
    private val unpackSize: Long,
) : InputStream() {
    private val source = ByteSource(input)
    private val core: LzmaCore
    private var queue = ByteArray(0)
    private var at = 0
    private var done = false
    private var left = unpackSize

    init {
        if (props.size < 5) throw ZipException("bad LZMA properties")
        val dictSize = (props[1].toLong() and 0xFF) or
            ((props[2].toLong() and 0xFF) shl 8) or
            ((props[3].toLong() and 0xFF) shl 16) or
            ((props[4].toLong() and 0xFF) shl 24)
        core = LzmaCore(dictSize)
        core.setProps(props)
        core.resetState()
    }

    private fun fill(): Boolean {
        if (at < queue.size) return true
        if (done) return false
        if (left == 0L) {
            done = true
            return false
        }
        val want = if (left < 0) 64 * 1024L else minOf(left, 64 * 1024L)
        val ended = core.decodeChunk(source, want)
        queue = core.queue.toByteArray()
        core.queue.reset()
        at = 0
        if (left > 0) left -= queue.size
        if (ended || queue.isEmpty()) done = true
        return queue.isNotEmpty()
    }

    override fun read(): Int {
        if (!fill()) return -1
        return queue[at++].toInt() and 0xFF
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!fill()) return -1
        val count = minOf(length, queue.size - at)
        queue.copyInto(bytes, offset, at, at + count)
        at += count
        return count
    }

    override fun close() = source.close()
}

/** The dictionary size an LZMA2 property byte names. */
internal fun lzma2DictionarySize(prop: Int): Long {
    if (prop > 40) throw ZipException("bad LZMA2 dictionary size")
    if (prop == 40) return 0xFFFFFFFFL
    return (2L or (prop and 1).toLong()) shl (prop / 2 + 11)
}

/** LZMA2: stored and LZMA chunks, each with its reset level. */
internal class Lzma2InputStream(
    private val source: ByteSource,
    dictSize: Long,
) : InputStream() {
    constructor(input: InputStream, dictSize: Long) : this(ByteSource(input), dictSize)

    private val core = LzmaCore(dictSize)
    private var queue = ByteArray(0)
    private var at = 0
    private var done = false
    private var firstChunk = true

    private fun fill(): Boolean {
        if (at < queue.size) return true
        if (done) return false
        val control = source.readByte()
        if (control <= 0) {
            done = true
            return false
        }
        core.queue.reset()
        when {
            control == 1 || control == 2 -> {
                val size = ((source.readByte() shl 8) or source.readByte()) + 1
                if (control == 1) {
                    core.resetDictionary()
                    core.resetState()
                } else if (firstChunk) {
                    throw ZipException("LZMA2 stream starts without a dictionary reset")
                }
                repeat(size) {
                    val value = source.readByte()
                    if (value < 0) throw EOFException("LZMA2 chunk ends early")
                    core.emitStored(value)
                }
            }
            control >= 0x80 -> {
                val unpackSize = (((control and 0x1F) shl 16) or
                    (source.readByte() shl 8) or source.readByte()) + 1
                val packSize = ((source.readByte() shl 8) or source.readByte()) + 1
                val reset = (control ushr 5) and 3
                var props = -1
                if (reset >= 2) props = source.readByte()
                if (reset == 3) core.resetDictionary()
                if (reset >= 1) core.resetState()
                if (props >= 0) {
                    core.setPropsByte(props)
                    core.resetState()
                }
                if (firstChunk && reset != 3) {
                    throw ZipException("LZMA2 stream starts without a dictionary reset")
                }
                val chunkEnd = source.taken + packSize
                val outerLimit = source.limit
                source.limit = if (outerLimit >= 0) minOf(outerLimit, chunkEnd) else chunkEnd
                try {
                    core.decodeChunk(source, unpackSize.toLong())
                } finally {
                    source.limit = outerLimit
                }
                source.skipTo(chunkEnd)
            }
            else -> throw ZipException("bad LZMA2 chunk")
        }
        firstChunk = false
        queue = core.queue.toByteArray()
        core.queue.reset()
        at = 0
        return queue.isNotEmpty() || fill()
    }

    override fun read(): Int {
        if (!fill()) return -1
        return queue[at++].toInt() and 0xFF
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!fill()) return -1
        val count = minOf(length, queue.size - at)
        queue.copyInto(bytes, offset, at, at + count)
        at += count
        return count
    }

    override fun close() = source.close()
}

/** The Delta filter: each byte added to the one [distance] places back. */
internal class DeltaInputStream(
    private val input: InputStream,
    distance: Int,
) : InputStream() {
    private val state = ByteArray(maxOf(distance, 1))
    private var at = 0

    override fun read(): Int {
        val value = input.read()
        if (value < 0) return -1
        val out = (value + state[at].toInt()) and 0xFF
        state[at] = out.toByte()
        at = (at + 1) % state.size
        return out
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        val read = input.read(bytes, offset, length)
        if (read <= 0) return read
        for (i in 0 until read) {
            val out = (bytes[offset + i].toInt() + state[at].toInt()) and 0xFF
            bytes[offset + i] = out.toByte()
            state[at] = out.toByte()
            at = (at + 1) % state.size
        }
        return read
    }

    override fun close() = input.close()
}

/**
 * The x86 BCJ filter undone: call and jump operands were made absolute, and
 * are made relative again. The last four bytes of a chunk are held back, so
 * an operand split across chunks still converts.
 */
internal class BcjX86InputStream(
    private val input: InputStream,
    private val startOffset: Long = 0,
) : InputStream() {
    private var held = ByteArray(0)
    private var position = startOffset
    private var queue = ByteArray(0)
    private var at = 0
    private var done = false

    private fun fill(): Boolean {
        if (at < queue.size) return true
        if (done) return false
        val chunk = ByteArray(64 * 1024)
        val read = input.read(chunk)
        val whole: ByteArray
        if (read < 0) {
            whole = held
            held = ByteArray(0)
            done = true
        } else {
            whole = held + chunk.copyOf(read)
        }
        val convert = if (done) whole.size else maxOf(whole.size - 4, 0)
        var i = 0
        while (i < convert && i + 5 <= whole.size) {
            val opcode = whole[i].toInt() and 0xFF
            if (opcode == 0xE8 || opcode == 0xE9) {
                var dest = (whole[i + 1].toInt() and 0xFF) or
                    ((whole[i + 2].toInt() and 0xFF) shl 8) or
                    ((whole[i + 3].toInt() and 0xFF) shl 16) or
                    ((whole[i + 4].toInt() and 0xFF) shl 24)
                val top = (dest ushr 24) and 0xFF
                if (top == 0x00 || top == 0xFF) {
                    dest -= (position + i + 5).toInt()
                    dest = (dest shl 7) shr 7
                    whole[i + 1] = dest.toByte()
                    whole[i + 2] = (dest ushr 8).toByte()
                    whole[i + 3] = (dest ushr 16).toByte()
                    whole[i + 4] = (dest ushr 24).toByte()
                }
                i += 5
            } else {
                i++
            }
        }
        queue = whole.copyOf(convert)
        held = whole.copyOfRange(convert, whole.size)
        position += convert
        at = 0
        return queue.isNotEmpty() || (!done && fill())
    }

    override fun read(): Int {
        if (!fill()) return -1
        return queue[at++].toInt() and 0xFF
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (!fill()) return -1
        val count = minOf(length, queue.size - at)
        queue.copyInto(bytes, offset, at, at + count)
        at += count
        return count
    }

    override fun close() = input.close()
}

/** CRC-64 with the ECMA polynomial, as xz's check uses it. */
internal class Crc64 {
    private var crc = -1L

    fun update(bytes: ByteArray, offset: Int, length: Int) {
        for (i in offset until offset + length) {
            val index = ((crc xor bytes[i].toLong()) and 0xFF).toInt()
            crc = TABLE[index] xor (crc ushr 8)
        }
    }

    val value: Long get() = crc.inv()

    companion object {
        private val TABLE = LongArray(256) { start ->
            var crc = start.toLong()
            repeat(8) {
                crc = if (crc and 1L != 0L) {
                    (crc ushr 1) xor 0xC96C5795D7870F42uL.toLong()
                } else {
                    crc ushr 1
                }
            }
            crc
        }
    }
}

/**
 * xz: stream headers, blocks of filtered data, an index and a footer, with
 * the check over each block's unpacked bytes verified as they are read.
 * Filters read are LZMA2, Delta and x86 BCJ; anything else is refused by
 * name. Concatenated streams are read through.
 */
internal class XzInputStream(input: InputStream) : InputStream() {
    private val source = ByteSource(input)
    private var block: InputStream? = null
    private var blockStart = 0L
    private var checkType = 0
    private var crc32: CRC32? = null
    private var crc64: Crc64? = null
    private var sha: MessageDigest? = null
    private var done = false
    private var started = false

    private fun vint(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val byte = source.readByte()
            if (byte < 0) throw EOFException("xz stream ends early")
            value = value or ((byte and 0x7F).toLong() shl shift)
            if (byte and 0x80 == 0) return value
            shift += 7
            if (shift > 63) throw ZipException("xz number is too large")
        }
    }

    private fun readStreamHeader(): Boolean {
        val magic = ByteArray(6)
        var read = 0
        while (read < 6) {
            val value = source.readByte()
            if (value < 0) return read == 0 && started
            magic[read++] = value.toByte()
        }
        val expected = byteArrayOf(0xFD.toByte(), 0x37, 0x7A, 0x58, 0x5A, 0x00)
        if (!magic.contentEquals(expected)) throw ZipException("not an xz stream")
        val flags = source.readFully(2)
        val crcBytes = source.readFully(4)
        val crc = CRC32()
        crc.update(flags)
        val stored = (crcBytes[0].toLong() and 0xFF) or
            ((crcBytes[1].toLong() and 0xFF) shl 8) or
            ((crcBytes[2].toLong() and 0xFF) shl 16) or
            ((crcBytes[3].toLong() and 0xFF) shl 24)
        if (crc.value != stored) throw ZipException("xz stream header is damaged")
        if (flags[0].toInt() != 0) throw ZipException("xz stream flags are not read")
        checkType = flags[1].toInt() and 0x0F
        if (checkType !in setOf(0, 1, 4, 10)) {
            throw ZipException("xz check type $checkType is not read")
        }
        started = true
        return true
    }

    /** Opens the next block, or answers false at the index. */
    private fun nextBlock(): Boolean {
        val headerStart = source.taken
        val indicator = source.readByte()
        if (indicator < 0) throw EOFException("xz stream ends early")
        if (indicator == 0) {
            readIndexAndFooter()
            return false
        }
        val headerSize = (indicator + 1) * 4
        val rest = source.readFully(headerSize - 1)
        val crc = CRC32()
        crc.update(indicator)
        crc.update(rest, 0, headerSize - 5)
        val stored = (rest[headerSize - 5].toLong() and 0xFF) or
            ((rest[headerSize - 4].toLong() and 0xFF) shl 8) or
            ((rest[headerSize - 3].toLong() and 0xFF) shl 16) or
            ((rest[headerSize - 2].toLong() and 0xFF) shl 24)
        if (crc.value != stored) throw ZipException("xz block header is damaged")

        val fields = ByteSource(java.io.ByteArrayInputStream(rest))
        val flags = fields.readByte()
        val filterCount = (flags and 0x03) + 1
        var compressedSize = -1L
        var unpackedSize = -1L
        fun fieldVint(): Long {
            var value = 0L
            var shift = 0
            while (true) {
                val byte = fields.readByte()
                if (byte < 0) throw ZipException("xz block header is damaged")
                value = value or ((byte and 0x7F).toLong() shl shift)
                if (byte and 0x80 == 0) return value
                shift += 7
            }
        }
        if (flags and 0x40 != 0) compressedSize = fieldVint()
        if (flags and 0x80 != 0) unpackedSize = fieldVint()
        data class Filter(val id: Long, val props: ByteArray)
        val filters = ArrayList<Filter>()
        repeat(filterCount) {
            val id = fieldVint()
            val propsSize = fieldVint().toInt()
            filters += Filter(id, fields.readFully(propsSize))
        }

        blockStart = headerStart
        crc32 = if (checkType == 1) CRC32() else null
        crc64 = if (checkType == 4) Crc64() else null
        sha = if (checkType == 10) MessageDigest.getInstance("SHA-256") else null

        // The header lists filters in encoding order; decoding reverses it.
        var stream: InputStream? = null
        for (filter in filters.asReversed()) {
            stream = when (filter.id) {
                0x21L -> {
                    if (filter.props.size != 1) throw ZipException("bad LZMA2 properties")
                    val dictionary = lzma2DictionarySize(filter.props[0].toInt() and 0xFF)
                    if (stream == null) Lzma2InputStream(source, dictionary)
                    else Lzma2InputStream(stream, dictionary)
                }
                0x03L -> {
                    val base = stream ?: baseStream(compressedSize)
                    DeltaInputStream(base, (filter.props.firstOrNull()?.toInt()?.and(0xFF) ?: 0) + 1)
                }
                0x04L -> {
                    val base = stream ?: baseStream(compressedSize)
                    val offset = if (filter.props.size == 4) {
                        (filter.props[0].toLong() and 0xFF) or
                            ((filter.props[1].toLong() and 0xFF) shl 8) or
                            ((filter.props[2].toLong() and 0xFF) shl 16) or
                            ((filter.props[3].toLong() and 0xFF) shl 24)
                    } else {
                        0L
                    }
                    BcjX86InputStream(base, offset)
                }
                else -> throw ZipException("xz filter ${filter.id} is not read")
            }
        }
        block = stream ?: baseStream(compressedSize)
        if (unpackedSize >= 0) block = LimitedCountInputStream(block!!, unpackedSize)
        return true
    }

    private fun baseStream(compressedSize: Long): InputStream {
        if (compressedSize < 0) {
            throw ZipException("xz block without LZMA2 does not say its size")
        }
        return ByteSourceInputStream(source, compressedSize)
    }

    private fun finishBlock() {
        val padding = ((4 - ((source.taken - blockStart) % 4)) % 4).toInt()
        repeat(padding) {
            if (source.readByte() != 0) throw ZipException("xz block padding is damaged")
        }
        val checkSize = when (checkType) {
            0 -> 0
            1 -> 4
            4 -> 8
            10 -> 32
            else -> 0
        }
        val stored = source.readFully(checkSize)
        val matches = when (checkType) {
            0 -> true
            1 -> {
                val value = crc32!!.value
                stored.indices.all { stored[it] == (value ushr (8 * it)).toByte() }
            }
            4 -> {
                val value = crc64!!.value
                stored.indices.all { stored[it] == (value ushr (8 * it)).toByte() }
            }
            10 -> sha!!.digest().contentEquals(stored)
            else -> false
        }
        if (!matches) throw ZipException("xz check does not match; the file is damaged")
        block = null
    }

    private fun readIndexAndFooter() {
        val indexStart = source.taken - 1
        val records = vint()
        var i = 0L
        while (i < records) {
            vint()
            vint()
            i++
        }
        val padding = ((4 - ((source.taken - indexStart) % 4)) % 4).toInt()
        repeat(padding) { source.readByte() }
        source.readFully(4)
        val indexSize = source.taken - indexStart
        val footer = source.readFully(12)
        if (footer[10] != 'Y'.code.toByte() || footer[11] != 'Z'.code.toByte()) {
            throw ZipException("xz footer is damaged")
        }
        val backward = (((footer[4].toLong() and 0xFF) or
            ((footer[5].toLong() and 0xFF) shl 8) or
            ((footer[6].toLong() and 0xFF) shl 16) or
            ((footer[7].toLong() and 0xFF) shl 24)) + 1) * 4
        if (backward != indexSize) throw ZipException("xz index size does not match its footer")
    }

    private fun fill(): Boolean {
        while (block == null) {
            if (done) return false
            if (!started) {
                if (!readStreamHeader()) {
                    done = true
                    return false
                }
            }
            if (!nextBlock()) {
                var zeros = 0
                while (source.peekByte() == 0) {
                    source.readByte()
                    zeros++
                }
                if (zeros % 4 != 0) throw ZipException("xz stream padding is damaged")
                if (source.peekByte() < 0) {
                    done = true
                    return false
                }
                started = false
            }
        }
        return true
    }

    override fun read(): Int {
        val one = ByteArray(1)
        val read = read(one, 0, 1)
        return if (read < 0) -1 else one[0].toInt() and 0xFF
    }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        while (true) {
            if (!fill()) return -1
            val read = block!!.read(bytes, offset, length)
            if (read < 0) {
                finishBlock()
                continue
            }
            if (read > 0) {
                crc32?.update(bytes, offset, read)
                crc64?.update(bytes, offset, read)
                sha?.update(bytes, offset, read)
                return read
            }
        }
    }

    override fun close() = source.close()
}
