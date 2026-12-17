package io.github.reosam.rex.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.github.reosam.rex.RexApp
import io.github.reosam.rex.data.Rule
import io.github.reosam.rex.data.RuleKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.withContext

/**
 * Settings → Filters: every rule, every-blog rules first, then each blog's under its name, with how many
 * posts each hides. Tapping a rule edits or deletes it. [feedId]: only that blog's own rules, as its page
 * menu opens them.
 */
@Composable
fun FiltersScreen(rex: RexApp, feedId: Long?, modifier: Modifier = Modifier, menuHint: String = "long-press") {
    var groups by remember(feedId) { mutableStateOf<List<Pair<String?, List<Rule>>>?>(null) }
    var counts by remember(feedId) { mutableStateOf<Map<Long, Int>>(emptyMap()) }
    var editing by remember(feedId) { mutableStateOf<Rule?>(null) }
    var adding by remember(feedId) { mutableStateOf(false) }
    LaunchedEffect(feedId) {
        rex.repo.ruleChanges().collect {
            val g = withContext(Dispatchers.IO) { rex.repo.rulesByBlog(feedId) }
            counts = withContext(Dispatchers.IO) { rex.repo.ruleCounts() }
            groups = g
        }
    }
    val list = groups ?: return
    LazyColumn(modifier.fillMaxSize().testTag("filtersList"), contentPadding = PaddingValues(bottom = 24.dp)) {
        item(key = "intro") {
            Text(
                if (feedId == null) "Rules hide posts in Rex only: nothing is deleted or marked read. Each hidden " +
                    "post waits in the Filtered section of its blog's page."
                else "This blog's own rules. Rules for every blog are in Settings, Filters.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
        if (list.isEmpty()) {
            item(key = "empty") {
                Text(
                    "No rules yet. To make one, $menuHint a post on Home or a blog page and choose Hide posts like this.",
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).testTag("filtersEmpty"),
                )
            }
        }
        for ((blog, rules) in list) {
            val key = rules.first().feedId?.toString() ?: "every"
            item(key = "group-$key") {
                Text(
                    blog ?: "Every blog",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                        .testTag("filtersGroup-$key"),
                )
            }
            items(rules, key = { "rule-${it.id}" }) { rule ->
                Row(
                    Modifier.fillMaxWidth().clickable { editing = rule }
                        .padding(horizontal = 16.dp, vertical = 12.dp).testTag("filterRule-${rule.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(rule.label.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    val n = counts[rule.id] ?: 0
                    Text(if (n == 1) "1 post" else "$n posts", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("filterCount-${rule.id}"))
                }
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.surfaceVariant)
            }
        }
        item(key = "add") {
            OutlinedButton(onClick = { adding = true }, modifier = Modifier.padding(16.dp).testTag("addRule")) {
                Text(if (feedId == null) "Add a rule for every blog" else "Add a rule for this blog")
            }
        }
    }
    editing?.let { rule -> EditRule(rex, rule, onDismiss = { editing = null }, blogFeedId = feedId) }
    if (adding) {
        RuleEditor(
            rex = rex,
            feedId = feedId,
            existing = null,
            initial = RuleDraft(RuleKind.TitleContains, "", everyBlog = feedId == null),
            onDismiss = { adding = false },
            onSaved = { _, _ -> adding = false },
            title = "New rule",
        )
    }
}
