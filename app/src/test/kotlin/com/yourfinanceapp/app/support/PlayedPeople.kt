package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.ui.catalog.PersonDraft
import com.yourfinanceapp.app.ui.catalog.PersonMaker

/** The people a screen asked to create, with whether each stays as a contact: they get the ids "person-1", "person-2"…, unless the first name is in [refused]. */
class PlayedPeople(private val refused: Set<String> = emptySet()) : PersonMaker {
    val created = mutableListOf<Pair<PersonDraft, Boolean>>()

    override fun check(draft: PersonDraft, ok: () -> Unit) { if (draft.first !in refused) ok() }

    override fun create(draft: PersonDraft, saved: Boolean, onCreated: (String) -> Unit) {
        created += draft to saved
        onCreated("person-${created.size}")
    }
}
