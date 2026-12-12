package dk.betterlectio.android.core.i18n

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import java.util.IllegalFormatException
import java.util.Locale

/**
 * String formatting that never throws on a placeholder/argument type mismatch.
 *
 * 1.0.7 crashed for ~30 users with `IllegalFormatConversionException: d != String`
 * inside `stringResource(R.string.module_stats_line, …)`: the resource resolved on
 * device contained `%d` placeholders (the pre-September text) while the code passes
 * pre-formatted strings. Rendering text must not take the whole app down, so on a
 * mismatch every conversion is retried as `%s`, and as a last resort the raw
 * template is shown.
 */
object LenientFormat {
    private val conversion = Regex("""%(\d+\$)?[-#+ 0,(]*\d*(?:\.\d+)?[dxXoeEfgGaA]""")

    fun format(template: String, args: Array<out Any?>, locale: Locale = Locale.getDefault()): String =
        try {
            String.format(locale, template, *args)
        } catch (_: IllegalFormatException) {
            val asStrings = conversion.replace(template) { m -> "%${m.groupValues[1]}s" }
            try {
                String.format(locale, asStrings, *args)
            } catch (_: IllegalFormatException) {
                template
            }
        }
}

/** [stringResource] with [LenientFormat] instead of a crash on argument type mismatch. */
@Composable
@ReadOnlyComposable
fun lenientStringResource(@StringRes id: Int, vararg formatArgs: Any): String =
    LenientFormat.format(stringResource(id), formatArgs)
