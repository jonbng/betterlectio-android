package dk.betterlectio.android.feature.forside

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local-only settings for the Skema 'I dag' header. Collapsing hides it for the rest of
 * the day: we store the date, and a new day shows it again.
 */
@Singleton
class OverviewPrefs @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val prefs = context.getSharedPreferences("bl_overview", Context.MODE_PRIVATE)
    private val _collapsedOn = MutableStateFlow(prefs.getString(KEY_COLLAPSED_ON, null))

    /** ISO date the header was collapsed on, or null. */
    val collapsedOn: StateFlow<String?> = _collapsedOn.asStateFlow()

    fun isCollapsed(today: LocalDate = LocalDate.now()): Boolean = isCollapsedOn(_collapsedOn.value, today)

    fun setCollapsed(collapsed: Boolean, today: LocalDate = LocalDate.now()) {
        val value = if (collapsed) today.toString() else null
        prefs.edit { if (value == null) remove(KEY_COLLAPSED_ON) else putString(KEY_COLLAPSED_ON, value) }
        _collapsedOn.value = value
    }

    companion object {
        private const val KEY_COLLAPSED_ON = "collapsed_on"

        /** Pure rule, unit-tested: collapsed only on the day it was collapsed. */
        fun isCollapsedOn(storedIsoDate: String?, today: LocalDate): Boolean =
            storedIsoDate != null && storedIsoDate == today.toString()
    }
}
