package de.felixnuesse.extract.settings.language

import android.app.Dialog
import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.Dialogs.DialogButtons
import ca.pkay.rcloneexplorer.Dialogs.DialogRadioOption
import ca.pkay.rcloneexplorer.Dialogs.DialogTitle
import ca.pkay.rcloneexplorer.Dialogs.composeDialog
import ca.pkay.rcloneexplorer.R
import ca.pkay.rcloneexplorer.designsystem.RoundSyncCard
import java.util.Locale

internal const val LANGUAGE_PICKER_TITLE_TAG = "language_picker_title"
internal const val LANGUAGE_PICKER_LIST_TAG = "language_picker_list"

internal fun languageOptionTag(locale: Locale): String = "language_option_${locale.toLanguageTag()}"

private const val KEY_SELECTED_LOCALE = "language_picker_selected_locale"
private val LanguageListMaxHeight = 360.dp

class LanguagePickerDialog : DialogFragment() {
    fun interface OnLocaleSelected {
        fun onLocaleSelected(locale: Locale)
    }

    private var options by mutableStateOf<List<LanguageOption>>(emptyList())
    private var selectedLocale by mutableStateOf<Locale?>(null)

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val picker = LanguagePicker(requireContext())
        options = picker.languageOptions()
        selectedLocale =
            restoreSelection(savedState = savedInstanceState, options = options)
                ?: picker.initialSelection(options)?.locale
        return composeDialog {
            LanguagePickerContent(
                options = options,
                selectedLocale = selectedLocale,
                onSelect = { selectedLocale = it },
                onDismiss = { dismiss() },
                onConfirm = ::confirmSelection,
            )
        }
    }

    private fun restoreSelection(
        savedState: Bundle?,
        options: List<LanguageOption>,
    ): Locale? {
        val savedTag = savedState?.getString(KEY_SELECTED_LOCALE) ?: return null
        return options.firstOrNull { it.tag == savedTag }?.locale
    }

    private fun confirmSelection() {
        val selected = selectedLocale ?: return
        val picker = LanguagePicker(requireContext())
        val listener = parentFragment as? OnLocaleSelected ?: activity as? OnLocaleSelected
        dismiss()
        picker.setLanguage(selected)
        listener?.onLocaleSelected(selected)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_SELECTED_LOCALE, selectedLocale?.toLanguageTag())
    }

    companion object {
        const val TAG = "language_picker_dialog"
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun LanguagePickerContent(
    options: List<LanguageOption>,
    selectedLocale: Locale?,
    onSelect: (Locale) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    DialogTitle(
        text = stringResource(R.string.pref_locale_dlg_title),
        modifier =
            Modifier
                .testTag(LANGUAGE_PICKER_TITLE_TAG)
                .semantics { testTagsAsResourceId = true },
    )
    RoundSyncCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(vertical = 4.dp),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = LanguageListMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup()
                    .semantics { testTagsAsResourceId = true }
                    .testTag(LANGUAGE_PICKER_LIST_TAG),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            options.forEach { option ->
                DialogRadioOption(
                    label = option.label,
                    selected = option.locale == selectedLocale,
                    onClick = { onSelect(option.locale) },
                    modifier =
                        Modifier
                            .testTag(languageOptionTag(option.locale))
                            .semantics { testTagsAsResourceId = true },
                )
            }
        }
    }
    DialogButtons(
        negativeText = stringResource(R.string.cancel),
        positiveText = stringResource(R.string.select),
        onNegative = onDismiss,
        onPositive = onConfirm,
        positiveEnabled = selectedLocale != null,
    )
}
