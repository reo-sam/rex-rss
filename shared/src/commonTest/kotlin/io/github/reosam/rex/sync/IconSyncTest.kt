package io.github.reosam.rex.sync

import io.github.reosam.rex.data.MAX_ICON_BYTES
import io.github.reosam.rex.data.testDatabase
import io.github.reosam.rex.source.SourceException
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

/** Fetching the blogs' icons through Miniflux: each once, what can't be used never again, what isn't used away. */
class IconSyncTest {
    private val db = testDatabase()
    private val q = db.rexQueries
    private val engine = SyncEngine(db) { 1_800_000_000_000L }
    // Stands for the platform's decoder: anything that starts with a 1 is a picture
    private val icons = IconSync(db) { it.firstOrNull() == 1.toByte() }
    private val server = FakeFeedSource().apply {
        icons["miniflux-7"] = byteArrayOf(1, 7)
        icons["miniflux-8"] = byteArrayOf(1, 8)
        addFeed(1, icon = "miniflux-7")
        addFeed(2, icon = "miniflux-8")
        addFeed(3, icon = "miniflux-7")
        addFeed(4)
    }

    private fun sync() = runBlocking {
        engine.sync(server)
        icons.fromServer(server)
        icons.tidy()
    }

    private fun giveBlog2(icon: String?) {
        val at = server.feeds.indexOfFirst { it.id == 2L }
        server.feeds[at] = server.feeds[at].copy(icon = icon)
    }

    private fun usable() = q.iconUses().executeAsList().associate { it.feedId to q.iconData(it.iconId).executeAsOne().toList() }

    @Test
    fun eachPictureIsAskedForOnceHoweverManyBlogsHaveItAndHoweverOftenRexSyncs() {
        sync()
        sync()
        assertEquals(listOf("miniflux-7", "miniflux-8"), server.iconCalls.sorted())
        assertEquals(mapOf(1L to listOf<Byte>(1, 7), 2L to listOf<Byte>(1, 8), 3L to listOf<Byte>(1, 7)), usable())
    }

    @Test
    fun whatIsNoPictureOrTooLargeOrMissingIsLeftOutAndNotAskedForAgain() {
        server.icons["miniflux-7"] = byteArrayOf(9, 9)
        server.icons["miniflux-8"] = ByteArray(MAX_ICON_BYTES + 1) { 1 }
        server.addFeed(5, icon = "miniflux-404")
        sync()
        sync()
        assertEquals(3, server.iconCalls.size)
        assertEquals(emptyMap(), usable())
    }

    @Test
    fun oneThatCouldNotBeHadIsAskedForAtTheNextSyncAndTheOthersGoOn() {
        server.iconProblem = SourceException.Server(500, "trouble")
        sync()
        assertEquals(2, server.iconCalls.size, "trouble with one doesn't stop the others")
        assertEquals(emptyMap(), usable())
        server.iconProblem = SourceException.Unreachable(null)
        sync()
        assertEquals(3, server.iconCalls.size, "with no server there, the rest can wait")
        server.iconProblem = null
        sync()
        assertEquals(setOf(1L, 2L, 3L), usable().keys)
    }

    @Test
    fun aBlogsNewIconTakesThePlaceOfItsOldOneWhichGoesWhenNoBlogHasIt() {
        sync()
        giveBlog2("miniflux-9")
        server.icons["miniflux-9"] = byteArrayOf(1, 9)
        sync()
        assertEquals(listOf<Byte>(1, 9), usable()[2])
        assertEquals(2L, q.iconCount().executeAsOne(), "7 and 9; 8 is gone")
        // Unsubscribed from on the server, with the last blog that had it
        server.feeds.removeAll { it.id != 2L }
        sync()
        assertEquals(1L, q.iconCount().executeAsOne())
        assertEquals(setOf(2L), usable().keys)
    }

    @Test
    fun aBlogWhoseIconIsTakenAwayHasNone() {
        sync()
        giveBlog2(null)
        sync()
        assertEquals(setOf(1L, 3L), usable().keys)
    }
}
