package arne.jellyfindocumentsprovider.vfs

import android.content.Context
import org.jellyfin.sdk.api.client.extensions.authenticationApi
import org.jellyfin.sdk.api.client.extensions.systemApi
import org.jellyfin.sdk.model.api.AuthenticateUserByName
import org.jellyfin.sdk.model.api.AuthenticationResult
import org.jellyfin.sdk.model.api.QuickConnectDto

internal data class AuthenticatedServer(val server: JellyfinServer, val accessToken: String)

internal class JellyfinLogin(private val context: Context, private val url: String) {
    private val api = JellyfinAccessor.createJellyfin(context).createApi(baseUrl = url)

    suspend fun signIn(username: String, password: String): AuthenticatedServer {
        val result by api.authenticationApi.authenticateUserByName(AuthenticateUserByName(username = username, pw = password))
        return toAuthenticatedServer(result)
    }

    suspend fun startQuickConnect() = api.authenticationApi.initiateQuickConnect().content

    suspend fun checkQuickConnect(secret: String): AuthenticatedServer? {
        if (!api.authenticationApi.getQuickConnectState(secret).content.authenticated) return null
        val result by api.authenticationApi.authenticateWithQuickConnect(QuickConnectDto(secret = secret))
        return toAuthenticatedServer(result)
    }

    private suspend fun toAuthenticatedServer(result: AuthenticationResult): AuthenticatedServer {
        val user = requireNotNull(result.user) { "Missing Jellyfin user" }
        val accessToken = requireNotNull(result.accessToken) { "Missing access token" }
        val server = JellyfinServer(
            uuid = user.id.toString(),
            username = requireNotNull(user.name) { "Missing Jellyfin username" },
            serverName = api.systemApi.getPublicSystemInfo().content.serverName ?: "Unknown Server",
            url = url,
            library = emptyMap()
        )
        return AuthenticatedServer(server, accessToken)
    }
}
