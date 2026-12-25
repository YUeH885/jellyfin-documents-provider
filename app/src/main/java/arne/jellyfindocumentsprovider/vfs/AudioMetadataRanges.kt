package arne.jellyfindocumentsprovider.vfs

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel

/**
 * Identifies container metadata and embedded cover art byte ranges within cached audio files
 * so audio payload bytes can be reclaimed without discarding tags or artwork.
 */
internal object AudioMetadataRanges {
    const val FALLBACK_HEAD_BYTES = 4L * 1024 * 1024
    const val FALLBACK_TAIL_BYTES = 256L * 1024
    const val PROBE_TAIL_BYTES = 128L * 1024
    const val MAX_METADATA_BYTES = 16L * 1024 * 1024
    const val METADATA_OVERHEAD_TOLERANCE = 512L * 1024

    private const val MP3_FIRST_FRAME_BYTES = 16L * 1024
    private const val OGG_TAIL_BYTES = 64L * 1024
    private const val DSF_HEADER_BYTES = 92L
    private const val MAX_CONTAINER_ITEMS = 4096

    fun retainableChunks(file: File, fileLength: Long, cached: CacheChunks): CacheChunks {
        if (cached.isEmpty() || !file.exists()) return CacheChunks()
        val effectiveLength = maxOf(fileLength, cached.last().last + 1L)
        if (effectiveLength <= 0L) return CacheChunks()

        val ranges = try {
            RandomAccessFile(file, "r").use { raf ->
                val reader = CachedChannelReader(raf.channel, effectiveLength, cached)
                parseContainerRanges(reader, effectiveLength)
            }
        } catch (_: Exception) {
            null
        }

        val fallback = fallbackRanges(effectiveLength)
        val candidates = if (ranges == null || ranges.isEmpty()) {
            fallback
        } else {
            val withProbeTail = buildList(ranges.size + 1) {
                addAll(ranges)
                add(tailRange(effectiveLength, PROBE_TAIL_BYTES))
            }
            val normalized = CacheChunks(withProbeTail.toMutableList())
            if (normalized.totalBytes() > MAX_METADATA_BYTES) fallback else normalized.toList()
        }
        return cached.intersect(candidates)
    }

    fun isMetadataOnly(file: File, fileLength: Long, cached: CacheChunks): Boolean {
        if (cached.isEmpty()) return false
        val retained = retainableChunks(file, fileLength, cached)
        if (retained.isEmpty()) return false
        val extra = cached.totalBytes() - retained.totalBytes()
        return extra <= METADATA_OVERHEAD_TOLERANCE
    }

    private fun fallbackRanges(length: Long): List<LongRange> = buildList {
        add(0L until minOf(length, FALLBACK_HEAD_BYTES))
        val tailStart = maxOf(0L, length - FALLBACK_TAIL_BYTES)
        if (tailStart < length) add(tailStart until length)
    }

    private fun tailRange(length: Long, bytes: Long): LongRange =
        maxOf(0L, length - bytes) until length

    private fun parseContainerRanges(reader: CachedChannelReader, length: Long): List<LongRange>? {
        val magic = reader.readBytes(0, minOf(12L, length).toInt()) ?: return null
        if (magic.size < 4) return null

        // Some FLAC or MP3 files start with an ID3v2 prefix.
        if (isId3v2(magic)) {
            val id3End = parseId3v2End(reader, 0, length) ?: return null
            val afterId3 = reader.readBytes(id3End, 4)
            if (afterId3 != null && matchesAscii(afterId3, 0, "fLaC")) {
                val flacEnd = parseFlacEnd(reader, id3End, length)
                return listOf(0L until minOf(length, flacEnd ?: id3End))
            }
            return buildList {
                add(0L until minOf(length, id3End + MP3_FIRST_FRAME_BYTES))
                parseApeTailRange(reader, length)?.let(::add)
            }
        }

        return when {
            matchesAscii(magic, 0, "fLaC") -> {
                val flacEnd = parseFlacEnd(reader, 0, length) ?: return null
                listOf(0L until minOf(length, flacEnd))
            }
            magic.size >= 12 && matchesAscii(magic, 0, "RIFF") && matchesAscii(magic, 8, "WAVE") ->
                parseWaveRanges(reader, length)
            magic.size >= 8 && matchesAscii(magic, 4, "ftyp") ->
                parseMp4Ranges(reader, length)
            matchesAscii(magic, 0, "OggS") ->
                parseOggRanges(reader, length)
            matchesAscii(magic, 0, "DSD ") ->
                parseDsfRanges(reader, length)
            else -> null
        }
    }

    private fun isId3v2(bytes: ByteArray): Boolean =
        bytes.size >= 10 &&
            bytes[0] == 'I'.code.toByte() &&
            bytes[1] == 'D'.code.toByte() &&
            bytes[2] == '3'.code.toByte() &&
            (bytes[3].toInt() and 0xFF) < 0xFF &&
            (bytes[4].toInt() and 0xFF) < 0xFF &&
            (bytes[6].toInt() and 0x80) == 0 &&
            (bytes[7].toInt() and 0x80) == 0 &&
            (bytes[8].toInt() and 0x80) == 0 &&
            (bytes[9].toInt() and 0x80) == 0

    private fun parseId3v2End(reader: CachedChannelReader, offset: Long, length: Long): Long? {
        val header = reader.readBytes(offset, 10) ?: return null
        if (!isId3v2(header)) return null
        val size = ((header[6].toLong() and 0x7F) shl 21) or
            ((header[7].toLong() and 0x7F) shl 14) or
            ((header[8].toLong() and 0x7F) shl 7) or
            (header[9].toLong() and 0x7F)
        val hasFooter = (header[5].toInt() and 0x10) != 0
        return minOf(length, offset + 10L + size + if (hasFooter) 10L else 0L)
    }

    private fun parseFlacEnd(reader: CachedChannelReader, start: Long, length: Long): Long? {
        var pos = start + 4L
        var parsedAny = false
        repeat(MAX_CONTAINER_ITEMS) {
            if (pos + 4L > length) return if (parsedAny) pos else null
            val header = reader.readBytes(pos, 4) ?: return if (parsedAny) pos else null
            val b0 = header[0].toInt() and 0xFF
            val isLast = (b0 and 0x80) != 0
            val blockType = b0 and 0x7F
            if (blockType == 127) return if (parsedAny) pos else null
            val blockLength = ((header[1].toLong() and 0xFF) shl 16) or
                ((header[2].toLong() and 0xFF) shl 8) or
                (header[3].toLong() and 0xFF)
            val next = pos + 4L + blockLength
            if (next > length) return if (parsedAny) pos else null
            pos = next
            parsedAny = true
            if (isLast) return pos
        }
        return if (parsedAny) pos else null
    }

    private fun parseWaveRanges(reader: CachedChannelReader, length: Long): List<LongRange>? {
        val kept = mutableListOf(0L until minOf(12L, length))
        var pos = 12L
        var sawData = false
        repeat(MAX_CONTAINER_ITEMS) {
            if (pos + 8L > length) return if (sawData) kept else null
            val header = reader.readBytes(pos, 8) ?: return if (sawData) kept else null
            val size = ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val padded = size + (size and 1L)
            val next = minOf(length, pos + 8L + padded)
            if (next <= pos) return if (sawData) kept else null
            if (matchesAscii(header, 0, "data")) {
                // Keep the chunk header so RIFF parsers can skip straight to trailing ID3/LIST chunks.
                kept.add(pos until minOf(length, pos + 8L))
                sawData = true
            } else {
                kept.add(pos until next)
            }
            pos = next
        }
        return if (sawData) kept else null
    }

    private fun parseMp4Ranges(reader: CachedChannelReader, length: Long): List<LongRange>? {
        val kept = mutableListOf<LongRange>()
        var pos = 0L
        var sawMdat = false
        repeat(MAX_CONTAINER_ITEMS) {
            if (pos + 8L > length) return if (sawMdat) kept else null
            val header = reader.readBytes(pos, 8) ?: return if (sawMdat) kept else null
            val size32 = ByteBuffer.wrap(header, 0, 4).order(ByteOrder.BIG_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val headerLen: Long
            val boxEnd: Long
            when (size32) {
                0L -> {
                    headerLen = 8L
                    boxEnd = length
                }
                1L -> {
                    val ext = reader.readBytes(pos + 8L, 8) ?: return if (sawMdat) kept else null
                    val largeSize = ByteBuffer.wrap(ext).order(ByteOrder.BIG_ENDIAN).long
                    headerLen = 16L
                    if (largeSize < headerLen) return if (sawMdat) kept else null
                    boxEnd = minOf(length, pos + largeSize)
                }
                else -> {
                    headerLen = 8L
                    if (size32 < headerLen) return if (sawMdat) kept else null
                    boxEnd = minOf(length, pos + size32)
                }
            }
            if (boxEnd <= pos) return if (sawMdat) kept else null
            if (matchesAscii(header, 4, "mdat")) {
                // Keep the box header so parsers can jump to a trailing moov atom without network I/O.
                kept.add(pos until minOf(length, pos + headerLen))
                sawMdat = true
            } else {
                kept.add(pos until boxEnd)
            }
            pos = boxEnd
        }
        return if (sawMdat) kept else null
    }

    private fun parseOggRanges(reader: CachedChannelReader, length: Long): List<LongRange>? {
        var pos = 0L
        var parsedHeader = false
        repeat(MAX_CONTAINER_ITEMS) {
            if (pos + 27L > length) return null
            val header = reader.readBytes(pos, 27) ?: return if (parsedHeader) {
                listOf(0L until pos, tailRange(length, OGG_TAIL_BYTES))
            } else null
            if (!matchesAscii(header, 0, "OggS")) return null
            val granule = ByteBuffer.wrap(header, 6, 8).order(ByteOrder.LITTLE_ENDIAN).long
            if (granule > 0L && parsedHeader) {
                return listOf(0L until pos, tailRange(length, OGG_TAIL_BYTES))
            }
            val segments = header[26].toInt() and 0xFF
            val table = reader.readBytes(pos + 27L, segments) ?: return null
            var bodySize = 0L
            for (b in table) bodySize += (b.toInt() and 0xFF)
            val next = pos + 27L + segments + bodySize
            if (next <= pos || next > length) return null
            pos = next
            parsedHeader = true
        }
        return null
    }

    private fun parseDsfRanges(reader: CachedChannelReader, length: Long): List<LongRange>? {
        val header = reader.readBytes(0, 28) ?: return null
        val metadataOffset = ByteBuffer.wrap(header, 20, 8).order(ByteOrder.LITTLE_ENDIAN).long
        return buildList {
            add(0L until minOf(length, DSF_HEADER_BYTES))
            if (metadataOffset in DSF_HEADER_BYTES until length) {
                add(metadataOffset until length)
            }
        }
    }

    private fun parseApeTailRange(reader: CachedChannelReader, length: Long): LongRange? {
        for (id3v1Offset in longArrayOf(0L, 128L)) {
            val footerPos = length - 32L - id3v1Offset
            if (footerPos < 0L) continue
            val footer = reader.readBytes(footerPos, 32) ?: continue
            if (!matchesAscii(footer, 0, "APETAGEX")) continue
            val tagSize = ByteBuffer.wrap(footer, 12, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            val flags = ByteBuffer.wrap(footer, 20, 4).order(ByteOrder.LITTLE_ENDIAN).int
            val hasHeader = (flags and (1 shl 31)) != 0
            val start = maxOf(0L, length - id3v1Offset - tagSize - if (hasHeader) 32L else 0L)
            return start until length
        }
        return null
    }

    private fun matchesAscii(bytes: ByteArray, offset: Int, text: String): Boolean {
        if (offset < 0 || offset + text.length > bytes.size) return false
        for (i in text.indices) {
            if (bytes[offset + i].toInt() != text[i].code) return false
        }
        return true
    }

    private class CachedChannelReader(
        private val channel: FileChannel,
        private val length: Long,
        private val cached: CacheChunks,
    ) {
        fun readBytes(offset: Long, size: Int): ByteArray? {
            if (size <= 0) return ByteArray(0)
            if (offset < 0L || offset + size > length) return null
            val range = cached.offsetInChunks(offset) ?: return null
            if (range.last < offset + size - 1L) return null
            val data = ByteArray(size)
            val buffer = ByteBuffer.wrap(data)
            var position = offset
            while (buffer.hasRemaining()) {
                val n = channel.read(buffer, position)
                if (n <= 0) return null
                position += n
            }
            return data
        }
    }
}
