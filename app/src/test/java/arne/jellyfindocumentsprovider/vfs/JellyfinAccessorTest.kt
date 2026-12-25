package arne.jellyfindocumentsprovider.vfs

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.IOException
import java.net.InetSocketAddress
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.jellyfin.sdk.api.client.HttpClientOptions
import org.jellyfin.sdk.api.okhttp.OkHttpFactory
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.DeviceInfo
import org.junit.Assert.*
import org.junit.Test

class JellyfinAccessorTest {
    @Test
    fun staticAudioStreamPreservesByteOffsetsAndKeepsTokenOutOfUrl() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val itemId = "a51be78f-c14c-4112-b526-f1233243faeb"
        val request = CompletableFuture<HttpExchange>()
        server.createContext("/") { exchange ->
            request.complete(exchange)
            exchange.responseHeaders.add("Content-Range", "bytes 8-10/24")
            exchange.sendResponseHeaders(206, 3)
            exchange.responseBody.use { it.write(byteArrayOf(8, 9, 10)) }
        }
        server.start()
        try {
            val accessor = JellyfinAccessor {
                val factory = OkHttpFactory()
                factory.create(
                    "http://127.0.0.1:${server.address.port}/jellyfin", "test-token",
                    ClientInfo("Test", "1"), DeviceInfo("id", "device"), HttpClientOptions(), factory
                )
            }
            val stream = accessor.getAudioStreamFactory(itemId)(8, 10, CancelSignal())
            stream.inputStream.use {
                assertArrayEquals(byteArrayOf(8, 9, 10), it.readBytes())
            }
            val exchange = request.get()
            assertEquals("/jellyfin/Audio/$itemId/stream", exchange.requestURI.path)
            assertTrue("static=true" in exchange.requestURI.query.split('&'))
            assertFalse("test-token" in exchange.requestURI.toString())
            assertTrue(exchange.requestHeaders.getFirst("Authorization").contains("test-token"))
            assertEquals("bytes=8-10", exchange.requestHeaders.getFirst("Range"))
            assertEquals(8L..10L, stream.range)
            assertEquals(24L, stream.totalLength)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun statusHandlingCovers416UnknownTotal200AndRetryability() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val itemId = "a51be78f-c14c-4112-b526-f1233243faeb"
        var handler: (HttpExchange) -> Unit = {}
        server.createContext("/") { exchange -> handler(exchange) }
        server.start()
        try {
            val accessor = JellyfinAccessor {
                val factory = OkHttpFactory()
                factory.create(
                    "http://127.0.0.1:${server.address.port}/jellyfin", "test-token",
                    ClientInfo("Test", "1"), DeviceInfo("id", "device"), HttpClientOptions(), factory
                )
            }
            val open = accessor.getAudioStreamFactory(itemId)

            // 416 with total reports EOF without failing.
            handler = { ex ->
                ex.responseHeaders.add("Content-Range", "bytes */24")
                ex.sendResponseHeaders(416, -1)
                ex.close()
            }
            val eof = open(24, 30, CancelSignal())
            assertEquals(24L, eof.totalLength)
            assertEquals(0, eof.inputStream.use { it.readBytes().size })

            // 206 with wildcard total parses range cleanly.
            handler = { ex ->
                ex.responseHeaders.add("Content-Range", "bytes 4-6/*")
                ex.sendResponseHeaders(206, 3)
                ex.responseBody.use { it.write(byteArrayOf(4, 5, 6)) }
            }
            val wildcard = open(4, 6, CancelSignal())
            assertEquals(4L..6L, wildcard.range)
            assertNull(wildcard.totalLength)
            assertArrayEquals(byteArrayOf(4, 5, 6), wildcard.inputStream.use { it.readBytes() })

            // 200 at offset 0 succeeds; at offset > 0 fails as InvalidRangeResponse.
            handler = { ex ->
                ex.sendResponseHeaders(200, 3)
                ex.responseBody.use { it.write(byteArrayOf(1, 2, 3)) }
            }
            val full = open(0, 2, CancelSignal())
            assertEquals(3L, full.totalLength)
            assertArrayEquals(byteArrayOf(1, 2, 3), full.inputStream.use { it.readBytes() })
            assertThrows(InvalidRangeResponse::class.java) { open(1, 2, CancelSignal()).inputStream.close() }

            // 503 throws retryable IOException (not InvalidRangeResponse); 404 throws InvalidRangeResponse.
            handler = { ex ->
                ex.sendResponseHeaders(503, -1)
                ex.close()
            }
            val err503 = assertThrows(IOException::class.java) { open(0, 10, CancelSignal()).inputStream.close() }
            assertFalse(err503 is InvalidRangeResponse)

            handler = { ex ->
                ex.sendResponseHeaders(404, -1)
                ex.close()
            }
            assertThrows(InvalidRangeResponse::class.java) { open(0, 10, CancelSignal()).inputStream.close() }
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun cancelSignalAbortsBlockedAudioStreamRequest() {
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val itemId = "a51be78f-c14c-4112-b526-f1233243faeb"
        val received = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.createContext("/") { exchange ->
            received.countDown()
            release.await(5, TimeUnit.SECONDS)
            exchange.close()
        }
        server.start()
        try {
            val accessor = JellyfinAccessor {
                val factory = OkHttpFactory()
                factory.create(
                    "http://127.0.0.1:${server.address.port}/jellyfin", "test-token",
                    ClientInfo("Test", "1"), DeviceInfo("id", "device"), HttpClientOptions(), factory
                )
            }
            val cancel = CancelSignal()
            val finished = CompletableFuture<Throwable?>()
            thread {
                try {
                    accessor.getAudioStreamFactory(itemId)(0, 1023, cancel).inputStream.close()
                    finished.complete(null)
                } catch (e: Throwable) {
                    finished.complete(e)
                }
            }
            assertTrue(received.await(5, TimeUnit.SECONDS))
            cancel.cancel()
            val error = finished.get(5, TimeUnit.SECONDS)
            assertTrue("Expected IOException on cancel, got $error", error is IOException)
        } finally {
            release.countDown()
            server.stop(0)
        }
    }
}
