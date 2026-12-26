package com.yourfinanceapp.app.settings.domain

import com.yourfinanceapp.rules.settings.DarkIconColors
import com.yourfinanceapp.app.core.guardedSuspend
import androidx.room.withTransaction
import com.yourfinanceapp.app.categories.domain.CategoryLabels
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.safely
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.time.ServerClock
import com.yourfinanceapp.app.planned.domain.InstallmentSchedules
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.settings.Appearance
import com.yourfinanceapp.rules.settings.AppearanceMode
import com.yourfinanceapp.rules.settings.MonthStart
import com.yourfinanceapp.rules.settings.Theme
import com.yourfinanceapp.rules.statistics.SmallExpenses
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The user's preferences (FR-SET-001 to FR-SET-005, FR-SET-008): applied on the device at once, stored in
 * the profile with `UpdatePreferences` so every device gets them (BR-AUT-010). A change waiting in the
 * outbox is kept over what the server sends until it is accepted.
 */
class SettingsUseCases(
    private val db: AppDatabase,
    private val outbox: Outbox,
    private val clock: ServerClock,
    private val language: AppLanguage,
    private val names: DefaultCategoryNames,
) {
    /** The current preferences; a new user's defaults until the profile arrives. */
    fun observe(): Flow<PreferencesEntity> = db.preferences().observe().map { it ?: PreferencesEntity() }

    suspend fun current(): PreferencesEntity = guardedSuspend("settings.current", PreferencesEntity()) { db.preferences().get() ?: PreferencesEntity()
    }

    /**
     * BR-CAT-007: the names the app writes (default categories, automatic names) follow the stored language
     * from the moment the app opens and whenever it changes on another device; each change renames them.
     */
    suspend fun followLanguage() = observe().map { it.language }.distinctUntilChanged().collect { code ->
        guardedSuspend("settings.followLanguage", Unit) {
            if (code in AppLanguage.SUPPORTED && code != language.current) {
                language.current = code
                refreshNames()
            }
        }
    }

    /** After the app starts: texts written by the app use the stored language. */
    suspend fun restore() = guardedSuspend("settings.restore", Unit) {
        language.current = current().language
    }

    /**
     * FR-SET-001, BR-SET-009: whether the app is dark now. On automatic it follows [deviceDark], the
     * device's mode as it changes; light and dark ignore it.
     */
    fun observeDark(deviceDark: Flow<Boolean>): Flow<Boolean> =
        combine(observe(), deviceDark) { preferences, dark -> Appearance.isDark(AppearanceMode.fromCode(preferences.appearanceMode), dark) }.distinctUntilChanged()

    /** FR-SET-002: the theme to use; neutral without a session. */
    fun observeTheme(signedIn: Flow<Boolean>): Flow<Theme> =
        combine(observe(), signedIn) { preferences, session -> Appearance.theme(session, Theme.fromCode(preferences.theme)) }.distinctUntilChanged()

    /**
     * The language of the app (SRC L267-269). Names the app writes follow it at once: the search keys of
     * default categories and the automatic names of planned payments (BR-CAT-007, BR-PLN-014).
     */
    suspend fun setLanguage(code: String): RuleResult<String> {
        if (code !in AppLanguage.SUPPORTED) return RuleResult.rejected("BR-XCT-008", "language")
        val result = change({ copy(language = code) }) { put("language", code) }
        if (result is RuleResult.Ok) {
            language.current = code
            refreshNames()
        }
        return result
    }

    /**
     * BR-AUT-010, AC-AUT-011-02: the language chosen before signing in. It is kept on this device only,
     * never queued: there is no user yet. Registration sends it as the language of the new profile.
     */
    suspend fun setLanguageBeforeSignIn(code: String): RuleResult<String> {
        if (code !in AppLanguage.SUPPORTED) return RuleResult.rejected("BR-XCT-008", "language")
        return safely("settings.language") {
            db.preferences().upsert(current().copy(language = code))
            language.current = code
            refreshNames()
            RuleResult.ok(ENTITY)
        }
    }

    /** FR-SET-001. */
    suspend fun setAppearanceMode(mode: AppearanceMode) = change({ copy(appearanceMode = mode.code) }) { put("appearanceMode", mode.code) }

    /** FR-SET-002. */
    suspend fun setTheme(theme: Theme) = change({ copy(theme = theme.code) }) { put("theme", theme.code) }

    /** DEC-160: white text on the feminine theme's colors (threshold 0.60 and a soft shadow). */
    suspend fun setWhiteText(on: Boolean) = change({ copy(whiteText = on) }) { put("whiteText", on) }

    /** DEC-161: the colors of the feminine icons in dark mode. */
    suspend fun setDarkIconColors(colors: DarkIconColors) = change({ copy(darkIconColors = colors.code) }) { put("darkIconColors", colors.code) }

    /** ADR-0034: the app's sounds; the phone's silent and vibrate modes always silence them. */
    suspend fun setSounds(on: Boolean) = change({ copy(soundsEnabled = on) }) { put("soundsEnabled", on) }

    /** FR-SET-003, BR-SET-002. */
    suspend fun setHideAmounts(hide: Boolean) = change({ copy(hideAmounts = hide) }) { put("hideAmounts", hide) }

    /** FR-SET-004, BR-SET-003: stored amounts do not change; only how they are shown and read. */
    suspend fun setNumberFormat(format: NumberFormat) = change({ copy(numberFormat = format.code) }) { put("numberFormat", format.code) }

    /** FR-SET-005, BR-SET-004: periods use it from now on, past ones too. */
    suspend fun setMonthStartDay(day: Int): RuleResult<String> = when (val checked = MonthStart.check(day)) {
        is RuleResult.Rejected -> checked
        is RuleResult.Ok -> change({ copy(monthStartDay = day) }) { put("monthStartDay", day) }
    }

    /** FR-SET-008, BR-SET-006. */
    suspend fun setEmailOptOut(optOut: Boolean) = change({ copy(emailOptOut = optOut) }) { put("emailOptOut", optOut) }

    /** FR-STA-026, BR-STA-017: up to how much an expense is small, in [currency]; null goes back to the suggested limit. */
    suspend fun setSmallExpenseLimit(limitMinor: Long?, currency: String): RuleResult<String> {
        if (limitMinor == null) return change({ copy(smallExpenseMinor = null, smallExpenseCurrency = null) }) { put("smallExpenseMinor", 0L) }
        return when (val checked = SmallExpenses.checkLimit(limitMinor)) {
            is RuleResult.Rejected -> checked
            is RuleResult.Ok -> change({ copy(smallExpenseMinor = limitMinor, smallExpenseCurrency = currency) }) { put("smallExpenseMinor", limitMinor); put("smallExpenseCurrency", currency) }
        }
    }

    /** BR-CAT-007, BR-PLN-014: after the language changed, here or on another device. */
    suspend fun refreshNames() {
        CategoryLabels(db, names).refresh()
        InstallmentSchedules(db, names).refreshNames()
    }

    private suspend fun change(update: PreferencesEntity.() -> PreferencesEntity, field: JsonObjectBuilder.() -> Unit): RuleResult<String> =
        safely("settings.update") {
            val time = clock.now()
            db.withTransaction {
                db.preferences().upsert(current().update())
                outbox.enqueue(COMMAND, ENTITY, buildJsonObject(field), time)
            }
            RuleResult.ok(ENTITY)
        }

    companion object {
        const val COMMAND = "UpdatePreferences"

        /** The outbox entity of preference changes, so the download keeps them while they wait. */
        const val ENTITY = "preferences"
    }
}
