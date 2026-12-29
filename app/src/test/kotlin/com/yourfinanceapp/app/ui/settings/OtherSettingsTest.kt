package com.yourfinanceapp.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.Notice
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class OtherSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val calls = mutableListOf<String>()

    private fun content(language: String = "en", body: @Composable () -> Unit) = compose.setContent {
        Localized(language) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() } }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    @Test
    fun `UI-SET-001 the settings list the general catalogs and the other settings`() {
        val opened = mutableListOf<Route>()
        content { SettingsScreen(onOpen = { opened += it }) }
        compose.onNodeWithText("Other settings").assertExists()
        tap("settings-notifications")
        tap("settings-security")
        tap("settings-advanced")
        tap("settings-about")
        assertEquals(listOf(Route.NotificationSettings, Route.SecuritySettings, Route.AdvancedSettings, Route.About), opened)
    }

    @Test
    fun `UI-SET-001 every option opens its own screen`() {
        val opened = mutableListOf<Route>()
        content { SettingsScreen(onOpen = { opened += it }) }
        val options = GENERAL + OTHER
        options.forEach { tap(it.tag) }
        assertEquals(options.map { it.route }, opened)
        assertEquals(options.size, opened.distinct().size)
        assertTrue(opened.containsAll(listOf(Route.Profile, Route.AppearanceSettings, Route.Rates, Route.Privacy, Route.PendingChanges)))
    }

    @Test
    fun `UI-SET-001 every option of the settings has an icon of its own`() {
        val icons = (GENERAL + OTHER).map { it.icon }
        assertEquals(icons.distinct(), icons)
    }

    @Test
    fun `FR-SET-004 FR-SET-005 UI-SET-002 AC-XCT-002-03 the number format applies at once, the month start day is offered`() {
        content { AdvancedSettingsScreen(NumberFormat.COMMA_DOT, 1, onFormat = { calls += it.code }, onDay = { calls += "day:$it" }) }
        compose.onNodeWithText("123.456,78").assertExists()
        tap("set-format-dot_comma")
        tap("set-format-comma_dot")
        compose.onNodeWithTag("set-days").performScrollToNode(hasTestTag("set-day-15"))
        tap("set-day-15")
        assertEquals(listOf("dot_comma", "day:15"), calls)
    }

    @Test
    fun `FR-SET-006 AC-XCT-002-04 the lock is turned on with a valid PIN only after confirming`() {
        content { SecuritySettingsScreen(false, false, onTurnOn = { p, a, f -> calls += "on:$p:$a:$f" }, onTurnOff = { calls += "off" }, onInvalidPin = { calls += "invalid" }) }
        tap("set-lock")
        compose.onNodeWithTag("pin").performTextInput("12")
        compose.onNodeWithTag("pin-again").performTextInput("12")
        tap("pin-save")
        assertEquals(listOf("invalid"), calls)
        compose.onNodeWithTag("pin").performTextInput("34")
        compose.onNodeWithTag("pin-again").performTextInput("34")
        tap("pin-save")
        tap("confirm-no")
        assertEquals(listOf("invalid"), calls)
        // Saying no keeps the PIN typed.
        tap("pin-save")
        tap("confirm-yes")
        assertEquals(listOf("invalid", "on:1234:1234:false"), calls)
        compose.onNodeWithTag("pin-sheet").assertDoesNotExist()
    }

    @Test
    fun `FR-SET-006 turning the lock off is confirmed`() {
        content { SecuritySettingsScreen(true, false, onTurnOn = { _, _, _ -> }, onTurnOff = { calls += "off" }, onInvalidPin = {}) }
        tap("set-lock")
        tap("confirm-no")
        assertEquals(emptyList<String>(), calls)
        tap("set-lock")
        tap("confirm-yes")
        assertEquals(listOf("off"), calls)
    }

    @Test
    fun `FR-SET-006 the PIN sheet takes only digits and the fingerprint only where offered`() {
        var saved: Triple<String, String, Boolean>? = null
        content { PinSheet(offersFingerprint = false, onSave = { a, b, f -> saved = Triple(a, b, f) }, onDismiss = {}) }
        compose.onNodeWithTag("pin-fingerprint", useUnmergedTree = true).assertDoesNotExist()
        compose.onNodeWithTag("pin").performTextInput("12a")
        compose.onNodeWithTag("pin").performTextInput("1234")
        compose.onNodeWithTag("pin-again").performTextInput("1234")
        // DEC-221: a fifth digit is not taken.
        compose.onNodeWithTag("pin").performTextInput("5")
        tap("pin-save")
        assertEquals(Triple("1234", "1234", false), saved)
    }

    @Test
    fun `FR-SET-011 about shows the version and the credits as plain text`() {
        val text = plainCredits("# Credits\n\n| Asset | Source | License |\n|---|---|---|\n| Font | `x` | **OFL** |")
        content("es") { AboutScreen("0.1.0", text) }
        compose.onNodeWithText("Versión 0.1.0").assertExists()
        tap("about-credits")
        compose.onNodeWithTag("about-credits-text").assertExists()
        assertEquals("Credits\n\nFont · x · OFL", text)
        assertFalse(text.contains("|"))
    }

    @Test
    fun `AC-SET-011-01 AC-SET-007-01 about shows the version, the contact and the legal documents`() {
        val opened = mutableListOf<String>()
        content("es") { AboutScreen("0.1.0", "", onLegal = { opened += it }, onContact = { opened += it }) }
        compose.onNodeWithText("Versión 0.1.0").assertExists()
        compose.onNodeWithText("baradails2627@gmail.com").assertExists()
        tap("about-terms")
        tap("about-privacy")
        tap("about-contact")
        assertEquals(listOf("terms", "privacy", "baradails2627@gmail.com"), opened)
    }

    @Test
    fun `AC-SET-011-01 about says who made it, that it is free and where its code and license are`() {
        content("es") { AboutScreen("0.1.0", "") }
        compose.onNodeWithText("Desarrollada por Ismael Barrionuevo · 2026").assertExists()
        compose.onNodeWithText("Gratis y de código público").assertExists()
        compose.onNodeWithText("github.com/DavidRamirez206/your-finance-app-android").assertExists()
        compose.onNodeWithText("github.com/DavidRamirez206/your-finance-app").assertExists()
        compose.onNodeWithText("Licencia: PolyForm Noncommercial 1.0.0").assertExists()
        tap("about-link-0")
    }

    @Test
    fun `FR-SET-007 both documents are bundled in English and Spanish and read as plain text`() {
        val assets = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().assets
        listOf("terms", "privacy").forEach { doc ->
            listOf("en", "es").forEach { lang ->
                val text = assets.open("legal/$doc.$lang.md").bufferedReader().use { it.readText() }
                val blocks = legalBlocks(text)
                assertTrue(blocks.first().first)
                assertTrue(blocks.none { it.second.contains("**") || it.second.startsWith("|") })
                assertTrue(text.contains("baradails2627@gmail.com"))
                // Who makes it, where its code is and that it is free (DEC-215); what friends see is described and there are no messages (DEC-217, DEC-218).
                assertTrue(text.contains("Ismael Barrionuevo") && text.contains("2026"))
                assertTrue(text.contains("https://github.com/DavidRamirez206/your-finance-app-android") && text.contains("https://github.com/DavidRamirez206/your-finance-app\n"))
                if (doc == "terms") assertTrue(text.contains("PolyForm Noncommercial"))
                assertTrue(!Regex("(?i)chat").containsMatchIn(text))
                assertTrue(Regex("(?i)amistad|friend").containsMatchIn(text))
                // Nothing left for the owner to fill in.
                assertTrue(!Regex("\\[[A-ZÁÉÍÓÚ]").containsMatchIn(text))
            }
        }
        content { LegalScreen("# Title\n\nA line wrapped\nin the file.\n\n- An item\n  that goes on\n1. Numbered\n\n| A | B |\n|---|---|\n| x | **y** |") }
        compose.onNodeWithTag("legal-draft").assertDoesNotExist()
        compose.onNodeWithText("A line wrapped in the file.").assertExists()
        compose.onNodeWithText("• An item that goes on").assertExists()
        compose.onNodeWithText("1. Numbered").assertExists()
        compose.onNodeWithText("x · y").assertExists()
    }

    @Test
    fun `AC-SET-006-05 the time the lock asks again is chosen after confirming`() {
        content { SecuritySettingsScreen(true, false, onTurnOn = { _, _, _ -> }, onTurnOff = {}, onInvalidPin = {}, lockAfter = com.yourfinanceapp.rules.settings.LockAfter.ONE_MINUTE, onLockAfter = { calls += it.code }) }
        tap("lock-after-immediately")
        tap("confirm-no")
        tap("lock-after-five_minutes")
        tap("confirm-yes")
        assertEquals(listOf("five_minutes"), calls)
    }

    @Test
    fun `DEC-170 without the lock there is no time to choose`() {
        content { SecuritySettingsScreen(false, false, onTurnOn = { _, _, _ -> }, onTurnOff = {}, onInvalidPin = {}) }
        compose.onNodeWithTag("lock-after-immediately").assertDoesNotExist()
    }

    @Test
    fun `DEC-181 the feminine variants are listed one per row with the chosen one selected`() {
        val rosa = com.yourfinanceapp.rules.settings.DarkIconColors.ROSE_HONEY; val lila = com.yourfinanceapp.rules.settings.DarkIconColors.LILAC_HEAVEN; val orq = com.yourfinanceapp.rules.settings.DarkIconColors.ORCHID_LAVENDER
        content {
            FeminineThemeCard(feminine = true, dark = true, variant = lila, whiteText = false, onFeminine = { calls += "feminine $it" }, onVariant = { calls += it.code }, onWhiteText = { calls += "white $it" })
        }
        compose.onNodeWithTag("variant-${lila.code}").assertIsSelected()
        compose.onNodeWithTag("variant-${rosa.code}").assertIsNotSelected()
        val rose = compose.onNodeWithTag("variant-${rosa.code}").fetchSemanticsNode().boundsInRoot
        val lilac = compose.onNodeWithTag("variant-${lila.code}").fetchSemanticsNode().boundsInRoot
        assertTrue(lilac.top >= rose.bottom)
        assertEquals(rose.width, lilac.width)
        tap("variant-${orq.code}")
        tap("appearance-white-text")
        tap("switch-feminine")
        assertEquals(listOf(orq.code, "white true", "feminine false"), calls)
    }

    @Test
    fun `DEC-181 DEC-229 the neutral theme shows no variants, and the light mode no color for the texts`() {
        var feminine by androidx.compose.runtime.mutableStateOf(false)
        content { FeminineThemeCard(feminine, dark = false, variant = com.yourfinanceapp.rules.settings.DarkIconColors.ROSE_HONEY, whiteText = false, onFeminine = { feminine = it }, onVariant = {}, onWhiteText = {}) }
        compose.onNodeWithTag("variant-rose_honey").assertDoesNotExist()
        tap("switch-feminine")
        compose.onNodeWithTag("variant-rose_honey").assertExists()
        compose.onNodeWithTag("appearance-white-text").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "es-w411dp-h891dp")
    fun `AC-XCT-009-01 a fresh installation opens in English on a phone set to Spanish`() {
        // No stored preferences yet: the app uses the defaults, whose language is English (SRC L267).
        val fresh = com.yourfinanceapp.app.core.db.PreferencesEntity()
        assertEquals("en", fresh.language)
        assertEquals("en", com.yourfinanceapp.app.settings.domain.AppLanguage().current)
        compose.setContent { Localized(fresh.language) { androidx.compose.material3.Text(androidx.compose.ui.res.stringResource(com.yourfinanceapp.app.R.string.action_save)) } }
        compose.onNodeWithText("Save").assertExists()
        compose.onNodeWithText("Guardar").assertDoesNotExist()
    }

    @Test
    fun `AC-HOM-015-05 the settings ask the phone to place a widget, or explain how to do it`() {
        var byHand by androidx.compose.runtime.mutableStateOf(false)
        content { androidx.compose.foundation.layout.Column { WidgetSection(onAdd = if (byHand) null else { kind -> calls += kind.tag }) } }
        com.yourfinanceapp.app.widget.WidgetKind.entries.map { "widget-${it.tag}" }.forEach { compose.onNodeWithTag(it).performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
        assertEquals(listOf("summary", "record", "flow", "budget", "goal", "payments"), calls)
        byHand = true
        compose.waitForIdle()
        // They are still seen, but the phone is the one that adds them.
        compose.onNode(androidx.compose.ui.test.hasTestTag("widget-summary") and androidx.compose.ui.test.hasClickAction()).assertDoesNotExist()
        compose.onNodeWithTag("widget-by-hand").assertExists()
    }

    @Test
    fun `BR-XCT-017 a link of About opens, and when no app of the phone can, the user is told`() {
        val links = mutableListOf<String>()
        var opens = true
        val handler = object : androidx.compose.ui.platform.UriHandler {
            override fun openUri(uri: String) { if (opens) links += uri else throw IllegalArgumentException("no app") }
        }
        content {
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalUriHandler provides handler) { AboutScreen("1.0", "", onUnopened = { calls += "unopened" }) }
        }
        ABOUT_LINKS.indices.forEach { tap("about-link-$it") }
        assertEquals(ABOUT_LINKS.map { it.second }, links)
        assertEquals(emptyList<String>(), calls)
        opens = false
        tap("about-link-0")
        assertEquals(listOf("unopened"), calls)
    }

    @Test
    fun `FR-SET-007 each document opens in the language of the app, also when it changes while reading`() {
        val language = androidx.compose.runtime.mutableStateOf("es")
        val document = androidx.compose.runtime.mutableStateOf("terms")
        compose.setContent { Localized(language.value) { AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { LegalRoute(document.value) } } }
        compose.onNodeWithText("Términos de uso de YourFinanceApp").assertExists()
        language.value = "en"
        compose.onNodeWithText("YourFinanceApp terms of use").assertExists()
        document.value = "privacy"
        compose.onNodeWithText("YourFinanceApp personal data processing policy").assertExists()
        language.value = "es"
        compose.onNodeWithText("Política de tratamiento de datos personales de YourFinanceApp").assertExists()
    }

    @Test
    fun `AC-SET-011-01 touching the contact copies its address and says so`() {
        content { androidx.compose.runtime.CompositionLocalProvider(LocalNotice provides Notice { text, error, _ -> calls += "$text $error" }) { AboutRoute() } }
        tap("about-contact")
        val clipboard = androidx.test.core.app.ApplicationProvider.getApplicationContext<android.content.Context>().getSystemService(android.content.ClipboardManager::class.java)
        assertEquals("baradails2627@gmail.com", clipboard.primaryClip!!.getItemAt(0).text.toString())
        assertEquals(listOf("${com.yourfinanceapp.app.R.string.legal_contact_copied} false"), calls)
    }

    @Test
    fun `FR-SET-011 the credits show and hide with the same button`() {
        content { AboutScreen("1.0", "Icons by Tabler") }
        compose.onNodeWithText("Icons by Tabler").assertDoesNotExist()
        tap("about-credits")
        compose.onNodeWithText("Icons by Tabler").assertExists()
        tap("about-credits")
        compose.onNodeWithText("Icons by Tabler").assertDoesNotExist()
    }

    @Test
    fun `FR-SET-001 the mode is chosen at once, and touching the chosen one changes nothing`() {
        var mode by androidx.compose.runtime.mutableStateOf(com.yourfinanceapp.rules.settings.AppearanceMode.AUTOMATIC)
        content { AppearanceSettingsScreen(mode, sounds = true, onMode = { mode = it; calls += it.code }, onSounds = { calls += "sounds $it" }) }
        compose.onNodeWithTag("mode-automatic").assertIsSelected()
        tap("mode-automatic")
        assertEquals(emptyList<String>(), calls)
        tap("mode-dark")
        compose.onNodeWithTag("mode-dark").assertIsSelected()
        compose.onNodeWithTag("mode-automatic").assertIsNotSelected()
        tap("mode-light")
        tap("appearance-sounds")
        assertEquals(listOf("dark", "light", "sounds false"), calls)
    }

    @Test
    fun `DEC-181 touching the chosen variant changes nothing`() {
        val lila = com.yourfinanceapp.rules.settings.DarkIconColors.LILAC_HEAVEN
        content { FeminineThemeCard(feminine = true, dark = false, variant = lila, whiteText = false, onFeminine = {}, onVariant = { calls += it.code }, onWhiteText = {}) }
        tap("variant-${lila.code}")
        assertEquals(emptyList<String>(), calls)
    }
}
