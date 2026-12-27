package com.yourfinanceapp.app.ui.debts

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.performSemanticsAction
import com.yourfinanceapp.app.core.db.FriendEntity
import com.yourfinanceapp.app.core.db.PendingShareRow
import com.yourfinanceapp.app.groups.domain.ShareInput
import com.yourfinanceapp.app.ui.common.Display
import com.yourfinanceapp.app.ui.common.LocalDisplay
import com.yourfinanceapp.app.ui.shell.Localized
import com.yourfinanceapp.app.ui.theme.AppTheme
import com.yourfinanceapp.app.ui.theme.ThemeChoice
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.money.NumberFormat
import java.math.BigDecimal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** DEC-209: splitting an expense with friends and answering the shares received. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class SplitScreensTest {
    @get:Rule
    val compose = createComposeRule()

    private fun friend(id: String, name: String) = FriendEntity("f-$id", id, "$id.x", name, "G", "avatar_fox", null, 0)

    private fun content(language: String = "en", body: @androidx.compose.runtime.Composable () -> Unit) = compose.setContent {
        Localized(language) {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", language)) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) { body() }
            }
        }
    }

    private fun tap(tag: String) {
        compose.onNodeWithTag(tag, useUnmergedTree = true).also { runCatching { it.performScrollTo() } }.performSemanticsAction(SemanticsActions.OnClick)
        compose.waitForIdle()
    }

    private fun typeAmount(tag: String, keys: String) {
        tap(tag)
        tap("calc-C")
        keys.forEach { tap("calc-$it") }
        tap("amount-save")
    }

    @Test
    fun `AC-GRP-006-08 friends are chosen, at most nine, and the split goes in equal parts`() {
        val drafts = mutableListOf<SplitDraft>()
        val friends = (1..10).map { friend("u-$it", "Friend$it") }
        content { SplitWithFriendsSheet(friends, 100_000_00, "COP", onSplit = { drafts += it }, onDismiss = {}) }
        compose.onNodeWithText("Up to 9 people. Each friend accepts or declines their share").assertExists()
        (1..10).forEach { tap("split-friend-u-$it") }
        tap("split-save")
        assertEquals(9, drafts.single().friends.size)
        assertEquals(SplitMode.EQUAL, drafts.single().mode)
        assertEquals((1..9).map { "u-$it" }, drafts.single().friends)
    }

    @Test
    fun `AC-GRP-006-09 amounts are typed for the user and each friend in the user's number format`() {
        val drafts = mutableListOf<SplitDraft>()
        content { SplitWithFriendsSheet(listOf(friend("u-luis", "Luis")), 100_000_00, "COP", onSplit = { drafts += it }, onDismiss = {}) }
        tap("split-friend-u-luis")
        tap("split-mode-amounts")
        typeAmount("split-value-me", "40000")
        typeAmount("split-value-u-luis", "60000")
        tap("split-save")
        val shares = drafts.single().shares("me-id", NumberFormat.DOT_COMMA)!!
        assertEquals(listOf(ShareInput("me-id", amountMinor = 40_000_00), ShareInput("u-luis", amountMinor = 60_000_00)), shares)
    }

    @Test
    fun `DEC-209 percentages are read as typed and a missing value sends nothing`() {
        val draft = SplitDraft(listOf("u-luis"), SplitMode.PERCENTAGES, mapOf(ME to "40", "u-luis" to "60,5"))
        assertEquals(listOf(ShareInput("me-id", percent = BigDecimal("40")), ShareInput("u-luis", percent = BigDecimal("60.5"))), draft.shares("me-id", NumberFormat.DOT_COMMA))
        // FR-GRP-008: someone without the app is told apart, and travels in the same split.
        assertEquals(listOf(false, true), SplitDraft(emptyList(), SplitMode.EQUAL, emptyMap(), people = listOf("cp-1")).shares("me-id", NumberFormat.DOT_COMMA)!!.map { it.person })
        assertNull(draft.copy(values = mapOf(ME to "40")).shares("me-id", NumberFormat.DOT_COMMA))
        assertEquals(listOf(ShareInput("me-id"), ShareInput("u-luis")), draft.copy(mode = SplitMode.EQUAL).shares("me-id", NumberFormat.DOT_COMMA))
    }

    @Test
    fun `UI-SOC-001 without friends the split shows the empty state`() {
        content { SplitWithFriendsSheet(emptyList(), 100_00, "COP", onSplit = {}, onDismiss = {}) }
        compose.onNodeWithTag("split-no-friends").assertExists()
        compose.onNodeWithText("Save, budget and split expenses with your people").assertExists()
    }

    @Test
    fun `AC-GRP-006-10 a received share is accepted or declined`() {
        val calls = mutableListOf<String>()
        val shares = listOf(PendingShareRow("sh-1", 50_000_00, "COP", "u-luis", "Luis G"), PendingShareRow("sh-2", 10_00, null, "u-x", null))
        content("es") { PendingSharesCard(shares, onAccept = { calls += "accept:${it.shareId}" }, onDecline = { calls += "decline:${it.shareId}" }) }
        compose.onNodeWithText("Partes por responder").assertExists()
        compose.onNodeWithText("Luis G dividió un gasto contigo: 50.000,00 COP").assertExists()
        compose.onNodeWithText("Un amigo dividió un gasto contigo: 10,00 COP").assertExists()
        tap("share-accept-sh-1")
        tap("share-decline-sh-2")
        assertEquals(listOf("accept:sh-1", "decline:sh-2"), calls)
    }

    @Test
    fun `DEC-138 accepting asks for the account and the due date`() {
        val accepted = mutableListOf<Any>()
        val options = com.yourfinanceapp.app.ui.transactions.TransactionOptions(categories = listOf(com.yourfinanceapp.app.ui.transactions.CategoryOption("c-food", "Food", com.yourfinanceapp.rules.ledger.TransactionType.EXPENSE, "nav_spending")), loaded = true)
        val accounts = listOf(com.yourfinanceapp.app.core.db.AccountEntity(id = "a1", name = "Wallet", nameKey = "wallet", description = "", type = "cash", currency = "COP", color = "#2e7d32", initialBalanceMinor = 0, balanceMinor = 0))
        content { AcceptShareSheet(PendingShareRow("sh-1", 50_000_00, "COP", "u-luis", "Luis"), accounts, options, onAccept = { a, d, c -> accepted.addAll(listOf(a, d, c)) }, onDismiss = {}) }
        compose.onNodeWithText("Account: Wallet").assertExists()
        // BR-GRP-006: it is an expense of theirs, so it waits for the category.
        compose.onNodeWithTag("share-accept-save", useUnmergedTree = true).assertIsNotEnabled()
        tap("share-category")
        tap("pick-c-food")
        tap("share-accept-save")
        assertEquals(listOf<Any>("a1", java.time.LocalDate.now().plusDays(30), "c-food"), accepted)
    }

    @Test
    fun `UI-SOC-001 no pending shares shows nothing`() {
        content { PendingSharesCard(emptyList(), {}, {}) }
        compose.onNodeWithTag("pending-shares").assertDoesNotExist()
    }

    @Test
    fun `AC-GRP-006-08 the friends are searched by name or username and show who is chosen`() {
        val drafts = mutableListOf<SplitDraft>()
        val friends = listOf(friend("u-ana", "Ana"), friend("u-luis", "Luis"), friend("u-maria", "María"), friend("u-jose", "José"), friend("u-eva", "Eva"), friend("u-teo", "Teo"))
        content { SplitWithFriendsSheet(friends, 100_000_00, "COP", onSplit = { drafts += it }, onDismiss = {}) }
        compose.onNodeWithTag("split-search").performTextInput("mari")
        compose.waitForIdle()
        compose.onNodeWithTag("split-friend-u-maria", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("split-friend-u-ana", useUnmergedTree = true).assertDoesNotExist()
        tap("split-friend-u-maria")
        compose.onNodeWithTag("split-search").performTextClearance()
        compose.onNodeWithTag("split-search").performTextInput("zzz")
        compose.waitForIdle()
        compose.onNodeWithTag("split-search-none", useUnmergedTree = true).assertExists()
        compose.onNodeWithTag("split-search").performTextClearance()
        compose.waitForIdle()
        tap("split-save")
        assertEquals(listOf("u-maria"), drafts.single().friends)
    }

    @Test
    fun `DEC-209 without accounts, accepting a share explains why and offers to create one`() {
        val calls = mutableListOf<String>()
        content("es") { NeedAccountDialog(onCreate = { calls += "create" }, onDismiss = { calls += "dismiss" }) }
        compose.onNodeWithText("Necesitas una cuenta").assertExists()
        compose.onNodeWithText("La deuda queda en la cuenta con la que la pagarás. Créala y vuelve a aceptar").assertExists()
        tap("confirm-yes")
        assertEquals(listOf("create"), calls)
    }

    @Test
    fun `AC-GRP-006-10 while an answer is on its way the share buttons wait`() {
        val calls = mutableListOf<String>()
        content { PendingSharesCard(listOf(PendingShareRow("sh-1", 50_000_00, "COP", "u-luis", "Luis G")), onAccept = { calls += "accept" }, onDecline = { calls += "decline" }, enabled = false) }
        compose.onNodeWithTag("share-accept-sh-1", useUnmergedTree = true).assertIsNotEnabled()
        compose.onNodeWithTag("share-decline-sh-1", useUnmergedTree = true).assertIsNotEnabled()
    }

    @Test
    fun `BR-SET-001 turning the phone keeps the friends, the way to split and the amounts of a split`() {
        val drafts = mutableListOf<SplitDraft>()
        val tester = androidx.compose.ui.test.junit4.StateRestorationTester(compose)
        tester.setContent {
            CompositionLocalProvider(LocalDisplay provides Display(NumberFormat.DOT_COMMA, false, "COP", "en")) {
                AppTheme(ThemeChoice(feminine = false, dark = false, reduceMotion = true)) {
                    SplitWithFriendsSheet(listOf(friend("u-luis", "Luis"), friend("u-ana", "Ana")), 100_000_00, "COP", onSplit = { drafts += it }, onDismiss = {})
                }
            }
        }
        tap("split-friend-u-luis")
        tap("split-mode-amounts")
        typeAmount("split-value-u-luis", "60000")
        tester.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        tap("split-save")
        assertEquals(listOf("u-luis") to SplitMode.AMOUNTS, drafts.single().let { it.friends to it.mode })
        assertEquals(setOf("u-luis"), drafts.single().values.keys)
    }
}
