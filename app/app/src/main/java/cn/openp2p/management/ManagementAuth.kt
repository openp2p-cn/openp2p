package cn.openp2p.management

internal const val CAPTCHA_IMAGE_PREFIX = "data:image/png;base64,"
internal const val CAPTCHA_REJECTED = 565
internal const val REGISTRATION_EMAIL_CODE_REJECTED = 562
internal const val MANAGEMENT_SESSION_EXPIRED = "登录凭证无效，请重新登录"

class CaptchaChallenge(val id: String, val image: String)
class CaptchaAnswer(val id: String, val code: String)
class SavedCredentials(val username: String, val password: String)
internal fun parseSavedManagementCredentials(username: String, password: String): SavedCredentials? {
    val name = username.trim()
    if (name.isEmpty() || password.isEmpty()) return null
    return SavedCredentials(name, password)
}
class RegistrationRequest(
    val user: String, val password: String, val phone: String, val email: String,
    val emailCode: String, val captcha: CaptchaAnswer
)

class ApiException(message: String, val status: Int = 0, val businessCode: Int? = null) : Exception(message) {
    val sessionExpired get() = status == 401
    val rateLimited get() = status == 429 || businessCode == 567
}

private val registrationEmailPattern = Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")
internal fun isRegistrationEmailValid(email: String): Boolean = registrationEmailPattern.matches(email)

internal class RegistrationEmailVerification {
    private var resendAt = 0L
    private var sentEmail = ""

    fun secondsUntilResend(now: Long): Int = ((resendAt - now).coerceAtLeast(0) + 999).div(1000).toInt()

    fun startCooldown(now: Long) { resendAt = now + 60_000 }

    fun emailChanged() { sentEmail = "" }

    fun recordSent(requestedEmail: String, currentEmail: String): Boolean {
        if (requestedEmail != currentEmail) return false
        sentEmail = requestedEmail
        return true
    }

    fun codeSentTo(email: String): Boolean = sentEmail.isNotEmpty() && sentEmail == email

    fun accepts(email: String, code: String): Boolean = codeSentTo(email) && code.length == 6 && code.all { it in '0'..'9' }
}

internal fun managementAuthErrorMessage(error: ApiException, fallback: String, login: Boolean = false): String = when {
    error.businessCode == CAPTCHA_REJECTED -> "图片验证码错误或已过期，请重新输入"
    error.businessCode == REGISTRATION_EMAIL_CODE_REJECTED -> "邮箱验证码错误或已过期，请重新输入"
    error.rateLimited -> "请求过于频繁，请稍后再试"
    error.status >= 500 -> "管理服务暂不可用，请稍后重试"
    login && error.status == 401 -> "管理账号或密码错误"
    error.businessCode == 560 -> "该用户名已被注册"
    error.businessCode == 561 -> "该邮箱或手机号已被注册"
    error.businessCode == 563 -> "用户名和密码不能少于 8 个字符"
    error.businessCode == 564 -> "邮箱格式不正确"
    error.status == 0 && error.businessCode == null -> error.message ?: fallback
    else -> fallback
}
