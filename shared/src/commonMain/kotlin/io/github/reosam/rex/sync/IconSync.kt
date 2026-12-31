package io.github.reosam.rex.sync

import io.github.reosam.rex.data.MAX_ICON_BYTES
import io.github.reosam.rex.db.RexDatabase
import io.github.reosam.rex.local.IconFinder
import io.github.reosam.rex.local.stableHash
import io.github.reosam.rex.source.FeedSource
import io.github.reosam.rex.source.SourceException
import io.github.reosam.rex.ui.iconPicture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

    /**
     * In phone-only mode: looks for the icon of each blog that has none yet, on its own site. [inPages] are the
     * icons of the pages blogs were just added from, by blog. One found stays; for a blog without, the site is
     * asked again after [AGAIN_AFTER_NONE_MS], or [AGAIN_AFTER_TROUBLE_MS] when its page couldn't be read.
     */
    suspend fun fromSites(finder: IconFinder, now: Long, inPages: Map<Long, List<String>> = emptyMap()) = coroutineScope {
        val limit = Semaphore(SITES_AT_ONCE)
        q.localIconsWanted(now).executeAsList().sortedBy { it.id !in inPages }.map { blog ->
            async {
                limit.withPermit {
                    when (val found = finder.find(blog.siteUrl, blog.feedUrl, blog.feedIcon, inPages[blog.id].orEmpty())) {
                        is IconFinder.Result.Found -> {
                            // By what it is, not where it was: sites that share one keep it at addresses of their own
                            val key = "site-${found.picture.size}-${stableHash(found.picture)}"
                            db.transaction {
                                q.putIcon(key, found.picture)
                                q.setLocalIcon(key, blog.id)
                                q.setFeedIcon(key, blog.id)
                            }
                        }
                        IconFinder.Result.None -> q.setLocalIconNext(now + AGAIN_AFTER_NONE_MS, blog.id)
                        IconFinder.Result.Trouble -> q.setLocalIconNext(now + AGAIN_AFTER_TROUBLE_MS, blog.id)
                    }
                }
            }
        }.awaitAll()
        Unit
    }

    /** [bytes] when Rex can show them. */
    private suspend fun checked(bytes: ByteArray?): ByteArray? = withContext(Dispatchers.Default) {
        bytes?.takeIf { it.size <= MAX_ICON_BYTES && usable(it) }
    }

    /** Drops the pictures no blog has any more. */
    fun tidy() {
        q.deleteUnusedIcons()
    }

    companion object {
        /** What is kept for a picture Rex can't use, so it isn't asked for again. */
        private val NONE = ByteArray(0)

        private const val SITES_AT_ONCE = 3
        const val AGAIN_AFTER_NONE_MS = 30L * 24 * 60 * 60 * 1000
        const val AGAIN_AFTER_TROUBLE_MS = 24L * 60 * 60 * 1000
    }
}
