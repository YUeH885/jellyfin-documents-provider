package arne.jellyfindocumentsprovider.vfs

import android.content.Context
import io.objectbox.annotation.Entity
import io.objectbox.annotation.Id

@Entity
data class JellyfinServer(
    @Id var id: Long = 0,
    // Jellyfin authenticates a user, so this UUID identifies the account.
    val uuid: String,
    val url: String,
    val serverName: String,
    val library: Map<String, String>,
    val username: String,
) {
    fun asAccessor(ctx: Context, accessToken: String? = null) = JellyfinAccessor(ctx, this, accessToken)
    val name get() = "$username@$serverName"
}
