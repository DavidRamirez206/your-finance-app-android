package com.yourfinanceapp.app.ui.shell

import com.yourfinanceapp.app.R
import com.yourfinanceapp.rules.icon.IconCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationTest {
    @Test
    fun `ADR-0036 the menu puts its destination over Home, and back never leaves Home`() {
        assertEquals(listOf(Route.Home), Navigation.fromMenu(Route.Home))
        assertEquals(listOf(Route.Home, Route.Goals), Navigation.fromMenu(Route.Goals))
        val stack = Navigation.push(Navigation.fromMenu(Route.Goals), Route.Notifications)
        assertEquals(listOf(Route.Home, Route.Goals, Route.Notifications), stack)
        assertEquals(stack, Navigation.push(stack, Route.Notifications))
        assertEquals(listOf(Route.Home, Route.Goals), Navigation.back(stack))
        assertEquals(listOf(Route.Home), Navigation.back(listOf(Route.Home)))
    }

    @Test
    fun `UI-XCT-003 every menu option has a catalog icon, a title and the client's order`() {
        val all = MENU + MENU.flatMap { it.children } + MENU_SETTINGS
        assertTrue(all.all { it.icon in IconCatalog.allKeys })
        assertEquals(
            listOf("nav_home", "nav_accounts", "nav_debts", "nav_records", "nav_statistics", "nav_planned_payments", "nav_budgets", "nav_goals", "nav_shopping_lists", "nav_warranties", "nav_group_sharing", "act_help"),
            MENU.map { it.icon },
        )
        assertEquals(StatisticsSection.entries.map { Route.Statistics(it) }, MENU.first { it.children.isNotEmpty() }.children.map { it.route })
        (all.map { it.route } + Route.Notifications).forEach { route ->
            assertTrue(titleOf(route) != 0)
            assertTrue(iconOf(route) in IconCatalog.allKeys)
        }
    }

    @Test
    fun `DEC-230 a form that did its work leaves with the screen that only served to choose it`() {
        val debts = Navigation.fromMenu(Route.Debts)
        val advance = debts + Route.BorrowChoice + Route.NewTransaction("v", type = "transfer")
        assertEquals(debts, Navigation.finish(advance))
        assertEquals(debts, Navigation.finish(debts + Route.NewDebt("lent")))
        // Back without having recorded anything returns to the choice.
        assertEquals(debts + Route.BorrowChoice, Navigation.back(advance))
        assertEquals("credit card", R.string.acc_new_card_title, titleOf(Route.EditAccount(type = "credit_card")))
        assertEquals(R.string.acc_new_title, titleOf(Route.EditAccount()))
    }
}
