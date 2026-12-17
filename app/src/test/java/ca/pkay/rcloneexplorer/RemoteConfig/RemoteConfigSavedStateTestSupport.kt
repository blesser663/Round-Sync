@file:Suppress("PackageNaming")

package ca.pkay.rcloneexplorer.RemoteConfig

import android.os.Bundle
import android.os.Parcel
import android.os.Parcelable

internal fun Bundle.allStrings(): List<String> {
    val strings = mutableListOf<String>()
    collectStrings(this, strings)
    val parcel = Parcel.obtain()
    try {
        parcel.writeBundle(this)
        strings += extractPrintableStrings(parcel.marshall())
    } finally {
        parcel.recycle()
    }
    return strings
}

internal fun Bundle.assertOmitsStrings(vararg secrets: String) {
    val values = allStrings()
    val leaked = secrets.firstOrNull { secret -> values.any { it.contains(secret) } }
    if (leaked != null) {
        throw AssertionError("Saved state leaked secret value")
    }
}

private fun collectStrings(
    value: Any?,
    out: MutableList<String>,
) {
    when (value) {
        null, is Boolean, is Number -> {
            Unit
        }

        is CharSequence -> {
            out += value.toString()
        }

        is Bundle -> {
            for (key in value.keySet()) {
                out += key
                collectStrings(value.get(key), out)
            }
        }

        is Map<*, *> -> {
            value.forEach { (key, item) ->
                collectStrings(key, out)
                collectStrings(item, out)
            }
        }

        is Iterable<*> -> {
            value.forEach { collectStrings(it, out) }
        }

        is Array<*> -> {
            value.forEach { collectStrings(it, out) }
        }

        is Parcelable -> {
            Unit
        }

        else -> {
            out += value.toString()
        }
    }
}

private fun extractPrintableStrings(bytes: ByteArray): List<String> {
    val result = mutableListOf<String>()
    result += extractRuns(String(bytes, Charsets.UTF_8))
    for (offset in 0..1) {
        result += extractRuns(decodeUtf16Le(bytes, offset))
    }
    return result
}

private fun decodeUtf16Le(
    bytes: ByteArray,
    offset: Int,
): String {
    val chars = CharArray((bytes.size - offset).coerceAtLeast(0) / 2)
    for (index in chars.indices) {
        val low = bytes[offset + index * 2].toInt() and 0xFF
        val high = bytes[offset + index * 2 + 1].toInt() and 0xFF
        chars[index] = (low or (high shl 8)).toChar()
    }
    return String(chars)
}

private fun extractRuns(text: String): List<String> {
    val result = mutableListOf<String>()
    val builder = StringBuilder()
    for (character in text) {
        if (isPrintable(character) && character != '\uFFFD') {
            builder.append(character)
        } else {
            if (builder.length >= MIN_PRINTABLE_RUN) result += builder.toString()
            builder.clear()
        }
    }
    if (builder.length >= MIN_PRINTABLE_RUN) result += builder.toString()
    return result
}

private fun isPrintable(character: Char): Boolean =
    character.code in 0x20..0x7E || (character.code > 0x7E && !character.isISOControl())

private const val MIN_PRINTABLE_RUN = 4
