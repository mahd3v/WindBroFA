package com.windbro.fa

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/*
 * ویندبرو — Persian Windscribe client.
 * Login → server list with live ping → one-tap connect. The tunnel engine
 * (sing-box) picks the fastest host of the chosen location automatically.
 */

private object Palette {
    val background = Color.parseColor("#0A1628")
    val surface = Color.parseColor("#12233D")
    val surfaceSoft = Color.parseColor("#182C4D")
    val accent = Color.parseColor("#2DD4BF")
    val accentBlue = Color.parseColor("#38BDF8")
    val danger = Color.parseColor("#F87171")
    val warning = Color.parseColor("#FBBF24")
    val textPrimary = Color.parseColor("#F1F5F9")
    val textMuted = Color.parseColor("#94A3B8")
}

private fun countryFlag(code: String): String {
    val normalized = code.uppercase().let { if (it == "UK") "GB" else it }
    if (normalized.length != 2 || normalized.any { it !in 'A'..'Z' }) return "🌐"
    return normalized
        .map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }
        .joinToString("")
}

/** Milliseconds for a verified TLS handshake to the host, or null if unreachable. */
private fun measurePing(hostname: String): Int? = runCatching {
    val started = System.nanoTime()
    Socket().use { raw ->
        raw.connect(InetSocketAddress(hostname, 443), 3000)
        raw.soTimeout = 3000
        val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
            .createSocket(raw, hostname, 443, true) as SSLSocket
        tls.startHandshake()
        check(HttpsURLConnection.getDefaultHostnameVerifier().verify(hostname, tls.session))
    }
    ((System.nanoTime() - started) / 1_000_000).toInt()
}.getOrNull()

class MainActivity : Activity() {

    private val client = WindscribeClient()
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val pingExecutor = Executors.newFixedThreadPool(12)
    private lateinit var vault: SessionVault
    private lateinit var root: LinearLayout
    private lateinit var regularFont: Typeface
    private lateinit var boldFont: Typeface

    private var statusTitle: TextView? = null
    private var statusSubtitle: TextView? = null
    private var statusDetail: TextView? = null
    private var powerButton: Button? = null
    private var selected: ServerLocation? = null
    private var servers: List<ServerLocation> = emptyList()
    private var visibleServers: List<ServerLocation> = emptyList()
    private val pingResults = HashMap<ServerLocation, Int>() // -1 means no reply
    private var searchQuery = ""
    private val serverAdapter = ServerAdapter()

    // ---------- small view helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int = 16): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun columnParams(topDp: Int = 12): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(topDp) }

    private fun textView(
        text: String,
        sizeSp: Float,
        color: Int = Palette.textPrimary,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) boldFont else regularFont
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textDirection = View.TEXT_DIRECTION_RTL
    }

    private fun actionButton(text: String, color: Int = Palette.accent, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 17f
            typeface = boldFont
            setTextColor(Color.parseColor("#06251F"))
            background = rounded(color)
            stateListAnimator = null
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setOnClickListener { onClick() }
        }

    private fun inputField(hintText: String, inputType: Int = InputType.TYPE_CLASS_TEXT): EditText =
        EditText(this).apply {
            hint = hintText
            this.inputType = inputType
            typeface = regularFont
            textSize = 16f
            setTextColor(Palette.textPrimary)
            setHintTextColor(Palette.textMuted)
            background = rounded(Palette.surface)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = SessionVault(this)
        regularFont = runCatching { resources.getFont(R.font.vazirmatn) }.getOrDefault(Typeface.DEFAULT)
        boldFont = runCatching { resources.getFont(R.font.vazirmatn_bold) }.getOrDefault(Typeface.DEFAULT_BOLD)
        window.statusBarColor = Palette.background
        window.navigationBarColor = Palette.background
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(16), dp(20), dp(10))
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Palette.background)
                fitsSystemWindows = true
                addView(root)
            },
        )
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        if (vault.sessionHash == null) showLogin() else showServers()
    }

    override fun onResume() {
        super.onResume()
        WindTunnelService.listener = { runOnUiThread { renderStatus() } }
        renderStatus()
    }

    override fun onPause() {
        WindTunnelService.listener = null
        super.onPause()
    }

    override fun onDestroy() {
        pingExecutor.shutdownNow()
        ioExecutor.shutdown()
        super.onDestroy()
    }

    private fun <T> runInBackground(
        work: () -> T,
        onDone: (T) -> Unit,
        onError: ((Exception) -> Unit)? = null,
    ) {
        ioExecutor.execute {
            try {
                val result = work()
                runOnUiThread { onDone(result) }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, e.message ?: "خطایی رخ داد", Toast.LENGTH_LONG).show()
                    onError?.invoke(e)
                }
            }
        }
    }

    // ---------- login screen ----------

    private fun showLogin() {
        root.removeAllViews()
        statusTitle = null
        statusSubtitle = null
        statusDetail = null
        powerButton = null

        root.addView(textView("ویندبرو", 36f, bold = true), columnParams(56))
        root.addView(
            textView("با حساب Windscribe وارد شو؛ رمزت ذخیره نمی‌شود.", 15f, Palette.textMuted),
            columnParams(6),
        )

        val usernameField = inputField("نام کاربری")
        val passwordField = inputField(
            "رمز عبور",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val twoFactorField = inputField("کد تأیید دومرحله‌ای (اگر داری)", InputType.TYPE_CLASS_NUMBER)
        root.addView(usernameField, columnParams(36))
        root.addView(passwordField, columnParams())
        root.addView(twoFactorField, columnParams())

        lateinit var loginButton: android.widget.Button
        loginButton = actionButton("ورود") {
                val username = usernameField.text.toString().trim()
                val password = passwordField.text.toString()
                val twoFactor = twoFactorField.text.toString().trim().ifEmpty { null }
                if (username.isEmpty() || password.isEmpty()) {
                    Toast.makeText(this, "نام کاربری و رمز عبور را وارد کن", Toast.LENGTH_SHORT).show()
                    return@actionButton
                }
                val prefs = getSharedPreferences("windbro", MODE_PRIVATE)
                val waitUntil = prefs.getLong("login_wait_until", 0L)
                val now = System.currentTimeMillis()
                if (now < waitUntil) {
                    val minutes = ((waitUntil - now) / 60000L) + 1
                    Toast.makeText(
                        this,
                        "محدودیت ورود Windscribe فعال است؛ حدود $minutes دقیقه دیگر دوباره تلاش کن.",
                        Toast.LENGTH_LONG,
                    ).show()
                    return@actionButton
                }
                loginButton.isEnabled = false
                loginButton.text = "در حال ورود…"
                fun resetLogin(error: Exception) {
                    if ((error as? WindscribeException)?.code == "707") {
                        prefs.edit()
                            .putLong("login_wait_until", System.currentTimeMillis() + 15 * 60_000L)
                            .apply()
                    }
                    loginButton.isEnabled = true
                    loginButton.text = "ورود"
                }
                runInBackground({ client.beginLogin(username, password) }, { step ->
                    fun complete(captchaView: SliderCaptchaView?) {
                        runInBackground({
                            client.finishLogin(
                                username = username,
                                password = password,
                                secureToken = step.secureToken,
                                captchaSolution = captchaView?.solution,
                                captchaTrailX = captchaView?.trailX?.toList(),
                                captchaTrailY = captchaView?.trailY?.toList(),
                                twoFactorCode = twoFactor,
                            )
                        }, { session ->
                            vault.sessionHash = session.authHash
                            showServers()
                        }, ::resetLogin)
                    }
                    val captcha = step.captcha
                    if (captcha == null) {
                        complete(null)
                    } else {
                        val captchaView = SliderCaptchaView(this, captcha)
                        AlertDialog.Builder(this)
                            .setTitle("قطعه را سر جایش بکش")
                            .setView(captchaView)
                            .setPositiveButton("تأیید") { _, _ -> complete(captchaView) }
                            .setNegativeButton("لغو") { _, _ ->
                                loginButton.isEnabled = true
                                loginButton.text = "ورود"
                            }
                            .show()
                    }
                }, ::resetLogin)
            }
        root.addView(loginButton, columnParams(26))

        root.addView(
            textView("نسخه 1.0.3 · کلاینت غیررسمی Windscribe", 13f, Palette.textMuted),
            columnParams(28),
        )
    }

    // ---------- server screen ----------

    private fun showServers() {
        root.removeAllViews()
        searchQuery = ""

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        header.addView(
            textView("ویندبرو", 25f, bold = true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        header.addView(
            textView("نسخه 1.0.3", 13f, Palette.textMuted).apply {
                setPadding(dp(10), dp(8), dp(10), dp(8))
            },
        )
        header.addView(
            textView("خروج", 15f, Palette.textMuted).apply {
                setPadding(dp(8), dp(8), dp(8), dp(8))
                setOnClickListener { signOut() }
            },
        )
        root.addView(header)

        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            background = rounded(Palette.surface, 24)
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        statusTitle = textView("", 23f, bold = true).also { statusCard.addView(it) }
        statusSubtitle = textView("", 14f, Palette.textMuted).also {
            statusCard.addView(it, columnParams(5))
        }
        statusDetail = textView("", 13f, Palette.textMuted).also {
            it.layoutDirection = View.LAYOUT_DIRECTION_LTR
            it.textDirection = View.TEXT_DIRECTION_LTR
            it.gravity = Gravity.START
            statusCard.addView(it, columnParams(4))
        }
        powerButton = actionButton("") {
            when (WindTunnelService.state) {
                TunnelState.CONNECTED, TunnelState.CONNECTING -> disconnect()
                else -> (selected ?: fastestServer() ?: servers.firstOrNull())?.let { choose(it) }
                    ?: Toast.makeText(this, "اول فهرست سرورها باید بارگذاری شود", Toast.LENGTH_SHORT).show()
            }
        }.also { statusCard.addView(it, columnParams(16)) }
        root.addView(statusCard, columnParams(14))

        val searchField = inputField("جست‌وجوی کشور یا شهر")
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s.toString().trim()
                refreshList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        root.addView(searchField, columnParams(14))

        root.addView(
            actionButton("پینگ همه سرورها و مرتب‌سازی سریع‌ترین", Palette.surfaceSoft) { pingAllServers() }
                .apply { setTextColor(Palette.textPrimary) },
            columnParams(10),
        )

        val list = ListView(this).apply {
            divider = null
            dividerHeight = dp(8)
            adapter = serverAdapter
            setOnItemClickListener { _, _, position, _ -> choose(visibleServers[position]) }
        }
        root.addView(
            list,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                .apply { topMargin = dp(12) },
        )

        renderStatus()
        val hash = vault.sessionHash ?: return
        runInBackground({
            val session = client.fetchSession(hash)
            client.fetchServers(session).filter { session.isPremium || !it.premiumOnly }
        }, onDone = { loaded ->
            servers = loaded
            refreshList()
            if (loaded.isEmpty()) {
                Toast.makeText(this, "سروری پیدا نشد", Toast.LENGTH_LONG).show()
            }
        })
    }

    private fun signOut() {
        val hash = vault.sessionHash
        disconnect()
        vault.sessionHash = null
        selected = null
        servers = emptyList()
        pingResults.clear()
        showLogin()
        if (hash != null) runInBackground({ client.endSession(hash) }, onDone = {})
    }

    private fun renderStatus() {
        val state = WindTunnelService.state
        val (dot, label, color) = when (state) {
            TunnelState.CONNECTED -> Triple("🟢", "متصل", Palette.accent)
            TunnelState.CONNECTING -> Triple("🟡", "در حال اتصال…", Palette.warning)
            TunnelState.FAILED -> Triple("🔴", "اتصال ناموفق", Palette.danger)
            TunnelState.DISCONNECTED -> Triple("⚪", "قطع", Palette.textPrimary)
        }
        statusTitle?.text = "$dot $label"
        statusTitle?.setTextColor(color)
        statusSubtitle?.text = when {
            state == TunnelState.FAILED && WindTunnelService.failureMessage != null ->
                WindTunnelService.failureMessage
            selected != null -> "${countryFlag(selected!!.countryCode)} ${selected!!.title}"
            WindTunnelService.activeLabel != null -> WindTunnelService.activeLabel
            else -> "یک سرور انتخاب کن یا دکمه اتصال را بزن"
        }
        statusDetail?.text = if (state == TunnelState.CONNECTED || state == TunnelState.CONNECTING) {
            val host = WindTunnelService.activeHost ?: selected?.hostnames?.firstOrNull() ?: ""
            "پروتکل: ${WindTunnelService.PROTOCOL}   پورت: ${WindTunnelService.PORT}" +
                if (host.isNotEmpty()) "\nمیزبان: $host" else ""
        } else ""
        val busy = state == TunnelState.CONNECTED || state == TunnelState.CONNECTING
        powerButton?.text = if (busy) "قطع اتصال" else "اتصال"
        powerButton?.background = rounded(if (busy) Palette.danger else Palette.accent)
        powerButton?.setTextColor(if (busy) Color.WHITE else Color.parseColor("#06251F"))
    }

    private fun fastestServer(): ServerLocation? =
        pingResults.filterValues { it >= 0 }.minByOrNull { it.value }?.key

    private fun refreshList() {
        visibleServers = servers
            .filter {
                it.title.contains(searchQuery, ignoreCase = true) ||
                    it.countryCode.equals(searchQuery, ignoreCase = true)
            }
            .sortedBy { server ->
                val ping = pingResults[server]
                when {
                    ping == null -> Int.MAX_VALUE - 1
                    ping < 0 -> Int.MAX_VALUE
                    else -> ping
                }
            }
        serverAdapter.notifyDataSetChanged()
    }

    private fun pingAllServers() {
        if (servers.isEmpty()) {
            Toast.makeText(this, "فهرست سرورها هنوز آماده نیست", Toast.LENGTH_SHORT).show()
            return
        }
        pingResults.clear()
        refreshList()
        Toast.makeText(this, "در حال پینگ گرفتن از ${servers.size} سرور…", Toast.LENGTH_SHORT).show()
        for (server in servers) {
            pingExecutor.execute {
                val best = server.hostnames.take(2).mapNotNull { measurePing(it) }.minOrNull() ?: -1
                runOnUiThread {
                    pingResults[server] = best
                    refreshList()
                }
            }
        }
    }

    private fun choose(server: ServerLocation) {
        selected = server
        renderStatus()
        val permissionIntent = VpnService.prepare(this)
        if (permissionIntent != null) {
            startActivityForResult(permissionIntent, VPN_REQUEST_CODE)
        } else {
            connect()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == VPN_REQUEST_CODE && resultCode == RESULT_OK) connect()
    }

    private fun connect() {
        val server = selected ?: return
        val hash = vault.sessionHash ?: return
        runInBackground({ client.fetchTunnelCredentials(hash) }, onDone = { credentials ->
            val intent = Intent(this, WindTunnelService::class.java)
                .putExtra(WindTunnelService.EXTRA_HOSTS, server.hostnames.toTypedArray())
                .putExtra(WindTunnelService.EXTRA_USERNAME, credentials.username)
                .putExtra(WindTunnelService.EXTRA_PASSWORD, credentials.password)
                .putExtra(WindTunnelService.EXTRA_LABEL, server.title)
            startForegroundService(intent)
        })
    }

    private fun disconnect() {
        startService(Intent(this, WindTunnelService::class.java))
    }

    private inner class ServerAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleServers.size
        override fun getItem(position: Int): ServerLocation = visibleServers[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val row = (convertView as? LinearLayout) ?: LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
                background = rounded(Palette.surface)
                setPadding(dp(14), dp(14), dp(14), dp(14))
                addView(textView("", 26f))
                addView(
                    textView("", 15f).apply { setPadding(dp(12), 0, dp(8), 0) },
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                )
                addView(textView("", 13f, bold = true))
            }
            val server = visibleServers[position]
            val ping = pingResults[server]
            (row.getChildAt(0) as TextView).text = countryFlag(server.countryCode)
            (row.getChildAt(1) as TextView).text =
                (if (server == fastestServer()) "⭐ " else "") + server.title
            (row.getChildAt(2) as TextView).apply {
                text = when {
                    ping == null -> ""
                    ping < 0 -> "بدون پاسخ"
                    else -> "$ping ms"
                }
                setTextColor(
                    when {
                        ping == null || ping < 0 -> Palette.textMuted
                        ping < 150 -> Palette.accent
                        ping < 350 -> Palette.warning
                        else -> Palette.danger
                    },
                )
            }
            return row
        }
    }

    private companion object {
        const val VPN_REQUEST_CODE = 1
    }
}
