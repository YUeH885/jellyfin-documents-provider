package arne.jellyfindocumentsprovider.vfs

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult

internal class InvalidRangeResponse(message: String) : IOException(message)

class CancelSignal {
    private val latch = CountDownLatch(1)
    @Volatile var isCancelled = false
        private set
    private var onCancel: (() -> Unit)? = null

    fun attach(action: () -> Unit) {
        val runNow = synchronized(this) {
            if (isCancelled) true else {
                onCancel = action
                false
            }
        }
        if (runNow) action()
    }

    fun clear() {
        synchronized(this) { onCancel = null }
    }

    fun cancel() {
        val action = synchronized(this) {
            if (isCancelled) return
            isCancelled = true
            val current = onCancel
            onCancel = null
            current
        }
        latch.countDown()
        action?.invoke()
    }

    fun sleepOrCancelled(millis: Long): Boolean = latch.await(millis, TimeUnit.MILLISECONDS)
}

typealias FileStreamFactory = (start: Long, end: Long, cancel: CancelSignal) -> JellyfinApi.Stream

interface JellyfinApi {
    data class Stream(
        val inputStream: InputStream,
        val range: LongRange?,
        val totalLength: Long? = null,
    )

    suspend fun queryAudioItems(parentId: String, startIndex: Int = 0, limit: Int = 100): BaseItemDtoQueryResult?

    fun getAudioStreamFactory(itemId: String): FileStreamFactory
}
