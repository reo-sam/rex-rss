package io.github.reosam.rex.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * The reader's `Aa` panel: theme, font, text size and line spacing, one line each, in a short panel at
 * the foot of the screen with no dimming over the post. The top of the post stays in view and changes as
 * each choice is tapped, so the panel never needs scrolling to judge a choice. Back or Done closes it.
 */
@Composable
fun TextOptionsPanel(
    options: TextOptions,
    onChange: (TextOptions) -> Unit,
    theme: ThemeChoice,
    onTheme: (ThemeChoice) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    PlatformBackHandler(enabled = true, onBack = onClose)
    Surface(
        modifier.fillMaxWidth().testTag("textOptions"),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        tonalElevation = 3.dp,
        shadowElevation = 12.dp,
    ) {
        Column(
            Modifier.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(theme.label, style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).testTag("themeName"))
                TextButton(onClick = onClose, modifier = Modifier.testTag("closeTextOptions")) { Text("Done") }
            }
            ThemeSwatchRow(theme, onTheme)
            FontChipRow(options.font) { onChange(options.copy(font = it)) }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("A", fontSize = 14.sp)
                @Suppress("DEPRECATION")
                Slider(
                    value = options.size.toFloat(),
                    onValueChange = { onChange(options.copy(size = it.roundToInt())) },
                    valueRange = 0f..(TextOptions.SIZES_PX.size - 1).toFloat(),
                    steps = TextOptions.SIZES_PX.size - 2,
                    modifier = Modifier.weight(1f).testTag("textSize").semantics { contentDescription = "Text size" },
                )
                Text("A", fontSize = 22.sp)
            }
            SpacingRow(options.spacing) { onChange(options.copy(spacing = it)) }
        }
    }
}

/** The seven themes in one row of small swatches, each its own background with "Aa" in its text colour. */
@Composable
private fun ThemeSwatchRow(selected: ThemeChoice, onSelect: (ThemeChoice) -> Unit) {
    val systemDark = isSystemInDarkTheme()
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("themeRow"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ThemeChoice.entries.forEach { choice ->
            val palette = choice.palette(systemDark)
            val isSelected = choice == selected
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(palette.background)
                    .border(
                        if (isSelected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
                        else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        CircleShape,
                    )
                    .selectable(isSelected, role = Role.RadioButton) { onSelect(choice) }
                    .semantics { contentDescription = choice.label }
                    .testTag("theme-${choice.key}"),
                contentAlignment = Alignment.Center,
            ) {
                if (choice == ThemeChoice.System) {
                    // Half light, half dark
                    Box(Modifier.size(38.dp)) {
                        Box(Modifier.size(19.dp, 38.dp).background(LightPalette.background))
                        Box(Modifier.size(19.dp, 38.dp).align(Alignment.CenterEnd).background(DarkPalette.background))
                    }
                } else {
                    Text("Aa", color = palette.scheme.onBackground, fontFamily = FontFamily.Serif, fontSize = 14.sp)
                }
            }
        }
    }
}

/** The five reader fonts in one row of short chips, scrolling sideways when large text needs it. */
@Composable
private fun FontChipRow(selected: ReaderFont, onSelect: (ReaderFont) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("fontRow"),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ReaderFont.entries.forEach { font ->
            FilterChip(
                elevation = flatFilterChipElevation(),
                selected = font == selected,
                onClick = { onSelect(font) },
                label = { Text(font.label, fontFamily = if (font.serif) FontFamily.Serif else FontFamily.SansSerif, maxLines = 1) },
                modifier = Modifier.testTag("font-${font.key}").semantics { contentDescription = font.description },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SpacingRow(selected: Int, onSelect: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        TextOptions.SPACING_NAMES.forEachIndexed { i, name ->
            SegmentedButton(
                selected = selected == i,
                onClick = { onSelect(i) },
                shape = SegmentedButtonDefaults.itemShape(i, TextOptions.SPACING_NAMES.size),
                modifier = Modifier.testTag("spacing-$name"),
            ) { Text(name, maxLines = 1) }
        }
    }
}
