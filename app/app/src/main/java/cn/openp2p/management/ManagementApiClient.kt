package cn.openp2p.management

import cn.openp2p.security.tokenValidationError

import java.math.BigDecimal
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

class ManagementApiClient(private val onSessionExpired: suspend (() -> Boolean) -> Unit = {}) {
    private class Authorization(val value: String)

    @Volatile private var authorization = Authorization("")
    internal fun setToken(value: String) { authorization = Authorization(value) }

    suspend fun getCaptcha(): CaptchaChallenge {
        val json = request("/api/v2/captcha?_t=${System.currentTimeMillis()}", "GET", authenticated = false)
        val id = json.opt("id") as? String ?: ""
        val image = json.opt("image") as? String ?: ""
        if (id.isBlank() || !image.startsWith(CAPTCHA_IMAGE_PREFIX) ||
            image.length <= CAPTCHA_IMAGE_PREFIX.length || image.length > 64 * 1024
        ) throw ApiException("验证码图片格式错误，请换一张")
        return CaptchaChallenge(id, image)
    }

    suspend fun login(user: String, password: String, captcha: CaptchaAnswer): String {
        val json = request("/api/v2/user/login", "POST", authBody(user, password, captcha), authenticated = false)
        val token = json.opt("token") as? String
        if (json.optInt("error", -1) != 0 || token.isNullOrBlank()) {
            throw ApiException("登录响应无效，请稍后重试")
        }
        return token
    }

    suspend fun sendRegistrationEmailCode(email: String) {
        val json = request("/api/v2/user/registercode?email=${enc(email)}", "GET", authenticated = false)
        if (json.optInt("error", -1) != 0) throw ApiException("发送邮箱验证码失败，请稍后重试")
    }

    suspend fun profile(managementToken: String): UserProfile {
        val root = request("/api/v1/user/profile", "POST", profileToken = managementToken)
        val p = root.optJSONObject("profile") ?: JSONObject()
        val coreToken = p.optString("token").trim()
        if (tokenValidationError(coreToken).isNotEmpty()) throw ApiException("无法从用户信息获取 OpenP2P Token")
        return UserProfile(coreToken, p.optString("user"), p.optString("email"), p.optString("phone"), p.optString("addtime"))
    }

    suspend fun register(registration: RegistrationRequest): String {
        val body = authBody(registration.user, registration.password, registration.captcha)
            .put("phone", registration.phone).put("email", registration.email).put("emailCode", registration.emailCode)
        val json = request("/api/v2/user/signup", "POST", body, authenticated = false)
        if (json.optInt("error", -1) != 0) throw ApiException("注册失败，请稍后重试")
        return (json.opt("token") as? String).orEmpty()
    }

    private fun authBody(user: String, password: String, captcha: CaptchaAnswer) = JSONObject()
        .put("user", user).put("password", password).put("captchaId", captcha.id).put("captchaCode", captcha.code)

    suspend fun devices(): DeviceList {
        val root = request("/api/v1/devices", "GET")
        val array = root.optJSONArray("nodes") ?: JSONArray()
        return DeviceList((0 until array.length()).map { parseDevice(array.getJSONObject(it)) }, root.optString("latestVer"))
    }

    suspend fun sdwan(): SdwanConfig {
        val root = request("/api/v1/sdwans", "GET")
        val result = SdwanConfig(
            root.optString("gateway", "10.0.0.0/24"), root.optString("mode", "fullmesh"),
            root.optString("centralNode"), root.optInt("forceRelay"), root.optInt("punchPriority"),
            id = (root.opt("id") as? Number)?.let { BigDecimal(it.toString()).toBigInteger() },
            name = root.opt("name") as? String,
            enable = root.opt("enable") as? Number,
            tunnelNum = root.opt("tunnelNum") as? Number,
            mtu = root.opt("mtu") as? Number
        )
        val array = root.optJSONArray("Nodes") ?: JSONArray()
        for (i in 0 until array.length()) array.optJSONObject(i)?.let {
            result.nodes += SdwanMember(it.optString("name"), it.optString("ip"), it.optString("resource"), it.optInt("isActive") != 0)
        }
        return result
    }

    suspend fun editDevice(originalName: String, device: Device) = checked(request("/api/v1/device/${enc(originalName)}/edit", "POST",
        JSONObject().put("newName", device.name).put("bandwidth", device.bandwidth).put("forcev6", device.forceV6).put("publicIPPort", device.publicIPPort)))
    suspend fun deleteDevice(name: String) = checked(request("/api/v1/device/${enc(name)}/delete", "GET"))
    suspend fun updateDevice(device: Device) = checked(push(device.name, 6, 0, device.edgeServer))
    suspend fun restartDevice(device: Device) = checked(push(device.name, 11, 0, device.edgeServer))

    suspend fun mappings(device: Device): List<PortMapping> {
        val a = push(device.name, 7, 1, device.edgeServer).optJSONArray("Apps") ?: JSONArray()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::parseMapping) }.filter { it.srcPort > 0 }
    }

    suspend fun saveMapping(device: Device, old: PortMapping?, value: PortMapping, peerEdgeServer: String) {
        val body = mappingJson(value).put("protocol0", old?.protocol ?: "").put("srcPort0", old?.srcPort ?: 0)
        checked(request("/api/v1/device/${enc(device.name)}/push?subtype=9&edgeserver=${enc(peerEdgeServer)}", "POST", body))
    }

    suspend fun deleteMapping(device: Device, value: PortMapping) = checked(push(device.name, 9, 0, device.edgeServer,
        JSONObject().put("appName", value.appName).put("protocol0", value.protocol).put("srcPort0", value.srcPort)
            .put("peerNode", value.peerNode).put("dstHost", value.dstHost).put("dstPort", value.dstPort)))

    suspend fun switchMapping(device: Device, value: PortMapping, enabled: Boolean) = checked(request(
        "/api/v1/device/${enc(device.name)}/switchapp", "POST", JSONObject().put("appName", value.appName)
            .put("peerNode", value.peerNode).put("protocol", value.protocol).put("srcPort", value.srcPort).put("enabled", if (enabled) 1 else 0)))

    suspend fun checkRemote(peer: Device, host: String, port: Int) = checked(push(peer.name, 19, 1, peer.edgeServer,
        JSONObject().put("host", host).put("port", port)))

    suspend fun saveSdwan(value: SdwanConfig) {
        val nodes = JSONArray()
        value.nodes.forEach { nodes.put(JSONObject().put("name", it.name).put("ip", it.ip).put("resource", it.resource)) }
        val body = JSONObject().put("gateway", value.gateway).put("mode", value.mode)
            .put("centralNode", value.centralNode).put("forceRelay", value.forceRelay).put("punchPriority", value.punchPriority).put("Nodes", nodes)
        value.id?.let { body.put("id", it) }
        value.name?.let { body.put("name", it) }
        value.enable?.let { body.put("enable", it) }
        value.tunnelNum?.let { body.put("tunnelNum", it) }
        value.mtu?.let { body.put("mtu", it) }
        checked(request("/api/v1/sdwan/edit", "POST", body))
    }

    suspend fun refreshSdwanNode(device: Device) = checked(push(device.name, 22, 0, device.edgeServer))
    suspend fun memberStatus(device: Device): JSONObject = push(device.name, 17, 1, device.edgeServer)

    private suspend fun push(name: String, subtype: Int, rsp: Int, edgeServer: String, body: JSONObject? = null) =
        request("/api/v1/device/${enc(name)}/push?subtype=$subtype&rsp=$rsp&edgeserver=${enc(edgeServer)}", "POST", body)

    private suspend fun request(
        path: String, method: String, body: JSONObject? = null, authenticated: Boolean = true,
        profileToken: String? = null
    ): JSONObject = withContext(Dispatchers.IO) {
        val snapshot = authorization
        val token = profileToken ?: snapshot.value
        if (authenticated && token.isBlank()) throw ApiException("管理账号未登录")
        val connection = URL("https://console.openpxp.com$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 10_000
            connection.readTimeout = 10_000
            connection.useCaches = false
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("Content-Type", "application/json")
            if (authenticated) connection.setRequestProperty("Authorization", token)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.bufferedWriter(Charsets.UTF_8).use { it.write(body.toString()) }
            }
            val status = connection.responseCode
            val ok = status in 200..299
            val stream = if (ok) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            val result = try {
                if (text.isBlank()) JSONObject() else JSONObject(text)
            } catch (_: JSONException) {
                if (ok) throw ApiException("管理服务响应格式错误，请稍后重试")
                JSONObject()
            }
            val businessCode = businessError(result)
            if (authenticated && status == 401) {
                // Validation of a candidate token must not expire the already-active session.
                if (profileToken == null) onSessionExpired { authorization === snapshot }
                throw ApiException(MANAGEMENT_SESSION_EXPIRED, status, businessCode)
            }
            if (!ok) throw ApiException("管理服务请求失败 ($status)", status, businessCode)
            checked(result, status, authenticated)
            result
        } catch (_: IOException) {
            throw ApiException("无法连接管理服务，请检查网络后重试")
        } finally { connection.disconnect() }
    }

    private fun businessError(root: JSONObject): Int? {
        val number = when (val raw = root.opt("error")) {
            is Boolean -> if (raw) 1.0 else 0.0
            is Number -> raw.toDouble()
            is String -> if (raw.isEmpty()) 0.0 else raw.toDoubleOrNull() ?: 1.0
            else -> 0.0
        }
        return if (number == 0.0) null else number.toInt().takeUnless { it == 0 } ?: 1
    }

    private fun checked(root: JSONObject, status: Int = 200, includeDetail: Boolean = true) {
        val error = businessError(root) ?: return
        val detail = if (includeDetail) root.optString("message").ifBlank { root.optString("msg") } else ""
        throw ApiException("管理服务操作失败 ($error)${if (detail.isBlank()) "" else ": $detail"}", status, error)
    }
    private fun parseDevice(o: JSONObject) = Device(o.optString("id"), o.optString("name"), o.optString("remark"),
        o.optString("os"), o.optString("version"), o.optString("ip"), o.optString("ipv6"), o.optString("lanip"),
        o.optInt("isActive") != 0, o.optInt("isUpdate") != 0, o.optBoolean("removed"), o.optString("activetime"),
        o.optString("addtime"), o.optInt("bandwidth"), o.optInt("publicIPPort"), o.optInt("forcev6"), o.optInt("natType"),
        o.optInt("hasIPv4"), o.optInt("hasUPNPorNATPMP"), o.optString("edgeServer"))
    private fun parseMapping(o: JSONObject) = PortMapping(o.optString("appName"), o.optString("protocol", "tcp"),
        o.optInt("punchPriority"), o.optInt("srcPort"), o.optString("peerNode"), o.optString("peerUser"),
        o.optString("dstHost", "127.0.0.1"), o.optInt("dstPort"), o.optString("whitelist"), o.optString("peerIP"),
        o.optInt("peerNatType"), o.optString("relayNode"), o.optString("specRelayNode"), o.optString("relayMode"),
        o.optString("linkMode"), o.optInt("isActive") != 0, o.optInt("enabled", 1) != 0, o.optString("connectTime"), o.optString("error"))
    private fun mappingJson(v: PortMapping) = JSONObject().put("appName", v.appName).put("protocol", v.protocol)
        .put("punchPriority", v.punchPriority).put("srcPort", v.srcPort).put("peerNode", v.peerNode)
        .put("dstHost", v.dstHost).put("dstPort", v.dstPort).put("whitelist", v.whitelist).put("specRelayNode", v.specRelayNode)
    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8")
}
