package com.netprotect.app

import com.netprotect.app.account.Failure
import com.netprotect.app.account.authFailure
import com.netprotect.app.account.emailProblem
import com.netprotect.app.account.householdNameProblem
import com.netprotect.app.account.newPasswordProblem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class FormsTest {
    @Test
    fun emailsAreChecked() {
        assertNull(emailProblem(" owner@example.com "))
        listOf("", "owner", "owner@", "@example.com", "a b@example.com").forEach { assertNotNull(it, emailProblem(it)) }
    }

    @Test
    fun passwordsAndNamesAreChecked() {
        assertNotNull(newPasswordProblem("1234567"))
        assertNull(newPasswordProblem("12345678"))
        assertNotNull(householdNameProblem("   "))
        assertNotNull(householdNameProblem("x".repeat(41)))
        assertNull(householdNameProblem("Home"))
    }

    @Test
    fun signInNeverSaysWhetherAnEmailIsRegistered() {
        listOf("ERROR_USER_NOT_FOUND", "ERROR_WRONG_PASSWORD", "ERROR_INVALID_CREDENTIAL", "ERROR_USER_DISABLED")
            .forEach { assertEquals(it, Failure.WrongDetails, authFailure(it, signingUp = false)) }
    }

    @Test
    fun otherErrorsHaveTheirOwnMessage() {
        assertEquals(Failure.WeakPassword, authFailure("ERROR_WEAK_PASSWORD", signingUp = true))
        assertEquals(Failure.CannotRegister, authFailure("ERROR_EMAIL_ALREADY_IN_USE", signingUp = true))
        assertEquals(Failure.SignInAgain, authFailure("ERROR_USER_TOKEN_EXPIRED", signingUp = false))
    }
}
