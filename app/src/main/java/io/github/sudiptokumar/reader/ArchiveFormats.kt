package io.github.sudiptokumar.reader

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.InflaterInputStream
import java.util.zip.ZipException

/**
 * The archives besides zip that Reader lists: RAR, 7z and tar, with tar's
 * gzip, bzip2 and xz wrappings, and a lone .gz, .bz2 or .xz as the one file
 * inside it. Written for Reader from the formats' public descriptions; no
 * unrar and no GPL library is in here.
 *
 * What each one honestly does:
 *
 * - RAR (both the 4.x and 5.x headers) lists everything. A file stored as it
 *   is opens. A file under RAR compression is listed and refused: that
 *   algorithm is RARLAB's, and its licence does not allow recreating it.
 *   Headers under a password cannot even be listed, and say so.
 * - 7z lists everything, and opens a file whose folder was packed with copy,
 *   LZMA, LZMA2, bzip2, deflate, delta or the x86 BCJ filter, in any chain
 *   of those. PPMd, BCJ2 and AES folders are listed and refused.
 * - tar lists and opens everything in it, plain or wrapped. A file inside a
 *   wrapped tar is reached by unpacking from the start to it, which is the
 *   only way a tar can be read.
 *
 * Entries come back as [ArchiveEntry]s like a zip's, with the format and
 * whatever else opening takes in [EntryLocation], so the list, the provider
 * and the viewers need no second shape for them.
 */

/** An archive that can be read at any position, as [ZipSource] reads a zip. */
internal class ArchiveSource(
    val length: Long,
    val readAt: (Long, Int) -> ByteArray,
    val streamAt: (Long, Long) -> InputStream,
)

internal object ArchiveFormats {

    /** Formats whose listing needs the archive in place, not a stream. */
    val SEEKABLE = setOf("zip", "rar", "7z", "tar")

    /** Formats listed by reading a stream from the start. */
    val STREAMED = setOf("tar.gz", "tar.bz2", "tar.xz", "gz", "bz2", "xz")

    private const val MAX_ENTRIES = 200_000
    private const val MAX_HEADER_BYTES = 64 * 1024 * 1024

    /**
     * Which archive a file is, from its name and first bytes. The bytes win
     * where they speak plainly, since a .tar.gz renamed .tgz or a RAR called
     * .cbr is still what it is; the name decides the rest, a plain tar having
     * no magic at its very start.
     */
    fun formatOf(name: String, head: ByteArray): String {
        fun starts(vararg bytes: Int): Boolean =
            head.size >= bytes.size && bytes.indices.all { head[it].toInt() and 0xFF == bytes[it] }
        val ext = FileKind.extOf(name)
        return when {
            starts(0x52, 0x61, 0x72, 0x21, 0x1A, 0x07) -> "rar"
            starts(0x37, 0x7A, 0xBC, 0xAF, 0x27, 0x1C) -> "7z"
            starts(0x1F, 0x8B) -> if (ext in setOf("tgz", "tar.gz")) "tar.gz" else "gz"
            starts(0x42, 0x5A, 0x68) -> if (ext in setOf("tbz", "tbz2", "tar.bz2")) "tar.bz2" else "bz2"
            starts(0xFD, 0x37, 0x7A, 0x58, 0x5A, 0x00) ->
                if (ext in setOf("txz", "tar.xz")) "tar.xz" else "xz"
            ext in setOf("rar", "cbr") -> "rar"
            ext in setOf("7z", "cb7") -> "7z"
            ext == "tar" -> "tar"
            ext in setOf("tgz", "tar.gz") -> "tar.gz"
            ext in setOf("tbz", "tbz2", "tar.bz2") -> "tar.bz2"
            ext in setOf("txz", "tar.xz") -> "tar.xz"
            ext in setOf("gz", "bz2", "xz") -> ext
            head.size > 262 && String(head, 257, 5, Charsets.US_ASCII) == "ustar" -> "tar"
            else -> "zip"
        }
    }

    /** The entries of a seekable archive. A zip is [ZipReader]'s, not this. */
    fun list(source: ArchiveSource, format: String): List<ArchiveEntry> = when (format) {
        "rar" -> Rar.list(source)
        "7z" -> SevenZip.list(source)
        "tar" -> Tar.list(ByteSourceInputStream(ByteSource(source.streamAt(0, source.length))), "tar")
        else -> throw ZipException("not an archive Reader lists in place: $format")
    }

    /**
     * The entries of a streamed archive. A wrapped tar is unpacked and its
     * headers read; if what comes out is not a tar, the archive is the one
     * file it wraps, named by taking the wrapping off [name].
     */
    fun listStream(input: InputStream, format: String, name: String): List<ArchiveEntry> {
        val unpacked = unwrap(input, format)
        val entries = runCatching { Tar.list(unpacked, format) }.getOrNull()
        if (entries != null && (entries.isNotEmpty() || format.startsWith("tar."))) return entries
        if (format.startsWith("tar.")) throw ZipException("not a tar inside the wrapping")
        val inner = name.substringBeforeLast('.', name).ifEmpty { name }
        val path = ZipReader.normalise(inner, dos = true).ifEmpty { "file" }
        return listOf(
            ArchiveEntry(path, false, 0, EntryLocation(0, 0, 0, 0, 0, format = format))
        )
    }

    /** [input] with its wrapping taken off, for the streamed formats. */
    fun unwrap(input: InputStream, format: String): InputStream = when (format) {
        "tar.gz", "gz" -> GZIPInputStream(input)
        "tar.bz2", "bz2" -> Bzip2InputStream(input)
        "tar.xz", "xz" -> XzInputStream(input)
        "tar" -> input
        else -> throw ZipException("not a streamed archive: $format")
    }

    /**
     * One file's contents out of a seekable archive, for [ArchiveProvider].
     * A stored file is a window onto the archive; anything packed is
     * unpacked on its way through, and a file in a solid 7z folder is
     * reached by unpacking the folder from its start.
     */
    fun open(source: ArchiveSource, at: EntryLocation): InputStream = when (at.format) {
        "rar", "tar" -> {
            if (at.method != 0) throw ZipException("packed in a way Reader does not read")
            source.streamAt(at.headerOffset, at.size)
        }
        "7z" -> SevenZip.open(source, at)
        else -> throw ZipException("not an archive Reader opens in place: ${at.format}")
    }

    /** One file's contents out of a streamed archive, unpacked from the start. */
    fun openStream(input: InputStream, at: EntryLocation): InputStream {
        val unpacked = unwrap(input, at.format)
        if (at.format in setOf("gz", "bz2", "xz") && at.headerOffset == 0L && at.size == 0L) {
            return unpacked
        }
        skipFully(unpacked, at.headerOffset)
        return LimitedCountInputStream(unpacked, at.size)
    }

    internal fun skipFully(input: InputStream, count: Long) {
        var left = count
        val scratch = ByteArray(64 * 1024)
        while (left > 0) {
            val n = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (n < 0) throw EOFException("archive ends before the file in it")
            left -= n
        }
    }

    internal fun checkCount(count: Int) {
        if (count > MAX_ENTRIES) throw ZipReader.TooLarge()
    }

    internal fun checkHeaderSize(size: Long) {
        if (size < 0 || size > MAX_HEADER_BYTES) throw ZipException("archive header is too large")
    }
}

/** A cursor over bytes already in hand, for the headers that are. */
internal class ByteCursor(private val bytes: ByteArray, private var at: Int = 0) {
    val remaining: Int get() = bytes.size - at
    val position: Int get() = at

    fun byte(): Int {
        if (at >= bytes.size) throw EOFException("header ends early")
        return bytes[at++].toInt() and 0xFF
    }

    fun bytes(count: Int): ByteArray {
        if (count < 0 || at + count > bytes.size) throw EOFException("header ends early")
        val out = bytes.copyOfRange(at, at + count)
        at += count
        return out
    }

    fun skip(count: Int) {
        if (count < 0 || at + count > bytes.size) throw EOFException("header ends early")
        at += count
    }

    fun skipTo(position: Int) {
        if (position < at || position > bytes.size) throw EOFException("header ends early")
        at = position
    }

    fun u16le(): Int = byte() or (byte() shl 8)

    fun u32le(): Long = u16le().toLong() or (u16le().toLong() shl 16)

    /** 7z and RAR5 both write numbers as a first byte saying how many follow. */
    fun sevenZipNumber(): Long {
        val first = byte()
        var mask = 0x80
        var value = 0L
        for (i in 0 until 8) {
            if (first and mask == 0) {
                value = value or ((first and (mask - 1)).toLong() shl (8 * i))
                return value
            }
            value = value or (byte().toLong() shl (8 * i))
            mask = mask ushr 1
        }
        return value
    }

    /** RAR5's variable-length integer: seven bits a byte, little-endian. */
    fun rarNumber(): Long {
        var value = 0L
        var shift = 0
        while (true) {
            val b = byte()
            value = value or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return value
            shift += 7
            if (shift > 63) throw ZipException("number in header is too large")
        }
    }

    /** A 7z bitset of [count] bits, most significant first. */
    fun bitset(count: Int): BooleanArray {
        val out = BooleanArray(count)
        var mask = 0
        var current = 0
        for (i in 0 until count) {
            if (mask == 0) {
                current = byte()
                mask = 0x80
            }
            out[i] = current and mask != 0
            mask = mask ushr 1
        }
        return out
    }
}

internal fun ByteArray.toHex(): String =
    joinToString("") { "%02x".format(it.toInt() and 0xFF) }

internal fun hexToBytes(hex: String): ByteArray {
    if (hex.length % 2 != 0) throw ZipException("damaged archive entry")
    return ByteArray(hex.length / 2) {
        val hi = Character.digit(hex[it * 2], 16)
        val lo = Character.digit(hex[it * 2 + 1], 16)
        if (hi < 0 || lo < 0) throw ZipException("damaged archive entry")
        ((hi shl 4) or lo).toByte()
    }
}

/**
 * tar: a run of 512-byte headers, each followed by the file padded to a
 * multiple of 512. ustar's prefix, GNU long names and pax extended headers
 * are read; a sparse file and anything that is not a regular file or folder
 * is listed and refused.
 */
internal object Tar {

    fun list(input: InputStream, format: String): List<ArchiveEntry> {
        val entries = ArrayList<ArchiveEntry>()
        var offset = 0L
        var longName: String? = null
        var paxPath: String? = null
        var paxSize: Long? = null
        var sawHeader = false
        val block = ByteArray(512)
        while (true) {
            val read = readBlock(input, block)
            if (read == 0) break
            if (read < 512) throw ZipException("tar ends inside a header")
            if (block.all { it == 0.toByte() }) break
            if (!checksumOk(block)) {
                if (!sawHeader) throw ZipException("not a tar")
                break
            }
            sawHeader = true
            val name = text(block, 0, 100)
            val size = number(block, 124, 12)
            val modified = number(block, 136, 12) * 1000
            val type = block[156].toInt().toChar()
            val prefix = if (text(block, 257, 5) == "ustar") text(block, 345, 155) else ""
            val dataAt = offset + 512
            val padded = (size + 511) / 512 * 512
            when (type) {
                'L' -> {
                    longName = readText(input, size)
                    offset = dataAt + padded
                    continue
                }
                'x', 'g' -> {
                    val pax = readText(input, size)
                    if (type == 'x') {
                        paxPath = paxValue(pax, "path") ?: paxPath
                        paxSize = paxValue(pax, "size")?.toLongOrNull() ?: paxSize
                    }
                    offset = dataAt + padded
                    continue
                }
                'K' -> {
                    skip(input, padded)
                    offset = dataAt + padded
                    continue
                }
            }
            val fullName = paxPath ?: longName
                ?: if (prefix.isEmpty()) name else "$prefix/$name"
            val fileSize = paxSize ?: size
            val isDirectory = type == '5' || fullName.endsWith('/')
            val path = ZipReader.normalise(fullName, dos = true)
            if (path.isNotEmpty()) {
                ArchiveFormats.checkCount(entries.size + 1)
                entries += ArchiveEntry(
                    path = path,
                    isDirectory = isDirectory,
                    modified = modified,
                    location = EntryLocation(
                        headerOffset = dataAt,
                        method = if (type == '0' || type == '\u0000' || isDirectory) 0 else 1,
                        compressedSize = fileSize,
                        size = fileSize,
                        crc = 0,
                        format = format,
                    ),
                )
            }
            longName = null
            paxPath = null
            paxSize = null
            // Where a pax header gave the size, the data is padded to that
            // size, not to the one the ustar field could hold.
            val dataPadded = (fileSize + 511) / 512 * 512
            skip(input, dataPadded)
            offset = dataAt + dataPadded
        }
        if (!sawHeader) throw ZipException("not a tar")
        return entries
    }

    private fun readBlock(input: InputStream, block: ByteArray): Int {
        var done = 0
        while (done < block.size) {
            val n = input.read(block, done, block.size - done)
            if (n < 0) break
            done += n
        }
        return done
    }

    private fun readText(input: InputStream, size: Long): String {
        if (size < 0 || size > 1024 * 1024) throw ZipException("tar name is too large")
        val bytes = ByteArray(size.toInt())
        var done = 0
        while (done < bytes.size) {
            val n = input.read(bytes, done, bytes.size - done)
            if (n < 0) throw EOFException("tar ends inside a name")
            done += n
        }
        skip(input, (size + 511) / 512 * 512 - size)
        return String(bytes, Charsets.UTF_8).trimEnd('\u0000')
    }

    private fun skip(input: InputStream, count: Long) =
        ArchiveFormats.skipFully(input, count)

    private fun text(block: ByteArray, at: Int, length: Int): String {
        var end = at
        while (end < at + length && block[end] != 0.toByte()) end++
        return String(block, at, end - at, Charsets.UTF_8)
    }

    /** An octal field, or base-256 where the first byte's top bit says so. */
    private fun number(block: ByteArray, at: Int, length: Int): Long {
        if (block[at].toInt() and 0x80 != 0) {
            var value = (block[at].toInt() and 0x7F).toLong()
            for (i in at + 1 until at + length) {
                value = (value shl 8) or (block[i].toLong() and 0xFF)
            }
            return value
        }
        val text = text(block, at, length).trim().trimEnd('\u0000').trim()
        return if (text.isEmpty()) 0 else text.toLongOrNull(8) ?: 0
    }

    private fun checksumOk(block: ByteArray): Boolean {
        val stored = number(block, 148, 8)
        var unsigned = 0L
        var signed = 0L
        for (i in block.indices) {
            val byte = if (i in 148 until 156) 0x20 else block[i].toInt() and 0xFF
            unsigned += byte
            signed += byte.toByte().toInt()
        }
        return stored == unsigned || stored == signed
    }

    /** One "length key=value" record out of a pax extended header. */
    private fun paxValue(pax: String, key: String): String? {
        var at = 0
        while (at < pax.length) {
            val space = pax.indexOf(' ', at)
            if (space < 0) return null
            val length = pax.substring(at, space).toIntOrNull() ?: return null
            if (length <= 0 || at + length > pax.length) return null
            val record = pax.substring(space + 1, at + length).trimEnd('\n')
            val equals = record.indexOf('=')
            if (equals > 0 && record.substring(0, equals) == key) {
                return record.substring(equals + 1)
            }
            at += length
        }
        return null
    }
}

/**
 * RAR, both header generations. Listing reads headers only and steps over
 * each file's packed bytes, so a large archive lists without unpacking
 * anything. Only a stored file opens; see the note at the head of this file.
 */
internal object Rar {

    fun list(source: ArchiveSource): List<ArchiveEntry> {
        val signature = source.readAt(0, minOf(source.length, 8L).toInt())
        val rar5 = signature.size >= 7 && signature[6].toInt() == 1
        return if (rar5) list5(source) else list4(source)
    }

    // ---------------------------------------------------------------
    // RAR 4.x and earlier: fixed headers, a type byte and flags.
    // ---------------------------------------------------------------

    private fun list4(source: ArchiveSource): List<ArchiveEntry> {
        val entries = ArrayList<ArchiveEntry>()
        var at = 7L // the signature
        while (at + 7 <= source.length) {
            val head = ByteCursor(source.readAt(at, minOf(source.length - at, 1024L * 1024).toInt()))
            head.skip(2) // header CRC
            val type = head.byte()
            val flags = head.u16le()
            val headerSize = head.u16le()
            if (headerSize < 7) throw ZipException("damaged RAR header")
            val addSize = if (flags and 0x8000 != 0) head.u32le() else 0L
            var dataSize = addSize
            when (type) {
                0x73 -> { // main header
                    if (flags and 0x0080 != 0) {
                        throw ZipException("this RAR's headers are under a password")
                    }
                }
                0x74 -> { // file header
                    var packed = head.u32le()
                    var unpacked = head.u32le()
                    head.byte() // host OS
                    val crc = head.u32le()
                    val dosTime = head.u32le()
                    head.byte() // unpack version
                    val method = head.byte()
                    val nameSize = head.u16le()
                    head.skip(4) // attributes
                    if (flags and 0x0100 != 0) {
                        packed = packed or (head.u32le() shl 32)
                        unpacked = unpacked or (head.u32le() shl 32)
                    }
                    if (dataSize == 0L) dataSize = packed
                    val nameBytes = head.bytes(nameSize)
                    val name = rar4Name(nameBytes, flags and 0x0200 != 0)
                    val isDirectory = flags and 0xE000 == 0xE000 || name.endsWith('\\') ||
                        name.endsWith('/')
                    val split = flags and 0x0003 != 0
                    val encrypted = flags and 0x0004 != 0
                    val path = ZipReader.normalise(name, dos = true)
                    if (path.isNotEmpty()) {
                        ArchiveFormats.checkCount(entries.size + 1)
                        entries += ArchiveEntry(
                            path = path,
                            isDirectory = isDirectory,
                            modified = ZipReader.dosTime(
                                (dosTime ushr 16).toInt(), (dosTime and 0xFFFF).toInt()
                            ),
                            location = EntryLocation(
                                headerOffset = at + headerSize,
                                method = if (method == 0x30 && !split) 0 else 1,
                                compressedSize = packed,
                                size = unpacked,
                                crc = crc,
                                lock = if (encrypted) Lock.UNSUPPORTED else Lock.NONE,
                                format = "rar",
                            ),
                        )
                    }
                }
                0x7B -> return entries // end of archive
            }
            at += headerSize + dataSize
        }
        return entries
    }

    /**
     * A RAR4 name: plain bytes, or with the Unicode flag a plain name, a zero,
     * and the name encoded against it. The plain half is what is shown where
     * there is one; the encoded half is decoded where there is not.
     */
    private fun rar4Name(bytes: ByteArray, unicode: Boolean): String {
        if (!unicode) return decodeName(bytes)
        val zero = bytes.indexOf(0)
        if (zero < 0) return decodeName(bytes)
        val plain = decodeName(bytes.copyOf(zero))
        if (plain.isNotEmpty() && plain.all { it.code < 0x80 }) return plain
        return runCatching { decodeRarUnicode(bytes.copyOf(zero), bytes.copyOfRange(zero + 1, bytes.size)) }
            .getOrDefault(plain)
    }

    private fun decodeName(bytes: ByteArray): String {
        val utf8 = String(bytes, Charsets.UTF_8)
        return if (utf8.contains('\uFFFD')) String(bytes, Charsets.ISO_8859_1) else utf8
    }

    /** RAR's Unicode name encoding, decoded against the plain name's bytes. */
    private fun decodeRarUnicode(plain: ByteArray, encoded: ByteArray): String {
        if (encoded.isEmpty()) return decodeName(plain)
        val highByte = encoded[0].toInt() and 0xFF
        val out = StringBuilder()
        var plainAt = 0
        var at = 1
        var flagBits = 0
        var flagCount = 0
        while (at < encoded.size) {
            if (flagCount == 0) {
                flagBits = encoded[at++].toInt() and 0xFF
                flagCount = 8
            }
            flagCount -= 2
            when ((flagBits ushr flagCount) and 3) {
                0 -> {
                    if (plainAt >= plain.size) break
                    out.append((plain[plainAt++].toInt() and 0xFF).toChar())
                }
                1 -> {
                    if (at >= encoded.size) break
                    out.append(((highByte shl 8) or (encoded[at++].toInt() and 0xFF)).toChar())
                }
                2 -> {
                    if (at + 1 >= encoded.size) break
                    out.append(
                        (((encoded[at].toInt() and 0xFF) shl 8) or
                            (encoded[at + 1].toInt() and 0xFF)).toChar()
                    )
                    at += 2
                }
                else -> {
                    if (at >= encoded.size) break
                    val length = (encoded[at++].toInt() and 0xFF) + 2
                    repeat(length) {
                        if (plainAt < plain.size) {
                            out.append((plain[plainAt++].toInt() and 0xFF).toChar())
                        }
                    }
                }
            }
        }
        return out.toString()
    }

    // ---------------------------------------------------------------
    // RAR5: variable-length numbers, an extra area, a data area.
    // ---------------------------------------------------------------

    private fun list5(source: ArchiveSource): List<ArchiveEntry> {
        val entries = ArrayList<ArchiveEntry>()
        var at = 8L // the signature
        while (at + 6 <= source.length) {
            val headBytes = source.readAt(at, minOf(source.length - at, 1024L * 1024).toInt())
            val head = ByteCursor(headBytes)
            head.skip(4) // header CRC
            val headerSize = head.rarNumber()
            val headerStart = head.position
            if (headerStart + headerSize > headBytes.size) {
                throw ZipException("RAR header is too large")
            }
            val type = head.rarNumber()
            val flags = head.rarNumber()
            if (flags and 1L != 0L) head.rarNumber() // extra area size; the header size bounds it
            val dataSize = if (flags and 2L != 0L) head.rarNumber() else 0L
            val dataAt = at + headerStart + headerSize
            when (type) {
                4L -> throw ZipException("this RAR's headers are under a password")
                2L, 3L -> { // file, or a service header shaped like one
                    val fileFlags = head.rarNumber()
                    val unpacked = head.rarNumber()
                    head.rarNumber() // attributes
                    var modified = 0L
                    if (fileFlags and 2L != 0L) modified = head.u32le() * 1000
                    var crc = 0L
                    if (fileFlags and 4L != 0L) crc = head.u32le()
                    val compression = head.rarNumber()
                    head.rarNumber() // host OS
                    val nameLength = head.rarNumber()
                    if (nameLength > 64 * 1024) throw ZipException("RAR name is too large")
                    val name = String(head.bytes(nameLength.toInt()), Charsets.UTF_8)
                    val method = ((compression ushr 7) and 7).toInt()
                    val isDirectory = fileFlags and 1L != 0L
                    // An encryption record in the extra area locks the file.
                    var encrypted = false
                    val extraEnd = (headerStart + headerSize).toInt()
                    while (head.position < extraEnd) {
                        val recordSize = head.rarNumber()
                        val recordEnd = head.position + recordSize
                        if (recordEnd > extraEnd) break
                        if (head.rarNumber() == 1L) encrypted = true
                        head.skipTo(recordEnd.toInt())
                    }
                    if (type == 2L) {
                        val path = ZipReader.normalise(name, dos = true)
                        if (path.isNotEmpty()) {
                            ArchiveFormats.checkCount(entries.size + 1)
                            entries += ArchiveEntry(
                                path = path,
                                isDirectory = isDirectory,
                                modified = modified,
                                location = EntryLocation(
                                    headerOffset = dataAt,
                                    method = if (method == 0) 0 else 1,
                                    compressedSize = dataSize,
                                    size = if (fileFlags and 8L != 0L) dataSize else unpacked,
                                    crc = crc,
                                    lock = if (encrypted) Lock.UNSUPPORTED else Lock.NONE,
                                    format = "rar",
                                ),
                            )
                        }
                    }
                }
                5L -> return entries // end of archive
            }
            at = dataAt + dataSize
        }
        return entries
    }
}

/**
 * 7z: a signature header pointing at a header, which may itself be packed,
 * describing folders of coders and the files whose bytes are concatenated
 * inside them. Listing reads the header only. Opening a file unpacks its
 * folder from the start and steps to the file inside it, which is the only
 * way a solid folder can be read.
 */
internal object SevenZip {

    private class Coder(val id: ByteArray, val numIn: Long, val numOut: Long, val props: ByteArray)

    private class Folder(
        val coders: List<Coder>,
        val bindPairs: List<Pair<Long, Long>>,
        val unpackSize: Long,
        val packedCount: Int = 1,
    )

    private class Streams(
        val packPosition: Long,
        val packedSizes: List<Long>,
        val folders: List<Folder>,
        val subCounts: List<Int>,
        val subSizes: List<List<Long>>,
        val folderDigests: BooleanArray = BooleanArray(0),
    )

    fun list(source: ArchiveSource): List<ArchiveEntry> {
        if (source.length < 32) throw ZipException("not a 7z archive")
        val signature = source.readAt(0, 32)
        val cursor = ByteCursor(signature, 12)
        val nextHeaderOffset = cursor.u32le() or (cursor.u32le() shl 32)
        val nextHeaderSize = cursor.u32le() or (cursor.u32le() shl 32)
        ArchiveFormats.checkHeaderSize(nextHeaderSize)
        if (32 + nextHeaderOffset + nextHeaderSize > source.length) {
            throw ZipException("7z header runs past the end")
        }
        val header = source.readAt(32 + nextHeaderOffset, nextHeaderSize.toInt())
        return parseHeader(source, header, packedBase = 32)
    }

    private fun parseHeader(
        source: ArchiveSource,
        header: ByteArray,
        packedBase: Long,
    ): List<ArchiveEntry> {
        val cursor = ByteCursor(header)
        return when (val id = cursor.byte()) {
            0x17 -> { // encoded header: unpack it, then read it as a header
                val streams = readStreams(cursor)
                val unpacked = decodeFolders(source, streams, packedBase)
                ArchiveFormats.checkHeaderSize(unpacked.size.toLong())
                parseHeader(source, unpacked, packedBase)
            }
            0x01 -> {
                var streams: Streams? = null
                var entries: List<ArchiveEntry> = emptyList()
                while (true) {
                    when (val section = cursor.byte()) {
                        0x00 -> return entries
                        0x02 -> skipArchiveProperties(cursor)
                        0x03 -> { // additional streams, for a packed header elsewhere
                            val additional = readStreams(cursor)
                            val unpacked = decodeFolders(source, additional, packedBase)
                            return parseHeader(source, unpacked, packedBase)
                        }
                        0x04 -> streams = readStreams(cursor)
                        0x05 -> entries = readFiles(cursor, streams, packedBase)
                        else -> throw ZipException("unknown 7z header section $section")
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                entries
            }
            else -> throw ZipException("unknown 7z header $id")
        }
    }

    private fun skipArchiveProperties(cursor: ByteCursor) {
        while (true) {
            val id = cursor.byte()
            if (id == 0) return
            cursor.skip(cursor.sevenZipNumber().toInt())
        }
    }

    private fun readStreams(cursor: ByteCursor): Streams {
        var packPosition = 0L
        var packedSizes: List<Long> = emptyList()
        var folders: List<Folder> = emptyList()
        var subCounts: List<Int> = emptyList()
        var subSizes: List<List<Long>> = emptyList()
        var folderDigests = BooleanArray(0)
        while (true) {
            when (val section = cursor.byte()) {
                0x00 -> return Streams(packPosition, packedSizes, folders, subCounts, subSizes, folderDigests)
                0x06 -> { // pack info
                    packPosition = cursor.sevenZipNumber()
                    val count = cursor.sevenZipNumber()
                    if (count > 100_000) throw ZipException("too many 7z packed streams")
                    while (true) {
                        when (cursor.byte()) {
                            0x00 -> break
                            0x09 -> packedSizes = List(count.toInt()) { cursor.sevenZipNumber() }
                            0x0A -> skipDigests(cursor, count.toInt())
                            else -> throw ZipException("unknown 7z pack info")
                        }
                    }
                }
                0x07 -> { // unpack info
                    if (cursor.byte() != 0x0B) throw ZipException("damaged 7z unpack info")
                    val count = cursor.sevenZipNumber()
                    if (count > 100_000) throw ZipException("too many 7z folders")
                    if (cursor.byte() != 0) throw ZipException("7z folders are not in this file")
                    val parsed = ArrayList<Folder>()
                    repeat(count.toInt()) { parsed += readFolder(cursor) }
                    if (cursor.byte() != 0x0C) throw ZipException("damaged 7z unpack info")
                    folders = parsed.map { folder ->
                        // One size per output stream; the folder's is the one
                        // output no bind pair feeds into another coder.
                        val totalOut = folder.coders.sumOf { it.numOut }
                        val boundOutputs = folder.bindPairs.map { it.second }.toSet()
                        var unpackSize = 0L
                        for (i in 0 until totalOut) {
                            val size = cursor.sevenZipNumber()
                            if (i !in boundOutputs) unpackSize = size
                        }
                        Folder(folder.coders, folder.bindPairs, unpackSize, folder.packedCount)
                    }
                    while (true) {
                        when (cursor.byte()) {
                            0x00 -> break
                            0x0A -> folderDigests = readDigests(cursor, folders.size)
                            else -> throw ZipException("unknown 7z unpack info")
                        }
                    }
                }
                0x08 -> { // sub-streams info: which files share each folder
                    subCounts = List(folders.size) { 1 }
                    val sizes = MutableList(folders.size) { emptyList<Long>() }
                    while (true) {
                        when (cursor.byte()) {
                            0x00 -> break
                            0x0D -> subCounts = List(folders.size) {
                                cursor.sevenZipNumber().toInt()
                            }
                            0x09 -> {
                                for (i in folders.indices) {
                                    if (subCounts[i] > 1) {
                                        sizes[i] = List(subCounts[i] - 1) {
                                            cursor.sevenZipNumber()
                                        }
                                    }
                                }
                            }
                            0x0A -> {
                                // A digest for every file in a folder of
                                // several, and for a lone file only where
                                // its folder has no digest of its own.
                                var digests = 0
                                for (i in folders.indices) {
                                    if (subCounts[i] != 1 ||
                                        folderDigests.getOrElse(i) { false } == false
                                    ) {
                                        digests += subCounts[i]
                                    }
                                }
                                skipDigests(cursor, digests)
                            }
                            else -> throw ZipException("unknown 7z sub-streams info")
                        }
                    }
                    subSizes = sizes
                }
                else -> throw ZipException("unknown 7z streams section $section")
            }
        }
    }

    private fun skipDigests(cursor: ByteCursor, count: Int) {
        readDigests(cursor, count)
    }

    private fun readDigests(cursor: ByteCursor, count: Int): BooleanArray {
        val allDefined = cursor.byte()
        val defined = if (allDefined != 0) BooleanArray(count) { true } else cursor.bitset(count)
        repeat(defined.count { it }) { cursor.skip(4) }
        return defined
    }

    private fun readFolder(cursor: ByteCursor): Folder {
        val coderCount = cursor.sevenZipNumber()
        if (coderCount > 64) throw ZipException("too many 7z coders in a folder")
        val coders = ArrayList<Coder>()
        repeat(coderCount.toInt()) {
            val first = cursor.byte()
            val id = cursor.bytes(first and 0x0F)
            var numIn = 1L
            var numOut = 1L
            if (first and 0x10 != 0) {
                numIn = cursor.sevenZipNumber()
                numOut = cursor.sevenZipNumber()
            }
            var props = ByteArray(0)
            if (first and 0x20 != 0) {
                val size = cursor.sevenZipNumber()
                if (size > 1024) throw ZipException("7z coder properties are too large")
                props = cursor.bytes(size.toInt())
            }
            coders += Coder(id, numIn, numOut, props)
        }
        val totalIn = coders.sumOf { it.numIn }
        val totalOut = coders.sumOf { it.numOut }
        val binds = ArrayList<Pair<Long, Long>>()
        repeat((totalOut - 1).toInt()) {
            binds += cursor.sevenZipNumber() to cursor.sevenZipNumber()
        }
        // Packed stream indexes for the inputs no bind pair feeds. With one
        // packed stream, which is nearly every folder, there is one and it
        // is not written down.
        val boundInputs = binds.map { it.first }.toSet()
        val unbound = (0 until totalIn).filter { it !in boundInputs }
        if (unbound.size > 1) {
            repeat(unbound.size) { cursor.sevenZipNumber() }
        }
        return Folder(coders, binds, 0, maxOf(1, unbound.size))
    }

    /**
     * The coders of a folder in decoding order, following the bind pairs
     * from the packed stream to the folder's output. Null where a coder has
     * more than one stream in or out (BCJ2), which Reader does not read.
     */
    private fun decodingOrder(folder: Folder): List<Coder>? {
        if (folder.coders.any { it.numIn != 1L || it.numOut != 1L }) return null
        // Stream indexes run over the coders in order, in and out separately.
        val boundInputs = folder.bindPairs.map { it.first }.toSet()
        var input = (0 until folder.coders.size).firstOrNull { it.toLong() !in boundInputs }
            ?: return null
        val order = ArrayList<Coder>()
        while (true) {
            order += folder.coders[input]
            val bind = folder.bindPairs.firstOrNull { it.second == input.toLong() }
                ?: return order
            input = bind.first.toInt()
            if (order.size > folder.coders.size) return null
        }
    }

    private fun coderReadable(coder: Coder): Boolean = when (coder.id.toHex()) {
        "00", "21", "030101", "040202", "040108", "03", "03030103" -> true
        else -> false
    }

    private fun readFiles(
        cursor: ByteCursor,
        streams: Streams?,
        packedBase: Long,
    ): List<ArchiveEntry> {
        val count = cursor.sevenZipNumber()
        if (count > 200_000) throw ZipReader.TooLarge()
        var names: List<String> = List(count.toInt()) { "" }
        var emptyStreams = BooleanArray(count.toInt())
        var emptyFiles = BooleanArray(0)
        var anti = BooleanArray(0)
        var modified = LongArray(count.toInt())
        while (true) {
            val property = cursor.byte()
            if (property == 0) break
            val size = cursor.sevenZipNumber()
            val end = cursor.position + size
            when (property) {
                0x11 -> { // names, UTF-16LE, zero-terminated
                    if (cursor.byte() != 0) throw ZipException("7z names are not in this file")
                    names = List(count.toInt()) {
                        val chars = StringBuilder()
                        while (true) {
                            val unit = cursor.u16le()
                            if (unit == 0) break
                            chars.append(unit.toChar())
                        }
                        chars.toString()
                    }
                }
                0x0E -> emptyStreams = cursor.bitset(count.toInt())
                0x0F -> emptyFiles = cursor.bitset(emptyStreams.count { it })
                0x10 -> anti = cursor.bitset(emptyStreams.count { it })
                0x14 -> { // modification times, Windows FILETIME
                    val allDefined = cursor.byte()
                    val defined = if (allDefined != 0) {
                        BooleanArray(count.toInt()) { true }
                    } else {
                        cursor.bitset(count.toInt())
                    }
                    if (cursor.byte() != 0) throw ZipException("7z times are not in this file")
                    for (i in 0 until count.toInt()) {
                        if (defined[i]) {
                            val fileTime = cursor.u32le() or (cursor.u32le() shl 32)
                            modified[i] = fileTime / 10_000 - 11_644_473_600_000L
                        }
                    }
                }
                else -> cursor.skip(size.toInt())
            }
            cursor.skipTo(end.toInt())
        }

        // Files with a stream take their sizes and folders in order; the
        // rest are folders and empty files.
        val entries = ArrayList<ArchiveEntry>()
        var folderIndex = 0
        var inFolder = 0
        var folderOffset = 0L
        var packedAt = packedBase + (streams?.packPosition ?: 0)
        var packedIndex = 0
        var emptyIndex = 0
        for (i in 0 until count.toInt()) {
            val name = names[i]
            val path = ZipReader.normalise(name, dos = true)
            if (emptyStreams[i]) {
                val isAnti = emptyIndex < anti.size && anti[emptyIndex]
                val isEmptyFile = emptyIndex < emptyFiles.size && emptyFiles[emptyIndex]
                emptyIndex++
                if (isAnti || path.isEmpty()) continue
                entries += ArchiveEntry(
                    path = path,
                    isDirectory = !isEmptyFile,
                    modified = modified[i],
                    location = EntryLocation(0, 0, 0, 0, 0, format = "7z"),
                )
                continue
            }
            val folder = streams?.folders?.getOrNull(folderIndex)
            val subCount = streams?.subCounts?.getOrNull(folderIndex) ?: 1
            val knownSizes = streams?.subSizes?.getOrNull(folderIndex).orEmpty()
            val size = when {
                inFolder < knownSizes.size -> knownSizes[inFolder]
                folder != null -> folder.unpackSize - knownSizes.sum()
                else -> 0L
            }
            val order = folder?.let { decodingOrder(it) }
            val readable = order != null && order.all { coderReadable(it) }
            val encrypted = folder?.coders?.any { it.id.toHex() == "06f10701" } == true
            val packedSize = if (streams != null && folder != null) {
                (0 until folder.packedCount).sumOf {
                    streams.packedSizes.getOrElse(packedIndex + it) { 0L }
                }
            } else {
                0L
            }
            val extra = if (folder != null && order != null) {
                listOf(
                    packedAt.toString(),
                    packedSize.toString(),
                    folder.unpackSize.toString(),
                    folderOffset.toString(),
                    order.joinToString(",") { "${it.id.toHex()}:${it.props.toHex()}" },
                ).joinToString(";")
            } else {
                ""
            }
            if (path.isNotEmpty()) {
                entries += ArchiveEntry(
                    path = path,
                    isDirectory = name.endsWith('/') || name.endsWith('\\'),
                    modified = modified[i],
                    location = EntryLocation(
                        headerOffset = packedAt,
                        method = if (readable) 2 else 1,
                        compressedSize = packedSize,
                        size = size,
                        crc = 0,
                        lock = if (encrypted) Lock.UNSUPPORTED else Lock.NONE,
                        format = "7z",
                        extra = extra,
                    ),
                )
            }
            folderOffset += size
            inFolder++
            if (inFolder >= subCount) {
                folderIndex++
                inFolder = 0
                folderOffset = 0
                packedAt += packedSize
                packedIndex += folder?.packedCount ?: 1
            }
        }
        return entries
    }

    /** Every folder unpacked and joined, for a packed header. */
    private fun decodeFolders(
        source: ArchiveSource,
        streams: Streams,
        packedBase: Long,
    ): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        var packedAt = packedBase + streams.packPosition
        var packedIndex = 0
        streams.folders.forEach { folder ->
            val packedSize = (0 until folder.packedCount).sumOf {
                streams.packedSizes.getOrElse(packedIndex + it) { 0L }
            }
            packedIndex += folder.packedCount
            val order = decodingOrder(folder)
                ?: throw ZipException("7z header is packed in a way Reader does not read")
            if (!order.all { coderReadable(it) }) {
                throw ZipException("7z header is packed in a way Reader does not read")
            }
            val stream = decodeFolder(source, packedAt, packedSize, folder.unpackSize, order)
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > 64 * 1024 * 1024) throw ZipException("7z header is too large")
            }
            packedAt += packedSize
        }
        return out.toByteArray()
    }

    fun open(source: ArchiveSource, at: EntryLocation): InputStream {
        if (at.method == 0 && at.extra.isEmpty()) {
            // An empty file or a folder; there is nothing to unpack.
            return ByteArrayInputStream(ByteArray(0))
        }
        val parts = at.extra.split(';')
        if (parts.size != 5) throw ZipException("damaged 7z entry")
        val packedAt = parts[0].toLongOrNull() ?: throw ZipException("damaged 7z entry")
        val packedSize = parts[1].toLongOrNull() ?: throw ZipException("damaged 7z entry")
        val folderSize = parts[2].toLongOrNull() ?: throw ZipException("damaged 7z entry")
        val offset = parts[3].toLongOrNull() ?: throw ZipException("damaged 7z entry")
        val coders = parts[4].split(',').filter { it.isNotEmpty() }.map { spec ->
            val id = spec.substringBefore(':')
            val props = spec.substringAfter(':', "")
            Coder(hexToBytes(id), 1, 1, hexToBytes(props))
        }
        val stream = decodeFolder(source, packedAt, packedSize, folderSize, coders)
        ArchiveFormats.skipFully(stream, offset)
        return LimitedCountInputStream(stream, at.size)
    }

    private fun decodeFolder(
        source: ArchiveSource,
        packedAt: Long,
        packedSize: Long,
        unpackSize: Long,
        coders: List<Coder>,
    ): InputStream {
        val bytes = ByteSource(source.streamAt(packedAt, packedSize))
        var stream: InputStream? = null
        for (coder in coders) {
            stream = when (coder.id.toHex()) {
                "00" -> stream ?: ByteSourceInputStream(bytes, packedSize)
                "21" -> {
                    if (coder.props.size != 1) throw ZipException("bad LZMA2 properties")
                    val dictionary = lzma2DictionarySize(coder.props[0].toInt() and 0xFF)
                    if (stream == null) Lzma2InputStream(bytes, dictionary)
                    else Lzma2InputStream(stream, dictionary)
                }
                "030101" -> LzmaInputStream(
                    stream ?: ByteSourceInputStream(bytes, packedSize),
                    coder.props,
                    unpackSize,
                )
                "040202" -> Bzip2InputStream(stream ?: ByteSourceInputStream(bytes, packedSize))
                "040108" -> InflaterInputStream(
                    stream ?: ByteSourceInputStream(bytes, packedSize),
                    Inflater(true),
                )
                "03" -> DeltaInputStream(
                    stream ?: ByteSourceInputStream(bytes, packedSize),
                    (coder.props.firstOrNull()?.toInt()?.and(0xFF) ?: 0) + 1,
                )
                "03030103" -> BcjX86InputStream(
                    stream ?: ByteSourceInputStream(bytes, packedSize),
                    if (coder.props.size == 4) {
                        ByteCursor(coder.props).u32le()
                    } else {
                        0L
                    },
                )
                else -> throw ZipException("7z coder ${coder.id.toHex()} is not read")
            }
        }
        return LimitedCountInputStream(
            stream ?: ByteSourceInputStream(bytes, packedSize),
            unpackSize,
        )
    }
}
