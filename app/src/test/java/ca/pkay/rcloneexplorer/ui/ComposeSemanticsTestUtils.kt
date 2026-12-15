package ca.pkay.rcloneexplorer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsModifier

internal fun Modifier.semanticsConfigurations(): List<SemanticsConfiguration> {
    val configurations = mutableListOf<SemanticsConfiguration>()
    foldIn(Unit) { _, element ->
        if (element is SemanticsModifier) {
            configurations += element.semanticsConfiguration
        }
        Unit
    }
    return configurations
}

internal fun Modifier.singleSemanticsConfiguration(): SemanticsConfiguration {
    val configurations = semanticsConfigurations()
    check(configurations.size == 1) {
        "Expected one semantics modifier, found ${configurations.size}"
    }
    return configurations.single()
}
