package arne.jellyfindocumentsprovider.vfs

import arne.jellyfindocumentsprovider.data.AppRepos

internal data class DocumentEntry(
    val documentId: String,
    val directoryName: String? = null,
    val item: ItemRecord? = null,
)

class FilesystemService(
    private val repos: AppRepos,
    private val apiFactory: (JellyfinServer) -> JellyfinApi,
) {
    internal fun resolve(document: String?) = DocumentTree(repos.server.findAll()).resolve(document)

    internal fun getRoots(): List<VPath> {
        val servers = repos.server.findAll()
        val tree = DocumentTree(servers)
        return servers.map(tree::root)
    }

    internal fun getChildren(documentId: String?, includeMetadata: Boolean): List<DocumentEntry> {
        val doc = resolve(documentId) ?: return emptyList()
        val parent = doc.path.takeUnless { it == "/" }
        val server = doc.server
        // Multiple selected libraries can share a physical parent directory.
        val seen = HashSet<String>()
        return buildList {
            for (lib in server.library.keys) {
                for (folder in repos.folderInfo.children(lib, server.id, parent)) {
                    if (seen.add(folder.path)) add(DocumentEntry(doc.documentIdFor(folder.path), folder.name))
                }
                if (includeMetadata) {
                    for (file in repos.virtualFile.children(lib, server.id, parent)) {
                        if (seen.add(file.sourcePath)) {
                            add(DocumentEntry(doc.documentIdFor(file.sourcePath), item = file.item.target))
                        }
                    }
                } else {
                    for (path in repos.virtualFile.childPaths(lib, server.id, parent)) {
                        if (seen.add(path)) add(DocumentEntry(doc.documentIdFor(path)))
                    }
                }
            }
        }
    }

    internal fun getOne(documentId: String?, includeMetadata: Boolean): DocumentEntry? {
        val doc = resolve(documentId) ?: return null
        if (doc.path == "/") return DocumentEntry(doc.documentId, doc.server.name)
        findFile(doc)?.let { file ->
            return DocumentEntry(doc.documentId, item = if (includeMetadata) file.item.target else null)
        }
        val folder = doc.server.library.keys.firstNotNullOfOrNull {
            repos.folderInfo.find(it, doc.server.id, doc.path)
        } ?: return null
        return DocumentEntry(doc.documentId, folder.name)
    }

    fun isChild(parent: String?, document: String?): Boolean {
        val tree = DocumentTree(repos.server.findAll())
        val ancestor = tree.resolve(parent) ?: return false
        val child = tree.resolve(document) ?: return false
        return ancestor.contains(child)
    }

    private fun findFile(doc: VPath): VirtualFile? = doc.server.library.keys.firstNotNullOfOrNull {
        repos.virtualFile.findByPath(it, doc.server.id, doc.path)
    }

    fun openAudio(documentId: String): Pair<VirtualFile, FileStreamFactory>? {
        val doc = resolve(documentId) ?: return null
        val vf = findFile(doc) ?: return null
        return vf to apiFactory(doc.server).getAudioStreamFactory(vf.documentId)
    }
}
