package com.yourfinanceapp.app.ui.entry

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.yourfinanceapp.app.R
import com.yourfinanceapp.app.auth.GoogleSignInResult
import com.yourfinanceapp.app.auth.PasswordAuthState
import com.yourfinanceapp.app.auth.SignInState
import com.yourfinanceapp.app.core.ActionMessages
import com.yourfinanceapp.app.core.UserMessages
import com.yourfinanceapp.rules.RuleResult
import com.yourfinanceapp.rules.auth.Credentials
import com.yourfinanceapp.rules.auth.Registration
import com.yourfinanceapp.rules.auth.ResendCheck
import com.yourfinanceapp.rules.currency.OfferedCurrencies
import com.yourfinanceapp.rules.text.TextLimits
import java.time.Instant
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the entry screens need from the authentication layer; the app gives the real one, tests a fake. */
interface EntryBackend {
    /** Null when nobody is signed in on this device; otherwise where that sign-in stands. */
    suspend fun resume(): PasswordAuthState?
    suspend fun signIn(email: String, password: String): PasswordAuthState
    suspend fun register(input: Registration, numberFormat: String): PasswordAuthState
    fun resendCheck(): ResendCheck
    suspend fun resend(): PasswordAuthState
    suspend fun verified(): PasswordAuthState
    suspend fun completeProfile(firstName: String, lastName: String, country: String, localCurrency: String, numberFormat: String): PasswordAuthState
    suspend fun google(chooseAccount: suspend () -> GoogleSignInResult): SignInState
    suspend fun recover(email: String): Boolean
    suspend fun setLanguage(code: String)
    fun signedInEmail(): String?

    /**
     * [userId] signed in with a profile: the first sync brings the user's data, and the app opens when it arrives.
     * False when the data of another account could not be removed from the phone (BR-AUT-017).
     */
    suspend fun signedIn(userId: String): Boolean

    /** Waits until the account of who signed in is on this phone: whose it is, its language, its theme and its mode. */
    suspend fun arrived()
    fun signOut()
    fun now(): Instant
}

/** The entry screens (UI-AUT-001, UI-AUT-002). */
sealed interface EntryStep {
    data object SignIn : EntryStep

    /** DEC-163: 0 names, 1 email and password, 2 country and local currency. */
    data class Register(val page: Int) : EntryStep
    data object Verify : EntryStep
    data object Recover : EntryStep

    /** Names, country and currency still missing (BR-AUT-012): first Google sign-in, or verified elsewhere. */
    data object Complete : EntryStep

    /** Signed in: waiting for the first sync. */
    data object Preparing : EntryStep
}

/** Which field a message points at. */
enum class EntryField { FIRST_NAME, LAST_NAME, EMAIL, PASSWORD, CONFIRMATION, COUNTRY, CURRENCY }

/** A message in words (BR-XCT-017); [error] ones also play the error sound. */
data class EntryMessage(@StringRes val text: Int, val error: Boolean, val field: EntryField? = null)

/**
 * The entry flow: sign in, register in three steps (DEC-163), verify the email, recover the password, and
 * complete the profile. What is typed survives language and theme changes, since it lives here.
 */
class EntryModel(private val backend: EntryBackend, private val scope: CoroutineScope, deviceCountry: String?, kept: List<String>? = null) {
    var step by mutableStateOf<EntryStep>(EntryStep.SignIn)
        private set
    var busy by mutableStateOf(false)
        private set
    var message by mutableStateOf<EntryMessage?>(null)
        private set

    /** The time another verification email may be asked for, or null when it may be now. */
    var resendAt by mutableStateOf<Instant?>(null)
        private set

    var firstName by mutableStateOf("")
    var lastName by mutableStateOf("")
    var email by mutableStateOf("")
    var password by mutableStateOf("")
    var confirmation by mutableStateOf("")
    var country by mutableStateOf(deviceCountry?.uppercase()?.takeIf { it.length == 2 }.orEmpty())
        private set
    var currency by mutableStateOf(OfferedCurrencies.suggestedFor(deviceCountry).orEmpty())

    /** DEC-207: how amounts are written and typed; suggested by the device, changed later in the settings. */
    var numberFormat by mutableStateOf(
        if (java.text.DecimalFormatSymbols.getInstance().decimalSeparator == ',') com.yourfinanceapp.rules.money.NumberFormat.DOT_COMMA
        else com.yourfinanceapp.rules.money.NumberFormat.COMMA_DOT,
    )

    /** The email the verification was sent to. */
    val verifyingEmail: String get() = backend.signedInEmail() ?: email

    private var job: Job? = null

    init {
        kept?.let(::restore)
        run { backend.resume()?.let { show(it) } }
    }

    /**
     * What Android keeps when it closes the app in the background, as plain texts (BR-SET-001): where the user was
     * and what was typed. Never a password (NFR-SEC-005): a registration comes back at the step that asks for it.
     */
    fun keep(): List<String> = listOf(
        when (val current = step) { is EntryStep.Register -> current.page.toString(); EntryStep.Recover -> RECOVER; else -> "" },
        firstName, lastName, email, country, currency, numberFormat.code,
    )

    private fun restore(kept: List<String>) {
        if (kept.size != KEPT) return
        step = when (kept[0]) { "" -> EntryStep.SignIn; RECOVER -> EntryStep.Recover; else -> EntryStep.Register(kept[0].toInt().coerceAtMost(PASSWORD_PAGE)) }
        firstName = kept[1]
        lastName = kept[2]
        email = kept[3]
        country = kept[4]
        currency = kept[5]
        numberFormat = com.yourfinanceapp.rules.money.NumberFormat.fromCode(kept[6])
    }

    /** DEC-163: choosing a country suggests its currency when the app offers it. */
    fun chooseCountry(code: String) {
        country = code
        OfferedCurrencies.suggestedFor(code)?.let { currency = it } ?: run { currency = "" }
        clear(EntryField.COUNTRY)
    }

    fun clear(field: EntryField? = null) {
        if (field == null || message?.field == field) message = null
    }

    /** Something that just happened, said over the sign-in (DEC-222). */
    fun tell(@StringRes text: Int) { message = EntryMessage(text, error = false) }

    fun go(to: EntryStep) {
        message = null
        if (to == EntryStep.SignIn) { password = ""; confirmation = "" }
        step = to
    }

    fun back(): Boolean {
        val current = step
        when {
            current is EntryStep.Register && current.page > 0 -> go(EntryStep.Register(current.page - 1))
            current is EntryStep.Register || current == EntryStep.Recover -> go(EntryStep.SignIn)
            current == EntryStep.Verify || current == EntryStep.Complete -> useAnotherAccount()
            else -> return false
        }
        return true
    }

    fun setLanguage(code: String) = run { backend.setLanguage(code) }

    fun signIn() {
        if (!emailOk()) return
        if (password.isEmpty()) return fail(R.string.entry_password_missing, EntryField.PASSWORD)
        run { show(backend.signIn(email, password)) }
    }

    /** DEC-163: each step is checked before the next one opens; the last one registers. */
    fun next() {
        val page = (step as? EntryStep.Register)?.page ?: return
        when (page) {
            0 -> if (!namesOk()) return
            1 -> if (!emailOk() || !passwordOk()) return
            else -> {
                if (!placeOk()) return
                return run { show(backend.register(Registration(firstName, lastName, email, password, confirmation, country, currency), numberFormat.code)) }
            }
        }
        go(EntryStep.Register(page + 1))
    }

    fun resend() = run {
        val state = backend.resend()
        show(state)
        if (state is PasswordAuthState.TryLater) resendAt = state.retryAt
    }

    /** The user says the email is verified. */
    fun verified() = run { show(backend.verified()) }

    fun complete() {
        if (!namesOk() || !placeOk()) return
        run { show(backend.completeProfile(firstName, lastName, country, currency, numberFormat.code)) }
    }

    fun google(chooseAccount: suspend () -> GoogleSignInResult) = run {
        val state = backend.google(chooseAccount)
        when (state) {
            is SignInState.SignedIn -> show(PasswordAuthState.SignedIn(state.profile))
            is SignInState.NeedsProfile -> {
                firstName = state.firstName
                lastName = state.lastName
                go(EntryStep.Complete)
            }
            else -> Unit
        }
        // A sign-in that could not go on has already said why.
        if (message?.error != true) ActionMessages.of(state)?.let { message = EntryMessage(it, error = state !is SignInState.SignedIn && state !is SignInState.NeedsProfile) }
    }

    /** FR-AUT-005: the same answer whether or not the email has an account (BR-AUT-015). */
    fun recover() {
        if (!emailOk()) return
        run {
            message = if (backend.recover(email)) EntryMessage(R.string.entry_recovery_sent, error = false) else EntryMessage(R.string.msg_aut_unavailable, error = true)
        }
    }

    /** DEC-159: after signing out, what the previous user typed is not there for the next one. */
    fun forget() {
        go(EntryStep.SignIn)
        firstName = ""
        lastName = ""
        email = ""
    }

    /** Leaves a verification or a profile completion: signs out and starts again. */
    fun useAnotherAccount() {
        // An answer still on its way belongs to the account being left: it must not open the app.
        job?.cancel()
        job = null
        busy = false
        backend.signOut()
        go(EntryStep.SignIn)
    }

    private suspend fun show(state: PasswordAuthState) {
        when (state) {
            is PasswordAuthState.SignedIn -> {
                if (!backend.signedIn(state.profile.id)) {
                    backend.signOut()
                    step = EntryStep.SignIn
                    message = EntryMessage(R.string.entry_previous_data, error = true)
                    return
                }
                // The next step comes as the account has it, and does not change its language and its colors halfway (AC-AUT-017-07).
                withTimeoutOrNull(ACCOUNT_MS) { backend.arrived() }
                step = EntryStep.Preparing
            }
            PasswordAuthState.VerificationSent, PasswordAuthState.NotVerified, is PasswordAuthState.TryLater -> {
                step = EntryStep.Verify
                resendAt = backend.resendCheck().retryAt
            }
            PasswordAuthState.NeedsProfile -> step = EntryStep.Complete
            else -> Unit
        }
        val field = (state as? PasswordAuthState.Rejected)?.field?.let(::fieldOf)
            ?: if (state == PasswordAuthState.EmailUnavailable) EntryField.EMAIL else null
        message = ActionMessages.of(state)?.let {
            EntryMessage(it, error = state !is PasswordAuthState.VerificationSent, field = field)
        }
        // A refused field sends the registration back to the step that has it.
        if (step is EntryStep.Register && field != null) step = EntryStep.Register(pageOf(field))
    }

    /**
     * Each field is checked here first, so its message names the exact problem (empty, too long, wrong form);
     * the rules module still decides, and its refusal is shown when it finds something else (BR-XCT-018, BR-XCT-020).
     */
    private fun nameOk(value: String, field: EntryField, @StringRes missing: Int): Boolean = when {
        value.isBlank() -> false.also { fail(missing, field) }
        value.trim().codePointCount(0, value.trim().length) > TextLimits.PERSON_NAME -> false.also { fail(R.string.entry_name_too_long, field) }
        else -> true
    }

    private fun namesOk(): Boolean {
        if (!nameOk(firstName, EntryField.FIRST_NAME, R.string.entry_first_name_missing)) return false
        if (!nameOk(lastName, EntryField.LAST_NAME, R.string.entry_last_name_missing)) return false
        val checked = Credentials.checkNames(firstName, lastName)
        if (checked is RuleResult.Rejected) return false.also { refuse(checked) }
        return true
    }

    private fun emailOk(): Boolean = when {
        email.isBlank() -> false.also { fail(R.string.entry_email_missing, EntryField.EMAIL) }
        email.trim().length > Credentials.EMAIL_MAX -> false.also { fail(R.string.entry_email_too_long, EntryField.EMAIL) }
        Credentials.checkEmail(email) is RuleResult.Rejected -> false.also { fail(R.string.entry_email_invalid, EntryField.EMAIL) }
        else -> true
    }

    private fun passwordOk(): Boolean = when {
        password.isEmpty() -> false.also { fail(R.string.entry_password_missing, EntryField.PASSWORD) }
        password.length < Credentials.PASSWORD_MIN -> false.also { fail(R.string.entry_password_short, EntryField.PASSWORD) }
        password.length > Credentials.PASSWORD_MAX -> false.also { fail(R.string.entry_password_long, EntryField.PASSWORD) }
        password.none { it.isDigit() } -> false.also { fail(R.string.entry_password_digit, EntryField.PASSWORD) }
        confirmation.isEmpty() -> false.also { fail(R.string.entry_confirmation_missing, EntryField.CONFIRMATION) }
        password != confirmation -> false.also { fail(R.string.entry_password_mismatch, EntryField.CONFIRMATION) }
        else -> true
    }

    private fun placeOk(): Boolean = when {
        country.isEmpty() -> false.also { fail(R.string.entry_country_missing, EntryField.COUNTRY) }
        currency.isEmpty() -> false.also { fail(R.string.entry_currency_missing, EntryField.CURRENCY) }
        else -> true
    }

    private fun refuse(result: RuleResult.Rejected, field: EntryField? = null) =
        fail(UserMessages.refusal(result.violation.ruleId, result.violation.detail), field ?: fieldOf(result.violation.detail.orEmpty()))

    private fun fail(@StringRes text: Int, field: EntryField?) {
        message = EntryMessage(text, error = true, field = field)
    }

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        val mine = scope.launch(start = CoroutineStart.LAZY) {
            try {
                block()
            } finally {
                if (job === coroutineContext[Job]) busy = false
            }
        }
        job = mine
        mine.start()
    }

    companion object {
        private const val RECOVER = "recover"
        private const val KEPT = 7
        private const val PASSWORD_PAGE = 1

        /** The most that what was there while signing in stays for it: from then on the next step is better than waiting. */
        private const val ACCOUNT_MS = 2_000L

        fun fieldOf(name: String): EntryField? = when (name) {
            "firstName" -> EntryField.FIRST_NAME
            "lastName" -> EntryField.LAST_NAME
            "email" -> EntryField.EMAIL
            "length", "digit", "password" -> EntryField.PASSWORD
            "confirmation" -> EntryField.CONFIRMATION
            "country" -> EntryField.COUNTRY
            "localCurrency" -> EntryField.CURRENCY
            else -> null
        }

        fun pageOf(field: EntryField): Int = when (field) {
            EntryField.FIRST_NAME, EntryField.LAST_NAME -> 0
            EntryField.EMAIL, EntryField.PASSWORD, EntryField.CONFIRMATION -> 1
            EntryField.COUNTRY, EntryField.CURRENCY -> 2
        }
    }
}
