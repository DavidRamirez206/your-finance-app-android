package com.yourfinanceapp.app.ui.shell

import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A view model with dependencies, like every `@HiltViewModel`: only the activity's factory can create it. */
class NeedsDependency(val name: String) : ViewModel()

@RunWith(RobolectricTestRunner::class)
class HiltViewModelsTest {
    @get:Rule
    val compose = createComposeRule()

    /** Stands for the activity: its own store and the factory Hilt gives it. */
    private val activity = object : ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
        override val viewModelStore = ViewModelStore()
        override val defaultViewModelProviderFactory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = NeedsDependency("from the activity's factory") as T
        }
    }

    @Test
    fun `a screen of the navigation creates its view models with the activity's factory`() {
        compose.setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides activity) {
                NavDisplay(
                    backStack = listOf<Any>("home"),
                    onBack = {},
                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator(), rememberHiltViewModelNavEntryDecorator()),
                    entryProvider = { key -> NavEntry(key) { Text(viewModel<NeedsDependency>().name) } },
                )
            }
        }
        compose.onNodeWithText("from the activity's factory").assertExists()
    }
}
