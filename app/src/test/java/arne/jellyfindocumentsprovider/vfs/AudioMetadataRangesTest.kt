package arne.jellyfindocumentsprovider.vfs

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioMetadataRangesTest {
    @Rule @JvmField val folder = TemporaryFolder()

    private fun writeFull(name: String, bytes: ByteArray): Pair<File, CacheChunks> {
        val file = folder.newFile(name)
        file.writeBytes(bytes)
        return file to CacheChunks(mutableListOf(0L until bytes.size.toLong()))
    }

    private fun writeSparse(name: String, chunks: List<Pair<Long, ByteArray>>): Pair<File, CacheChunks> {
        val file = folder.newFile(name)
        val cached = CacheChunks()
        RandomAccessFile(file, "rw").use { raf ->
            for ((offset, data) in chunks) {
                raf.seek(offset)
                raf.write(data)
                cached.add(offset until offset + data.size)
            }
        }
        return file to cached
    }

    private fun buildFlac(metadataBodySize: Int, totalSize: Int): ByteArray {
        val data = ByteArray(totalSize) { 0x5A }
        "fLaC".toByteArray().copyInto(data, 0)
        // First block: STREAMINFO (type 0, 34 bytes, not last)
        data[4] = 0x00
        data[5] = 0
        data[6] = 0
        data[7] = 34
        // Second block: PICTURE (type 6, metadataBodySize bytes, isLast = true)
        val picOffset = 4 + 4 + 34
        data[picOffset] = (0x80 or 6).toByte()
        data[picOffset + 1] = ((metadataBodySize ushr 16) and 0xFF).toByte()
        data[picOffset + 2] = ((metadataBodySize ushr 8) and 0xFF).toByte()
        data[picOffset + 3] = (metadataBodySize and 0xFF).toByte()
        return data
    }

    @Test
    fun flacRetainsMetadataBlocksAndProbeTailOnly() {
        val totalSize = 2 * 1024 * 1024
        val pictureSize = 300 * 1024
        val expectedHeaderEnd = 4L + 4 + 34 + 4 + pictureSize
        val (file, cached) = writeFull("track.flac", buildFlac(pictureSize, totalSize))

        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        assertEquals(
            listOf(
                0L until expectedHeaderEnd,
                (totalSize - AudioMetadataRanges.PROBE_TAIL_BYTES) until totalSize.toLong()
            ),
            retained.toList()
        )
        assertFalse(AudioMetadataRanges.isMetadataOnly(file, totalSize.toLong(), cached))
    }

    @Test
    fun id3PrefixedFlacRetainsBothId3AndFlacHeaders() {
        val totalSize = 2 * 1024 * 1024
        val id3Payload = 1024
        val id3End = 10 + id3Payload
        val data = ByteArray(totalSize)
        "ID3".toByteArray().copyInto(data, 0)
        data[3] = 3
        // Synchsafe 1024 = 0x00 0x00 0x08 0x00
        data[8] = 8
        "fLaC".toByteArray().copyInto(data, id3End)
        data[id3End + 4] = 0x80.toByte() // last block, type 0
        data[id3End + 7] = 34
        val expectedHeaderEnd = id3End + 4L + 4 + 34

        val (file, cached) = writeFull("prefixed.flac", data)
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        assertEquals(0L until expectedHeaderEnd, retained.first())
    }

    @Test
    fun waveSkipsPcmDataAndKeepsHeaderAndTrailingId3Artwork() {
        val totalSize = 3 * 1024 * 1024
        val fmtSize = 16
        val pcmSize = 2 * 1024 * 1024
        val id3Size = 400 * 1024
        val data = ByteArray(totalSize)
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        "RIFF".toByteArray().copyInto(data, 0)
        buf.putInt(4, totalSize - 8)
        "WAVE".toByteArray().copyInto(data, 8)
        // fmt chunk at 12..35
        "fmt ".toByteArray().copyInto(data, 12)
        buf.putInt(16, fmtSize)
        // data chunk at 36..(36 + 8 + pcmSize - 1)
        val dataPos = 36
        "data".toByteArray().copyInto(data, dataPos)
        buf.putInt(dataPos + 4, pcmSize)
        // trailing id3 chunk after data
        val id3Pos = dataPos + 8 + pcmSize
        "id3 ".toByteArray().copyInto(data, id3Pos)
        buf.putInt(id3Pos + 4, id3Size)

        val (file, cached) = writeFull("track.wav", data)
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        // Header through data chunk's 8-byte header + trailing id3 chunk + probe tail
        assertEquals(0L until (dataPos + 8L), retained.first())
        assertTrue(retained.any { id3Pos.toLong() in it && (id3Pos + 8L + id3Size - 1) in it })
        assertTrue(retained.offsetInChunks(dataPos + 100_000L) == null)
    }

    @Test
    fun mp4SkipsMdatAndKeepsLeadingFtypMdatHeaderAndTrailingMoov() {
        val totalSize = 3 * 1024 * 1024
        val ftypSize = 32
        val mdatSize = 2 * 1024 * 1024
        val moovSize = 512 * 1024
        val data = ByteArray(totalSize)
        val buf = ByteBuffer.wrap(data).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0, ftypSize)
        "ftyp".toByteArray().copyInto(data, 4)
        buf.putInt(ftypSize, mdatSize)
        "mdat".toByteArray().copyInto(data, ftypSize + 4)
        val moovPos = ftypSize + mdatSize
        buf.putInt(moovPos, moovSize)
        "moov".toByteArray().copyInto(data, moovPos + 4)

        val (file, cached) = writeFull("track.m4a", data)
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        assertEquals(0L until (ftypSize + 8L), retained.first())
        assertTrue(retained.any { moovPos.toLong() in it && (moovPos + moovSize - 1L) in it })
        assertTrue(retained.offsetInChunks(ftypSize + 100_000L) == null)
    }

    @Test
    fun mp3RetainsId3v2FirstFrameAndTrailingApeTag() {
        val totalSize = 2 * 1024 * 1024
        val id3Size = 200 * 1024 // 0x00 0x0C 0x40 0x00 in synchsafe? compute dynamically
        val data = ByteArray(totalSize)
        "ID3".toByteArray().copyInto(data, 0)
        data[3] = 4
        data[6] = ((id3Size ushr 21) and 0x7F).toByte()
        data[7] = ((id3Size ushr 14) and 0x7F).toByte()
        data[8] = ((id3Size ushr 7) and 0x7F).toByte()
        data[9] = (id3Size and 0x7F).toByte()
        // APEv2 footer right before 128-byte ID3v1 tail, total APE tag size = 300 KiB
        val apeSize = 300 * 1024
        val footerPos = totalSize - 128 - 32
        "APETAGEX".toByteArray().copyInto(data, footerPos)
        val le = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        le.putInt(footerPos + 12, apeSize)
        le.putInt(footerPos + 20, 1 shl 31) // has header

        val (file, cached) = writeFull("track.mp3", data)
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        val expectedHeadEnd = 10L + id3Size + 16L * 1024
        val expectedTailStart = totalSize - 128L - apeSize - 32L
        assertEquals(
            listOf(0L until expectedHeadEnd, expectedTailStart until totalSize.toLong()),
            retained.toList()
        )
    }

    @Test
    fun oggStopsBeforeFirstAudioGranuleAndKeepsTail() {
        val totalSize = 1024 * 1024
        val data = ByteArray(totalSize)
        val le = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        // Page 0 (id header, granule = 0, 1 segment of 30 bytes)
        "OggS".toByteArray().copyInto(data, 0)
        le.putLong(6, 0L)
        data[26] = 1
        data[27] = 30
        val page1 = 27 + 1 + 30
        // Page 1 (comment + artwork, granule = 0, 1 segment of 200 bytes)
        "OggS".toByteArray().copyInto(data, page1)
        le.putLong(page1 + 6, 0L)
        data[page1 + 26] = 1
        data[page1 + 27] = 200.toByte()
        val page2 = page1 + 27 + 1 + 200
        // Page 2 (first audio page, granule = 960)
        "OggS".toByteArray().copyInto(data, page2)
        le.putLong(page2 + 6, 960L)
        data[page2 + 26] = 1
        data[page2 + 27] = 100

        val (file, cached) = writeFull("track.opus", data)
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        assertEquals(0L until page2.toLong(), retained.first())
        assertTrue(retained.offsetInChunks(totalSize - 1L) != null)
        assertTrue(retained.offsetInChunks(page2 + 10_000L) == null)
    }

    @Test
    fun dsfKeepsFixedHeaderAndTrailingId3AtMetadataOffset() {
        val totalSize = 3 * 1024 * 1024
        val metadataOffset = 2L * 1024 * 1024 + 500 * 1024
        val data = ByteArray(totalSize)
        "DSD ".toByteArray().copyInto(data, 0)
        ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).putLong(20, metadataOffset)

        val (file, cached) = writeFull("track.dsf", data)
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize.toLong(), cached)
        assertEquals(listOf(0L until 92L, metadataOffset until totalSize.toLong()), retained.toList())
    }

    @Test
    fun midFileOnlyCacheHasEmptyRetainableAndIsNotMetadataOnly() {
        val totalSize = 20L * 1024 * 1024
        val (file, cached) = writeSparse(
            "middle.bin",
            listOf(10L * 1024 * 1024 to ByteArray(256 * 1024))
        )
        val retained = AudioMetadataRanges.retainableChunks(file, totalSize, cached)
        assertTrue(retained.isEmpty())
        assertFalse(AudioMetadataRanges.isMetadataOnly(file, totalSize, cached))
    }

    @Test
    fun headerAndTailScanWithinToleranceCountsAsMetadataOnly() {
        val totalSize = 20L * 1024 * 1024
        val flacHeader = buildFlac(300 * 1024, 512 * 1024) // header + ~200 KiB initial window spillover
        val (file, cached) = writeSparse(
            "scanned.flac",
            listOf(
                0L to flacHeader,
                (totalSize - 64 * 1024) to ByteArray(64 * 1024),
            )
        )
        assertTrue(AudioMetadataRanges.isMetadataOnly(file, totalSize, cached))
    }
}
