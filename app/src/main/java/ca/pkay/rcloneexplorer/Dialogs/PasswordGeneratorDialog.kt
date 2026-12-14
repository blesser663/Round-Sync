package ca.pkay.rcloneexplorer.Dialogs

import android.app.Dialog
import android.os.Bundle
import android.text.TextUtils
import android.view.View
import android.widget.CheckBox
import android.widget.SeekBar
import android.widget.TextView
import androidx.fragment.app.DialogFragment
import ca.pkay.rcloneexplorer.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.security.SecureRandom
import java.util.ArrayList

class PasswordGeneratorDialog : DialogFragment() {

    private val MIN_PASSWORD_LENGTH = 4
    private val DEFAULT_PASSWORD_LENGTH = 16
    private val MAX_PASSWORD_LENGTH = 128
    private val SAVED_GENERATED_PASSWORD = "ca.pkay.rcexplorer.PasswordGeneratorDialog.GENERATED_PASSWORD"
    private val SAVED_PASSWORD_LENGTH = "ca.pkay.rcexplorer.PasswordGeneratorDialog.PASSWORD_LENGTH"
    private val SAVED_CHECKBOX_LOWERCASE = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_LOWERCASE"
    private val SAVED_CHECKBOX_UPPERCASE = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_UPPERCASE"
    private val SAVED_CHECKBOX_NUMBERS = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_NUMBERS"
    private val SAVED_CHECKBOX_SPECIAL_CHARS = "ca.pkay.rcexplorer.PasswordGeneratorDialog.CHECKBOX_SPECIAL_CHARS"

    private var callback: Callbacks? = null
    private var generatedPassword: String? = null
    private lateinit var passwordDisplay: TextView
    private lateinit var passwordLength: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var checkBoxLowerCase: CheckBox
    private lateinit var checkBoxUpperCase: CheckBox
    private lateinit var checkBoxNumbers: CheckBox
    private lateinit var checkBoxSpecialChars: CheckBox

    private val lowerCase = arrayOf("a", "b", "c", "d", "e", "f", "g", "h", "i", "j", "k", "l", "m", "n", "o", "p", "q", "r", "s", "t", "u", "v", "w", "x", "y", "z")
    private val upperCase = arrayOf("A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M", "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z")
    private val numbers = arrayOf("0", "1", "2", "3", "4", "5", "6", "7", "8", "9")
    private val specialChars = arrayOf("!", "@", "#", "$", "%", "^", "&", "*", "(", ")", "_", "-", "+", "{", "[", "}", "]", ":", ";", ",", ".", "?", "<", ">")

    interface Callbacks {
        fun onPasswordSelected(tag: String?, password: String?)
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        callback = parentFragment as Callbacks?

        val builder = MaterialAlertDialogBuilder(requireContext(), R.style.RoundedCornersDialog)

        builder.setPositiveButton(R.string.set_password_button) { _, _ ->
            callback!!.onPasswordSelected(tag, generatedPassword)
        }
        builder.setNegativeButton(R.string.cancel, null)

        val view = requireActivity().layoutInflater.inflate(R.layout.dialog_password_generator, null)

        passwordDisplay = view.findViewById(R.id.password)
        seekBar = view.findViewById(R.id.password_length_seekbar)
        passwordLength = view.findViewById(R.id.password_length)
        checkBoxLowerCase = view.findViewById(R.id.checkbox_lower_case)
        checkBoxUpperCase = view.findViewById(R.id.checkbox_upper_case)
        checkBoxNumbers = view.findViewById(R.id.checkbox_numbers)
        checkBoxSpecialChars = view.findViewById(R.id.checkbox_special_chars)

        passwordLength.text = DEFAULT_PASSWORD_LENGTH.toString()

        seekBar.progress = DEFAULT_PASSWORD_LENGTH
        seekBar.max = MAX_PASSWORD_LENGTH
        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (progress < MIN_PASSWORD_LENGTH) {
                    seekBar?.progress = MIN_PASSWORD_LENGTH
                    passwordLength.text = MIN_PASSWORD_LENGTH.toString()
                } else {
                    passwordLength.text = progress.toString()
                }
                generatePassword()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        checkBoxLowerCase.setOnCheckedChangeListener { _, _ -> generatePassword() }
        checkBoxUpperCase.setOnCheckedChangeListener { _, _ -> generatePassword() }
        checkBoxNumbers.setOnCheckedChangeListener { _, _ -> generatePassword() }
        checkBoxSpecialChars.setOnCheckedChangeListener { _, _ -> generatePassword() }

        view.findViewById<View>(R.id.lower_case).setOnClickListener {
            checkBoxLowerCase.isChecked = !checkBoxLowerCase.isChecked
        }
        view.findViewById<View>(R.id.upper_case).setOnClickListener {
            checkBoxUpperCase.isChecked = !checkBoxUpperCase.isChecked
        }
        view.findViewById<View>(R.id.numbers).setOnClickListener {
            checkBoxNumbers.isChecked = !checkBoxNumbers.isChecked
        }
        view.findViewById<View>(R.id.special_chars).setOnClickListener {
            checkBoxSpecialChars.isChecked = !checkBoxSpecialChars.isChecked
        }
        view.findViewById<View>(R.id.refresh_password).setOnClickListener { generatePassword() }

        if (savedInstanceState != null) {
            checkBoxLowerCase.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_LOWERCASE)
            checkBoxUpperCase.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_UPPERCASE)
            checkBoxNumbers.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_NUMBERS)
            checkBoxSpecialChars.isChecked = savedInstanceState.getBoolean(SAVED_CHECKBOX_SPECIAL_CHARS)
            seekBar.progress = savedInstanceState.getInt(SAVED_PASSWORD_LENGTH)
            passwordDisplay.text = savedInstanceState.getString(SAVED_GENERATED_PASSWORD)
            generatedPassword = savedInstanceState.getString(SAVED_GENERATED_PASSWORD)
        } else {
            generatePassword()
        }

        builder.setView(view)
        return builder.create()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(SAVED_GENERATED_PASSWORD, generatedPassword)
        outState.putBoolean(SAVED_CHECKBOX_LOWERCASE, checkBoxLowerCase.isChecked)
        outState.putBoolean(SAVED_CHECKBOX_UPPERCASE, checkBoxUpperCase.isChecked)
        outState.putBoolean(SAVED_CHECKBOX_NUMBERS, checkBoxNumbers.isChecked)
        outState.putBoolean(SAVED_CHECKBOX_SPECIAL_CHARS, checkBoxSpecialChars.isChecked)
        outState.putInt(SAVED_PASSWORD_LENGTH, seekBar.progress)
    }

    private fun generatePassword() {
        if (!checkBoxLowerCase.isChecked && !checkBoxUpperCase.isChecked && !checkBoxNumbers.isChecked && !checkBoxSpecialChars.isChecked) {
            generatedPassword = ""
            passwordDisplay.text = ""
            return
        }

        val charPool = ArrayList<String>()
        if (checkBoxLowerCase.isChecked) {
            charPool.addAll(lowerCase.asList())
        }
        if (checkBoxUpperCase.isChecked) {
            charPool.addAll(upperCase.asList())
        }
        if (checkBoxNumbers.isChecked) {
            charPool.addAll(numbers.asList())
        }
        if (checkBoxSpecialChars.isChecked) {
            charPool.addAll(specialChars.asList())
        }

        val length = passwordLength.text.toString().toInt()
        val password = ArrayList<String>()
        val random = SecureRandom()

        while (password.size < length) {
            password.add(charPool[random.nextInt(charPool.size)])
        }

        generatedPassword = TextUtils.join("", password)
        passwordDisplay.text = generatedPassword
    }
}
