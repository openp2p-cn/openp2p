package cn.openp2p.management

import android.content.Context
import cn.openp2p.security.SecureCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class ManagementSession private constructor(context: Context) {
    enum class Status { SIGNED_OUT, SIGNED_IN, EXPIRED }

    private val preferences = context.applicationContext.getSharedPreferences("management_session", Context.MODE_PRIVATE)
    private val secureStore = SecureCredentialStore.get(context)
    private val mutex = Mutex()
    private var revision = 0L
    private val mutableStatus = MutableStateFlow(Status.SIGNED_OUT)
    val status = mutableStatus.asStateFlow()
    val api = ManagementApiClient { isCurrent ->
        mutex.withLock { if (isCurrent()) clearSession(Status.EXPIRED) }
    }
    @Volatile var username = ""; private set
    @Volatile var profile = UserProfile(); private set
    val authenticated get() = status.value == Status.SIGNED_IN

    suspend fun initialize() {
        val (token, attempt) = mutex.withLock {
            if (authenticated) return
            username = preferences.getString("username", "").orEmpty()
            // The old password and duplicate core token are no longer used for session recovery.
            preferences.edit().remove("password").remove("openp2p_token").apply()
            secureStore.remove(SecureCredentialStore.MANAGEMENT_PASSWORD)
            secureStore.remove(SecureCredentialStore.MANAGEMENT_OPENP2P_TOKEN)
            val saved = secureStore.migrateLegacy(preferences, "authorization", SecureCredentialStore.MANAGEMENT_AUTHORIZATION)
            saved to ++revision
        }
        if (token.isBlank()) return
        val loaded = try {
            api.profile(token)
        } catch (error: ApiException) {
            mutex.withLock {
                if (attempt == revision) {
                    if (error.sessionExpired) clearSession(Status.EXPIRED) else throw error
                }
            }
            return
        }
        mutex.withLock { if (attempt == revision) activate(token, loaded, username) }
    }

    suspend fun login(user: String, password: String, captcha: CaptchaAnswer, rememberCredentials: Boolean) = mutex.withLock {
        ++revision
        val token = api.login(user, password, captcha)
        val loaded = try {
            api.profile(token)
        } catch (error: ApiException) {
            if (error.sessionExpired) throw ApiException(MANAGEMENT_SESSION_EXPIRED)
            throw error
        }
        updateSavedCredentials(if (rememberCredentials) parseSavedManagementCredentials(user, password) else null)
        activate(token, loaded, user)
    }

    suspend fun loadSavedCredentials(): SavedCredentials? = withContext(Dispatchers.IO) {
        parseSavedManagementCredentials(
            secureStore.getString(SecureCredentialStore.MANAGEMENT_SAVED_USERNAME),
            secureStore.getString(SecureCredentialStore.MANAGEMENT_SAVED_PASSWORD)
        )
    }

    private fun updateSavedCredentials(credentials: SavedCredentials?) {
        if (credentials == null) {
            secureStore.remove(SecureCredentialStore.MANAGEMENT_SAVED_USERNAME)
            secureStore.remove(SecureCredentialStore.MANAGEMENT_SAVED_PASSWORD)
        } else {
            secureStore.putString(SecureCredentialStore.MANAGEMENT_SAVED_USERNAME, credentials.username)
            secureStore.putString(SecureCredentialStore.MANAGEMENT_SAVED_PASSWORD, credentials.password)
        }
    }

    suspend fun logout() = mutex.withLock { clearSession(Status.SIGNED_OUT) }

    // False means the account was created but no management session could be started.
    suspend fun register(request: RegistrationRequest): Boolean = mutex.withLock {
        ++revision
        val token = api.register(request)
        if (token.isBlank()) return@withLock false
        val loaded = try {
            api.profile(token)
        } catch (_: ApiException) {
            return@withLock false
        }
        activate(token, loaded, request.user)
        true
    }

    private fun activate(token: String, loaded: UserProfile, fallbackUsername: String) {
        username = loaded.user.ifBlank { fallbackUsername }
        preferences.edit().putString("username", username).apply()
        secureStore.putString(SecureCredentialStore.MANAGEMENT_AUTHORIZATION, token)
        secureStore.putString(SecureCredentialStore.CORE_TOKEN, loaded.token)
        profile = loaded
        api.setToken(token)
        mutableStatus.value = Status.SIGNED_IN
    }

    private fun clearSession(newStatus: Status) {
        ++revision
        preferences.edit().clear().apply()
        secureStore.remove(SecureCredentialStore.MANAGEMENT_AUTHORIZATION)
        secureStore.remove(SecureCredentialStore.MANAGEMENT_PASSWORD)
        secureStore.remove(SecureCredentialStore.MANAGEMENT_OPENP2P_TOKEN)
        // Saved username and password remain available for the next sign-in after expiry or sign-out.
        api.setToken("")
        username = ""
        profile = UserProfile()
        mutableStatus.value = newStatus
    }

    companion object {
        @Volatile private var instance: ManagementSession? = null
        fun get(context: Context) = instance ?: synchronized(this) {
            instance ?: ManagementSession(context).also { instance = it }
        }
    }
}
