package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.BuildConfig

/**
 * What this build offers (DEC-218). Friends and everything shared between friends are part of the app; a build
 * can still leave them out: the menu entry, challenges, splitting, shares to answer and their notification settings.
 */
object Features {
    val social: Boolean get() = BuildConfig.SOCIAL
}
