package com.yourfinanceapp.app.ui.components

import com.yourfinanceapp.app.R
import com.yourfinanceapp.rules.text.SafeText
import com.yourfinanceapp.rules.text.TextForm
import com.yourfinanceapp.rules.text.TextKind
import com.yourfinanceapp.rules.text.TextLimits
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.text.UserText

/**
 * What a text field accepts, checked while the user types with the same rules the save uses (BR-XCT-004,
 * BR-XCT-018 to BR-XCT-020): never more than [max] characters (counted as the server counts them, so an
 * emoji is never cut in half), no line break in a one-line [kind], and a message in words as soon as the
 * text would be refused. A number field ([digits]) keeps only digits and checks its [range].
 */
data class TextSpec(
    val max: Int,
    val kind: TextKind = TextKind.NAME,
    val required: Boolean = false,
    val digits: Boolean = false,
    val range: IntRange? = null,
    /** False for a secret (a password): only its length is kept, any character is allowed. */
    val checked: Boolean = true,
) {
    /** What is kept of [typed]: cut to the limit, a one-line text on one line, a number only its digits. */
    fun accept(typed: String): String {
        if (digits) return typed.filter(Char::isDigit).take(max)
        if (!checked) return cut(typed, max)
        val oneLine = if (kind == TextKind.NAME) typed.replace(Regex("[\\r\\n\\t]+"), " ") else typed
        return cut(oneLine, max)
    }

    /** The message for [text] (a string resource with its argument), or null when it would be accepted. */
    fun problem(text: String): Pair<Int, Int?>? {
        if (digits) {
            if (text.isEmpty()) return if (required) R.string.field_required to null else null
            val n = text.toIntOrNull() ?: return R.string.field_number to null
            return range?.takeIf { n !in it }?.let { R.string.field_between to it.last }
        }
        if (!checked) return if (required && text.isEmpty()) R.string.field_required to null else null
        val clean = UserText.clean(text)
        if (UserText.isBlank(clean)) return if (required) R.string.field_required to null else null
        if (!SafeText.isSafe(clean)) return R.string.msg_rule_xct_018 to null
        if (TextForm.check(clean, kind) is RuleResult.Rejected) return R.string.field_form to null
        if (UserText.length(clean) > max) return R.string.field_too_long to max
        return null
    }

    companion object {
        fun name(required: Boolean = true) = TextSpec(TextLimits.NAME, TextKind.NAME, required)
        fun person(required: Boolean = true) = TextSpec(TextLimits.PERSON_NAME, TextKind.NAME, required)
        fun note() = TextSpec(TextLimits.NOTE, TextKind.NOTE)
        fun query() = TextSpec(TextLimits.QUERY, TextKind.NAME)
        fun email() = TextSpec(254, TextKind.NAME)
        fun secret() = TextSpec(64, checked = false)
        fun number(max: Int, range: IntRange, required: Boolean = true) = TextSpec(max, digits = true, range = range, required = required)

        /** The first [max] code points of [text]; a surrogate pair is never split. */
        fun cut(text: String, max: Int): String =
            if (text.codePointCount(0, text.length) <= max) text else text.substring(0, text.offsetByCodePoints(0, max))
    }
}
