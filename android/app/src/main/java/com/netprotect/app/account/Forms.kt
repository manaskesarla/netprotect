package com.netprotect.app.account

const val MIN_PASSWORD_LENGTH = 8
const val MAX_HOUSEHOLD_NAME_LENGTH = 40 // Matches the server and the access rules.

/** Each function returns a message to show, or null when the value is fine. */
fun emailProblem(email: String): String? =
    if (Regex("""[^@\s]+@[^@\s]+\.[^@\s]+""").matches(email.trim())) null else "Enter a valid email address."

fun newPasswordProblem(password: String): String? =
    if (password.length >= MIN_PASSWORD_LENGTH) null else "Use at least $MIN_PASSWORD_LENGTH characters."

fun householdNameProblem(name: String): String? =
    if (name.trim().length in 1..MAX_HOUSEHOLD_NAME_LENGTH) null
    else "Use a name of 1 to $MAX_HOUSEHOLD_NAME_LENGTH characters."

/** What went wrong, without the Firebase types, so it can be tested on a computer. */
enum class Failure { NoInternet, WrongDetails, CannotRegister, WeakPassword, TooManyTries, SignInAgain, Other }

/** Maps a Firebase Authentication error code. Sign-up is different from sign-in on purpose. */
fun authFailure(code: String, signingUp: Boolean): Failure = when (code) {
    "ERROR_WEAK_PASSWORD" -> Failure.WeakPassword
    "ERROR_EMAIL_ALREADY_IN_USE" -> Failure.CannotRegister
    "ERROR_TOO_MANY_REQUESTS" -> Failure.TooManyTries
    "ERROR_USER_TOKEN_EXPIRED", "ERROR_REQUIRES_RECENT_LOGIN" -> Failure.SignInAgain
    // One message for every wrong detail, so nobody can learn which emails are registered.
    "ERROR_WRONG_PASSWORD", "ERROR_USER_NOT_FOUND", "ERROR_INVALID_CREDENTIAL",
    "ERROR_INVALID_EMAIL", "ERROR_USER_DISABLED",
    -> if (signingUp) Failure.CannotRegister else Failure.WrongDetails
    else -> Failure.Other
}

fun Failure.message(): String = when (this) {
    Failure.NoInternet -> "No internet connection. Try again when you're online."
    Failure.WrongDetails -> "The email or password is incorrect."
    Failure.CannotRegister -> "Couldn't create an account with those details. Try signing in or resetting your password."
    Failure.WeakPassword -> "That password is too weak. Use at least $MIN_PASSWORD_LENGTH characters."
    Failure.TooManyTries -> "Too many tries. Wait a few minutes."
    Failure.SignInAgain -> "Your sign-in has expired. Sign in again."
    Failure.Other -> "Something went wrong. Try again."
}

/** Shown whether or not the address has an account. */
const val RESET_SENT = "If that address has an account, a reset link is on its way."
