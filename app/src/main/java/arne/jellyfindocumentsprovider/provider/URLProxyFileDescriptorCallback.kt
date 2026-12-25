package arne.jellyfindocumentsprovider.provider

import android.os.ProxyFileDescriptorCallback
import android.system.ErrnoException
import android.system.OsConstants
import java.io.IOException
import logcat.LogPriority
import logcat.logcat

class URLProxyFileDescriptorCallback(
    private val ra: RandomAccess,
    private val release: () -> Unit
) : ProxyFileDescriptorCallback() {
    override fun onGetSize(): Long {
        return ra.length
    }

    override fun onRead(offset: Long, size: Int, data: ByteArray): Int {
        val read = try {
            ra.read(offset, size, data)
        } catch (e: IOException) {
            logcat(LogPriority.ERROR) { "Read failed at $offset: ${e.message}" }
            throw ErrnoException("read", OsConstants.EIO, e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw ErrnoException("read", OsConstants.EINTR, e)
        }
        val length = ra.length
        when {
            read > size -> logcat(LogPriority.WARN) {
                "onRead: read > size ($read > $size) [offset=$offset, total=$length]"
            }
            read == 0 && size > 0 && offset < length -> logcat(LogPriority.WARN) {
                "onRead: zero bytes before EOF [offset=$offset, size=$size, total=$length]"
            }
        }
        return read.coerceAtLeast(0)
    }

    override fun onRelease() {
        try {
            ra.close()
        } finally {
            release()
        }
    }
}
