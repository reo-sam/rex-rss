package io.github.reosam.rex.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** The seven themes as swatches, each its own background with "Aa" in its text colour. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ThemePicker(selected: ThemeChoice, onSelect: (ThemeChoice) -> Unit, modifier: Modifier = Modifier) {
    val systemDark = isSystemInDarkTheme()
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ThemeChoice.entries.forEach { choice ->
            val palette = choice.palette(systemDark)
            val isSelected = choice == selected
            Column(
                Modifier.width(76.dp)
                    .selectable(isSelected, role = Role.RadioButton) { onSelect(choice) }
                    .testTag("theme-${choice.key}"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    Modifier.size(44.dp).clip(CircleShape).background(palette.background)
                        .border(
                            if (isSelected) BorderStroke(3.dp, MaterialTheme.colorScheme.primary)
                            else BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            CircleShape,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (choice == ThemeChoice.System) {
                        // Half light, half dark
                        Box(Modifier.size(44.dp)) {
                            Box(Modifier.size(22.dp, 44.dp).background(LightPalette.background))
                            Box(Modifier.size(22.dp, 44.dp).align(Alignment.CenterEnd).background(DarkPalette.background))
                        }
                    } else {
                        Text("Aa", color = palette.scheme.onBackground, fontFamily = FontFamily.Serif, fontSize = 16.sp)
                    }
                }
                Text(choice.label, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
                    color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Unspecified)
            }
        }
    }
}

/** The four reader fonts. The bundled two show as their kind here; the reader page uses the real fonts. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FontPicker(selected: ReaderFont, onSelect: (ReaderFont) -> Unit, modifier: Modifier = Modifier) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ReaderFont.entries.forEach { font ->
            FilterChip(
                selected = font == selected,
                onClick = { onSelect(font) },
                label = { Text(font.label, fontFamily = if (font.serif) FontFamily.Serif else FontFamily.SansSerif) },
                modifier = Modifier.testTag("font-${font.key}"),
            )
        }
    }
}
