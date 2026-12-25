package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.JellyfinServer
import io.objectbox.Box

class ObjectBoxServerRepository(
    private val box: Box<JellyfinServer>
) : ServerRepository {
    override fun findById(id: Long): JellyfinServer? = box.get(id)

    override fun findAll() = box.all

    override fun put(server: JellyfinServer) {
        box.put(server)
    }

    override fun removeById(id: Long) {
        box.remove(id)
    }
}
