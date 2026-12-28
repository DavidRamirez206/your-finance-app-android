package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.ui.accounts.CardDraft
import com.yourfinanceapp.app.ui.accounts.DebitCardMaker

/** The debit cards a screen asked to register, unless the name is in [refused]. */
class PlayedCards(private val refused: Set<String> = emptySet()) : DebitCardMaker {
    val saved = mutableListOf<CardDraft>()

    override fun check(draft: CardDraft, ok: () -> Unit) { if (draft.name !in refused) ok() }

    override fun save(draft: CardDraft, onSaved: () -> Unit) {
        saved += draft
        onSaved()
    }
}
