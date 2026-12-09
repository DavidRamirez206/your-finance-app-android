package com.yourfinanceapp.app.auth

import androidx.annotation.StringRes
import com.yourfinanceapp.app.R

/** Notices of the authentication flows, in the app's language (English and Spanish). */
enum class AuthNotice(@StringRes val text: Int) {
    /** DEC-101, AC-AUT-015-09. */
    PASSWORD_REPLACED(R.string.auth_password_replaced),

    /** DEC-103, AC-AUT-009-03: shown before the email change is confirmed. */
    EMAIL_CHANGE_SIGNS_OUT(R.string.auth_email_change_signs_out),
}
