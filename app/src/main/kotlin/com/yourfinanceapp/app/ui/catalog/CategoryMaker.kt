package com.yourfinanceapp.app.ui.catalog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.categories.domain.CategoryUseCases
import com.yourfinanceapp.app.core.Action
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.ui.common.LocalNotice
import com.yourfinanceapp.app.ui.common.rememberForm
import com.yourfinanceapp.app.ui.components.ConfirmDialog
import com.yourfinanceapp.app.ui.components.FormSheet
import com.yourfinanceapp.app.ui.components.PrimaryButton
import com.yourfinanceapp.app.ui.shell.keepLanguage
import com.yourfinanceapp.app.ui.theme.Spacing
import com.yourfinanceapp.app.ui.transactions.CategoryOption
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.ledger.TransactionType
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.launch

/** What [NewCategory] needs: the category is checked before the question, and [create] gives back its id. */
interface CategoryMaker {
    fun check(form: CategoryForm, ok: () -> Unit)
    fun create(form: CategoryForm, onCreated: (String) -> Unit)
}

/**
 * FR-CAT-007: creates a category for a record of [type], or a subcategory of [parent], from where one is chosen, with
 * the name already [typed] in the search. The sheet stays under the question: declining it, or a refusal, loses nothing.
 */
@Composable
fun NewCategory(
    type: TransactionType, parent: CategoryOption?, typed: String, onCreated: (String) -> Unit, onClose: () -> Unit, maker: CategoryMaker = rememberCategoryMaker(),
) {
    val form = rememberForm { CategoryForm(parentId = parent?.id, type = parent?.type?.code ?: type.code, both = parent?.both == true).apply { name = typed } }
    var asking by remember { mutableStateOf(false) }
    val keep = keepLanguage()
    FormSheet(onClose, holds = listOf(form.name, form.icon, form.nature, form.type, form.both)) {
        keep {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.l).padding(bottom = Spacing.l).navigationBarsPadding().imePadding().testTag("new-category"),
                verticalArrangement = Arrangement.spacedBy(Spacing.m),
            ) {
                Text(stringResource(if (parent == null) R.string.cat_new_title else R.string.cat_new_subcategory), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                CategoryFields(form, parent?.name, nature = form.both || form.type == TransactionType.EXPENSE.code)
                PrimaryButton(stringResource(R.string.action_save), { maker.check(form) { asking = true } }, Modifier.fillMaxWidth().testTag("cat-save"), icon = "act_save")
            }
        }
    }
    if (asking) {
        ConfirmDialog(stringResource(R.string.cat_confirm_new), stringResource(R.string.cat_confirm_body), stringResource(R.string.action_save), stringResource(R.string.action_cancel),
            onConfirm = { asking = false; maker.create(form) { id -> onClose(); onCreated(id) } }, onDismiss = { asking = false })
    }
}

/** Creates a category from any screen that asks for one. */
@HiltViewModel
class NewCategoryViewModel @Inject constructor(private val categories: CategoryUseCases) : ViewModel() {
    /** What is wrong with it, or null when it can be created. */
    fun check(form: CategoryForm, done: (Int?) -> Unit) = viewModelScope.launch {
        val r = categories.checkCreate(form.name, form.icon, form.nature, form.type, form.parentId, form.both)
        done(if (r is RuleResult.Rejected) ActionMessages.of(Action.CATEGORY_CREATED, r) else null)
    }

    fun create(form: CategoryForm, done: (text: Int, id: String?) -> Unit) = viewModelScope.launch {
        val r = categories.create(form.name, form.icon, form.nature, form.type, form.parentId, form.both)
        done(ActionMessages.of(Action.CATEGORY_CREATED, r), (r as? RuleResult.Ok)?.value)
    }
}

/** The [CategoryMaker] of a screen: what is wrong or that it was created is told as anywhere else. */
@Composable
fun rememberCategoryMaker(model: NewCategoryViewModel = viewModel()): CategoryMaker {
    val notice = LocalNotice.current
    return remember(model, notice) {
        object : CategoryMaker {
            override fun check(form: CategoryForm, ok: () -> Unit) { model.check(form) { refused -> if (refused != null) notice.show(refused, true) else ok() } }
            override fun create(form: CategoryForm, onCreated: (String) -> Unit) { model.create(form) { text, id -> notice.show(text, id == null); id?.let(onCreated) } }
        }
    }
}
