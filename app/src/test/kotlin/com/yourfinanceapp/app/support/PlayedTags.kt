package com.yourfinanceapp.app.support

import com.yourfinanceapp.app.ui.catalog.TagDraft
import com.yourfinanceapp.app.ui.catalog.TagMaker

/** The tags a screen asked to create: each one gets the id "new-1", "new-2"…, unless its name is in [refused]. */
class PlayedTags(private val refused: Set<String> = emptySet()) : TagMaker {
    val created = mutableListOf<TagDraft>()

    override fun check(draft: TagDraft, ok: () -> Unit) { if (draft.name !in refused) ok() }

    override fun create(draft: TagDraft, onCreated: (String) -> Unit) {
        created += draft
        onCreated("new-${created.size}")
    }
}
