package arne.jellyfindocumentsprovider.provider

import java.io.Closeable

interface RandomAccess : Closeable {
    val length: Long
    fun read(offset: Long, size: Int, data: ByteArray): Int
}
