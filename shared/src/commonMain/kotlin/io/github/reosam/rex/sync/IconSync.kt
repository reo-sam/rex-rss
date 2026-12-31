package io.github.reosam.rex.sync

import io.github.reosam.rex.data.MAX_ICON_BYTES
import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.ui.iconPicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Brings the blogs' icons to the device, each picture once. Runs when a sync has ended, so no post waits for a
 * picture, and never fails: an icon that can't be had leaves its blog with the first letter of its name.
 *
 * @param usable whether a file is a picture Rex can show as an icon; it was made by a stranger
 */
class IconSync(
    private val db: RexDatabase,
    private val usable: (ByteArray) -> Boolean = { iconPicture(it) != null },
) {
    private val q get() = db.rexQueries

    /** With Miniflux: asks the server for each icon not here yet. */
    suspend fun fromServer(source: FeedSource) {
        for (key in q.iconsWanted().executeAsList()) {
            val bytes = try {
                source.icon(key)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SourceException.Unreachable) {
                break
            } catch (e: SourceException.Unauthorized) {
                break
            } catch (e: Exception) {
                continue // this one, for now; the next sync asks again
            }
            q.putIcon(key, checked(bytes) ?: NONE)
        }
    }

    /** [bytes] when Rex can show them. */
    private suspend fun checked(bytes: ByteArray?): ByteArray? = withContext(Dispatchers.Default) {
        bytes?.takeIf { it.size <= MAX_ICON_BYTES && usable(it) }
    }

    /** Drops the pictures no blog has any more. */
    fun tidy() = q.deleteUnusedIcons()

    private companion object {
        /** What is kept for a picture Rex can't use, so it isn't asked for again. */
        val NONE = ByteArray(0)
    }
}
