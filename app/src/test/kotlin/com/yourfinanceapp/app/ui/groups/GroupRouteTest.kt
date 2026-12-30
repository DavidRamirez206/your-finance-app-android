package com.yourfinanceapp.app.ui.groups

import androidx.compose.ui.test.onNodeWithText
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.db.GroupActivityEntity
import com.yourfinanceapp.app.core.db.GroupBudgetEntity
import com.yourfinanceapp.app.core.db.GroupSharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedAccountEntity
import com.yourfinanceapp.app.core.db.SharedCategoryEntity
import com.yourfinanceapp.app.core.db.SharedTransactionEntity
import com.yourfinanceapp.app.core.db.SplitEntity
import com.yourfinanceapp.app.core.db.SplitShareEntity
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.app.ui.notifications.NotificationTargets
import com.yourfinanceapp.app.ui.notifications.Target
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** FR-GRP-001 to FR-GRP-006 from the first touch to what the server receives and the user reads. */
class GroupRouteTest : RouteTest() {
    private lateinit var wallet: String
    private lateinit var spent: String

    /** "Home" with me and Luis, my account "Wallet" and an expense of 10.000. */
    private fun home(mine: String = "owner") = runBlocking {
        me()
        feed.row("grp", """{"id":"g-home","owner_id":"${if (mine == "owner") "me" else "u-luis"}","name":"Home","color":"#2E7D32"}""")
        download()
        member("group", "g-home", "me", mine)
        member("group", "g-home", "u-luis", if (mine == "owner") "member" else "owner")
        wallet = account("Wallet", balance = 10_000_000)
        later()
        spent = ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = 1_000_000, accountId = wallet, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
        ready(wallet)
    }

    private fun sent(key: String) = api.payload().getValue(key).jsonPrimitive.content

    private fun start() = show { GroupRoute("g-home") }

    @Test
    fun `AC-GRP-001-01 a group is created after confirming, and it opens`() {
        me()
        show { GroupsSectionRoute() }
        tap("group-new")
        type("group-name", "Trip")
        declined("group-save", "group-sheet")
        tap("group-save")
        assertTrue(api.types().isEmpty())
        confirm(R.string.grp_created)
        closed("group-sheet")
        assertEquals("Trip", sent("name"))
        assertEquals(1, opened.filterIsInstance<Route.GroupDetail>().size)
    }

    @Test
    fun `BR-XCT-009 without a connection the group is not created and the user is told`() {
        me()
        isOnline = false
        show { GroupsSectionRoute() }
        tap("group-new")
        type("group-name", "Trip")
        tap("group-save")
        confirm(UserMessages.offline, error = true)
        assertTrue(opened.isEmpty())
    }

    @Test
    fun `AC-GRP-001-03 the owner renames the group and deletes it, each after confirming`() {
        home()
        start()
        tap("group-edit")
        type("group-name", "Our home")
        declined("group-save", "group-sheet")
        tap("group-save")
        confirm(R.string.grp_updated)
        closed("group-sheet")
        assertEquals("UpdateGroup" to "Our home", api.types().last() to sent("name"))
        tap("group-delete")
        confirm(R.string.grp_deleted)
        assertEquals("DeleteGroup", api.types().last())
    }

    @Test
    fun `BR-GRP-001 a question answered with no sends nothing`() {
        home()
        start()
        tap("group-delete")
        tap("confirm-no")
        assertTrue(api.types().isEmpty())
        assertFalse(exists("confirm-yes"))
    }

    @Test
    fun `FR-GRP-004 an account is shared with the group from the user's own`() {
        home()
        start()
        reach("group", "group-share")
        tap("group-share")
        tap("group-share-list-$wallet")
        confirm(R.string.grp_share_done)
        assertEquals(wallet, sent("accountId"))
    }

    @Test
    fun `FR-GRP-004 an account already shared stops being it`() {
        home()
        runBlocking { db.groups().upsertShare(GroupSharedAccountEntity("s-1", "g-home", "me", wallet)) }
        start()
        reach("group", "group-unshare-$wallet")
        tap("group-unshare-$wallet")
        confirm(R.string.grp_unshare_done)
        // Nothing else to share: the user is told why.
        reach("group", "group-share")
        tap("group-share")
        assertEquals(R.string.grp_share_none to true, notices.last())
    }

    @Test
    fun `FR-GRP-006 an expense is attached, and a refusal of the server is told`() {
        home()
        start()
        reach("group", "group-attach")
        tap("group-attach")
        api.willAnswer(CommandResult.Rejected("BR-GRP-001", "msg.group_role"))
        tap("group-attach-list-$spent")
        confirm(UserMessages.refusal("BR-GRP-001", "group_role"), error = true)
        assertEquals(spent, sent("transactionId"))
    }

    @Test
    fun `AC-GRP-006-01 an attached expense is split with the people of the group`() {
        home()
        runBlocking { db.ledger().upsertTransactionRow(db.ledger().transaction(spent)!!.copy(groupId = "g-home")) }
        start()
        reach("group", "group-split-$spent")
        tap("group-split-$spent")
        tap("split-friend-u-luis")
        tap("split-save")
        confirm(R.string.split_sent)
        assertEquals("ProposeSplit", api.types().last())
        reach("group", "group-detach-$spent")
        tap("group-detach-$spent")
        confirm(R.string.grp_detach_done)
    }

    @Test
    fun `DEC-138 a split nobody accepted is cancelled, and one accepted is not`() {
        home()
        runBlocking {
            db.ledger().upsertTransactionRow(db.ledger().transaction(spent)!!.copy(groupId = "g-home"))
            db.groups().upsertSplit(SplitEntity("sp-1", "me", "g-home", spent, "equal", currency = "COP"))
            db.groups().upsertShareOfSplit(SplitShareEntity("sh-1", "sp-1", "me", 500_000, "accepted"))
            db.groups().upsertShareOfSplit(SplitShareEntity("sh-2", "sp-1", "u-luis", 500_000, "pending"))
        }
        start()
        reach("group", "group-split-cancel-$spent")
        tap("group-split-cancel-$spent")
        confirm(R.string.grp_split_cancel_done)
        assertEquals("CancelSplit", api.types().last())
        runBlocking { db.groups().upsertShareOfSplit(SplitShareEntity("sh-2", "sp-1", "u-luis", 500_000, "accepted")) }
        waitFor("the option to go") { !exists("group-split-cancel-$spent") }
    }

    @Test
    fun `BR-GRP-002 a member sees the account another shares, with its movements`() {
        home(mine = "member")
        runBlocking {
            db.groups().upsertSharedAccount(SharedAccountEntity("a-luis", "u-luis", "Savings", "savings", "COP", "#2E7D32", 5_000_000))
            db.groups().upsertShare(GroupSharedAccountEntity("s-1", "g-home", "u-luis", "a-luis"))
            db.groups().upsertSharedTransaction(SharedTransactionEntity("t-luis", "u-luis", "expense", 300_000, "COP", "a-luis", null, null, null, "Bread", null, 0, false))
        }
        val restore = showRestorable { GroupRoute("g-home") }
        reach("group", "group-account-a-luis")
        tap("group-account-a-luis")
        node("shared-movement-t-luis")
        // Still open when Android recreates the screen, and closed once it is not shared any more.
        restore()
        node("shared-movement-t-luis")
        runBlocking { db.groups().deleteSharedAccount("a-luis") }
        closed("shared-account-sheet")
    }

    @Test
    fun `FR-GRP-005 the owner creates a budget, and an unreadable amount is told`() {
        home()
        show { EditGroupBudgetRoute("g-home", null) }
        type("bud-name", "Food")
        tap("bud-save")
        told(R.string.msg_c_amount_malformed)
        amount("bud-amount", "5000")
        tap("bud-save")
        confirm(Action.BUDGET_CREATED.done)
        assertEquals(listOf("Food", "500000"), listOf(sent("name"), sent("amountMinor")))
        assertEquals(1, backs)
    }

    @Test
    fun `BR-GRP-001 the owner of the group changes and deletes a budget, and a member is refused`() {
        home()
        runBlocking { db.groups().upsertBudget(GroupBudgetEntity("b-1", "g-home", "me", "Food", null, "monthly", null, null, 10_000_000, "COP", false, true, 1, "America/Bogota")) }
        show { EditGroupBudgetRoute("g-home", "b-1") }
        waitFor("the budget") { runCatching { compose.onNodeWithText("Food").assertExists() }.isSuccess }
        type("bud-name", "Meals")
        tap("bud-save")
        confirm(Action.BUDGET_UPDATED.done)
        assertEquals("Meals", sent("name"))
        member("group", "g-home", "me", "member")
        tap("bud-save")
        waitFor("a refusal") { notices.size == 2 }
        assertTrue(notices.last().second)
        member("group", "g-home", "me", "owner")
        tap("bud-delete")
        confirm(Action.BUDGET_DELETED.done)
        assertEquals("DeleteGroupBudget", api.types().last())
    }

    @Test
    fun `FR-GRP-007 everything that happened is told, with what others spent`() {
        home()
        runBlocking {
            db.groups().upsertCategory(SharedCategoryEntity("c-luis", "expense", "Bakery", null, null))
            db.groups().upsertSharedTransaction(SharedTransactionEntity("t-luis", "u-luis", "expense", 300_000, "COP", null, null, null, "c-luis", null, "g-home", 5, false))
            db.groups().upsertBudget(GroupBudgetEntity("b-1", "g-home", "me", "Food", null, "monthly", null, null, 10_000_000, "COP", false, true, 1, "America/Bogota"))
            listOf("joined", "left", "transaction", "split_proposed", "split_answered", "repayment", "budget_exceeded", "budget_at_risk", "new-kind").forEachIndexed { i, kind ->
                db.groups().upsertActivity(GroupActivityEntity("v-$i", "g-home", if (i == 1) null else "u-luis", kind, "b-1".takeIf { i > 5 }, i.toLong()))
            }
        }
        start()
        reach("group", "group-expense-t-luis")
        repeat(9) { reach("group", "group-activity-v-$it") }
    }

    @Test
    fun `FR-NOT-001 the notification of a group or of a shared expense opens it, or tells it is gone`() {
        home()
        runBlocking {
            assertEquals(Target.Open(Route.GroupDetail("g-home")), NotificationTargets.of(db, "group", "g-home", social = true))
            assertEquals(Target.Gone, NotificationTargets.of(db, "group", "g-other", social = true))
            assertEquals(Target.Gone, NotificationTargets.of(db, "shared_plan", "p-other", social = true))
        }
    }

    @Test
    fun `FR-GRP-005 a new budget of the group opens its form`() {
        home()
        start()
        reach("group", "group-budget-new")
        tap("group-budget-new")
        assertEquals(Route.EditGroupBudget("g-home"), opened.last())
    }
}
