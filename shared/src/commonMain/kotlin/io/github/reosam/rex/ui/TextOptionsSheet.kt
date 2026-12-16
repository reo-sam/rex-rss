package io.github.reosam.rex.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

/**
 * The `Aa` sheet: theme, font, text size and line spacing. Each change is applied at once, so the post
 * updates behind the sheet; the scrim is light so the post stays readable.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextOptionsSheet(
    options: TextOptions,
    onChange: (TextOptions) -> Unit,
    onDismiss: () -> Unit,
    theme: ThemeChoice = ThemeChoice.System,
    onTheme: (ThemeChoice) -> Unit = {},
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        scrimColor = Color.Black.copy(alpha = 0.12f),
        modifier = Modifier.testTag("textOptions"),
    ) {
        TextOptionsControls(options, onChange, Modifier.navigationBarsPadding().verticalScroll(rememberScrollState()),
            theme, onTheme)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TextOptionsControls(
    options: TextOptions,
    onChange: (TextOptions) -> Unit,
    modifier: Modifier = Modifier,
    theme: ThemeChoice? = null,
    onTheme: (ThemeChoice) -> Unit = {},
) {
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (theme != null) {
            Text("Theme", style = MaterialTheme.typography.titleSmall)
            ThemePicker(theme, onTheme)
        }

        Text("Font", style = MaterialTheme.typography.titleSmall)
        FontPicker(options.font, { onChange(options.copy(font = it)) })

        Text("Text size", style = MaterialTheme.typography.titleSmall)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("A", fontSize = 14.sp)
            Slider(
                value = options.size.toFloat(),
                onValueChange = { onChange(options.copy(size = it.roundToInt())) },
                valueRange = 0f..(TextOptions.SIZES_PX.size - 1).toFloat(),
                steps = TextOptions.SIZES_PX.size - 2,
                modifier = Modifier.weight(1f).testTag("textSize"),
            )
            Text("A", fontSize = 22.sp)
        }

        Text("Line spacing", style = MaterialTheme.typography.titleSmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            TextOptions.SPACING_NAMES.forEachIndexed { i, name ->
                SegmentedButton(
                    selected = options.spacing == i,
                    onClick = { onChange(options.copy(spacing = i)) },
                    shape = SegmentedButtonDefaults.itemShape(i, TextOptions.SPACING_NAMES.size),
                    modifier = Modifier.testTag("spacing-$name"),
                ) { Text(name) }
            }
        }
    }
}
