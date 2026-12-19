package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Rule
import io.github.reosam.rex.data.RuleKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What a rule is about to be: its kind, value and reach. */
data class RuleDraft(val kind: RuleKind, val value: String, val everyBlog: Boolean)

/** Whether [value] is a usable value for [kind]: a phrase or tag with a letter or digit, or a whole number. */
fun ruleValueValid(kind: RuleKind, value: String): Boolean = when (kind) {
    RuleKind.Under, RuleKind.Over -> value.trim().toLongOrNull()?.let { it > 0 } == true
    else -> value.any { it.isLetterOrDigit() }
}

private fun kindLabel(kind: RuleKind) = when (kind) {
    RuleKind.TitleContains -> "Title contains"
    RuleKind.Under -> "Under N words"
    RuleKind.Over -> "Over N words"
    RuleKind.Tagged -> "Tagged"
}

/**
 * Edits a rule, or makes one. [existing] null: a new rule, starting from [initial]. [feedId]: the blog
 * "This blog" means; null when there is none (an every-blog rule opened from Settings), and then the
 * rule stays on every blog. [extra] sits above the fields: the post's words to choose from, when making
 * a rule from a post.
 *
 * Saving or deleting changes the lists at once. [onSaved] gets the rule and how many posts it hides.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RuleEditor(
    rex: RexApp,
    feedId: Long?,
    existing: Rule?,
    initial: RuleDraft,
    onDismiss: () -> Unit,
    onSaved: (Rule, Int) -> Unit = { _, _ -> },
    onDeleted: (Rule) -> Unit = {},
    extra: (@Composable (draft: RuleDraft, set: (RuleDraft) -> Unit) -> Unit)? = null,
    title: String = if (existing == null) "Hide posts like this" else "Rule",
) {
    var draft by remember(existing?.id, initial) { mutableStateOf(initial) }
    var count by remember { mutableStateOf<Int?>(null) }
    val scopeFeed = if (draft.everyBlog || feedId == null) null else feedId
    val valid = ruleValueValid(draft.kind, draft.value)

    LaunchedEffect(draft, scopeFeed) {
        count = null
        if (!valid) return@LaunchedEffect
        delay(150)
        count = withContext(Dispatchers.IO) { rex.repo.wouldHide(scopeFeed, draft.kind, draft.value) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("ruleEditor"),
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                extra?.invoke(draft) { draft = it }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in RuleKind.entries) {
                        FilterChip(
                            elevation = flatFilterChipElevation(),
                            selected = draft.kind == k,
                            onClick = {
                                if (draft.kind != k) {
                                    val lengthBoth = (k == RuleKind.Under || k == RuleKind.Over) &&
                                        (draft.kind == RuleKind.Under || draft.kind == RuleKind.Over)
                                    draft = draft.copy(kind = k, value = if (lengthBoth) draft.value else "")
                                }
                            },
                            label = { Text(kindLabel(k)) },
                            modifier = Modifier.testTag("ruleKind-${k.name}"),
                        )
                    }
                }
                OutlinedTextField(
                    value = draft.value,
                    onValueChange = { draft = draft.copy(value = it) },
                    singleLine = true,
                    label = {
                        Text(when (draft.kind) {
                            RuleKind.TitleContains -> "Words in the title"
                            RuleKind.Under, RuleKind.Over -> "Number of words"
                            RuleKind.Tagged -> "Tag"
                        })
                    },
                    keyboardOptions = if (draft.kind == RuleKind.Under || draft.kind == RuleKind.Over)
                        KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
                    modifier = Modifier.fillMaxWidth().testTag("ruleValue"),
                )
                if (feedId != null) {
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(value = draft.everyBlog, role = Role.Switch) { draft = draft.copy(everyBlog = it) }
                            .padding(vertical = 4.dp)
                            .testTag("ruleEveryBlog"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (draft.everyBlog) "Every blog" else "This blog", style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.weight(1f))
                        Text("Every blog", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(end = 8.dp))
                        Switch(checked = draft.everyBlog, onCheckedChange = null)
                    }
                } else {
                    Text("Every blog", style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(
                    when {
                        !valid -> " "
                        count == null -> "Counting…"
                        count == 1 -> "Hides 1 stored post"
                        else -> "Hides $count stored posts"
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("ruleCount"),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    val value = draft.value.trim()
                    if (existing == null) {
                        val (rule, hidden) = rex.repo.addRule(scopeFeed, draft.kind, value)
                        onSaved(rule, hidden)
                    } else {
                        rex.repo.updateRule(existing.id, scopeFeed, draft.kind, value)
                        val rule = rex.repo.rule(existing.id) ?: existing
                        onSaved(rule, rex.repo.ruleCounts()[rule.id] ?: 0)
                    }
                },
                modifier = Modifier.testTag("ruleSave"),
            ) { Text(if (existing == null) "Hide" else "Save") }
        },
        dismissButton = {
            Row {
                if (existing != null) {
                    TextButton(onClick = { rex.repo.deleteRule(existing.id); onDeleted(existing) },
                        modifier = Modifier.testTag("ruleDelete")) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("ruleCancel")) { Text("Cancel") }
            }
        },
    )
}

/** The editor for a rule that exists, starting from what it says now. [blogFeedId]: the blog page it was opened from. */
@Composable
fun EditRule(rex: RexApp, rule: Rule, onDismiss: () -> Unit, blogFeedId: Long? = null, onChanged: () -> Unit = {}) {
    RuleEditor(
        rex = rex,
        feedId = rule.feedId ?: blogFeedId,
        existing = rule,
        initial = RuleDraft(rule.kind, rule.value, everyBlog = rule.feedId == null),
        onDismiss = onDismiss,
        onSaved = { _, _ -> onChanged(); onDismiss() },
        onDeleted = { onChanged(); onDismiss() },
    )
}
