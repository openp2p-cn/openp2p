package cn.parity

import cn.openp2p.management.ApiException
import cn.openp2p.management.RegistrationEmailVerification
import cn.openp2p.management.isRegistrationEmailValid
import cn.openp2p.management.managementAuthErrorMessage
import cn.openp2p.management.parseSavedManagementCredentials
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagementAuthTest {
    @Test fun registrationCodeIsBoundToTheEmailItWasSentTo() {
        val first = "signup+first@example.invalid"
        val next = "signup+next@example.invalid"
        val verification = RegistrationEmailVerification()
        assertTrue(isRegistrationEmailValid(first))
        assertFalse(isRegistrationEmailValid("signup @example.invalid"))
        assertFalse(verification.recordSent(first, next))
        assertFalse(verification.accepts(next, "012345"))
        assertTrue(verification.recordSent(first, first))
        assertTrue(verification.accepts(first, "012345"))
        assertFalse(verification.accepts(first, "12345"))
        assertFalse(verification.accepts(first, "01234a"))
        verification.emailChanged()
        assertFalse(verification.accepts(first, "012345"))
    }

    @Test fun resendCooldownIsSixtySecondsEvenIfTheEmailChanges() {
        val verification = RegistrationEmailVerification()
        val now = 10_000L
        assertEquals(0, verification.secondsUntilResend(now))
        verification.startCooldown(now)
        assertEquals(60, verification.secondsUntilResend(now))
        verification.emailChanged()
        assertEquals(1, verification.secondsUntilResend(now + 59_999))
        assertEquals(0, verification.secondsUntilResend(now + 60_000))
    }

    @Test fun bothVerificationErrorsAndThrottlingAreRecognizedOnHttpErrors() {
        val fallback = "失败"
        for (status in listOf(200, 400, 401)) {
            assertEquals("图片验证码错误或已过期，请重新输入",
                managementAuthErrorMessage(ApiException("", status, 565), fallback, login = true))
        }
        assertEquals("邮箱验证码错误或已过期，请重新输入",
            managementAuthErrorMessage(ApiException("", 400, 562), fallback))
        assertEquals("管理账号或密码错误", managementAuthErrorMessage(ApiException("", 401), fallback, login = true))
        assertTrue(ApiException("", 429).rateLimited)
        assertTrue(ApiException("", 200, 567).rateLimited)
    }

    @Test fun savedCredentialsRequireNonEmptyUsernameAndPassword() {
        assertNull(parseSavedManagementCredentials("", "secret"))
        assertNull(parseSavedManagementCredentials("   ", "secret"))
        assertNull(parseSavedManagementCredentials("user", ""))
        val saved = parseSavedManagementCredentials(" user ", "secret")
        assertEquals("user", saved?.username)
        assertEquals("secret", saved?.password)
    }

    @Test fun onlyAnUnauthorizedProfileResponseExpiresTheSavedSession() {
        assertTrue(ApiException("", 401).sessionExpired)
        assertFalse(ApiException("", 403).sessionExpired)
        assertFalse(ApiException("", 503).sessionExpired)
        assertFalse(ApiException("offline").sessionExpired)
    }
}
