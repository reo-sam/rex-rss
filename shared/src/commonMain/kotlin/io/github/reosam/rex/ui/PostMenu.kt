package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Rule
import io.github.reosam.rex.data.RuleKind
import io.github.reosam.rex.data.roundedLength
import io.github.reosam.rex.data.tapTitleWord
import io.github.reosam.rex.data.titleTokens

/** A right click (a mouse's secondary button) anywhere on this element runs [action]: the desktop's post menu. */
fun Modifier.onSecondaryClick(action: () -> Unit): Modifier = this.then(
    Modifier.pointerInput(action) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    action()
                }
            }
        }
    }
)

/**
 * Listen next (M7 Part 3) for the post menus: queues a post to play after the one playing. Null where the
 * menus have no Listen next: the Listen button is off in Settings, or the platform can't read aloud.
 */
val LocalListenNext = compositionLocalOf<((Long) -> Unit)?> { null }

/**
 * A post row with its menu, opened by a long press or a right click: "Listen next" (when [LocalListenNext]
 * gives it) and "Hide posts like this…". Neither: a plain row with no menu.
 */
@Composable
fun PostWithMenu(
    entryId: Long,
    title: String,
    age: String,
    dimmed: Boolean,
    modifier: Modifier = Modifier,
    /** A long post's reading time, before the age; see [PostRow]. */
    length: String? = null,
    onHideLikeThis: ((Long) -> Unit)?,
    /** See [PostRow]. */
    padding: Dp = 7.dp,
    onClick: () -> Unit,
) {
    val listenNext = LocalListenNext.current
    if (onHideLikeThis == null && listenNext == null) {
        PostRow(title, age, dimmed, modifier, length = length, padding = padding, onClick = onClick)
        return
    }
    var open by remember(entryId) { mutableStateOf(false) }
    val openMenu by rememberUpdatedState({ open = true })
    Box {
        PostRow(title, age, dimmed, modifier, length = length, onMenu = { openMenu() }, padding = padding, onClick = onClick)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.testTag("postMenu")) {
            if (listenNext != null) ListenNextItem { open = false; listenNext(entryId) }
            if (onHideLikeThis != null) DropdownMenuItem(
                text = { Text("Hide posts like this…") },
                onClick = { open = false; onHideLikeThis(entryId) },
                modifier = Modifier.testTag("hideLikeThis"),
            )
        }
    }
}

/** The post menu's "Listen next". */
@Composable
fun ListenNextItem(onClick: () -> Unit) {
    DropdownMenuItem(text = { Text("Listen next") }, onClick = onClick, modifier = Modifier.testTag("listenNext"))
}

/**
 * "Hide posts like this…": the rule editor filled in from one post. The title's words are chosen by tapping
 * them; the length is offered rounded, as under and over; each tag is offered. The scope starts at This blog.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HidePostsLikeThis(rex: RexApp, entryId: Long, onDismiss: () -> Unit, onHidden: (Rule, Int) -> Unit) {
    val seed = remember(entryId) { rex.repo.ruleSeed(entryId) }
    if (seed == null) {
        LaunchedEffect(entryId) { onDismiss() }
        return
    }
    val tokens = remember(seed) { titleTokens(seed.title) }
    var run by remember(entryId) { mutableStateOf<IntRange?>(null) }
    RuleEditor(
        rex = rex,
        feedId = seed.feedId,
        existing = null,
        initial = RuleDraft(RuleKind.TitleContains, "", everyBlog = false),
        onDismiss = onDismiss,
        onSaved = onHidden,
        extra = { draft, set ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (tokens.isNotEmpty()) {
                    Caption("Words from the title")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.testTag("titleWords")) {
                        tokens.forEachIndexed { i, word ->
                            val chosen = draft.kind == RuleKind.TitleContains && run?.contains(i) == true
                            FilterChip(
                                elevation = flatFilterChipElevation(),
                                selected = chosen,
                                onClick = {
                                    val current = if (draft.kind == RuleKind.TitleContains) run else null
                                    val next = tapTitleWord(current, i)
                                    run = next
                                    set(draft.copy(kind = RuleKind.TitleContains,
                                        value = next?.let { r -> tokens.slice(r).joinToString(" ") }.orEmpty()))
                                },
                                label = { Text(word) },
                                modifier = Modifier.testTag("titleWord-$i"),
                            )
                        }
                    }
                }
                val under = roundedLength(seed.wordCount, under = true)
                val over = roundedLength(seed.wordCount, under = false)
                if (under != null) {
                    Caption("Length: about ${seed.length} words")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LengthChip(RuleKind.Under, under, draft, { run = null; set(it) })
                        if (over != null) LengthChip(RuleKind.Over, over, draft, { run = null; set(it) })
                    }
                }
                if (seed.tags.isNotEmpty()) {
                    Caption("Tags")
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        seed.tags.forEachIndexed { i, tag ->
                            FilterChip(
                                elevation = flatFilterChipElevation(),
                                selected = draft.kind == RuleKind.Tagged && draft.value == tag,
                                onClick = { run = null; set(draft.copy(kind = RuleKind.Tagged, value = tag)) },
                                label = { Text(tag) },
                                modifier = Modifier.testTag("seedTag-$i"),
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun LengthChip(kind: RuleKind, words: Long, draft: RuleDraft, set: (RuleDraft) -> Unit) {
    FilterChip(
        elevation = flatFilterChipElevation(),
        selected = draft.kind == kind && draft.value.trim() == words.toString(),
        onClick = { set(draft.copy(kind = kind, value = words.toString())) },
        label = { Text(io.github.reosam.rex.data.ruleLabel(kind, words.toString()).replaceFirstChar { it.uppercase() }) },
        modifier = Modifier.testTag("seedLength-${kind.name}"),
    )
}

@Composable
private fun Caption(text: String) {
    Text(text, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
