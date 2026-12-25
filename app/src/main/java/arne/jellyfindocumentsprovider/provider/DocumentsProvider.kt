package arne.jellyfindocumentsprovider.provider

import android.content.Context
import android.database.Cursor
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsProvider
import arne.jellyfindocumentsprovider.Application
import arne.jellyfindocumentsprovider.data.AppDependencies
import java.io.FileNotFoundException
import java.util.concurrent.atomic.AtomicLong
import logcat.LogPriority
import logcat.logcat

class DocumentsProvider : DocumentsProvider() {
    private val providerContext: Context by lazy { context!! }
    private val storageManager: StorageManager by lazy { providerContext.getSystemService(Context.STORAGE_SERVICE) as StorageManager }
    private val filesystem get() = AppDependencies.filesystemService

    // Local descriptors only dispatch close notifications. Proxy reads can block on the network.
    private val localCloseHandler by lazy {
        Handler(HandlerThread("cachedFileClose").apply { start() }.looper)
    }
    private val traceCounter = AtomicLong()

    override fun onCreate(): Boolean {
        (context?.applicationContext as? Application)?.initializeIfNeeded()
        return true
    }

    override fun queryRoots(projection: Array<String>?): Cursor =
        filesystem.getRoots().rootCursor(projection)

    override fun queryDocument(documentId: String?, projection: Array<String>?): Cursor {
        val fields = DocumentProjection(projection)
        return fields.cursor(listOfNotNull(filesystem.getOne(documentId, fields.needsMetadata)))
    }

    override fun queryChildDocuments(
        parentDocumentId: String?, projection: Array<String>?, sortOrder: String?
    ): Cursor {
        val fields = DocumentProjection(projection)
        return fields.cursor(filesystem.getChildren(parentDocumentId, fields.needsMetadata))
    }

    override fun isChildDocument(parent: String?, document: String?) =
        filesystem.isChild(parent, document)

    override fun findDocumentPath(
        parentDocumentId: String?,
        childDocumentId: String?
    ): DocumentsContract.Path {
        val vPath = filesystem.resolve(childDocumentId)
            ?: throw FileNotFoundException("Document not found: $childDocumentId")
        val path = vPath.ancestors()
        if (parentDocumentId == null) return DocumentsContract.Path(vPath.server.uuid, path)
        val start = path.indexOf(parentDocumentId)
        if (start < 0) throw FileNotFoundException("Document outside requested tree")
        return DocumentsContract.Path(null, path.drop(start))
    }

    @Throws(FileNotFoundException::class)
    override fun openDocument(
        documentId: String, mode: String?, signal: CancellationSignal?
    ): ParcelFileDescriptor {
        if (mode != "r") throw FileNotFoundException("Audio files are read-only")
        val startTime = System.currentTimeMillis()
        val traceId = traceCounter.incrementAndGet().toString()
        val (vf, factory) = filesystem.openAudio(documentId)
            ?: throw FileNotFoundException("Document not found: $documentId")
        val reader = RandomAccessBucket.open(factory, vf, traceId)
        val modeReadOnly = ParcelFileDescriptor.MODE_READ_ONLY
        var proxyThread: HandlerThread? = null
        fun release() {
            try {
                RandomAccessBucket.release(vf.documentId)
            } finally {
                proxyThread?.quitSafely()
            }
        }
        try {
            val local = reader.completeFile()
            val descriptor = if (local != null) {
                ParcelFileDescriptor.open(local, modeReadOnly, localCloseHandler) { release() }
            } else {
                val thread = HandlerThread("fdProxyHandler-$traceId")
                proxyThread = thread
                thread.start()
                val proxy = URLProxyFileDescriptorCallback(reader.Cursor(traceId), ::release)
                storageManager.openProxyFileDescriptor(modeReadOnly, proxy, Handler(thread.looper))
            }
            logcat(LogPriority.DEBUG) {
                "openDocument [$traceId] local=${local != null}, ${System.currentTimeMillis() - startTime}ms"
            }
            return descriptor
        } catch (e: Exception) {
            release()
            logcat(LogPriority.DEBUG) { "openDocument [$traceId] error: ${e.message}, ${System.currentTimeMillis() - startTime}ms" }
            throw e
        }
    }
}
