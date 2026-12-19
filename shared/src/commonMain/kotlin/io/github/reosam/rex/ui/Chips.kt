package io.github.reosam.rex.ui

import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.ChipElevation
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/*
 * Rex's chips stay flat. Material's chips lift by 1 dp under the pointer, and on the desktop that shadow is
 * drawn through an unselected chip's transparent fill, so a hovered chip shows a grey ring inside and
 * outside its border. Every chip in Rex passes one of these.
 */

@Composable
fun flatFilterChipElevation(): SelectableChipElevation = FilterChipDefaults.filterChipElevation(
    elevation = 0.dp, pressedElevation = 0.dp, focusedElevation = 0.dp,
    hoveredElevation = 0.dp, draggedElevation = 0.dp, disabledElevation = 0.dp,
)

@Composable
fun flatAssistChipElevation(): ChipElevation = AssistChipDefaults.assistChipElevation(
    elevation = 0.dp, pressedElevation = 0.dp, focusedElevation = 0.dp,
    hoveredElevation = 0.dp, draggedElevation = 0.dp, disabledElevation = 0.dp,
)
