package io.github.reosam.rex.data

import io.github.reosam.rex.data.RexRepository.Companion.KEY_NOT_DELETED
import io.github.reosam.rex.data.RexRepository.Companion.KEY_TO_DELETE
import io.github.reosam.rex.data.RexRepository.Companion.KEY_UNSUBSCRIBING
import io.github.reosam.rex.db.RexQueries

// Unsubscribing with Miniflux, kept in the database so that closing Rex loses none of it. Call the setters inside
// the transaction the value was read in.

/** The blogs unsubscribed from while Undo is offered, oldest first. They are hidden, and the server knows nothing. */
internal fun RexQueries.unsubscribing(): List<Long> = idsIn(getValue(KEY_UNSUBSCRIBING).executeAsOneOrNull())

internal fun RexQueries.setUnsubscribing(ids: List<Long>) = putIds(KEY_UNSUBSCRIBING, ids)

/** The blogs whose Undo has run out and that the server is still to delete: hidden, and asked for at every sync. */
internal fun RexQueries.toDelete(): List<Long> = idsIn(getValue(KEY_TO_DELETE).executeAsOneOrNull())

internal fun RexQueries.setToDelete(ids: List<Long>) = putIds(KEY_TO_DELETE, ids)

/** The blogs the server refused to delete, which are back, with its reason, until the person has been told. */
internal fun RexQueries.notDeleted(): List<Pair<Long, String>> = refusalsIn(getValue(KEY_NOT_DELETED).executeAsOneOrNull())

internal fun RexQueries.setNotDeleted(refusals: List<Pair<Long, String>>) {
    if (refusals == notDeleted()) return
    if (refusals.isEmpty()) deleteValue(KEY_NOT_DELETED)
    else putValue(KEY_NOT_DELETED, refusals.joinToString("\n") { (id, why) -> "$id ${why.replace('\n', ' ')}" })
}

internal fun idsIn(value: String?): List<Long> = value.orEmpty().split(' ').mapNotNull { it.toLongOrNull() }

internal fun refusalsIn(value: String?): List<Pair<Long, String>> = value.orEmpty().lines().mapNotNull { line ->
    line.substringBefore(' ').toLongOrNull()?.let { it to line.substringAfter(' ', "") }
}

private fun RexQueries.putIds(key: String, ids: List<Long>) {
    if (ids == idsIn(getValue(key).executeAsOneOrNull())) return
    if (ids.isEmpty()) deleteValue(key) else putValue(key, ids.joinToString(" "))
}
