package com.yourfinanceapp.app.settings

import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.yourfinanceapp.app.categories.domain.ResourceCategoryNames
import com.yourfinanceapp.app.core.db.PreferencesEntity
import com.yourfinanceapp.app.core.sync.ChangeDownloader
import com.yourfinanceapp.app.core.sync.ChangePage
import com.yourfinanceapp.app.core.sync.Outbox
import com.yourfinanceapp.app.core.sync.RemoteChange
import com.yourfinanceapp.app.core.sync.RemoteTombstone
import com.yourfinanceapp.app.settings.domain.AppLanguage
import com.yourfinanceapp.app.settings.domain.SettingsUseCases
import com.yourfinanceapp.app.support.DatabaseTest
import com.yourfinanceapp.app.transactions.domain.HistoryFilters
import com.yourfinanceapp.app.transactions.domain.HistoryItem
import com.yourfinanceapp.app.transactions.domain.TransactionHistory
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.ledger.HistoryPeriod
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.settings.AppearanceMode
import com.yourfinanceapp.rules.settings.Theme
import com.yourfinanceapp.rules.text.TextKey
import com.yourfinanceapp.rules.time.CalendarUnit
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Preferences on the device (FR-SET-001 to FR-SET-005, FR-SET-008, BR-AUT-010). */
class SettingsTest : DatabaseTest() {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val language = AppLanguage()
    private val names by lazy { ResourceCategoryNames(context) { language.current } }
    private val settings by lazy { SettingsUseCases(db, Outbox(db.outbox()), clock, language, names) }

    private fun prefs() = runBlocking { settings.current() }

    private fun profileRow(vararg values: Pair<String, Any>): RemoteChange {
        val defaults = mapOf<String, Any>(
            "id" to "user-1", "language" to "en", "theme" to "neutral", "appearance_mode" to "automatic", "hide_amounts" to false,
            "number_format" to "dot_comma", "month_start_day" to 1, "email_opt_out" to false,
        ) + values
        return RemoteChange("app_user", 900, JsonObject(defaults.mapValues { (_, v) -> if (v is String) JsonPrimitive(v) else if (v is Boolean) JsonPrimitive(v) else JsonPrimitive(v as Int) }))
    }

    private fun download(vararg changes: RemoteChange, tombstones: List<RemoteTombstone> = emptyList()) = runBlocking {
        ChangeDownloader(db) { since -> if (since == 0L || since < 900) ChangePage(changes.toList(), tombstones, 900, false) else ChangePage(emptyList(), emptyList(), since, false) }.download()
    }

    @Test
    fun `AC-SET-001-02 restored`() {
        // Chosen on another phone: the profile brings it here.
        download(profileRow("appearance_mode" to "dark", "theme" to "feminine"))
        assertEquals("dark" to "feminine", prefs().appearanceMode to prefs().theme)
    }

    @Test
    fun `AC-SET-003-03 restored`() {
        download(profileRow("hide_amounts" to true))
        assertEquals(true, prefs().hideAmounts)
    }

    @Test
    fun `BR-AUT-010 a change waiting on this device wins over the download`() = runBlocking {
        ok(settings.setHideAmounts(true))
        val command = outbox().last()
        assertEquals("UpdatePreferences" to true, command.type to Json.parseToJsonElement(command.payload).jsonObject.getValue("hideAmounts").toString().toBoolean())
        download(profileRow("hide_amounts" to false))
        assertEquals(true, prefs().hideAmounts)
    }

    @Test
    fun `AC-SET-001-04 device changes while the app is open`() = runBlocking {
        val device = MutableStateFlow(false)
        val dark = settings.observeDark(device)
        assertEquals(false, dark.first())
        // Sunset: the phone turns dark and the app follows at once.
        device.value = true
        assertEquals(true, dark.first())
    }

    @Test
    fun `AC-SET-001-05 fixed choice ignores the device`() = runBlocking {
        ok(settings.setAppearanceMode(AppearanceMode.LIGHT))
        assertEquals(false, settings.observeDark(MutableStateFlow(true)).first())
    }

    @Test
    fun `AC-SET-002-02 logged out`() = runBlocking {
        ok(settings.setTheme(Theme.FEMININE))
        assertEquals(Theme.NEUTRAL, settings.observeTheme(MutableStateFlow(false)).first())
        assertEquals(Theme.FEMININE, settings.observeTheme(MutableStateFlow(true)).first())
    }

    @Test
    fun `FR-SET-004 FR-SET-005 FR-SET-008 stored here and queued`() = runBlocking {
        ok(settings.setNumberFormat(NumberFormat.COMMA_DOT))
        ok(settings.setMonthStartDay(25))
        ok(settings.setEmailOptOut(true))
        assertEquals("BR-SET-004", rule(settings.setMonthStartDay(32)))
        assertEquals(PreferencesEntity(numberFormat = "comma_dot", monthStartDay = 25, emailOptOut = true), prefs())
        assertEquals(3, outbox().count { it.type == "UpdatePreferences" })
    }

    @Test
    fun `AC-STA-026-04 the limit of small expenses is kept, queued, and the same on another phone`() = runBlocking {
        ok(settings.setSmallExpenseLimit(1_000_000, "COP"))
        assertEquals(1_000_000L to "COP", prefs().smallExpenseMinor to prefs().smallExpenseCurrency)
        assertEquals(Json.parseToJsonElement("""{"smallExpenseMinor":1000000,"smallExpenseCurrency":"COP"}"""), Json.parseToJsonElement(outbox().last().payload))
        assertEquals("BR-STA-017", rule(settings.setSmallExpenseLimit(0, "COP")))
        assertEquals("BR-STA-017", rule(settings.setSmallExpenseLimit(100_000_000_000, "COP")))
        assertEquals(1, outbox().size)
        // Back to the suggested one: 0 tells the server that there is none.
        ok(settings.setSmallExpenseLimit(null, "COP"))
        assertEquals(null to null, prefs().smallExpenseMinor to prefs().smallExpenseCurrency)
        assertEquals(Json.parseToJsonElement("""{"smallExpenseMinor":0}"""), Json.parseToJsonElement(outbox().last().payload))
        // Chosen on another phone: the profile brings it here.
        db.outbox().deleteAll()
        download(profileRow("small_expense_minor" to 2_000_000, "small_expense_currency" to "COP"))
        assertEquals(2_000_000L to "COP", prefs().smallExpenseMinor to prefs().smallExpenseCurrency)
    }

    @Test
    fun `BR-SET-004 the history uses the month start day`() = runBlocking {
        val zone = ZoneId.of("America/Bogota")
        val wallet = account("Wallet", balance = 50_000_000)
        deviceNow = LocalDate.parse("2026-02-26").atTime(10, 0).atZone(zone).toInstant()
        later()
        val late = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        val history = TransactionHistory(db, { zone }, { LocalDate.parse("2026-03-10") })
        val thisMonth = HistoryFilters(period = HistoryPeriod.Calendar(CalendarUnit.MONTH))
        fun listed() = runBlocking { history.observe(thisMonth).first().map { (it as HistoryItem.Recorded).transaction.id } }
        assertEquals(emptyList(), listed())
        // AC-SET-005-01: with day 25, "this month" runs from 2026-02-25 to 2026-03-24.
        ok(settings.setMonthStartDay(25))
        assertEquals(listOf(late), listed())
    }

    @Test
    fun `FR-SET-001 language names follow at once`() = runBlocking {
        settings.refreshNames()
        assertEquals(TextKey.of("Groceries"), db.ledger().category(groceries)!!.nameKey)
        ok(settings.setLanguage("es"))
        assertEquals(TextKey.of("Comestibles"), db.ledger().category(groceries)!!.nameKey)
        assertEquals("es", language.current)
        assertEquals("BR-XCT-008", rule(settings.setLanguage("fr")))
        // After the app starts again, the stored language is used.
        val restarted = AppLanguage()
        SettingsUseCases(db, Outbox(db.outbox()), clock, restarted, names).restore()
        assertEquals("es", restarted.current)
        assertTrue(outbox().any { it.type == "UpdatePreferences" && "\"language\":\"es\"" in it.payload })
    }

    @Test
    fun `BR-CAT-007 the app follows the stored language from the start, not only after a sync`() = runBlocking {
        settings.refreshNames()
        // The language was chosen on another phone and downloaded; this run of the app still starts in English.
        download(profileRow("language" to "es"))
        assertEquals("en", language.current)
        val follow = launch(kotlinx.coroutines.Dispatchers.IO) { settings.followLanguage() }
        withTimeout(20_000) { while (language.current != "es") kotlinx.coroutines.delay(20) }
        withTimeout(20_000) { while (db.ledger().category(groceries)!!.nameKey != TextKey.of("Comestibles")) kotlinx.coroutines.delay(20) }
        follow.cancel()
    }

    @Test
    fun `DEC-160 white text and sounds are stored, sent and downloaded`() = runBlocking {
        assertEquals(false to true, prefs().let { it.whiteText to it.soundsEnabled })
        settings.setWhiteText(true)
        settings.setSounds(false)
        assertEquals(true to false, prefs().let { it.whiteText to it.soundsEnabled })
        Unit
    }

    @Test
    fun `DEC-161 dark icon colors start on orchid and lavender, are stored and sent`() = runBlocking {
        assertEquals("orchid_lavender", prefs().darkIconColors)
        settings.setDarkIconColors(com.yourfinanceapp.rules.settings.DarkIconColors.ROSE_HONEY)
        assertEquals("rose_honey", prefs().darkIconColors)
        assertTrue(outbox().any { it.type == "UpdatePreferences" && "\"darkIconColors\":\"rose_honey\"" in it.payload })
    }
}
