package com.yourfinanceapp.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.lifecycle.HasDefaultViewModelProviderFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation3.runtime.NavEntryDecorator

/**
 * Each screen keeps its own view models (the view model store of its back stack entry), created by the
 * activity's Hilt factory: without it a screen asks the plain factory for an `@HiltViewModel` and fails.
 * Call it outside the navigation, where the view model store owner is the activity, and list it after the
 * view model store decorator, which gives each entry its store.
 */
@Composable
fun rememberHiltViewModelNavEntryDecorator(): NavEntryDecorator<Any> {
    val factory = (LocalViewModelStoreOwner.current as? HasDefaultViewModelProviderFactory)?.defaultViewModelProviderFactory
    return remember(factory) {
        NavEntryDecorator(onPop = {}) { entry ->
            val owner = LocalViewModelStoreOwner.current
            if (factory == null || owner == null) {
                entry.Content()
            } else {
                val hilt = remember(owner) { HiltOwner(owner, factory) }
                CompositionLocalProvider(LocalViewModelStoreOwner provides hilt) { entry.Content() }
            }
        }
    }
}

/** The entry's store and creation extras (its saved state), with the Hilt factory. */
private class HiltOwner(private val entry: ViewModelStoreOwner, private val factory: ViewModelProvider.Factory) :
    ViewModelStoreOwner, HasDefaultViewModelProviderFactory {
    override val viewModelStore: ViewModelStore get() = entry.viewModelStore
    override val defaultViewModelProviderFactory: ViewModelProvider.Factory get() = factory
    override val defaultViewModelCreationExtras: CreationExtras
        get() = (entry as? HasDefaultViewModelProviderFactory)?.defaultViewModelCreationExtras ?: CreationExtras.Empty
}
