package com.yourfinanceapp.app.ui.catalog

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.colorOf
import com.yourfinanceapp.app.ui.components.AppIcon
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.SearchSheet
import com.yourfinanceapp.app.ui.components.SecondaryButton
import com.yourfinanceapp.app.ui.components.SheetRow
import com.yourfinanceapp.app.ui.components.inkOn
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.NamedOption
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.Transactions
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What [TagsField] needs to create a tag: it is checked before it is confirmed, and [create] gives back its id. */
interface TagMaker {
    fun check(draft: TagDraft, ok: () -> Unit)
    fun create(draft: TagDraft, onCreated: (String) -> Unit)
}

/**
 * The tags of something (UI-TAG-001), the same wherever tags are used: each chosen one in its color with an
 * "x" that takes it out after confirming, and a row that opens the list, where a new one is created without
 * leaving the screen and stays chosen. [max] is the most that can be chosen, null for no limit; the row
 * leaves after the last one.
 */
@Composable
fun TagsField(
    title: String, options: List<NamedOption>, chosen: List<String>, onChange: (List<String>) -> Unit, maker: TagMaker,
    modifier: Modifier = Modifier, max: Int? = Transactions.MAX_TAGS, empty: String? = null,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    var creating by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    Column(modifier.fillMaxWidth().testTag("tags-field"), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val shown = chosen.mapNotNull { id -> options.firstOrNull { it.id == id } }
        if (shown.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.s), verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
                shown.forEach { t -> ChosenTag(t) { removing = t.id } }
            }
        } else if (empty != null) Text(empty, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (max == null || chosen.size < max) {
            SecondaryButton(stringResource(R.string.trx_add_tag), { if (options.isEmpty()) creating = true else open = true }, Modifier.fillMaxWidth().testTag("add-tag"), icon = "act_tag")
        }
    }
    // Read when it happens: a tag is created after the sheet that asked for it closed.
    val now by rememberUpdatedState(chosen)
    fun room() = max == null || now.size < max
    if (open) SearchSheet(
        title, options.map { SheetRow(it.id, it.name, color = it.color?.let { c -> colorOf(c, MaterialTheme.colorScheme.secondaryContainer) }, selected = it.id in chosen) },
        onPick = { id -> if (id in now) onChange(now - id) else if (room()) onChange(now + id) }, onDismiss = { open = false }, tag = "tags",
        footer = { SecondaryButton(stringResource(R.string.tag_new_title), { open = false; creating = true }, Modifier.fillMaxWidth().testTag("tags-new"), icon = "act_add") },
    )
    removing?.let { id ->
        ConfirmDialog(stringResource(R.string.trx_remove_tag), stringResource(R.string.trx_remove_tag_body), stringResource(R.string.action_remove), stringResource(R.string.action_cancel),
            onConfirm = { removing = null; onChange(now - id) }, onDismiss = { removing = null }, destructive = true)
    }
    if (creating) TagEditor(TagDraft(null, "", NEW_TAG_COLOR), check = maker::check,
        save = { d -> creating = false; maker.create(d) { id -> if (room()) onChange(now + id) } }, onDelete = null, onClose = { creating = false })
}

@Composable
private fun ChosenTag(tag: NamedOption, onRemove: () -> Unit) {
    val hex = tag.color?.takeIf { it.length == 7 } ?: "#888888"
    val ink = inkOn(hex)
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(colorOf(hex, MaterialTheme.colorScheme.secondaryContainer)).padding(start = Spacing.m, end = Spacing.xs).testTag("chosen-tag-${tag.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(tag.name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelLarge.merge(ink), maxLines = 1, overflow = TextOverflow.Ellipsis)
        IconButton(onRemove, Modifier.size(32.dp).testTag("remove-tag-${tag.id}")) { AppIcon("act_close", stringResource(R.string.action_remove), size = 16.dp, tint = ink.color) }
    }
}

/** Creates a tag from any screen that uses tags. */
@HiltViewModel
class NewTagViewModel @Inject constructor(private val tags: TagUseCases) : ViewModel() {
    /** What is wrong with it, or null when it can be created. */
    fun check(draft: TagDraft, done: (Int?) -> Unit) = viewModelScope.launch {
        val r = tags.checkCreate(draft.name, draft.color)
        done(if (r is RuleResult.Rejected) ActionMessages.of(Action.TAG_CREATED, r) else null)
    }

    fun create(draft: TagDraft, done: (text: Int, id: String?) -> Unit) = viewModelScope.launch {
        val r = tags.create(draft.name, draft.color)
        done(ActionMessages.of(Action.TAG_CREATED, r), (r as? RuleResult.Ok)?.value)
    }
}

/** The [TagMaker] of a screen: what is wrong or that it was created is told as anywhere else. */
@Composable
fun rememberTagMaker(model: NewTagViewModel = viewModel()): TagMaker {
    val notice = LocalNotice.current
    return remember(model, notice) {
        object : TagMaker {
            override fun check(draft: TagDraft, ok: () -> Unit) { model.check(draft) { refused -> if (refused != null) notice.show(refused, true) else ok() } }
            override fun create(draft: TagDraft, onCreated: (String) -> Unit) { model.create(draft) { text, id -> notice.show(text, id == null); id?.let(onCreated) } }
        }
    }
}
