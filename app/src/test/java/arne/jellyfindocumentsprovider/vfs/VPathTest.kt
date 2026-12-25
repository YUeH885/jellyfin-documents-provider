package arne.jellyfindocumentsprovider.vfs

import org.junit.Assert.*
import org.junit.Test

class VPathTest {
    private val server = JellyfinServer(
        id = 1, uuid = "user", url = "https://srv", serverName = "Server", username = "name",
        library = mapOf("library-id" to "Music library")
    )
    private val tree = DocumentTree(listOf(server))

    @Test
    fun originalPathRoundTripsWithEveryParent() {
        val folder = "/Music/ゲーム「ハミダシクリエイティブ凸」Vocal Album／Madosoft"
        val file = "$folder/1.07.Little Silent Snow.flac"
        val path = requireNotNull(tree.resolve(file))
        assertEquals(file, path.documentId)
        assertEquals(listOf("/", "/Music", folder, file), path.ancestors())
        assertTrue(tree.root(server).contains(path))
        assertTrue(tree.resolve(folder)!!.contains(path))
    }

    @Test
    fun pathComponentsAreLiteralAndCaseSensitive() {
        val id = "/Music/a_disc.1/f_50% #1 + %2F.WAV"
        val child = requireNotNull(tree.resolve(id))
        assertEquals(id, child.documentId)
        assertFalse(tree.resolve("/Music/a_disc")!!.contains(child))
        assertFalse(tree.resolve("/music")!!.contains(child))
        assertTrue(tree.resolve("/Music")!!.contains(child))
    }

    @Test
    fun malformedPathsAreRejected() {
        for (path in listOf(null, "", "relative", "/a/../b", "/a/./b", "//x", "/a/", "/a//x")) {
            assertNull(tree.resolve(path))
        }
    }

    @Test
    fun separateServerRootsDoNotShareGrants() {
        val other = server.copy(id = 2, uuid = "other")
        val combined = DocumentTree(listOf(server, other))
        val a = combined.root(server)
        val b = combined.root(other)
        assertNotEquals(a.documentId, b.documentId)
        val track = combined.resolve(b.documentId + "Music/file.mp3")!!
        assertTrue(b.contains(track))
        assertFalse(a.contains(track))
        assertEquals("/Music/file.mp3", track.path)
        assertNull(combined.resolve("/Music/file.mp3"))
    }
}
