package arne.jellyfindocumentsprovider.vfs

import android.content.Context
import arne.jellyfindocumentsprovider.BuildConfig
import arne.jellyfindocumentsprovider.vfs.JellyfinApi.Stream
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import logcat.LogPriority
import logcat.logcat
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jellyfin.sdk.Jellyfin
import org.jellyfin.sdk.api.client.ApiClient
import org.jellyfin.sdk.api.client.ApiClient.Companion.HEADER_ACCEPT
import org.jellyfin.sdk.api.client.extensions.audioApi
import org.jellyfin.sdk.api.client.extensions.libraryApi
import org.jellyfin.sdk.api.client.extensions.userViewApi
import org.jellyfin.sdk.api.client.util.AuthorizationHeaderBuilder
import org.jellyfin.sdk.createJellyfin
import org.jellyfin.sdk.model.ClientInfo
import org.jellyfin.sdk.model.api.BaseItemDtoQueryResult
import org.jellyfin.sdk.model.api.BaseItemKind
import org.jellyfin.sdk.model.api.ItemFields
import org.jellyfin.sdk.model.api.ItemSortBy
import org.jellyfin.sdk.model.api.SortOrder
import org.jellyfin.sdk.model.api.request.GetItemsRequest
import org.jellyfin.sdk.model.serializer.toUUID

class JellyfinAccessor internal constructor(createApi: () -> ApiClient) : JellyfinApi {
    private val api by lazy(createApi)

    constructor(ctx: Context, credential: JellyfinServer, accessToken: String? = null) : this({
        createJellyfin(ctx).createApi(
            baseUrl = credential.url,
            accessToken = accessToken ?: JellyfinTokenStore.resolve(ctx, credential),
        )
    })

    suspend fun libraries() =
        api.userViewApi.getUserViews().content.items

    companion object {
        // Mechanical HDD spin-up on a NAS can take 5-15 seconds; cancelled calls still abort immediately.
        private val okHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
        private val contentRangeRegex = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")
        @Volatile private var jellyfin: Jellyfin? = null

        internal fun createJellyfin(ctx: Context): Jellyfin = jellyfin ?: synchronized(this) {
            jellyfin ?: createJellyfin {
                context = ctx.applicationContext
                clientInfo = ClientInfo("JellyfinDocumentsProvider", version = BuildConfig.VERSION_NAME)
            }.also { jellyfin = it }
        }
    }

    override suspend fun queryAudioItems(
        parentId: String, startIndex: Int, limit: Int
    ): BaseItemDtoQueryResult? {
        return try {
            api.libraryApi.getItems(
                GetItemsRequest(
                    sortBy = listOf(ItemSortBy.SORT_NAME),
                    sortOrder = setOf(SortOrder.ASCENDING),
                    includeItemTypes = setOf(BaseItemKind.AUDIO),
                    recursive = true,
                    fields = setOf(
                        ItemFields.DATE_CREATED,
                        ItemFields.PATH,
                        ItemFields.MEDIA_SOURCES,
                    ),
                    enableUserData = false,
                    startIndex = startIndex,
                    enableImages = false,
                    limit = limit,
                    parentId = parentId.toUUID()
                )
            ).content
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logcat(LogPriority.ERROR) { "Jellyfin query failed: ${e.javaClass.simpleName}: ${e.message}" }
            null
        }
    }

    override fun getAudioStreamFactory(itemId: String): FileStreamFactory {
        val request by lazy {
            Request.Builder()
                .url(api.audioApi.getAudioStreamUrl(itemId.toUUID(), static = true))
                .header("Accept", HEADER_ACCEPT)
                .header("Authorization", AuthorizationHeaderBuilder.buildHeader(
                    clientName = api.clientInfo.name,
                    clientVersion = api.clientInfo.version,
                    deviceId = api.deviceInfo.id,
                    deviceName = api.deviceInfo.name,
                    accessToken = api.accessToken
                ))
                .build()
        }
        return { start, end, cancel ->
            val rangeValue = "bytes=$start-$end"
            val started = System.nanoTime()
            val baseRequest = try {
                request
            } catch (e: IllegalArgumentException) {
                throw InvalidRangeResponse(e.message ?: "Missing Jellyfin credentials")
            }
            val call = okHttpClient.newCall(
                baseRequest.newBuilder().header("Range", rangeValue).build()
            )
            cancel.attach(call::cancel)
            val response = call.execute()
            val ttfbMs = (System.nanoTime() - started) / 1_000_000
            val contentRange = response.header("Content-Range")
            val total = contentRange?.substringAfterLast('/')?.toLongOrNull()
            val range = contentRange?.toRangeHeader()
            logcat(LogPriority.DEBUG) {
                "Audio stream range=$rangeValue status=${response.code} ttfb=${ttfbMs}ms contentRange=$contentRange"
            }
            when {
                response.code == 416 && total != null && start >= total -> {
                    response.close()
                    Stream(ByteArrayInputStream(byteArrayOf()), null, total)
                }
                response.code == 206 && range?.first == start -> {
                    val body = response.body
                    Stream(body.byteStream(), range, total)
                }
                response.code == 200 && start == 0L -> {
                    val body = response.body
                    val length = body.contentLength()
                    Stream(body.byteStream(), null, length.takeIf { it >= 0 })
                }
                else -> {
                    response.close()
                    val message = "Unexpected HTTP ${response.code} for $rangeValue ($contentRange)"
                    if (response.code in listOf(408, 500, 502, 503, 504)) throw IOException(message)
                    throw InvalidRangeResponse(message)
                }
            }
        }
    }

    private fun String.toRangeHeader(): LongRange? =
        contentRangeRegex.find(this)?.let {
            val (start, end, _) = it.destructured
            return LongRange(start.toLong(), end.toLong())
        }
}
