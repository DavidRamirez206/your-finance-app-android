package com.yourfinanceapp.app.ui.debts

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.DebtEntity
import com.yourfinanceapp.app.core.db.DebtLinkEntity
import com.yourfinanceapp.app.core.db.DebtLinkEventEntity
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.money.NumberFormat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** FR-DBT-010 to FR-DBT-013: what each person of a linked debt sees and answers. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class LinkedDebtScreensTest {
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

    private val actions = LinkedActions(
        onAccept = { calls += "accept ${it.link.id}" }, onDecline = { calls += "decline ${it.link.id}" },
        onReceive = { _, e -> calls += "receive ${e.id}" }, onReject = { calls += "reject ${it.id}" },
        onChange = { e, yes -> calls += "change ${e.id} $yes" }, onAdjust = { calls += "adjust" }, onDue = { calls += "due" },
    )

    private fun debt(kind: String, status: String = "active") = DebtEntity("d-1", kind, "p1", "a1", "COP", 20_000_000, 15_000_000, "2026-12-01", status, "t-1", 0)

    private fun linked(lender: Boolean, state: String = "accepted", debt: DebtEntity? = debt(if (lender) "lent" else "borrowed"), vararg events: DebtLinkEventEntity) = LinkedDebt(
        DebtLinkEntity("l-1", if (lender) "me" else "u-luis", if (lender) "u-luis" else "me", "d-1", "d-2", "COP", 20_000_000, "2026-12-01", state, 1), "me", "Luis Gómez", debt, events.toList())

    private fun event(id: String, kind: String, author: String, state: String = "pending") =
        DebtLinkEventEntity(id, "l-1", kind, author, if (kind == "due_date") null else 5_000_000, if (kind == "due_date") "2027-01-15" else null, state, 1, 1)

    @Test
    fun `AC-DBT-011-01 a debt lent to the user waits for their answer above their debts`() {
        content { LinkedInbox(listOf(linked(lender = false, state = "pending", debt = null)), busy = false, actions) }
        compose.onNodeWithText("Luis Gómez lent you 200.000 COP").assertExists()
        tap("linked-yes-l-1")
        tap("linked-no-l-1")
        assertEquals(listOf("accept l-1", "decline l-1"), calls)
    }

    @Test
    fun `BR-DBT-014 a repayment is answered by whoever did not record it`() {
        val repaid = event("e-1", "repayment", "u-luis")
        assertTrue(linked(lender = true).mine(repaid))
        assertFalse(linked(lender = false).mine(repaid.copy(authorId = "me")))
        assertFalse(linked(lender = true).mine(repaid.copy(state = "confirmed")))
        content { LinkedInbox(listOf(linked(lender = true, events = arrayOf(repaid))), busy = false, actions) }
        compose.onNodeWithText("Luis Gómez repaid 50.000 COP").assertExists()
        tap("linked-yes-e-1")
        tap("linked-no-e-1")
        assertEquals(listOf("receive e-1", "reject e-1"), calls)
    }

    @Test
    fun `AC-DBT-012-07 what the lender recorded is read and answered by the borrower in their own words`() {
        val collected = event("e-1", "repayment", "u-luis")
        content {
            LinkedInbox(listOf(linked(lender = false, events = arrayOf(collected))), busy = false, actions)
            LinkedDebtCard(linked(lender = true, events = arrayOf(event("e-2", "repayment", "me"))), busy = false, actions)
        }
        compose.onNodeWithText("Luis Gómez recorded that you paid them 50.000 COP").assertExists()
        compose.onNodeWithText("I paid it").assertExists()
        compose.onNodeWithText("Luis Gómez paid you 50.000 COP").assertExists()
        compose.onNodeWithTag("linked-yes-e-2").assertDoesNotExist()
        tap("linked-yes-e-1")
        tap("linked-no-e-1")
        assertEquals(listOf("receive e-1", "reject e-1"), calls)
    }

    @Test
    fun `BR-DBT-013 a proposal is answered by the other person, never by who made it`() {
        val theirs = event("e-1", "adjustment", "u-luis")
        val mine = event("e-2", "due_date", "me")
        content { LinkedDebtCard(linked(lender = false, events = arrayOf(theirs, mine)), busy = false, actions) }
        tap("linked-yes-e-1")
        tap("linked-no-e-1")
        compose.onNodeWithTag("linked-yes-e-2").assertDoesNotExist()
        tap("linked-adjust")
        tap("linked-due")
        assertEquals(listOf("change e-1 true", "change e-1 false", "adjust", "due"), calls)
    }

    @Test
    fun `DEC-142 a debt not accepted or already closed is not changed`() {
        content {
            LinkedInbox(listOf(linked(lender = true, state = "pending")), busy = false, actions)
            LinkedDebtCard(linked(lender = true, state = "pending"), busy = false, actions)
            LinkedDebtCard(linked(lender = true, debt = debt("lent", "closed"), events = arrayOf(event("e-3", "repayment", "u-luis", "rejected"), event("e-4", "repayment", "u-luis", "confirmed"))), busy = true, actions)
        }
        compose.onNodeWithTag("linked-inbox").assertDoesNotExist()
        compose.onNodeWithTag("linked-adjust").assertDoesNotExist()
        compose.onNodeWithText("Luis Gómez has not accepted it yet").assertExists()
        compose.onNodeWithText("Received").assertExists()
        compose.onNodeWithText("Declined").assertExists()
    }

    @Test
    fun `NFR-PRI hidden amounts stay hidden in the inbox`() {
        content(hide = true) { LinkedInbox(listOf(linked(lender = false, state = "pending", debt = null)), busy = false, actions) }
        compose.onNodeWithText("200.000,00", substring = true).assertDoesNotExist()
    }

    @Test
    fun `DEC-143 the money enters the account in the debt's currency without asking another amount`() {
        val accounts = listOf(com.yourfinanceapp.app.ui.transactions.AccountOption("a-cop", "Bank", com.yourfinanceapp.rules.ledger.AccountType.CASH, "COP", "#2E7D32", 0))
        content { MoneyInSheet("Accept the debt", 20_000_000, "COP", accounts, onSave = { id, minor -> calls += "$id $minor" }, onDismiss = {}) }
        compose.onNodeWithTag("money-in-converted").assertDoesNotExist()
        tap("money-in-save")
        assertEquals(listOf("a-cop null"), calls)
    }

    @Test
    fun `DEC-142 an adjustment needs an amount`() {
        content { AdjustSheet("COP", onSave = { calls += "$it" }, onDismiss = {}) }
        compose.onNodeWithTag("adjust-save").assertIsNotEnabled()
        tap("adjust-less")
        tap("adjust-amount")
        tap("calc-C")
        "50".forEach { tap("calc-$it") }
        tap("amount-save")
        tap("adjust-save")
        assertEquals(listOf("-5000"), calls)
    }
}
