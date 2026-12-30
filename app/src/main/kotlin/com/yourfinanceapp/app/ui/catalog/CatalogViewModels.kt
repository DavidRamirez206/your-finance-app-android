package com.yourfinanceapp.app.ui.catalog

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.categories.domain.DefaultCategoryNames
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.db.AppDatabase
import com.yourfinanceapp.app.core.db.CounterpartyEntity
import com.yourfinanceapp.app.core.db.TagEntity
import com.yourfinanceapp.app.counterparties.domain.CounterpartyUseCases
import com.yourfinanceapp.app.tags.domain.TagUseCases
import com.yourfinanceapp.rules.RuleResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** What a change said: the text to show, whether it failed, and whether the screen may close. */
data class Outcome(val text: Int, val error: Boolean, val done: Boolean)

private fun outcome(action: Action, r: RuleResult<*>) = Outcome(ActionMessages.of(action, r), r is RuleResult.Rejected, r is RuleResult.Ok)

/** A category as the screens show it: the name in the app's language, and whether the app gave it (BR-CAT-007). */
data class CategoryItem(
    val id: String, val parentId: String?, val type: String, val name: String, val nature: String, val icon: String, val visible: Boolean, val isDefault: Boolean,
    /** BR-CAT-011: it serves for income and expense at once. */
    val both: Boolean = false,
)

@HiltViewModel
class CategoriesViewModel @Inject constructor(db: AppDatabase, private val names: DefaultCategoryNames, private val categories: CategoryUseCases) : ViewModel() {
    val items: StateFlow<List<CategoryItem>?> = db.ledger().observeCategories().map { list ->
        list.mapNotNull { c -> names.nameOf(c)?.let { CategoryItem(c.id, c.parentId, c.type, it, c.nature, c.icon, c.visible, c.defaultKey != null, c.bothTypes) } }.sortedBy { it.name.lowercase() }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setVisible(id: String, visible: Boolean, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(outcome(if (visible) Action.CATEGORY_SHOWN else Action.CATEGORY_HIDDEN, categories.setVisibility(id, visible)))
    }

    fun check(form: CategoryForm, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = if (form.id == null) categories.checkCreate(form.name, form.icon, form.nature, form.type, form.parentId, form.both) else categories.checkUpdate(form.id!!, form.nameOrNull(), form.nature, form.icon, form.type, form.both)
        done(if (r is RuleResult.Rejected) outcome(form.action(), r) else null)
    }

    fun save(form: CategoryForm, done: (Outcome) -> Unit) = viewModelScope.launch {
        val r = if (form.id == null) categories.create(form.name, form.icon, form.nature, form.type, form.parentId, form.both) else categories.update(form.id!!, form.nameOrNull(), form.nature, form.icon, form.type, form.both)
        done(outcome(form.action(), r))
    }

    fun checkDelete(id: String, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = categories.checkDelete(id)
        done(if (r is RuleResult.Rejected) outcome(Action.CATEGORY_DELETED, r) else null)
    }

    fun delete(id: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.CATEGORY_DELETED, categories.delete(id))) }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TagsViewModel @Inject constructor(private val tags: TagUseCases) : ViewModel() {
    val query = MutableStateFlow("")
    val items: StateFlow<List<TagEntity>?> = query.flatMapLatest { tags.observe(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun check(id: String?, name: String, color: String, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = if (id == null) tags.checkCreate(name, color) else tags.checkUpdate(id, name, color)
        done(if (r is RuleResult.Rejected) outcome(if (id == null) Action.TAG_CREATED else Action.TAG_UPDATED, r) else null)
    }

    fun save(id: String?, name: String, color: String, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(if (id == null) outcome(Action.TAG_CREATED, tags.create(name, color)) else outcome(Action.TAG_UPDATED, tags.update(id, name, color)))
    }

    fun checkDelete(id: String, done: (Outcome?) -> Unit) = viewModelScope.launch {
        val r = tags.checkDelete(id)
        done(if (r is RuleResult.Rejected) outcome(Action.TAG_DELETED, r) else null)
    }

    fun delete(id: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.TAG_DELETED, tags.delete(id))) }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PeopleViewModel @Inject constructor(private val people: CounterpartyUseCases) : ViewModel() {
    val query = MutableStateFlow("")
    val items: StateFlow<List<CounterpartyEntity>?> = query.flatMapLatest { people.observe(it) }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** BR-CPT-001 is checked here, before asking to confirm. */
    fun check(d: PersonDraft): Outcome? = (people.check(d.first, d.last, d.kind) as? RuleResult.Rejected)?.let { outcome(Action.COUNTERPARTY_CREATED, it) }

    fun save(d: PersonDraft, done: (Outcome) -> Unit) = viewModelScope.launch {
        done(if (d.id == null) outcome(Action.COUNTERPARTY_CREATED, people.create(d.first, d.last, kind = d.kind)) else outcome(Action.COUNTERPARTY_RENAMED, people.rename(d.id, d.first, d.last, d.kind)))
    }

    /** What is wrong with deleting it, before asking to confirm, or null. */
    fun checkDelete(id: String, done: (Outcome?) -> Unit) = viewModelScope.launch { done((people.checkDelete(id) as? RuleResult.Rejected)?.let { outcome(Action.COUNTERPARTY_DELETED, it) }) }

    fun delete(id: String, done: (Outcome) -> Unit) = viewModelScope.launch { done(outcome(Action.COUNTERPARTY_DELETED, people.delete(id))) }
}
