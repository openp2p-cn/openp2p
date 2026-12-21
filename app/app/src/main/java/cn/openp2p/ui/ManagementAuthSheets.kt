package cn.openp2p.ui

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.text.InputFilter
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.lifecycleScope
import cn.openp2p.R
import cn.openp2p.management.ApiException
import cn.openp2p.management.CAPTCHA_IMAGE_PREFIX
import cn.openp2p.management.CAPTCHA_REJECTED
import cn.openp2p.management.CaptchaAnswer
import cn.openp2p.management.CaptchaChallenge
import cn.openp2p.management.ManagementSession
import cn.openp2p.management.REGISTRATION_EMAIL_CODE_REJECTED
import cn.openp2p.management.RegistrationEmailVerification
import cn.openp2p.management.RegistrationRequest
import cn.openp2p.management.isRegistrationEmailValid
import cn.openp2p.management.managementAuthErrorMessage
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ManagementAuthSheets(
    private val activity: AppCompatActivity,
    private val session: ManagementSession,
    private val openAgreement: (String) -> Unit
) {
    private var activeSheet: BottomSheetDialog? = null

    fun dismiss() { activeSheet?.dismiss() }

    private fun showSheet(
        @StringRes title: Int, build: LinearLayout.(BottomSheetDialog, CoroutineScope) -> Unit
    ) {
        dismiss()
        val parent = activity.lifecycleScope.coroutineContext
        val scope = CoroutineScope(parent + SupervisorJob(parent[Job]))
        val sheet = activity.bottomSheet(activity.getString(title), large = true) { build(it, scope) }
        activeSheet = sheet
        sheet.setOnDismissListener {
            scope.cancel()
            if (activeSheet === sheet) activeSheet = null
        }
    }

    fun showLogin(username: String = session.username, @StringRes notice: Int? = null) {
        showSheet(R.string.management_account) { dialog, scope ->
            notice?.let { label(context.getString(it), true) }
            val user = field(context.getString(R.string.username), username)
            val password = field(context.getString(R.string.password), password = true).apply { isSaveEnabled = false }
            val remember = CheckBox(context).apply {
                contentDescription = context.getString(R.string.save_credentials)
                AppearancePreferences.tint(this)
                isEnabled = false
            }
            val rememberText = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(TextView(context).apply {
                    text = context.getString(R.string.save_credentials)
                    textSize = 14f
                    setTextColor(context.color(R.color.text_primary))
                })
                addView(TextView(context).apply {
                    text = context.getString(R.string.save_credentials_hint)
                    textSize = 12f
                    setTextColor(context.color(R.color.text_secondary))
                })
            }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                addView(remember, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
                addView(rememberText, LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
            val captcha = CaptchaField(this, scope, session)
            val message = feedback()
            val login = action(context.getString(R.string.sign_in_save)) {}
            val register = secondaryAction(context.getString(R.string.register_account)) { showRegistration() }
            var loadingCredentials = true
            login.isEnabled = false
            scope.launch {
                val saved = try {
                    session.loadSavedCredentials()
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (!dialog.isShowing) return@launch
                if (saved != null && user.value().isBlank() && password.value().isEmpty()) {
                    user.setText(saved.username)
                    password.setText(saved.password)
                    remember.isChecked = true
                }
                loadingCredentials = false
                remember.isEnabled = true
                login.isEnabled = true
            }
            login.setOnClickListener {
                if (loadingCredentials) return@setOnClickListener
                val name = user.value().trim()
                val secret = password.value()
                if (name.isEmpty()) {
                    user.showError(context.getString(R.string.username))
                    return@setOnClickListener
                }
                if (secret.isEmpty()) {
                    password.showError(context.getString(R.string.password))
                    return@setOnClickListener
                }
                val answer = captcha.answer() ?: return@setOnClickListener
                message.text = ""
                login.setLoading(true, context.getString(R.string.sign_in_save), context.getString(R.string.signing_in))
                register.isEnabled = false
                user.isEnabled = false
                password.isEnabled = false
                remember.isEnabled = false
                captcha.setBusy(true)
                scope.launch {
                    try {
                        session.login(name, secret, answer, remember.isChecked)
                        password.text?.clear()
                        dialog.dismiss()
                        toast(R.string.login_success)
                    } catch (error: ApiException) {
                        val detail = managementAuthErrorMessage(error, context.getString(R.string.login_failed), login = true)
                        captcha.setBusy(false)
                        captcha.refresh()
                        if (error.businessCode == CAPTCHA_REJECTED) captcha.showError(detail) else message.text = detail
                    } finally {
                        if (dialog.isShowing) {
                            login.setLoading(false, context.getString(R.string.sign_in_save), context.getString(R.string.signing_in))
                            register.isEnabled = true
                            user.isEnabled = true
                            password.isEnabled = true
                            remember.isEnabled = true
                            captcha.setBusy(false)
                        }
                    }
                }
            }
        }
    }

    private fun showRegistration() {
        showSheet(R.string.register_title) { dialog, scope ->
            label(context.getString(R.string.register_description), true)
            val user = field(context.getString(R.string.username_minimum))
            val password = field(context.getString(R.string.password_minimum), password = true).apply { isSaveEnabled = false }
            val confirmation = field(context.getString(R.string.confirm_password), password = true).apply { isSaveEnabled = false }
            val phone = field(context.getString(R.string.phone_optional)).apply { inputType = InputType.TYPE_CLASS_PHONE }
            val email = field(context.getString(R.string.email_recovery_hint)).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
            }
            val emailCode = field(context.getString(R.string.registration_email_code), numeric = true).apply { limitCode(6) }
            val send = secondaryAction(context.getString(R.string.registration_send_code)) {}
            val emailMessage = feedback()
            val captcha = CaptchaField(this, scope, session)
            val agreement = CheckBox(context).apply {
                text = context.getString(R.string.agree_user_agreement)
                setTextColor(context.color(R.color.text_primary))
                AppearancePreferences.tint(this)
            }
            addView(agreement, LinearLayout.LayoutParams(-1, -2))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(agreementLink(R.string.view_user_agreement, AGREEMENT_URL), LinearLayout.LayoutParams(0, -2, 1f))
                addView(agreementLink(R.string.view_privacy_agreement, PRIVACY_AGREEMENT_URL), LinearLayout.LayoutParams(0, -2, 1f))
            }, LinearLayout.LayoutParams(-1, -2))
            val message = feedback()
            val submit = action(context.getString(R.string.register_and_sign_in)) {}
            val back = secondaryAction(context.getString(R.string.return_to_sign_in)) { showLogin() }
            val verification = RegistrationEmailVerification()
            var sending = false
            var registering = false
            var countdown: Job? = null
            var currentEmail = ""

            fun updateEmailControls() {
                val seconds = verification.secondsUntilResend(SystemClock.elapsedRealtime())
                send.text = when {
                    sending -> context.getString(R.string.registration_sending_code)
                    seconds > 0 -> context.getString(R.string.registration_resend_seconds, seconds)
                    else -> context.getString(R.string.registration_send_code)
                }
                send.isEnabled = !registering && !sending && seconds == 0
                emailCode.isEnabled = !registering && !sending && verification.codeSentTo(currentEmail)
                submit.isEnabled = !registering && !sending
            }
            fun startCooldown() {
                verification.startCooldown(SystemClock.elapsedRealtime())
                countdown?.cancel()
                countdown = scope.launch {
                    while (verification.secondsUntilResend(SystemClock.elapsedRealtime()) > 0) {
                        updateEmailControls()
                        delay(1_000)
                    }
                    updateEmailControls()
                }
            }
            email.doAfterTextChanged {
                val address = email.value().trim()
                if (currentEmail != address) {
                    currentEmail = address
                    verification.emailChanged()
                    emailCode.text?.clear()
                    emailMessage.text = ""
                    message.text = ""
                    updateEmailControls()
                }
            }
            send.setOnClickListener {
                val address = currentEmail
                if (!isRegistrationEmailValid(address)) {
                    email.showError(context.getString(R.string.registration_valid_email))
                    return@setOnClickListener
                }
                sending = true
                emailMessage.text = ""
                email.showError(null)
                updateEmailControls()
                scope.launch {
                    try {
                        session.api.sendRegistrationEmailCode(address)
                        startCooldown()
                        if (verification.recordSent(address, currentEmail)) emailCode.text?.clear()
                        emailMessage.setText(if (verification.codeSentTo(currentEmail)) R.string.registration_code_sent
                            else R.string.registration_email_changed)
                    } catch (error: ApiException) {
                        if (error.rateLimited) startCooldown()
                        if (address == currentEmail) {
                            email.showError(managementAuthErrorMessage(error, context.getString(R.string.registration_code_send_failed)))
                        }
                    } finally {
                        sending = false
                        if (dialog.isShowing) updateEmailControls()
                    }
                }
            }
            submit.setOnClickListener {
                val name = user.value().trim()
                val secret = password.value()
                val address = currentEmail
                val code = emailCode.value().trim()
                when {
                    name.length < 8 -> user.showError(context.getString(R.string.username_password_minimum_error))
                    secret.length < 8 -> password.showError(context.getString(R.string.username_password_minimum_error))
                    secret != confirmation.value() -> confirmation.showError(context.getString(R.string.passwords_do_not_match))
                    !isRegistrationEmailValid(address) -> email.showError(context.getString(R.string.registration_valid_email))
                    !verification.codeSentTo(address) -> email.showError(context.getString(R.string.registration_code_request_first))
                    !verification.accepts(address, code) -> emailCode.showError(context.getString(R.string.registration_code_required))
                    !agreement.isChecked -> message.setText(R.string.agreement_required)
                    else -> {
                        val answer = captcha.answer() ?: return@setOnClickListener
                        val request = RegistrationRequest(name, secret, phone.value().trim(), address, code, answer)
                        message.text = ""
                        registering = true
                        updateEmailControls()
                        submit.setText(R.string.registering)
                        val fields = listOf<View>(user, password, confirmation, phone, email, agreement, back)
                        fields.forEach { it.isEnabled = false }
                        captcha.setBusy(true)
                        dialog.setCancelable(false)
                        scope.launch {
                            try {
                                val authenticated = session.register(request)
                                password.text?.clear()
                                confirmation.text?.clear()
                                emailCode.text?.clear()
                                if (authenticated) {
                                    dialog.dismiss()
                                    toast(R.string.registration_success)
                                } else {
                                    showLogin(name, R.string.registration_manual_sign_in)
                                }
                            } catch (error: ApiException) {
                                val detail = managementAuthErrorMessage(error, context.getString(R.string.registration_failed))
                                captcha.setBusy(false)
                                captcha.refresh()
                                when (error.businessCode) {
                                    CAPTCHA_REJECTED -> captcha.showError(detail)
                                    REGISTRATION_EMAIL_CODE_REJECTED -> {
                                        emailCode.text?.clear()
                                        emailCode.showError(detail)
                                    }
                                    else -> message.text = detail
                                }
                            } finally {
                                if (dialog.isShowing) {
                                    registering = false
                                    dialog.setCancelable(true)
                                    fields.forEach { it.isEnabled = true }
                                    captcha.setBusy(false)
                                    updateEmailControls()
                                    submit.setText(R.string.register_and_sign_in)
                                }
                            }
                        }
                    }
                }
            }
            updateEmailControls()
        }
    }

    private fun agreementLink(@StringRes label: Int, url: String) = TextView(activity).apply {
        setText(label)
        textSize = 15f
        minHeight = activity.dp(48)
        gravity = Gravity.CENTER
        setTextColor(activity.color(R.color.brand_primary))
        setOnClickListener { openAgreement(url) }
    }

    private fun toast(@StringRes label: Int) = Toast.makeText(activity, label, Toast.LENGTH_SHORT).show()

    private companion object {
        const val AGREEMENT_URL = "https://console.openpxp.com/agreement"
        const val PRIVACY_AGREEMENT_URL = "https://agreement-drcn.hispace.dbankcloud.cn/index.html?lang=zh&agreementId=2013507738654513472"
    }
}

private class CaptchaField(form: LinearLayout, private val scope: CoroutineScope, private val session: ManagementSession) {
    private val context = form.context
    private val image = ImageView(context).apply {
        contentDescription = context.getString(R.string.captcha_code)
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(context.dp(6), context.dp(4), context.dp(6), context.dp(4))
        background = android.graphics.drawable.GradientDrawable().apply {
            setColor(android.graphics.Color.WHITE)
            cornerRadius = context.dp(12).toFloat()
            setStroke(context.dp(1), context.color(R.color.border_default))
        }
        setOnClickListener { refresh() }
    }
    private val refresh = com.google.android.material.button.MaterialButton(context).apply {
        text = context.getString(R.string.captcha_refresh)
        contentDescription = context.getString(R.string.captcha_refresh_description)
        cornerRadius = context.dp(14)
        minHeight = context.dp(48)
        setTextColor(context.color(R.color.brand_primary))
        backgroundTintList = android.content.res.ColorStateList.valueOf(AppearancePreferences.softColor(context))
        strokeWidth = 0
        setOnClickListener { refresh() }
    }
    private val status: TextView
    private val input: TextInputEditText
    private var challenge: CaptchaChallenge? = null
    private var loading = false
    private var busy = false

    init {
        val captchaRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(image, LinearLayout.LayoutParams(0, context.dp(48), 1f).apply { rightMargin = context.dp(10) })
            addView(refresh, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, context.dp(48)))
        }
        form.addView(captchaRow, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = context.dp(4)
            bottomMargin = context.dp(8)
        })
        status = form.feedback()
        input = form.field(context.getString(R.string.captcha_code)).apply { limitCode(5) }
        refresh()
    }

    fun setBusy(value: Boolean) {
        busy = value
        input.isEnabled = !busy && challenge != null
        refresh.isEnabled = !busy && !loading
        image.isEnabled = !busy && !loading
    }

    fun answer(): CaptchaAnswer? {
        val current = challenge
        val code = input.value().trim()
        if (current != null && code.isNotEmpty()) return CaptchaAnswer(current.id, code)
        showError(context.getString(R.string.captcha_required))
        return null
    }

    fun showError(message: String) = input.showError(message)

    fun refresh() {
        if (loading || busy) return
        loading = true
        challenge = null
        input.text?.clear()
        input.showError(null)
        image.setImageDrawable(null)
        status.setText(R.string.captcha_loading)
        setBusy(false)
        scope.launch {
            try {
                val next = session.api.getCaptcha()
                val bitmap = withContext(Dispatchers.Default) {
                    val bytes = Base64.decode(next.image.removePrefix(CAPTCHA_IMAGE_PREFIX), Base64.DEFAULT)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    if (bounds.outMimeType == "image/png" && bounds.outWidth in 1..1024 && bounds.outHeight in 1..1024) {
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    } else null
                }
                if (bitmap != null) {
                    challenge = next
                    image.setImageBitmap(bitmap)
                    status.text = ""
                } else status.setText(R.string.captcha_load_failed)
            } catch (_: ApiException) {
                status.setText(R.string.captcha_load_failed)
            } catch (_: IllegalArgumentException) {
                status.setText(R.string.captcha_load_failed)
            } finally {
                loading = false
                setBusy(busy)
            }
        }
    }
}

private fun LinearLayout.feedback() = label("", true).apply {
    ViewCompat.setAccessibilityLiveRegion(this, View.ACCESSIBILITY_LIVE_REGION_POLITE)
    visibility = View.GONE
    doAfterTextChanged { visibility = if (it.isNullOrEmpty()) View.GONE else View.VISIBLE }
}

private fun TextInputEditText.value() = text?.toString().orEmpty()

private fun TextInputEditText.limitCode(length: Int) {
    filters = filters + InputFilter.LengthFilter(length)
    isSaveEnabled = false
}
