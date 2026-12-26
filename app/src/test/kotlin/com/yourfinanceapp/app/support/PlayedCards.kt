package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.ui.accounts.DebitCardMaker

/** The debit cards a screen asked to register: the account of each and its name, unless the name is in [refused]. */
class PlayedCards(private val refused: Set<String> = emptySet()) : DebitCardMaker {
    val saved = mutableListOf<Pair<String, String>>()

    override fun check(accountId: String, name: String, ok: () -> Unit) { if (name !in refused) ok() }

    override fun save(accountId: String, name: String, onSaved: () -> Unit) {
        saved += accountId to name
        onSaved()
    }
}
