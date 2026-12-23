package io.github.reosam.rex.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/**
 * The end of every post, as on the phone (readerEndHtml): a quiet "Not for me" beside a link to the blog's page,
 * and under them a suggested rule waiting for Hide or No. Its links are the phone's, through [open].
 */
@Composable
internal fun ReaderEndView(end: ReaderEnd, look: ReaderLook, modifier: Modifier, open: (String) -> Unit) {
    val style = look.plain(0.85f, 1.5f, look.muted)
    val round = RoundedCornerShape(6.dp)
    // Rex's own words, not the post's to select and copy
    DisableSelection {
        Column(modifier.padding(top = look.ems(2.4f)).testTag("postEnd")) {
            Box(Modifier.fillMaxWidth().height(1.dp).background(look.rule))
            Row(
                Modifier.fillMaxWidth().padding(top = look.ems(0.85f)),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
            ) {
                val color = if (end.disliked) look.ink else look.muted
                Row(
                    Modifier.clip(round)
                        .toggleable(end.disliked, role = Role.Checkbox) { open(ACTION_SCHEME + ACTION_DISLIKE) }
                        .pointerHoverIcon(PointerIcon.Hand).padding(horizontal = look.ems(0.1f), vertical = look.ems(0.3f)).testTag("notForMe"),
                    horizontalArrangement = Arrangement.spacedBy(look.ems(0.35f)), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(if (end.disliked) RexIcons.ThumbsDownOn else RexIcons.ThumbsDown, null, Modifier.size(look.ems(1.06f)), tint = color)
                    Text("Not for me", style = style.copy(color = color))
                }
                Text(
                    moreFrom(end.blogTitle), style = style, textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f, fill = false).padding(start = look.ems(0.85f)).clip(round)
                        .clickable { open(ACTION_SCHEME + ACTION_BLOG) }.pointerHoverIcon(PointerIcon.Hand)
                        .padding(vertical = look.ems(0.3f)).testTag("moreFromBlog"),
                )
            }
            val suggestion = end.suggestion
            val words = suggestion?.message ?: end.note ?: return@Column
            Column(
                Modifier.padding(top = look.ems(0.7f)).fillMaxWidth().box(look, 10.dp)
                    .padding(horizontal = look.ems(0.77f), vertical = look.ems(0.6f)).testTag("endSuggestion"),
            ) {
                Text(words, style = style.copy(color = look.ink))
                if (suggestion != null) Row(Modifier.padding(top = look.ems(0.4f)), horizontalArrangement = Arrangement.spacedBy(look.ems(1.2f))) {
                    for ((answer, action) in listOf("Hide" to ACTION_SUGGEST_HIDE, "No" to ACTION_SUGGEST_NO)) {
                        Text(
                            answer, style = style.copy(color = look.link, fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.clip(round).clickable { open("$ACTION_SCHEME$action${suggestion.id}") }
                                .pointerHoverIcon(PointerIcon.Hand).testTag("suggestion$answer"),
                        )
                    }
                }
            }
        }
    }
}
