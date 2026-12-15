package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp

internal val taskDirectionLabelMaxWidth = 96.dp

internal fun taskDirectionLabelLayoutModifier(): Modifier =
    Modifier
        .padding(start = 8.dp)
        .widthIn(max = taskDirectionLabelMaxWidth)

internal fun Modifier.taskDirectionSemantics(description: String): Modifier =
    clearAndSetSemantics { contentDescription = description }
