package arne.jellyfindocumentsprovider.data.repository

import arne.jellyfindocumentsprovider.vfs.JellyfinServer

interface ServerRepository {
    fun findById(id: Long): JellyfinServer?
    fun findAll(): List<JellyfinServer>
    fun put(server: JellyfinServer)
    fun removeById(id: Long)
}
