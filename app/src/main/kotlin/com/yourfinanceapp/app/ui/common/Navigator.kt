package com.yourfinanceapp.app.ui.common

import androidx.compose.runtime.staticCompositionLocalOf
import com.yourfinanceapp.app.ui.shell.Route

/** How a screen moves to another (ADR-0036): on top of the current one, or back. */
interface Navigator {
    fun open(route: Route)
    fun back()
}

val LocalNavigator = staticCompositionLocalOf<Navigator> {
    object : Navigator {
        override fun open(route: Route) = Unit
        override fun back() = Unit
    }
}
