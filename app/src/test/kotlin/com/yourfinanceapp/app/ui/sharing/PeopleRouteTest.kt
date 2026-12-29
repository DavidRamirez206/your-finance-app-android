package com.yourfinanceapp.app.ui.sharing

import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.accounts.data.MemberAlerts
import com.yourfinanceapp.app.core.db.ActivityEntity
import com.yourfinanceapp.app.core.db.ConversationEntity
import com.yourfinanceapp.app.core.db.GoalAccountEntity
import com.yourfinanceapp.app.core.db.GoalEntity
import com.yourfinanceapp.app.core.db.InvitationEntity
import com.yourfinanceapp.app.core.db.ShoppingItemEntity
import com.yourfinanceapp.app.shopping.domain.ItemInput
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.RouteTest
import com.yourfinanceapp.app.ui.planning.EditGoalRoute
import com.yourfinanceapp.app.ui.shell.Route
import com.yourfinanceapp.app.ui.shopping.ShoppingListRoute
import com.yourfinanceapp.rules.ledger.AccountType
import com.yourfinanceapp.rules.sharing.ShareKind
import kotlinx.coroutines.runBlocking
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** FR-SHR-001 to FR-SHR-003 and FR-ACC-020 from the first touch to the server and the message. */
class PeopleRouteTest : RouteTest() {
    private fun mine(shared: Boolean = true): String {
        me()
        val house = ready(account("House"))
        if (shared) { member("account", house, "me", "owner"); member("account", house, "u-luis") }
        return house
    }

    /** An account of Luis the user is in. */
    private fun theirs() {
        me()
        feed.row("account", """{"id":"a-house","user_id":"u-luis","name":"House","description":null,"type":"savings","currency":"COP","color":"#2E7D32","initial_balance_minor":0,"balance_minor":0,
            "excluded_from_statistics":false,"min_alert_enabled":false,"max_alert_enabled":false,"last_sequence":0,"access":"joint"}""")
        member("account", "a-house", "u-luis", "owner")
        member("account", "a-house", "me")
        download()
    }

    @Test
    fun `FR-SHR-001 the owner invites a friend after confirming`() {
        val house = mine(shared = false)
        friend()
        show { PeopleRoute("account", house) }
        tap("people-invite")
        tap("pick-friend-u-luis")
        declined("friend-picker-send", "friend-picker")
        tap("friend-picker-send")
        assertTrue(sharingApi.calls.isEmpty())
        confirm(R.string.msg_shr_invited)
        closed("friend-picker")
        assertEquals(listOf("invite account $house [u-luis]"), sharingApi.calls)
    }

    @Test
    fun `BR-SHR-003 without friends the user is told and taken to find them`() {
        val house = mine(shared = false)
        show { PeopleRoute("account", house) }
        tap("people-invite")
        told(R.string.ppl_no_friends)
        assertEquals(listOf<Route>(Route.GroupSharing), opened)
    }

    @Test
    fun `FR-SHR-003 the owner removes a member, and a refusal is told`() {
        val house = mine()
        show { PeopleRoute("account", house) }
        tap("member-remove-u-luis")
        confirm(R.string.msg_shr_removed)
        sharingApi.refusal = SocialAnswer.Refused("BR-SHR-001", "not_owner")
        tap("member-remove-u-luis")
        confirm(com.yourfinanceapp.app.core.UserMessages.refusal("BR-SHR-001", "not_owner"), error = true)
        assertEquals(List(2) { "remove account $house u-luis" }, sharingApi.calls)
    }

    @Test
    fun `FR-SHR-001 a pending invitation is cancelled`() {
        val house = mine()
        runBlocking { db.sharing().upsertInvitation(InvitationEntity("i-1", "account", house, "House", incoming = false, inviterId = "me", inviteeId = "u-marta", otherUserId = "u-marta", otherUsername = "marta.x", otherFirstName = "Marta", otherLastName = "R", otherProfileIcon = "avatar_fox", otherPhotoVersion = null, state = "pending", createdAt = 0)) }
        show { PeopleRoute("account", house) }
        tap("pending-cancel-i-1")
        confirm(R.string.msg_shr_cancelled)
        assertEquals(listOf("cancel i-1"), sharingApi.calls)
    }

    @Test
    fun `FR-SHR-003 a member leaves, and what is gone closes the screen`() {
        theirs()
        show { PeopleRoute("account", "a-house") }
        tap("people-leave")
        confirm(R.string.msg_shr_left)
        assertEquals(listOf("leave account a-house"), sharingApi.calls)
        feed.gone("account", "a-house")
        download()
        waitFor("closing") { backs == 1 }
    }

    @Test
    fun `AC-ACC-020-01 a member sets alerts of their own`() {
        theirs()
        show { PeopleRoute("account", "a-house") }
        tap("people-alerts")
        tap("alert-min")
        amount("alert-min-amount", "500")
        declined("alerts-save", "alerts-sheet")
        tap("alerts-save")
        confirm(R.string.ppl_alerts_saved)
        closed("alerts-sheet")
        assertEquals(listOf("a-house" to MemberAlerts(true, 50_000, false, null)), alertsSent)
    }

    /** "Market" of the user, shared with Luis, with an item bought by each. */
    private fun market(): String = runBlocking {
        me()
        val list = ok(shopping.create("Market", null, "COP", listOf(ItemInput("Rice", 500_000))))
        db.shopping().upsertItem(ShoppingItemEntity("i-milk", list, "Milk", 400_000, true, "u-luis", 1))
        db.outbox().deleteAll()
        member("list", list, "me", "owner")
        member("list", list, "u-luis")
        list
    }

    @Test
    fun `AC-SHR-007-01 the people of a list with what each put in it and what happened`() {
        val list = market()
        runBlocking {
            db.activity().upsertConversation(ConversationEntity("c-1", "list", list))
            listOf("joined", "left", "spent", "withdrew", "new-kind").forEachIndexed { i, event ->
                db.activity().upsertActivity(ActivityEntity("v-$i", "c-1", "u-luis", if (i == 1) null else "Luis G", event, if (i in 2..3) 1_000 else null, "COP", i.toLong()))
            }
        }
        show { PeopleRoute("list", list) }
        reach("people", "contribution-u-luis")
        repeat(5) { reach("people", "activity-v-$it") }
    }

    @Test
    fun `FR-SHP-006 a shared list closes when it is gone`() {
        val list = market()
        show { ShoppingListRoute(list) }
        tap("shopping-check-all")
        waitFor("the change") { api.types().isNotEmpty() || outbox().isNotEmpty() }
        tap("people-card")
        assertEquals(listOf<Route>(Route.SharedPeople("list", list)), opened)
        tap("shopping-delete")
        tap("confirm-yes")
        waitFor("closing") { backs == 1 || notices.isNotEmpty() }
        runBlocking { db.shopping().deleteList(list) }
        waitFor("closing") { backs == 1 }
    }

    @Test
    fun `FR-GOL-008 a goal on a joint account tells what each member put in`() = runBlocking {
        me()
        val trip = account("Trip", AccountType.SAVINGS)
        member("account", trip, "me", "owner")
        member("account", trip, "u-luis")
        db.planning().upsertGoal(GoalEntity("g-1", "Trip", null, 10_000_000, "COP", 0, "2027-01-01", "#2E7D32", "cat_food_groceries"))
        db.planning().linkAccounts(listOf(GoalAccountEntity("g-1", trip)))
        show { EditGoalRoute("g-1") }
        node("goal-contributions")
        Unit
    }

    @Test
    fun `FR-SHR-001 the card of a thing opens its people`() {
        val house = mine()
        show { PeopleCardRoute(ShareKind.ACCOUNT, house) }
        tap("people-card")
        assertEquals(listOf<Route>(Route.SharedPeople("account", house)), opened)
    }

    @Test
    fun `AC-SHP-010-01 AC-SHP-010-02 the purchase of a list becomes the expense of whoever paid it`() {
        val list = market()
        val checking = account("Checking", AccountType.CHECKING, 5_000_000)
        show { ShoppingListRoute(list) }
        // Only the milk, 4,000.00, is bought; the rice is not.
        tap("shopping-record")
        // BR-SHP-008: it goes with the list and what was bought, to mark it once the expense is recorded.
        val bought = listOf("i-milk")
        val route = Route.NewTransaction(type = "expense", amountMinor = 400_000, currency = "COP", note = "Market", listId = list, itemIds = bought)
        assertEquals(listOf<Route>(route), opened)
        val options = runBlocking { com.yourfinanceapp.app.ui.transactions.loadTransactionOptions(db, names, categories) }
        val form = com.yourfinanceapp.app.ui.transactions.TransactionForm(com.yourfinanceapp.rules.money.NumberFormat.DOT_COMMA, checking)
        form.typedIn = route.currency
        form.propose(route.amountMinor!!)
        // In the currency of the account there is nothing to convert.
        assertEquals(null, form.conversion(options))
    }
}
