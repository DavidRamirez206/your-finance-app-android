package com.yourfinanceapp.app.groups

import com.yourfinanceapp.app.core.db.ExchangeRateEntity
import com.yourfinanceapp.app.core.db.updateTransaction
import com.yourfinanceapp.app.core.sync.CommandResult
import com.yourfinanceapp.app.currencies.domain.DeviceRates
import com.yourfinanceapp.app.groups.domain.GroupBudgetInput
import com.yourfinanceapp.app.groups.domain.GroupUseCases
import com.yourfinanceapp.app.groups.domain.ShareInput
import com.yourfinanceapp.app.sharing.data.SharingApi
import com.yourfinanceapp.app.sharing.domain.SharingUseCases
import com.yourfinanceapp.app.social.data.SocialAnswer
import com.yourfinanceapp.app.support.SharedThingsTest
import com.yourfinanceapp.app.transactions.domain.TransactionInput
import com.yourfinanceapp.rules.budget.BudgetPeriod
import com.yourfinanceapp.rules.group.GroupRole
import com.yourfinanceapp.rules.group.SplitMode
import com.yourfinanceapp.rules.ledger.PaymentMethod
import com.yourfinanceapp.rules.ledger.TransactionType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Groups on the device (FR-GRP-001 to FR-GRP-007, DEC-138): read from the feed, changed only online. */
class GroupsTest : SharedThingsTest() {
    private val groups by lazy { GroupUseCases(db, online, DeviceRates(db), clock) }

    private fun refused(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).let { "${it.ruleId} ${it.reason}" }

    private fun rule(answer: SocialAnswer<*>): String = assertIs<SocialAnswer.Refused>(answer, answer.toString()).ruleId

    private fun <T> done(answer: SocialAnswer<T>): T = assertIs<SocialAnswer.Done<T>>(answer, answer.toString()).value

    private fun groupTypes() = api.types().filter { it != "RecordTransaction" && it != "CreateAccount" }

    /** "Home" with me and Luis; [mine] is my role. */
    private fun home(mine: String = "owner", id: String = "g-home") {
        me()
        feed.row("grp", """{"id":"$id","owner_id":"${if (mine == "owner") "me" else "u-luis"}","name":"Home","color":"#2E7D32"}""")
        download()
        member("group", id, "me", mine)
        member("group", id, "u-luis", if (mine == "owner") "member" else "owner")
    }

    private fun spend(account: String, amount: Long): String = runBlocking {
        later()
        ok(transactions.record(TransactionInput(type = TransactionType.EXPENSE, amountMinor = amount, accountId = account, categoryId = groceries, paymentMethod = PaymentMethod.CASH)))
    }

    @Test
    fun `AC-GRP-001-01 creating a group sends it and the feed brings it with the user as owner`() = runBlocking {
        me()
        val id = done(groups.create(" Home ", "#2e7d32"))
        assertEquals(listOf("CreateGroup"), api.types())
        assertEquals("Home" to "#2E7D32", api.payload().let { it.getValue("name").jsonPrimitive.content to it.getValue("color").jsonPrimitive.content })
        assertEquals(1, refreshes)
        home(id = id)
        assertEquals(listOf("Home"), groups.observeGroups().first().map { it.name })
        assertEquals(GroupRole.OWNER, groups.role(id))
        assertEquals(GroupRole.NONE, groups.role("g-other"))
        assertEquals("BR-GRP-001", rule(groups.create("", "#000000")))
        assertEquals("BR-GRP-001", rule(groups.create("Home", "red")))
    }

    @Test
    fun `AC-GRP-001-02 nobody is in more than five groups`() = runBlocking {
        me()
        repeat(5) { feed.row("grp", """{"id":"g-$it","owner_id":"me","name":"G$it","color":"#000000"}""") }
        download()
        assertEquals("BR-GRP-004", rule(groups.create("Sixth", "#000000")))
        assertTrue(api.sent.isEmpty())
    }

    @Test
    fun `AC-GRP-001-03 declining the confirmation creates nothing`() = runBlocking {
        me()
        done(groups.checkCreate("Home", "#000000"))
        assertEquals("BR-GRP-001", rule(groups.checkCreate("", "#000000")))
        assertTrue(api.sent.isEmpty())
        assertEquals(0, refreshes)
    }

    @Test
    fun `BR-GRP-001 only the owner renames or deletes the group`() = runBlocking {
        home("member")
        assertEquals("BR-SHR-001 not_owner", refused(groups.update("g-home", "Mine", "#000000")))
        assertEquals("BR-SHR-001 not_owner", refused(groups.checkDelete("g-home")))
        assertEquals("BR-XCT-008 not_found", refused(groups.delete("g-none")))
        assertTrue(api.sent.isEmpty())
        member("group", "g-home", "me", "owner")
        done(groups.checkUpdate("g-home", "House", "#1565c0"))
        done(groups.update("g-home", "House", "#1565c0"))
        assertEquals("BR-GRP-001", rule(groups.update("g-home", "", "#1565c0")))
        done(groups.checkDelete("g-home"))
        done(groups.delete("g-home"))
        assertEquals(listOf("UpdateGroup", "DeleteGroup"), api.types())
    }

    private class NoSharing : SharingApi {
        val calls = mutableListOf<String>()
        override suspend fun invite(kind: String, thingId: String, userIds: List<String>) = SocialAnswer.Done(emptyList<String>())
        override suspend fun answer(invitationId: String, accept: Boolean) = SocialAnswer.Done(Unit)
        override suspend fun cancel(invitationId: String) = SocialAnswer.Done(Unit)
        override suspend fun leave(kind: String, thingId: String) = SocialAnswer.Done(Unit).also { calls += "leave $kind $thingId" }
        override suspend fun remove(kind: String, thingId: String, userId: String) = SocialAnswer.Done(Unit)
    }

    @Test
    fun `AC-GRP-003-04 asking to leave a group and declining leaves the user in it`() = runBlocking {
        home("member")
        val sharingApi = NoSharing()
        val sharing = SharingUseCases(db, sharingApi, { isOnline }) { }
        // Asking only reads what the device knows; nothing is sent until the user confirms.
        assertNull(sharing.leaveWarning("group", "g-home"))
        assertTrue(sharingApi.calls.isEmpty())
        assertEquals(GroupRole.MEMBER, groups.role("g-home"))
        done(sharing.leave("group", "g-home"))
        assertEquals(listOf("leave group g-home"), sharingApi.calls)
    }

    @Test
    fun `AC-SHP-009-03 asking to leave a list and declining leaves the user a member`() = runBlocking {
        me()
        member("list", "l-party", "u-luis", "owner")
        member("list", "l-party", "me")
        val sharingApi = NoSharing()
        val sharing = SharingUseCases(db, sharingApi, { isOnline }) { }
        assertNull(sharing.leaveWarning("list", "l-party"))
        assertTrue(sharingApi.calls.isEmpty())
        assertEquals(2, sharing.members("list", "l-party").first().size)
    }

    @Test
    fun `AC-GRP-004-01 the user shares their own accounts, never a joint one or someone else's`() = runBlocking {
        home()
        val checking = account("Joint checking", balance = 1_000_000)
        done(groups.shareAccount("g-home", checking))
        done(groups.stopSharing("g-home", checking))
        assertEquals(listOf("ShareAccountWithGroup", "StopSharingAccount"), groupTypes())
        // BR-ACC-018: a joint account is not shared with a group.
        member("account", checking, "me", "owner")
        member("account", checking, "u-luis")
        assertEquals("BR-ACC-018", rule(groups.shareAccount("g-home", checking)))
        assertEquals("BR-XCT-008 not_found", refused(groups.shareAccount("g-home", "a-none")))
        assertEquals("BR-XCT-008 not_found", refused(groups.shareAccount("g-none", checking)))
    }

    @Test
    fun `AC-GRP-004-02 what others share is read apart from the user's accounts`() = runBlocking {
        home()
        val mine = account("Wallet", balance = 500)
        feed.row("grp_shared_account", """{"id":"s-1","group_id":"g-home","user_id":"u-luis","account_id":"a-luis"}""")
        feed.row("account", """{"id":"a-luis","user_id":"u-luis","name":"Luis wallet","type":"cash","currency":"COP","color":"#000000","balance_minor":900000,"access":"group"}""")
        feed.row(
            "transaction",
            """{"id":"t-luis","user_id":"u-luis","author_id":"u-luis","type":"expense","amount_minor":10000,"currency":"COP","account_id":"a-luis","source_account_id":null,
               "destination_account_id":null,"category_id":"c-luis","note":"Fruit","group_id":null,"recorded_at":"2026-03-09T10:00:00Z","recorded_zone":"America/Bogota","deleted":false,
               "access":"group","category":{"id":"c-luis","type":"expense","name":null,"default_key":"food_drinks_groceries","icon":"cat_food_groceries"}}""",
        )
        feed.row("grp_activity", """{"id":"ac-1","group_id":"g-home","actor_id":"u-luis","kind":"transaction","target_id":"t-luis","created_at":"2026-03-09T10:00:00Z"}""")
        feed.row("grp_activity", """{"id":"ac-2","group_id":"g-home","actor_id":null,"kind":"joined","target_id":null,"created_at":"2026-03-09T11:00:00Z"}""")
        download()
        assertEquals(listOf("Luis wallet"), groups.observeSharedAccounts("g-home").first().map { it.name })
        assertEquals(listOf("a-luis"), groups.observeShares("g-home").first().map { it.accountId })
        assertEquals(listOf("Fruit"), groups.observeSharedTransactions("a-luis").first().map { it.note })
        assertEquals("food_drinks_groceries", db.groups().category("c-luis")!!.defaultKey)
        assertEquals(listOf("joined", "transaction"), groups.observeActivity("g-home").first().map { it.kind })
        // Never part of the user's own accounts, history or totals.
        assertEquals(listOf(mine), db.ledger().observeAccounts().first().map { it.id })
        assertNull(db.ledger().transaction("t-luis"))
        // Luis stops sharing: the account and its transactions go.
        feed.gone("grp_shared_account", "s-1")
        feed.gone("account", "a-luis")
        feed.gone("transaction", "t-luis")
        feed.gone("grp_activity", "ac-1")
        download()
        assertTrue(groups.observeSharedAccounts("g-home").first().isEmpty())
        assertTrue(groups.observeSharedTransactions("a-luis").first().isEmpty())
        assertEquals(listOf("joined"), groups.observeActivity("g-home").first().map { it.kind })
    }

    @Test
    fun `AC-GRP-005-01 expenses attached by every member count in the group budget`() = runBlocking {
        home()
        val checking = account("Checking", balance = 90_000_000)
        val market = spend(checking, 30_000_000)
        spend(checking, 7_000_000)
        done(groups.attachExpense(market, "g-home"))
        assertEquals("g-home", api.payload().getValue("groupId").jsonPrimitive.content)
        feed.row("grp_budget", """{"id":"b-1","group_id":"g-home","created_by":"u-luis","name":"Food","description":null,"period":"monthly","start_date":null,"end_date":null,
            "amount_minor":200000000,"currency":"COP","tendency_alert":false,"exceeded_alert":true,"month_start_day":1,"time_zone":"America/Bogota"}""")
        // The server's row of my expense, now attached, and Luis's attached expense, which comes without note or account of mine.
        db.outbox().deleteAll()
        db.ledger().updateTransaction(db.ledger().transaction(market)!!.copy(groupId = "g-home"))
        feed.row(
            "transaction",
            """{"id":"t-luis","user_id":"u-luis","author_id":"u-luis","type":"expense","amount_minor":20000000,"currency":"COP","account_id":"a-private","source_account_id":null,
               "destination_account_id":null,"category_id":null,"note":null,"group_id":"g-home","recorded_at":"2026-03-09T10:00:00Z","recorded_zone":"America/Bogota","deleted":false,"access":"group","category":null}""",
        )
        download()
        val progress = groups.budgetProgress("b-1")!!
        assertEquals(50_000_000, progress.spentMinor)
        assertEquals(200_000_000, progress.amountMinor)
        assertEquals(listOf("Food"), groups.observeBudgets("g-home").first().map { it.name })
        assertNull(groups.budgetProgress("b-none"))
    }

    @Test
    fun `AC-GRP-005-02 only one's own expenses are attached, and detached with no group`() = runBlocking {
        home()
        val checking = account("Checking", balance = 1_000_000)
        val paid = spend(checking, 1_000)
        done(groups.attachExpense(paid, null))
        assertEquals(JsonNull, api.payload().getValue("groupId"))
        assertEquals("BR-XCT-008 not_found", refused(groups.attachExpense("t-none", "g-home")))
        assertEquals("BR-XCT-008 not_found", refused(groups.attachExpense(paid, "g-none")))
        val other = account("Other")
        later()
        val moved = ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100, sourceAccountId = checking, destinationAccountId = other, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        assertEquals("BR-GRP-002 not_expense", refused(groups.attachExpense(moved, "g-home")))
    }

    @Test
    fun `BR-BUD-005 a group budget in another currency uses the rate of each expense's date, and skips what has none`() = runBlocking {
        home()
        feed.row("grp_budget", """{"id":"b-usd","group_id":"g-home","created_by":null,"name":"Trip","description":"d","period":"one_time","start_date":"2026-03-01","end_date":"2026-03-31",
            "amount_minor":100000,"currency":"USD","tendency_alert":true,"exceeded_alert":false,"month_start_day":1,"time_zone":"Nowhere/City"}""")
        fun attached(id: String, currency: String) = feed.row(
            "transaction",
            """{"id":"$id","user_id":"u-luis","author_id":"u-luis","type":"expense","amount_minor":4000000,"currency":"$currency","account_id":"a-x","source_account_id":null,
               "destination_account_id":null,"category_id":null,"note":null,"group_id":"g-home","recorded_at":"2026-03-09T10:00:00Z","recorded_zone":"UTC","deleted":false,"access":"group"}""",
        )
        attached("t-cop", "COP")
        attached("t-jpy", "JPY")
        download()
        db.currencies().upsertRates(listOf(ExchangeRateEntity("2026-03-09", "COP", "4000", "test")))
        // 40,000.00 COP at 4,000 per dollar is 10.00 USD; the yen expense has no rate and does not count.
        assertEquals(1_000, groups.budgetProgress("b-usd")!!.spentMinor)
    }

    @Test
    fun `AC-GRP-005-03 only the owner saves and deletes a budget of the group`() = runBlocking {
        home("member")
        val input = GroupBudgetInput(" Food ", "  ", BudgetPeriod.MONTHLY, amountMinor = 500, currency = "cop", exceededAlert = true)
        feed.row("grp_budget", """{"id":"b-ana","group_id":"g-home","created_by":"u-luis","name":"Rent","description":null,"period":"monthly","start_date":null,"end_date":null,
            "amount_minor":500,"currency":"COP","tendency_alert":false,"exceeded_alert":true,"month_start_day":1,"time_zone":"America/Bogota"}""")
        download()
        // A member sees the budgets and changes none.
        assertEquals(listOf("Rent"), groups.observeBudgets("g-home").first().map { it.name })
        assertEquals("BR-SHR-001 not_owner", refused(groups.checkSaveBudget("g-home", input)))
        assertEquals("BR-SHR-001 not_owner", refused(groups.saveBudget("g-home", input)))
        assertEquals("BR-SHR-001 not_owner", refused(groups.deleteBudget("b-ana")))
        assertTrue(api.sent.isEmpty())
        member("group", "g-home", "me", "owner")
        done(groups.checkSaveBudget("g-home", input))
        assertTrue(api.sent.isEmpty())
        val id = done(groups.saveBudget("g-home", input))
        assertEquals("Food", api.payload().getValue("name").jsonPrimitive.content)
        assertEquals(JsonNull, api.payload().getValue("description"))
        done(groups.saveBudget("g-home", input.copy(description = "Weekly", period = BudgetPeriod.ONE_TIME, startDate = LocalDate.parse("2026-01-01"), endDate = LocalDate.parse("2026-01-31")), id))
        assertEquals("2026-01-31", api.payload().getValue("endDate").jsonPrimitive.content)
        assertEquals("BR-BUD-001", rule(groups.saveBudget("g-home", input.copy(name = ""))))
        assertEquals("BR-BUD-001 currency", refused(groups.saveBudget("g-home", input.copy(currency = "EUR"))))
        assertEquals("BR-BUD-002", rule(groups.saveBudget("g-home", input.copy(period = BudgetPeriod.ONE_TIME))))
        assertEquals("BR-XCT-008 not_found", refused(groups.saveBudget("g-none", input)))
        assertEquals("BR-XCT-008 not_found", refused(groups.deleteBudget("b-none")))
        feed.row("grp_budget", """{"id":"$id","group_id":"g-home","created_by":"me","name":"Food","description":null,"period":"monthly","start_date":null,"end_date":null,
            "amount_minor":500,"currency":"COP","tendency_alert":false,"exceeded_alert":true,"month_start_day":15,"time_zone":"America/Bogota"}""")
        download()
        done(groups.deleteBudget(id))
        assertEquals("DeleteGroupBudget", api.types().last())
        feed.gone("grp_budget", id)
        download()
        assertEquals(listOf("Rent"), groups.observeBudgets("g-home").first().map { it.name })
    }

    private fun splitRows(payer: String = "me", mine: String = "pending", other: String = "pending") {
        feed.row("split", """{"id":"sp-1","user_id":"$payer","group_id":"g-home","transaction_id":"t-1","mode":"equal"}""")
        feed.row("split_share", """{"id":"sh-me","split_id":"sp-1","user_id":"me","amount_minor":5000,"state":"$mine"}""")
        feed.row("split_share", """{"id":"sh-luis","split_id":"sp-1","user_id":"u-luis","amount_minor":5000,"state":"$other"}""")
        download()
    }

    @Test
    fun `AC-GRP-006-01 the payer splits one of their expenses among members`() = runBlocking {
        home()
        val checking = account("Checking", balance = 1_000_000)
        val dinner = spend(checking, 10_000)
        val shares = listOf(ShareInput("me"), ShareInput("u-luis"))
        done(groups.checkProposeSplit("g-home", dinner, SplitMode.EQUAL, shares))
        assertEquals(emptyList(), groupTypes())
        done(groups.proposeSplit("g-home", dinner, SplitMode.EQUAL, shares))
        assertEquals(listOf("ProposeSplit"), groupTypes())
        assertEquals(2, api.payload().getValue("shares").jsonArray.size)
        done(groups.proposeSplit("g-home", dinner, SplitMode.PERCENTAGES, listOf(ShareInput("me", percent = BigDecimal("40")), ShareInput("u-luis", percent = BigDecimal("60")))))
        Unit
    }

    @Test
    fun `AC-GRP-006-08 AC-GRP-006-09 an expense is split with friends without a group`() = runBlocking {
        me()
        db.social().upsertFriend(com.yourfinanceapp.app.core.db.FriendEntity("f-1", "u-luis", "luis.x", "Luis", "G", "avatar_fox", null, 0))
        val checking = account("Checking", balance = 1_000_000)
        val dinner = spend(checking, 10_000)
        assertEquals("BR-SHR-003 not_friend", refused(groups.proposeSplit(null, dinner, SplitMode.EQUAL, listOf(ShareInput("me"), ShareInput("u-pedro")))))
        val many = (1..10).map { "u-$it" }.onEach { db.social().upsertFriend(com.yourfinanceapp.app.core.db.FriendEntity("f-$it", it, "$it.x", it, "G", "avatar_fox", null, 0)) }
        assertEquals("BR-GRP-003 too_many", refused(groups.proposeSplit(null, dinner, SplitMode.EQUAL, many.map { ShareInput(it) })))
        assertEquals(emptyList(), groupTypes())
        done(groups.proposeSplit(null, dinner, SplitMode.EQUAL, listOf(ShareInput("me"), ShareInput("u-luis"))))
        assertEquals(listOf("ProposeSplit"), groupTypes())
        assertFalse("groupId" in api.payload())
        // A split without a group arrives from the change feed and is answered without one.
        feed.row("split", """{"id":"sp-f","user_id":"u-luis","group_id":null,"transaction_id":"t-9","mode":"equal"}""")
        feed.row("split_share", """{"id":"sh-f","split_id":"sp-f","user_id":"me","amount_minor":5000,"state":"pending"}""")
        download()
        assertNull(db.groups().split("sp-f")!!.groupId)
        // The share waits for the user's answer, with who paid; the user's own splits are not listed.
        val pending = db.groups().observePendingShares("me").first()
        assertEquals(listOf(com.yourfinanceapp.app.core.db.PendingShareRow("sh-f", 5000, null, "u-luis", "Luis G")), pending)
        done(groups.declineShare("sh-f"))
        Unit
    }

    @Test
    fun `AC-GRP-006-03 a split that does not add up is not sent`() = runBlocking {
        home()
        val checking = account("Checking", balance = 1_000_000)
        val dinner = spend(checking, 10_000)
        fun propose(expense: String, vararg shares: ShareInput, group: String = "g-home") = runBlocking { groups.proposeSplit(group, expense, SplitMode.AMOUNTS, shares.toList()) }
        assertEquals("BR-GRP-003 sum", refused(propose(dinner, ShareInput("me", 6_000), ShareInput("u-luis", 5_000))))
        assertEquals("BR-GRP-003 not_member", refused(propose(dinner, ShareInput("me", 5_000), ShareInput("u-marta", 5_000))))
        assertEquals("BR-GRP-003 nobody", refused(propose(dinner)))
        assertEquals("BR-XCT-008 not_found", refused(propose("t-none", ShareInput("u-luis", 10_000))))
        assertEquals("BR-XCT-008 not_found", refused(propose(dinner, ShareInput("u-luis", 10_000), group = "g-none")))
        val other = account("Other")
        later()
        val moved = ok(transactions.record(TransactionInput(type = TransactionType.TRANSFER, amountMinor = 100, sourceAccountId = checking, destinationAccountId = other, paymentMethod = PaymentMethod.BANK_TRANSFER)))
        assertEquals("BR-GRP-003 not_expense", refused(propose(moved, ShareInput("u-luis", 100))))
        feed.row("split", """{"id":"sp-9","user_id":"me","group_id":"g-home","transaction_id":"$dinner","mode":"equal"}""")
        download()
        assertEquals("BR-GRP-003 already_split", refused(propose(dinner, ShareInput("u-luis", 10_000))))
        assertEquals(listOf("sp-9"), groups.observeSplits("g-home").first().map { it.id })
        assertEquals(emptyList(), groupTypes())
        // Without a profile there is no payer.
        db.clearAllTables()
        assertEquals("BR-XCT-008 not_found", refused(propose(dinner, ShareInput("u-luis", 10_000))))
    }

    @Test
    fun `AC-GRP-006-05 accepting a share sends the account, the due date and both debt ids`() = runBlocking {
        home("member")
        splitRows(payer = "u-luis")
        val bank = account("Bank")
        val due = LocalDate.parse("2026-04-30")
        done(groups.checkAcceptShare("sh-me", bank, due, groceries))
        assertEquals(emptyList(), groupTypes())
        done(groups.acceptShare("sh-me", bank, due, groceries))
        val sent = api.payload()
        assertEquals(listOf("g-home", "sh-me", "true", bank, "2026-04-30", groceries), listOf("groupId", "shareId", "accept", "accountId", "dueDate", "categoryId").map { sent.getValue(it).jsonPrimitive.content })
        assertTrue(sent.getValue("debtId") != sent.getValue("payerDebtId"))
        assertEquals("BR-DBT-005", rule(groups.acceptShare("sh-me", bank, LocalDate.parse("2026-03-01"), groceries)))
        assertEquals("BR-DBT-009", rule(groups.acceptShare("sh-me", "a-none", due, groceries)))
        // BR-GRP-006: it is an expense of the user, so it says of what.
        assertEquals("BR-GRP-006 category", refused(groups.acceptShare("sh-me", bank, due, null)))
        assertEquals("BR-CAT-008 type", refused(groups.acceptShare("sh-me", bank, due, salary)))
        // Someone else's share, or one that is gone, is not there.
        assertEquals("BR-XCT-008 not_found", refused(groups.acceptShare("sh-luis", bank, due, groceries)))
        assertEquals("BR-XCT-008 not_found", refused(groups.declineShare("sh-none")))
    }

    @Test
    fun `AC-GRP-006-04 a share is declined once`() = runBlocking {
        home("member")
        splitRows(payer = "u-luis")
        done(groups.declineShare("sh-me"))
        assertEquals("false", api.payload().getValue("accept").jsonPrimitive.content)
        assertTrue("accountId" !in api.payload())
        feed.row("split_share", """{"id":"sh-me","split_id":"sp-1","user_id":"me","amount_minor":5000,"state":"declined"}""")
        download()
        assertEquals("BR-GRP-003 answered", refused(groups.declineShare("sh-me")))
        // The split went meanwhile: the share has nothing to answer.
        db.groups().deleteSplit("sp-1")
        assertEquals("BR-XCT-008 not_found", refused(groups.declineShare("sh-me")))
    }

    @Test
    fun `AC-GRP-006-07 the payer cancels a split only while nobody accepted`() = runBlocking {
        home()
        splitRows(mine = "accepted")
        done(groups.checkCancelSplit("sp-1"))
        assertEquals(emptyList(), groupTypes())
        done(groups.cancelSplit("sp-1"))
        assertEquals(listOf("CancelSplit"), groupTypes())
        feed.row("split_share", """{"id":"sh-luis","split_id":"sp-1","user_id":"u-luis","amount_minor":5000,"state":"accepted"}""")
        download()
        assertEquals("BR-GRP-003 accepted", refused(groups.cancelSplit("sp-1")))
        assertEquals("BR-XCT-008 not_found", refused(groups.cancelSplit("sp-none")))
        // Cancelled on the server: the split and its shares go; a single share can go too.
        feed.gone("split_share", "sh-luis")
        download()
        assertEquals(listOf("sh-me"), db.groups().shares("sp-1").map { it.id })
        feed.gone("split", "sp-1")
        download()
        assertTrue(groups.observeSplits("g-home").first().isEmpty())
        assertTrue(db.groups().shares("sp-1").isEmpty())
    }

    @Test
    fun `BR-GRP-005 leaving a group takes everything of it from the device`() = runBlocking {
        home("member")
        splitRows(payer = "u-luis")
        feed.row("grp_shared_account", """{"id":"s-1","group_id":"g-home","user_id":"u-luis","account_id":"a-luis"}""")
        feed.row("grp_budget", """{"id":"b-1","group_id":"g-home","created_by":null,"name":"Food","description":null,"period":"weekly","start_date":null,"end_date":null,
            "amount_minor":5,"currency":"COP","tendency_alert":false,"exceeded_alert":false,"month_start_day":1,"time_zone":"UTC"}""")
        feed.row("grp_activity", """{"id":"ac-1","group_id":"g-home","actor_id":"u-luis","kind":"joined","target_id":null,"created_at":"2026-03-09T10:00:00Z"}""")
        feed.row("conversation", """{"id":"cv-1","kind":"membership","thing_kind":"group","thing_id":"g-home"}""")
        feed.row("chat_message", """{"id":"cm-1","conversation_id":"cv-1","author_id":"u-luis","author_name":"Luis G","kind":"event","body":null,"event":"joined","amount_minor":null,"currency":null,"received_at":"2026-03-09T10:00:00Z"}""")
        download()
        assertEquals(1, db.activity().observeActivity("group", "g-home").first().size)
        feed.gone("grp", "g-home")
        download()
        assertTrue(groups.observeGroups().first().isEmpty())
        assertTrue(groups.observeSplits("g-home").first().isEmpty())
        assertTrue(groups.observeBudgets("g-home").first().isEmpty())
        assertTrue(groups.observeActivity("g-home").first().isEmpty())
        assertTrue(groups.observeShares("g-home").first().isEmpty())
        assertTrue(db.activity().observeActivity("group", "g-home").first().isEmpty())
        assertEquals(GroupRole.NONE, groups.role("g-home"))
    }

    @Test
    fun `BR-XCT-009 a group is changed only with a connection, and the server's answer is passed on`() = runBlocking {
        home()
        isOnline = false
        assertEquals(SocialAnswer.Offline, groups.update("g-home", "House", "#000000"))
        assertTrue(api.sent.isEmpty())
        isOnline = true
        api.willAnswer(CommandResult.Rejected("BR-GRP-004", "error.br_grp_004.too_many_groups"))
        assertEquals("BR-GRP-004 too_many_groups", refused(groups.create("Second", "#000000")))
        api.willAnswer(CommandResult.TechnicalFailure("signed_out"))
        assertEquals(SocialAnswer.NoConnection, groups.create("Second", "#000000"))
    }
}
