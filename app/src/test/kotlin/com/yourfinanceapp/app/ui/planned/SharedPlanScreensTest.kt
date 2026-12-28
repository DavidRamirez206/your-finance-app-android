package com.yourfinanceapp.app.ui.planned

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.AccountEntity
import com.yourfinanceapp.app.core.db.OccurrenceEntity
import com.yourfinanceapp.app.core.db.PlannedPaymentEntity
import com.yourfinanceapp.app.planned.domain.ShareStatus
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.app.ui.transactions.AccountOption
import com.yourfinanceapp.app.ui.transactions.TransactionOptions
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.ledger.TransactionType
import com.yourfinanceapp.rules.money.NumberFormat
import com.yourfinanceapp.rules.planned.PlanSplit
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** FR-PLN-009 to FR-PLN-011: a shared fixed expense, its shares and its payment. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class SharedPlanScreensTest {
    @get:Rule
    val compose = createComposeRule()
    private val calls = mutableListOf<String>()

    private fun content(hide: Boolean = false, body: @Composable () -> Unit) = compose.setContent {
        Localized("en") {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, hide, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { Column { body() } }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private val today = LocalDate.parse("2026-04-02")
    private val plan = PlannedPaymentEntity(id = "p-rent", type = "expense", name = "Rent", description = null, categoryId = null, accountId = "a-house", amountMinor = 10_000_000, currency = "COP",
        paymentMethod = "bank_transfer", counterpartyId = null, paymentDate = "2026-04-01", reminder = "same_day", split = "equal")
    private val shares = listOf(ShareStatus("me", "Ana Pérez", 5_000_000, paid = false), ShareStatus("u-luis", "Luis Gómez", 5_000_000, paid = true))

    private fun date(id: String, due: String) = SharedDate(OccurrenceEntity(id = id, plannedPaymentId = "p-rent", dueDate = due, state = "pending"), shares)

    private fun state(owner: Boolean = false) = SharedPlanState(plan, "me", owner, "House", needsCategory = false, dates = listOf(date("o-1", "2026-04-01"), date("o-2", "2026-05-01"), date("o-3", "2026-06-01")))

    private val actions = SharedPlanActions(onSource = { calls += "source" }, onShare = { d, s -> calls += "share ${d.occurrence.id} ${s.amountMinor}" }, onPay = { calls += "pay ${it.occurrence.id}" }, onSkip = { calls += "skip $it" })

    @Test
    fun `AC-PLN-011-01 each date tells who transferred their share, and the user transfers theirs`() {
        content { SharedPlanCards(state(), today, busy = false, actions) }
        tap("shared-plan-choose")
        tap("share-confirm-o-1")
        tap("shared-pay-o-1")
        // Only the due dates and the next one can be acted on.
        compose.onNodeWithTag("share-confirm-o-2").assertExists()
        compose.onNodeWithTag("share-confirm-o-3").assertDoesNotExist()
        // BR-PLN-017: skipping is the owner's.
        compose.onNodeWithTag("shared-skip-o-1").assertDoesNotExist()
        assertEquals(listOf("source", "share o-1 5000000", "pay o-1"), calls)
    }

    @Test
    fun `BR-PLN-017 the owner skips a date`() {
        content { SharedPlanCards(state(owner = true), today, busy = false, actions) }
        tap("shared-skip-o-1")
        assertEquals(listOf("skip o-1"), calls)
    }

    private val options = TransactionOptions(accounts = listOf(
        AccountOption("a-house", "House", AccountType.CASH, "COP", "#2E7D32", 0, joint = true, mine = true),
        AccountOption("a-other", "Theirs", AccountType.CASH, "COP", "#2E7D32", 0, joint = true, mine = false),
        AccountOption("a-own", "Wallet", AccountType.CASH, "COP", "#2E7D32", 0),
    ))

    @Test
    fun `BR-PLN-014 only the owner of a joint account splits an expense, never an income`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA)
        form.accountId = "a-house"
        assertTrue(form.canSplit(options))
        form.accountId = "a-other"
        assertFalse(form.canSplit(options))
        form.accountId = "a-own"
        assertFalse(form.canSplit(options))
        form.accountId = "a-house"
        form.type = TransactionType.INCOME
        assertFalse(form.canSplit(options))
    }

    @Test
    fun `BR-PLN-015 the form sends each person's amount, and nothing when it is not split`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { accountId = "a-house"; categoryId = "c"; name = "Rent"; amount = "100"; split = PlanSplit.PER_PERSON }
        form.perPerson["me"] = "60"
        form.perPerson["u-luis"] = "40"
        val input = assertIs<RuleResult.Ok<com.yourfinanceapp.app.planned.domain.PlannedPaymentInput>>(form.input(options)).value
        assertEquals(PlanSplit.PER_PERSON to mapOf("me" to 6_000L, "u-luis" to 4_000L), input.split to input.perPerson)
        form.perPerson["me"] = "abc"
        assertIs<RuleResult.Rejected>(form.input(options))
        form.accountId = "a-own"
        assertNull(assertIs<RuleResult.Ok<com.yourfinanceapp.app.planned.domain.PlannedPaymentInput>>(form.input(options)).value.split)
    }

    @Test
    fun `FR-PLN-009 a plan already shared stays shared`() {
        val form = PlannedForm(NumberFormat.DOT_COMMA).apply { fill(plan.copy(split = "per_person", perPerson = """{"me":6000}"""), emptyList()) }
        assertTrue(form.wasShared)
        assertEquals("60", form.perPerson["me"]?.substringBefore(','))
        content { SplitPlanCard(form, listOf(PlanPerson("me", "Ana Pérez"), PlanPerson("u-luis", "Luis Gómez")), "COP") }
        compose.onNodeWithTag("pln-split").assertDoesNotExist()
        compose.onNodeWithTag("pln-share-u-luis").assertExists()
        tap("pln-split-equal")
        assertEquals(PlanSplit.EQUAL, form.split)
    }
}
