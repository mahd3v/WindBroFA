package com.windbro.fa

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.Base64

/*
 * Client for Windscribe's private account API, written for this app.
 * The password is only ever sent to Windscribe's own API hosts over HTTPS
 * and is never stored; only the returned session hash is kept (encrypted).
 */

data class CaptchaChallenge(val top: Int, val backgroundB64: String, val pieceB64: String)
data class AuthStep(val secureToken: String?, val captcha: CaptchaChallenge?)
data class AccountSession(
    val authHash: String,
    val isPremium: Boolean,
    val locationHash: String,
    val allowedLocations: List<String>,
)
data class TunnelCredentials(val username: String, val password: String)

/** Protocols the official apps offer free accounts, plus our HTTPS proxy mode. */
enum class TunnelProtocol(val key: String, val label: String, val port: Int) {
    AUTO("auto", "خودکار", 443),
    HTTPS("https", "HTTPS/TLS", 443),
    WIREGUARD("wg", "WireGuard", 443),
    OPENVPN_TCP("tcp", "OpenVPN TCP", 443),
    OPENVPN_UDP("udp", "OpenVPN UDP", 443),
    ;

    companion object {
        fun fromKey(key: String?): TunnelProtocol =
            entries.firstOrNull { it.key == key } ?: AUTO
    }
}

data class ServerNode(
    val hostname: String,
    val ip: String,
    val ip2: String,
    val ip3: String,
)

data class ServerLocation(
    val title: String,
    val countryCode: String,
    val premiumOnly: Boolean,
    val hostnames: List<String>,
    val wgPubkey: String = "",
    val wgEndpoint: String = "",
    val ovpnHostname: String = "",
    val nodes: List<ServerNode> = emptyList(),
)

data class WgRegistration(
    val presharedKey: String,
    val allowedIps: String,
    val hashedCidr: String,
)

class WindscribeException(message: String, val code: String? = null) : Exception(message)

class WindscribeClient {

    // Remember the last host that answered so later calls skip dead ones.
    @Volatile private var workingDomain: String? = null

    fun beginLogin(username: String, password: String): AuthStep {
        val payload = JSONObject().put("username", username).put("password", password)
        val reply = request("POST", { t -> signedPath("AuthToken/login", t, authenticated = false) }, payload) as JSONObject
        val captchaJson = reply.optJSONObject("captcha")
        return AuthStep(
            secureToken = if (reply.isNull("token")) null else reply.opt("token")?.toString(),
            captcha = captchaJson?.let {
                CaptchaChallenge(
                    top = it.optInt("top"),
                    backgroundB64 = it.getString("background"),
                    pieceB64 = it.getString("slider"),
                )
            },
        )
    }

    fun finishLogin(
        username: String,
        password: String,
        secureToken: String?,
        captchaSolution: Int?,
        captchaTrailX: List<Int>?,
        captchaTrailY: List<Int>?,
        twoFactorCode: String?,
    ): AccountSession {
        val payload = JSONObject()
            .put("username", username)
            .put("password", password)
            .put("session_type_id", SESSION_TYPE)
        if (secureToken != null) {
            payload.put("secure_token", secureToken)
            payload.put("secure_token_sig", digestHex("SHA-256", secureToken + TOKEN_SALT))
        }
        if (captchaSolution != null) payload.put("captcha_solution", captchaSolution)
        if (captchaTrailX != null && captchaTrailY != null) {
            payload.put(
                "captcha_trail",
                JSONObject().put("x", JSONArray(captchaTrailX)).put("y", JSONArray(captchaTrailY)),
            )
        }
        if (!twoFactorCode.isNullOrBlank()) payload.put("2fa_code", twoFactorCode)
        val reply = request("POST", { t -> signedPath("Session", t, authenticated = false) }, payload) as JSONObject
        return parseSession(reply, fallbackHash = "")
    }

    fun fetchSession(authHash: String): AccountSession {
        val reply = request("GET", { t -> signedPath("Session", t, authenticated = true) }, bearer = authHash) as JSONObject
        return parseSession(reply, fallbackHash = authHash)
    }

    fun endSession(authHash: String) {
        runCatching {
            request(
                "DELETE",
                { t -> signedPath("Session", t, authenticated = true) },
                JSONObject().put("session_type_id", SESSION_TYPE),
                bearer = authHash,
            )
        }
    }

    fun fetchTunnelCredentials(authHash: String): TunnelCredentials =
        fetchCredentials(authHash, type = null)

    /** OpenVPN username/password, separate from the proxy credentials. */
    fun fetchOpenVpnCredentials(authHash: String): TunnelCredentials =
        fetchCredentials(authHash, type = "openvpn")

    private fun fetchCredentials(authHash: String, type: String?): TunnelCredentials {
        val reply = request(
            "GET",
            { t ->
                val base = signedPath("ServerCredentials", t, authenticated = true, platform = "android")
                if (type == null) base else "$base&type=$type"
            },
            bearer = authHash,
        ) as JSONObject
        fun decode(key: String) = String(Base64.getDecoder().decode(reply.getString(key)), Charsets.UTF_8)
        return TunnelCredentials(decode("username"), decode("password"))
    }

    /**
     * Registers our WireGuard public key with the account (free accounts
     * included, same call the official apps make) and returns the preshared
     * key plus the address range the tunnel IP is derived from.
     */
    fun registerWireGuardKey(authHash: String, publicKey: String, deviceId: String): WgRegistration {
        val form = mapOf(
            "wg_pubkey" to publicKey,
            "device_id" to deviceId,
            "platform" to "android",
            "app_version" to "1.0.3",
        )
        val reply = requestForm("WgConfigs/init", form, bearer = authHash) as JSONObject
        val config = reply.optJSONObject("config") ?: reply
        val cidrs = config.optJSONArray("HashedCIDR")
        return WgRegistration(
            presharedKey = config.optString("PresharedKey"),
            allowedIps = config.optString("AllowedIPs").ifEmpty { "0.0.0.0/0" },
            hashedCidr = cidrs?.optString(0)?.ifEmpty { null } ?: "100.64.0.0/10",
        )
    }

    /** Raw OpenVPN template (base64) with the CA and tls-auth key inside. */
    fun fetchOpenVpnTemplate(authHash: String): String {
        val raw = requestRaw(
            { t -> signedPath("ServerConfigs", t, authenticated = true, platform = "android") + "&ovpn_version=2.6" },
            bearer = authHash,
        ).trim()
        val decoded = runCatching {
            String(Base64.getMimeDecoder().decode(raw), Charsets.UTF_8)
        }.getOrDefault(raw)
        return if (decoded.contains("<ca>") || decoded.contains("client")) decoded else raw
    }

    fun fetchServers(session: AccountSession): List<ServerLocation> {
        val tier = if (session.isPremium) 1 else 0
        var path = "serverlist/chrome/$tier/${session.locationHash}"
        if (session.allowedLocations.isNotEmpty()) {
            path += "?alc=" + session.allowedLocations.joinToString(",")
        }
        val countries = request("GET", { path }, assetsHost = true) as JSONArray
        // The mobile list carries node IPs (ip/ip2/ip3) per group; merge by group id.
        val nodesByGroup = runCatching {
            val mobile = request("GET", { "serverlist/mob-v2/$tier/1" }, assetsHost = true) as JSONArray
            val map = HashMap<String, List<ServerNode>>()
            for (country in mobile.objects()) {
                for (group in country.optJSONArray("groups")?.objects() ?: emptyList()) {
                    val nodes = (group.optJSONArray("nodes")?.objects() ?: emptyList()).map { node ->
                        ServerNode(
                            hostname = node.optString("hostname"),
                            ip = node.optString("ip"),
                            ip2 = node.optString("ip2"),
                            ip3 = node.optString("ip3"),
                        )
                    }.filter { it.ip.isNotEmpty() || it.ip2.isNotEmpty() || it.ip3.isNotEmpty() }
                    if (nodes.isNotEmpty()) map[group.optString("id")] = nodes
                }
            }
            map
        }.getOrDefault(emptyMap())
        val result = mutableListOf<ServerLocation>()
        for (country in countries.objects()) {
            val groups = country.optJSONArray("groups") ?: continue
            for (group in groups.objects()) {
                val hosts = (group.optJSONArray("hosts")?.objects() ?: emptyList())
                    .sortedByDescending { it.optInt("weight", 1) }
                    .map { it.optString("hostname").trim() }
                    .filter { it.isNotEmpty() }
                    .take(4)
                if (hosts.isEmpty()) continue
                val city = group.optString("city")
                val nick = group.optString("nick")
                val countryName = country.optString("name")
                result += ServerLocation(
                    title = listOf(countryName, city, nick).filter { it.isNotBlank() }.joinToString(" · "),
                    countryCode = country.optString("country_code"),
                    premiumOnly = group.optInt("pro") != 0,
                    hostnames = hosts,
                    wgPubkey = group.optString("wg_pubkey"),
                    wgEndpoint = group.optString("wg_endpoint"),
                    ovpnHostname = group.optString("ovpn_x509"),
                    nodes = nodesByGroup[group.optString("id")] ?: emptyList(),
                )
            }
        }
        return result
    }

    private fun parseSession(json: JSONObject, fallbackHash: String): AccountSession {
        val allowed = json.optJSONArray("alc")
        return AccountSession(
            authHash = json.optString("session_auth_hash").ifEmpty { fallbackHash },
            isPremium = json.optInt("is_premium") != 0,
            locationHash = json.optString("loc_hash"),
            allowedLocations = if (allowed == null) emptyList()
                else (0 until allowed.length()).map { allowed.getString(it) },
        )
    }

    private fun signedPath(
        endpoint: String,
        timeSeconds: Long,
        authenticated: Boolean,
        platform: String = "chrome",
    ): String {
        val base = "$endpoint?platform=$platform&time=$timeSeconds"
        return if (authenticated) base
        else base + "&client_auth_hash=" + digestHex("MD5", CLIENT_SALT + timeSeconds)
    }

    private fun request(
        method: String,
        pathForTime: (Long) -> String,
        body: JSONObject? = null,
        bearer: String? = null,
        assetsHost: Boolean = false,
    ): Any {
        // Domain fallback only on network failure; an API error (e.g. 707
        // rate limit) is thrown at once and never retried, matching the
        // reference client's behavior. The signed path is rebuilt with a
        // fresh timestamp for every attempt.
        val candidates = listOfNotNull(workingDomain, "windscribe.com", "totallyacdn.com").distinct()
        var lastFailure: Exception? = null
        for (domain in candidates) {
            val host = (if (assetsHost) "assets." else "api.") + domain
            try {
                val connection = URL("https://$host/${pathForTime(System.currentTimeMillis() / 1000)}").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                connection.requestMethod = method
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", BROWSER_UA)
                if (bearer != null) connection.setRequestProperty("Authorization", "Bearer $bearer")
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "text/plain;charset=UTF-8")
                    connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                }
                val status = connection.responseCode
                val text = (if (status < 400) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val trimmed = text.trimStart()
                val parsed: Any = when {
                    trimmed.startsWith("{") -> JSONObject(text)
                    trimmed.startsWith("[") -> JSONArray(text)
                    else -> throw IOException("HTTP $status")
                }
                if (parsed is JSONObject && parsed.has("errorCode")) {
                    val code = parsed.opt("errorCode")?.toString()
                    val raw = parsed.optString("errorMessage", "")
                    val message = when {
                        code == "707" || raw.contains("Rate limited", ignoreCase = true) ->
                            "Windscribe موقتاً ورود را محدود کرده است. حدود ۱۵ دقیقه صبر کن و بعد فقط یک بار دوباره تلاش کن؛ تلاش‌های پی‌درپی محدودیت را طولانی‌تر می‌کند."
                        raw.contains("captcha", ignoreCase = true) ->
                            "کپچا لازم است؛ یک بار دیگر روی ورود بزن تا پازل نمایش داده شود."
                        raw.contains("username", ignoreCase = true) || raw.contains("password", ignoreCase = true) ->
                            "نام کاربری یا رمز عبور درست نیست. هر دو را بررسی کن و فقط یک بار دوباره تلاش کن."
                        raw.isNotBlank() -> raw
                        else -> "خطای نامشخص از سرور"
                    }
                    throw WindscribeException(message, code)
                }
                if (status >= 400) throw WindscribeException("خطای سرور (HTTP $status)")
                workingDomain = domain
                return if (parsed is JSONObject && parsed.has("data")) parsed.get("data") else parsed
            } catch (e: WindscribeException) {
                throw e
            } catch (e: Exception) {
                lastFailure = e
            }
        }
        throw WindscribeException("دسترسی به سرور Windscribe ممکن نشد. اینترنت یا DNS را بررسی کن. (${lastFailure?.message})")
    }

    /** POST with form-encoded body, the shape the official apps use. */
    private fun requestForm(endpoint: String, form: Map<String, String>, bearer: String): Any {
        val body = form.entries.joinToString("&") { (key, value) ->
            URLEncoder.encode(key, "UTF-8") + "=" + URLEncoder.encode(value, "UTF-8")
        }
        return requestRawBody(endpoint, body, bearer, parseJson = true)
    }

    private fun requestRaw(pathForTime: (Long) -> String, bearer: String): String {
        val candidates = listOfNotNull(workingDomain, "windscribe.com", "totallyacdn.com").distinct()
        var lastFailure: Exception? = null
        for (domain in candidates) {
            try {
                val connection = URL(
                    "https://api.$domain/${pathForTime(System.currentTimeMillis() / 1000)}",
                ).openConnection(Proxy.NO_PROXY) as HttpURLConnection
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.setRequestProperty("User-Agent", BROWSER_UA)
                connection.setRequestProperty("Authorization", "Bearer $bearer")
                val status = connection.responseCode
                val text = (if (status < 400) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (status >= 400) throw WindscribeException("خطای سرور (HTTP $status)")
                workingDomain = domain
                return text
            } catch (e: WindscribeException) {
                throw e
            } catch (e: Exception) {
                lastFailure = e
            }
        }
        throw WindscribeException("دسترسی به سرور Windscribe ممکن نشد. (${lastFailure?.message})")
    }

    private fun requestRawBody(endpoint: String, body: String, bearer: String, parseJson: Boolean): Any {
        val candidates = listOfNotNull(workingDomain, "windscribe.com", "totallyacdn.com").distinct()
        var lastFailure: Exception? = null
        for (domain in candidates) {
            try {
                val connection = URL("https://api.$domain/$endpoint")
                    .openConnection(Proxy.NO_PROXY) as HttpURLConnection
                connection.requestMethod = "POST"
                connection.connectTimeout = 15_000
                connection.readTimeout = 15_000
                connection.doOutput = true
                connection.setRequestProperty("User-Agent", BROWSER_UA)
                connection.setRequestProperty("Authorization", "Bearer $bearer")
                connection.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                val status = connection.responseCode
                val text = (if (status < 400) connection.inputStream else connection.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val parsed = runCatching { JSONObject(text) }.getOrNull()
                if (parsed != null && parsed.has("errorCode")) {
                    val raw = parsed.optString("errorMessage", "")
                    throw WindscribeException(
                        if (raw.isNotBlank()) raw else "خطای نامشخص از سرور",
                        parsed.opt("errorCode")?.toString(),
                    )
                }
                if (status >= 400) throw WindscribeException("خطای سرور (HTTP $status)")
                workingDomain = domain
                return if (parseJson && parsed != null) {
                    if (parsed.has("data")) parsed.get("data") else parsed
                } else {
                    text
                }
            } catch (e: WindscribeException) {
                throw e
            } catch (e: Exception) {
                lastFailure = e
            }
        }
        throw WindscribeException("دسترسی به سرور Windscribe ممکن نشد. (${lastFailure?.message})")
    }

    private fun JSONArray.objects(): List<JSONObject> =
        (0 until length()).mapNotNull { optJSONObject(it) }

    private fun digestHex(algorithm: String, input: String): String =
        MessageDigest.getInstance(algorithm)
            .digest(input.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private companion object {
        const val SESSION_TYPE = 2
        // Protocol constants the Windscribe client API expects from its clients.
        const val CLIENT_SALT = "952b4412f002315aa50751032fcaab03"
        const val TOKEN_SALT = "if_you_copy_this_you_might_die_a_painful_death"
        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    }
}
