package arne.jellyfindocumentsprovider.vfs

import org.jellyfin.sdk.model.api.BaseItemDto

private val multipleSlashes = Regex("/+")

internal fun BaseItemDto.sourcePath(): String? =
    sequenceOf(path, mediaSources?.firstOrNull()?.path)
        .filterNotNull().mapNotNull { source ->
            if (source.isBlank() || "://" in source) return@mapNotNull null
            val normalized = ("/" + source.replace('\\', '/')).replace(multipleSlashes, "/")
            normalized.takeIf { it != "/" && it.isDocumentPath() }
        }.firstOrNull()

private fun String.isDocumentPath() = this == "/" || startsWith('/') &&
    substring(1).split('/').none { it.isEmpty() || it == "." || it == ".." || '\u0000' in it }

// A provider shares one document ID namespace across all server roots.
internal class DocumentTree(private val servers: List<JellyfinServer>) {
    fun root(server: JellyfinServer) = VPath(server, if (servers.size == 1) "" else "//${server.id}", "/")

    fun resolve(documentId: String?): VPath? {
        if (documentId == null) return null
        val server = servers.singleOrNull() ?: run {
            if (!documentId.startsWith("//")) return null
            val id = documentId.substring(2).substringBefore('/').toLongOrNull() ?: return null
            servers.firstOrNull { it.id == id } ?: return null
        }
        val root = root(server)
        if (!documentId.startsWith(root.prefix)) return null
        val path = documentId.removePrefix(root.prefix)
        return if (path.isDocumentPath()) root.copy(path = path) else null
    }
}

internal data class VPath(val server: JellyfinServer, val prefix: String, val path: String) {
    val documentId get() = documentIdFor(path)

    fun documentIdFor(path: String) = if (prefix.isEmpty()) path else prefix + path

    fun contains(child: VPath) = server.id == child.server.id &&
        (path == "/" || child.path == path || child.path.startsWith("$path/"))

    fun ancestors(): List<String> = buildList {
        add(prefix + "/")
        var slash = path.indexOf('/', 1)
        while (slash >= 0) {
            add(prefix + path.substring(0, slash))
            slash = path.indexOf('/', slash + 1)
        }
        if (path != "/") add(documentId)
    }
}
