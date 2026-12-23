package io.github.reosam.rex.data

import io.github.reosam.rex.data.RexRepository.Companion.KEY_UNSUBSCRIBING
import io.github.reosam.rex.db.RexQueries

/**
 * With Miniflux: the blogs unsubscribed from while Undo is offered, oldest first. They are hidden, and the server
 * has been told nothing yet. Kept in the database, so a Rex closed meanwhile can offer Undo again.
 */
internal fun RexQueries.unsubscribing(): List<Long> = idsIn(getValue(KEY_UNSUBSCRIBING).executeAsOneOrNull())

internal fun idsIn(value: String?): List<Long> = value.orEmpty().split(' ').mapNotNull { it.toLongOrNull() }

/** Call inside the transaction [unsubscribing] was read in. */
internal fun RexQueries.setUnsubscribing(ids: List<Long>) {
    if (ids == unsubscribing()) return
    if (ids.isEmpty()) deleteValue(KEY_UNSUBSCRIBING) else putValue(KEY_UNSUBSCRIBING, ids.joinToString(" "))
}
