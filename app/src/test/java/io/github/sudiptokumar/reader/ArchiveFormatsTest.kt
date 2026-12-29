package io.github.sudiptokumar.reader

import com.google.common.truth.Truth.assertThat
import java.io.ByteArrayInputStream
import java.util.Base64
import org.junit.Test

/**
 * The archives beyond zip: RAR and 7z listed and opened where their packing
 * is one Reader reads, tar plain and wrapped in gzip, bzip2 and xz, and a
 * lone compressed file. The packed fixtures were made by Python's tarfile,
 * bz2 and lzma and by hand for RAR and 7z, and are kept here as base64 so
 * the test needs no fixture files; the tar is written out header by header.
 */
class ArchiveFormatsTest {

    private fun bytes(base64: String): ByteArray = Base64.getDecoder().decode(base64)

    private fun source(bytes: ByteArray) = ArchiveSource(
        bytes.size.toLong(),
        { at, count -> bytes.copyOfRange(at.toInt(), minOf(bytes.size, at.toInt() + count)) },
        { at, count ->
            ByteArrayInputStream(bytes, at.toInt(), minOf(count, bytes.size - at).toInt())
        },
    )

    private fun List<ArchiveEntry>.named(path: String) = single { it.path == path }

    private fun ArchiveSource.read(entry: ArchiveEntry): ByteArray =
        ArchiveFormats.open(this, entry.location).use { it.readBytes() }

    /** A tar of [files], ustar headers, written the way tar writes them. */
    private fun tar(files: Map<String, ByteArray>): ByteArray {
        val out = ArrayList<Byte>()
        fun put(text: String, at: Int, block: ByteArray) {
            text.toByteArray(Charsets.US_ASCII).copyInto(block, at)
        }
        for ((name, data) in files) {
            val header = ByteArray(512)
            put(name, 0, header)
            put("0000644\u0000", 100, header)
            put("%011o\u0000".format(data.size), 124, header)
            put("%011o\u0000".format(1700000000), 136, header)
            header[156] = '0'.code.toByte()
            put("ustar\u0000", 257, header)
            put("00", 263, header)
            for (i in 148 until 156) header[i] = ' '.code.toByte()
            val checksum = header.sumOf { it.toInt() and 0xFF }
            put("%06o\u0000 ".format(checksum), 148, header)
            out.addAll(header.toList())
            out.addAll(data.toList())
            repeat((512 - data.size % 512) % 512) { out.add(0) }
        }
        repeat(1024) { out.add(0) }
        return out.toByteArray()
    }

    private fun List<Byte>.toByteArray() = ByteArray(size) { this[it] }

    // ---------------------------------------------------------------
    // tar, plain and wrapped
    // ---------------------------------------------------------------

    @Test
    fun aPlainTarListsAndOpens() {
        val archive = source(tar(mapOf("hello.txt" to HELLO, "dir/notes.md" to NOTES)))
        val entries = ArchiveFormats.list(archive, "tar")
        assertThat(entries.map { it.path }).containsExactly("hello.txt", "dir/notes.md")
        assertThat(String(archive.read(entries.named("hello.txt")))).isEqualTo("Hello archive world!\n")
        assertThat(archive.read(entries.named("dir/notes.md"))).isEqualTo(NOTES)
        assertThat(entries.all { it.readable }).isTrue()
    }

    @Test
    fun wrappedTarsListAndOpen() {
        for ((format, packed) in listOf(
            "tar.gz" to TAR_GZ, "tar.bz2" to TAR_BZ2, "tar.xz" to TAR_XZ,
        )) {
            val entries = ArchiveFormats.listStream(
                ByteArrayInputStream(bytes(packed)), format, "files.$format",
            )
            assertThat(entries.map { it.path }).containsExactly("hello.txt", "dir/notes.md")
            val opened = ArchiveFormats.openStream(
                ByteArrayInputStream(bytes(packed)), entries.named("dir/notes.md").location,
            ).use { it.readBytes() }
            assertThat(opened).isEqualTo(NOTES)
        }
    }

    @Test
    fun aLoneCompressedFileIsOneEntry() {
        for ((format, packed, name) in listOf(
            Triple("bz2", LONE_BZ2, "note.txt.bz2"),
            Triple("xz", LONE_XZ, "note.txt.xz"),
        )) {
            val entries = ArchiveFormats.listStream(
                ByteArrayInputStream(bytes(packed)), format, name,
            )
            assertThat(entries.map { it.path }).containsExactly("note.txt")
            val opened = ArchiveFormats.openStream(
                ByteArrayInputStream(bytes(packed)), entries[0].location,
            ).use { it.readBytes() }
            assertThat(String(opened)).isEqualTo("just one file\n")
        }
    }

    @Test
    fun xzFiltersAreUndone() {
        val bcj = XzInputStream(ByteArrayInputStream(bytes(XZ_BCJ))).use { it.readBytes() }
        assertThat(bcj.size).isEqualTo(255)
        assertThat(String(bcj.copyOfRange(250, 255))).isEqualTo("hello")
        val delta = XzInputStream(ByteArrayInputStream(bytes(XZ_DELTA))).use { it.readBytes() }
        assertThat(delta).isEqualTo(ByteArray(1024) { (it % 256).toByte() })
    }

    // ---------------------------------------------------------------
    // RAR
    // ---------------------------------------------------------------

    @Test
    fun rar4StoredOpensAndPackedIsListedOnly() {
        val archive = source(bytes(RAR4))
        val entries = ArchiveFormats.list(archive, "rar")
        assertThat(entries.map { it.path }).containsExactly("hello.txt", "packed.bin")
        assertThat(String(archive.read(entries.named("hello.txt"))))
            .isEqualTo("Hello archive world!\n")
        assertThat(entries.named("hello.txt").readable).isTrue()
        assertThat(entries.named("packed.bin").readable).isFalse()
    }

    @Test
    fun rar5StoredOpensAndPackedIsListedOnly() {
        val archive = source(bytes(RAR5))
        val entries = ArchiveFormats.list(archive, "rar")
        assertThat(entries.map { it.path }).containsExactly("hello.txt", "packed.bin")
        assertThat(String(archive.read(entries.named("hello.txt"))))
            .isEqualTo("Hello archive world!\n")
        assertThat(entries.named("packed.bin").readable).isFalse()
    }

    // ---------------------------------------------------------------
    // 7z
    // ---------------------------------------------------------------

    @Test
    fun sevenZipCopyOpensEveryFile() {
        val archive = source(bytes(SEVEN_COPY))
        val entries = ArchiveFormats.list(archive, "7z")
        assertThat(entries.map { it.path }).containsExactly("hello.txt", "dir/notes.md")
        assertThat(String(archive.read(entries.named("hello.txt"))))
            .isEqualTo("Hello archive world!\n")
        assertThat(archive.read(entries.named("dir/notes.md"))).isEqualTo(NOTES)
    }

    @Test
    fun sevenZipLzma2SolidOpensTheSecondFileToo() {
        val archive = source(bytes(SEVEN_LZMA2))
        val entries = ArchiveFormats.list(archive, "7z")
        assertThat(entries.map { it.path }).containsExactly("hello.txt", "dir/notes.md")
        assertThat(archive.read(entries.named("dir/notes.md"))).isEqualTo(NOTES)
        assertThat(String(archive.read(entries.named("hello.txt"))))
            .isEqualTo("Hello archive world!\n")
    }

    @Test
    fun sevenZipPpmdIsListedOnly() {
        val entries = ArchiveFormats.list(source(bytes(SEVEN_PPMD)), "7z")
        assertThat(entries.map { it.path }).containsExactly("hello.txt")
        assertThat(entries[0].readable).isFalse()
    }

    @Test
    fun formatIsReadFromTheBytesAndTheName() {
        assertThat(ArchiveFormats.formatOf("a.cbr", bytes(RAR4))).isEqualTo("rar")
        assertThat(ArchiveFormats.formatOf("a.cb7", bytes(SEVEN_COPY))).isEqualTo("7z")
        assertThat(ArchiveFormats.formatOf("a.tgz", bytes(TAR_GZ))).isEqualTo("tar.gz")
        assertThat(ArchiveFormats.formatOf("a.tar.bz2", bytes(TAR_BZ2))).isEqualTo("tar.bz2")
        assertThat(ArchiveFormats.formatOf("a.txz", bytes(TAR_XZ))).isEqualTo("tar.xz")
        assertThat(ArchiveFormats.formatOf("a.tar", tar(mapOf("x" to HELLO)))).isEqualTo("tar")
    }

    private companion object {
        val HELLO = "Hello archive world!\n".toByteArray()
        val NOTES = ("# Notes\n" + "x".repeat(100)).toByteArray()
        private const val TAR_GZ =
            "H4sIAIcJNGsC/+3TsQ6CMBSF4c48RY07XmpLX8HJdyDSBBKUpFTl8QU2nRUH/m85yV3ucHKa0HV9nsakfkcmpbVLTj5TxDhV" +
            "WGes92KXuy+dKC1qBfchVXF6qbbpNPevq3hp2kfQzz529S5T2Iq6jYdbn8KQX+t/7b9w9n3/hZijZ/9r2Ovz3H42roC1AQAA" +
            "AAAAAAAAAAAAfN8L7cyyCwAoAAA="
        private const val TAR_BZ2 =
            "QlpoOTFBWSZTWccBbrwAAJhfic4QaAH/gABBBIBuZ5/AIAAAQAgIIACUCVASemp6g9Ro0aekBtTT01BJSaACDTBoI0eoBjn0" +
            "mwwZKxJJ0YIRbE8sJwaWtgIxCGC4+WkcvG+tjIXDyCRA8gKAMe7AOsRos5qcX4PFsJFo1Cmi3FskmppHbYUSdhcZzrT39cVz" +
            "kx+I8ymornpQ0T8tKl8xhCg7pZckrgIQH8XckU4UJDHAW68A"
        private const val TAR_XZ =
            "/Td6WFoAAATm1rRGAgAhARYAAAB0L+Wj4Cf/AJ1dADQZSe6N8LrI/5v/8gxprxHrY1SJHfcsh+67QWphmeHQ1+M5DEEuL7m0" +
            "TCo9wUFQIgNTFXesrNPX2poCW+3NSRVJvPnkKzJrLEgLgCLB6NDXJE2biYpWtm32jWE8IYcPT6jNVyr4kJOnTMQFq1APn7k0" +
            "nUzj/CM5quZz1LKdD92261A/P5fLw1/2pkym7zTkgyMSa5dWidJ83azqiQAAAAAAYOg9MPralWIAAbkBgFAAAFsnFUKxxGf7" +
            "AgAAAAAEWVo="
        private const val LONE_BZ2 =
            "QlpoOTFBWSZTWU6/JXEAAAPRgAAQQAADNY4AIAAxA0DQIAaGjpwyrsbJJ8XckU4UJBOvyVxA"
        private const val LONE_XZ =
            "/Td6WFoAAArh+wyhAgAhARYAAAB0L+WjAQANanVzdCBvbmUgZmlsZQoAAAAUNojqShgxMq5pTW3XtcSVVrm74hNBMvb74EC6" +
            "a9+K4AABPg5Rg/uGGJtLmgEAAAAAClla"
        private const val XZ_BCJ =
            "/Td6WFoAAATm1rRGAgEEACEBFgANhjUf4AD+AGNdAHQBPBk99LR424pjBjGgvXj9sLsCOrJIjvmhwpDMBdlIvHRMQx+4T26M" +
            "RTtZkSPuigJVCi40mY6YgXjf2aVS8JbDjLnaBkkwWZXTdkZoQ9S4Wal4ZNMsPV6G0UiVhEHWACelcwAAvxkZCGo8QFAAAX//" +
            "AQAAACDL+UuxxGf7AgAAAAAEWVo="
        private const val XZ_DELTA =
            "/Td6WFoAAATm1rRGAgEDAQAhARZ5IMTu4AP/AA1dAAAAlSK/jC68AsqFzwAAAAAAAMSJx421H9UAASmACAAAAF4YpJexxGf7" +
            "AgAAAAAEWVo="
        private const val RAR4 =
            "UmFyIRoHAAAAcwAADQAAAAAAAAAAAHQAgC0AFQAAABUAAAAVAAAAAgAAAAAAAAAAADAJAAAAAABoZWxsby50eHRIZWxsbyBh" +
            "cmNoaXZlIHdvcmxkIQoAAHQAgC4ACgAAAAoAAAAKAAAAAgAAAAAAAAAAADMKAAAAAABwYWNrZWQuYmluAAAAAAAAAAAAAAAA" +
            "ewAABwA="
        private const val RAR5 =
            "UmFyIRoHAQAAAAAAAwEAAAAAAAASAgIVABUAAAAJaGVsbG8udHh0SGVsbG8gYXJjaGl2ZSB3b3JsZCEKAAAAABQCAgoACgCA" +
            "AwAKcGFja2VkLmJpbgAAAAAAAAAAAAAAAAAAAwUAAA=="
        private const val SEVEN_COPY =
            "N3q8ryccAARGn5MlgQAAAAAAAABSAAAAAAAAAOLayM9IZWxsbyBhcmNoaXZlIHdvcmxkIQojIE5vdGVzCnh4eHh4eHh4eHh4" +
            "eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4eHh4" +
            "eHh4eHh4eHh4eHh4eHh4eHgBBAYAAQmAgQAHCwEAAREAAQEMgIEACA0CCRUAAAUCES8AaABlAGwAbABvAC4AdAB4AHQAAABk" +
            "AGkAcgAvAG4AbwB0AGUAcwAuAG0AZAAAAAAA"
        private const val SEVEN_LZMA2 =
            "N3q8ryccAASFXyTdMgAAAAAAAABTAAAAAAAAAHYnoIPgAIAAKl0AJBlJmG8QFEiblrhrtkujVEh8F7VAO6bwmZItAvZjBw5/" +
            "X303///vHIAAAAEEBgABCTIABwsBAAExIQEBAQAMgIEACA0CCRUAAAUCES8AaABlAGwAbABvAC4AdAB4AHQAAABkAGkAcgAv" +
            "AG4AbwB0AGUAcwAuAG0AZAAAAAAA"
        private const val SEVEN_PPMD =
            "N3q8ryccAASvWFiwCgAAAAAAAAA5AAAAAAAAALKBCyIAAAAAAAAAAAAAAQQGAAEJCgAHCwEAATQDBAEBAQEFAAAAAAAMFQAA" +
            "BQERFQBoAGUAbABsAG8ALgB0AHgAdAAAAAAA"
    }
}
