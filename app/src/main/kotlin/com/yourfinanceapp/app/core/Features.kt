package com.yourfinanceapp.app.core

import com.yourfinanceapp.app.BuildConfig

/**
 * What this build offers (DEC-214). The first release leaves out friends and everything shared between friends:
 * the menu entry, challenges, splitting with friends, shares to answer and their notification settings.
 */
object Features {
    val social: Boolean get() = BuildConfig.SOCIAL
}
