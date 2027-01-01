package com.windbro.fa

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.Drawable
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
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/*
 * ویندبرو — Persian Windscribe client, «بلیط جنگلی» design.
 * Login → home ticket / servers / settings. The tunnel engine (sing-box)
 * picks the fastest host of the chosen location automatically.
 */

private object Palette {
    val background = Color.parseColor("#EAF6EF")
    val dot = Color.parseColor("#C9E4D4")
    val green = Color.parseColor("#0B5D43")
    val darkGreen = Color.parseColor("#07231B")
    val yellow = Color.parseColor("#FFD23F")
    val ink = Color.parseColor("#10231C")
    val muted = Color.parseColor("#5F7268")
    val white = Color.WHITE
    val danger = Color.parseColor("#D64545")
    val chip = Color.parseColor("#E3F1E8")
}

private class DottedDrawable(private val density: Float) : Drawable() {
    private val bgPaint = Paint().apply { color = Palette.background }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.dot }
    override fun draw(canvas: Canvas) {
        canvas.drawRect(bounds, bgPaint)
        val step = 22f * density
        val radius = 1.6f * density
        var y = step / 2
        while (y < bounds.height()) {
            var x = step / 2
            while (x < bounds.width()) {
                canvas.drawCircle(x, y, radius, dotPaint)
                x += step
            }
            y += step
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.OPAQUE
}

private val persianCountries = mapOf(
    "DE" to "آلمان", "GB" to "بریتانیا", "UK" to "بریتانیا", "RO" to "رومانی",
    "FR" to "فرانسه", "NL" to "هلند", "US" to "آمریکا", "CA" to "کانادا",
    "CH" to "سوئیس", "SE" to "سوئد", "NO" to "نروژ", "DK" to "دانمارک",
    "FI" to "فنلاند", "ES" to "اسپانیا", "IT" to "ایتالیا", "PL" to "لهستان",
    "AT" to "اتریش", "BE" to "بلژیک", "CZ" to "چک", "HU" to "مجارستان",
    "IE" to "ایرلند", "PT" to "پرتغال", "GR" to "یونان", "TR" to "ترکیه",
    "AE" to "امارات", "JP" to "ژاپن", "KR" to "کره جنوبی", "SG" to "سنگاپور",
    "HK" to "هنگ‌کنگ", "AU" to "استرالیا", "NZ" to "نیوزیلند", "BR" to "برزیل",
    "MX" to "مکزیک", "ZA" to "آفریقای جنوبی", "IN" to "هند", "ID" to "اندونزی",
    "MY" to "مالزی", "TH" to "تایلند", "VN" to "ویتنام", "PH" to "فیلیپین",
    "UA" to "اوکراین", "RS" to "صربستان", "BG" to "بلغارستان", "HR" to "کرواسی",
    "SK" to "اسلواکی", "LT" to "لیتوانی", "LV" to "لتونی", "EE" to "استونی",
    "IS" to "ایسلند", "LU" to "لوکزامبورگ", "MD" to "مولداوی", "AL" to "آلبانی",
    "MK" to "مقدونیه", "BA" to "بوسنی", "ME" to "مونته‌نگرو", "GE" to "گرجستان",
    "AM" to "ارمنستان", "AZ" to "آذربایجان", "KZ" to "قزاقستان", "IL" to "اسرائیل",
    "EG" to "مصر", "MA" to "مراکش", "NG" to "نیجریه", "KE" to "کنیا",
    "AR" to "آرژانتین", "CL" to "شیلی", "CO" to "کلمبیا", "PE" to "پرو",
    "TW" to "تایوان", "PK" to "پاکستان", "BD" to "بنگلادش", "LK" to "سریلانکا",
)

private val persianCities = mapOf(
    "Frankfurt" to "فرانکفورت", "London" to "لندن", "Bucharest" to "بخارست",
    "Paris" to "پاریس", "Amsterdam" to "آمستردام", "Berlin" to "برلین",
    "Munich" to "مونیخ", "Zurich" to "زوریخ", "Stockholm" to "استکهلم",
    "Oslo" to "اسلو", "Copenhagen" to "کپنهاگ", "Helsinki" to "هلسینکی",
    "Madrid" to "مادرید", "Milan" to "میلان", "Rome" to "رم",
    "Warsaw" to "ورشو", "Vienna" to "وین", "Brussels" to "بروکسل",
    "Prague" to "پراگ", "Budapest" to "بوداپست", "Dublin" to "دوبلین",
    "Lisbon" to "لیسبون", "Athens" to "آتن", "Istanbul" to "استانبول",
    "Dubai" to "دبی", "Tokyo" to "توکیو", "Seoul" to "سئول",
    "Singapore" to "سنگاپور", "Sydney" to "سیدنی", "Toronto" to "تورنتو",
    "Vancouver" to "ونکوور", "Montreal" to "مونترال", "New York" to "نیویورک",
    "Chicago" to "شیکاگو", "Dallas" to "دالاس", "Miami" to "میامی",
    "Seattle" to "سیاتل", "Denver" to "دنور", "Atlanta" to "آتلانتا",
    "Phoenix" to "فینیکس", "Houston" to "هیوستون", "Boston" to "بوستون",
    "Los Angeles" to "لس‌آنجلس", "San Francisco" to "سان‌فرانسیسکو",
)

private fun ServerLocation.parts(): List<String> = title.split(" · ")
private fun ServerLocation.countryFa(): String =
    persianCountries[countryCode.uppercase()] ?: parts().getOrElse(0) { countryCode }
private fun ServerLocation.cityEn(): String = parts().getOrElse(1) { "" }
private fun ServerLocation.cityFa(): String = persianCities[cityEn()] ?: cityEn()
private fun ServerLocation.nick(): String = parts().getOrElse(2) { "" }
private fun ServerLocation.code(): String =
    countryCode.uppercase().let { if (it == "UK") "GB" else it }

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
    // Updates get their own thread: sharing ioExecutor meant a tap could sit
    // queued behind server loading / protocol attempts and look dead.
    private val updateExecutor = Executors.newSingleThreadExecutor()
    private val pingExecutor = Executors.newFixedThreadPool(12)
    private lateinit var vault: SessionVault
    private lateinit var pageContainer: LinearLayout
    private lateinit var regularFont: Typeface
    private lateinit var boldFont: Typeface

    private var ticketStatus: TextView? = null
    private var ticketCode: TextView? = null
    private var ticketCity: TextView? = null
    private var ticketServer: TextView? = null
    private var ticketPing: TextView? = null
    private var ticketDetail: TextView? = null
    private var powerButton: Button? = null
    private var homeTable: LinearLayout? = null
    private var selected: ServerLocation? = null
    private var servers: List<ServerLocation> = emptyList()
    private var visibleServers: List<ServerLocation> = emptyList()
    private val pingResults = HashMap<ServerLocation, Int>() // -1 means no reply
    private var searchQuery = ""
    private var serversLoaded = false
    private var currentTab = 0
    private val serverAdapter = ServerAdapter()
    private var updateStatus: TextView? = null
    private var updateButton: Button? = null
    @Volatile private var updateCancelled = false
    @Volatile private var updateBusy = false
    @Volatile private var connectGeneration = 0
    @Volatile private var attemptStatus: String? = null
    @Volatile private var attemptDetail: String? = null

    // ---------- small view helpers ----------

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun rounded(color: Int, radiusDp: Int = 16, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeColor != null) setStroke(dp(2), strokeColor)
        }

    private fun columnParams(topDp: Int = 12): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(topDp) }

    private fun weightParams(weight: Float = 1f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight)

    private fun textView(
        text: String,
        sizeSp: Float,
        color: Int = Palette.ink,
        bold: Boolean = false,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = sizeSp
        setTextColor(color)
        typeface = if (bold) boldFont else regularFont
        layoutDirection = View.LAYOUT_DIRECTION_RTL
        textDirection = View.TEXT_DIRECTION_RTL
    }

    private fun row(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun column(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutDirection = View.LAYOUT_DIRECTION_RTL
    }

    private fun actionButton(text: String, color: Int = Palette.yellow, onClick: () -> Unit): Button =
        Button(this).apply {
            this.text = text
            isAllCaps = false
            textSize = 17f
            typeface = boldFont
            setTextColor(Palette.ink)
            background = rounded(color, 18)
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
            setTextColor(Palette.ink)
            setHintTextColor(Palette.muted)
            background = rounded(Palette.white, 28)
            setPadding(dp(18), dp(13), dp(18), dp(13))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }

    private fun logoMark(sizeDp: Int = 46): ImageView = ImageView(this).apply {
        setImageResource(R.drawable.ic_logo)
        scaleType = ImageView.ScaleType.FIT_CENTER
        layoutParams = LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp))
    }

    // ---------- lifecycle ----------

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        vault = SessionVault(this)
        regularFont = runCatching { resources.getFont(R.font.vazirmatn) }.getOrDefault(Typeface.DEFAULT)
        boldFont = runCatching { resources.getFont(R.font.vazirmatn_bold) }.getOrDefault(Typeface.DEFAULT_BOLD)
        window.statusBarColor = Palette.background
        window.navigationBarColor = Palette.background
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        pageContainer = column().apply {
            setPadding(dp(18), dp(14), dp(18), dp(10))
        }
        setContentView(
            FrameLayout(this).apply {
                background = DottedDrawable(resources.displayMetrics.density)
                fitsSystemWindows = true
                addView(
                    pageContainer,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.MATCH_PARENT,
                    ),
                )
            },
        )
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        if (vault.sessionHash == null) showLogin() else showHome()
    }

    override fun onResume() {
        super.onResume()
        WindTunnelService.listener = { state ->
            runOnUiThread {
                renderStatus()
                if (getSharedPreferences("windbro", MODE_PRIVATE)
                        .getBoolean("notifications", true)
                ) {
                    val label = when (state) {
                        TunnelState.CONNECTED -> "متصل شد"
                        TunnelState.FAILED -> "اتصال ناموفق بود"
                        else -> null
                    }
                    if (label != null) Toast.makeText(this, label, Toast.LENGTH_SHORT).show()
                }
            }
        }
        renderStatus()
    }

    override fun onPause() {
        WindTunnelService.listener = null
        super.onPause()
    }

    override fun onDestroy() {
        pingExecutor.shutdownNow()
        ioExecutor.shutdown()
        updateExecutor.shutdownNow()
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

    // ---------- scaffold: header + bottom pill nav ----------

    private fun header(title: String, subtitle: String?, showExit: Boolean): LinearLayout {
        val header = row()
        header.addView(logoMark())
        val titles = column().apply { setPadding(dp(12), 0, dp(12), 0) }
        titles.addView(textView(title, 24f, bold = true))
        if (subtitle != null) titles.addView(textView(subtitle, 13f, Palette.muted))
        header.addView(titles, weightParams())
        if (showExit) {
            header.addView(
                textView("خروج", 15f, Palette.green, bold = true).apply {
                    background = rounded(Palette.white, 28)
                    setPadding(dp(20), dp(10), dp(20), dp(10))
                    setOnClickListener { signOut() }
                },
            )
        }
        return header
    }

    private fun bottomNav(active: Int): LinearLayout {
        val nav = row().apply {
            background = rounded(Palette.white, 32)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        val items = listOf("خانه" to "⌂", "سرورها" to "☰", "تنظیمات" to "⚙")
        items.forEachIndexed { index, (label, icon) ->
            val isActive = index == active
            nav.addView(
                textView("$icon  $label", 15f, if (isActive) Palette.white else Palette.ink, bold = isActive)
                    .apply {
                        gravity = Gravity.CENTER
                        if (isActive) background = rounded(Palette.green, 28)
                        setPadding(dp(8), dp(12), dp(8), dp(12))
                        setOnClickListener {
                            when (index) {
                                0 -> showHome()
                                1 -> showServersPage()
                                else -> showSettings()
                            }
                        }
                    },
                weightParams(),
            )
        }
        return nav
    }

    private fun scaffold(activeTab: Int, content: LinearLayout) {
        currentTab = activeTab
        pageContainer.removeAllViews()
        pageContainer.addView(
            content,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        pageContainer.addView(bottomNav(activeTab), columnParams(10))
    }

    private fun clearTicketRefs() {
        ticketStatus = null
        ticketCode = null
        ticketCity = null
        ticketServer = null
        ticketPing = null
        ticketDetail = null
        powerButton = null
        homeTable = null
    }

    // ---------- login screen ----------

    private fun showLogin() {
        clearTicketRefs()
        pageContainer.removeAllViews()
        val content = column()
        content.addView(header("ویندبرو", "سفر امن · نسخه 1.0.5", showExit = false), columnParams(48))
        content.addView(
            textView("با حساب Windscribe وارد شو؛ رمزت ذخیره نمی‌شود.", 15f, Palette.muted),
            columnParams(18),
        )

        val usernameField = inputField("نام کاربری")
        val passwordField = inputField(
            "رمز عبور",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
        )
        val twoFactorField = inputField("کد تأیید دومرحله‌ای (اگر داری)", InputType.TYPE_CLASS_NUMBER)
        content.addView(usernameField, columnParams(28))
        content.addView(passwordField, columnParams())
        content.addView(twoFactorField, columnParams())

        lateinit var loginButton: Button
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
                        serversLoaded = false
                        showHome()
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
        content.addView(loginButton, columnParams(26))
        content.addView(
            textView("کلاینت غیررسمی Windscribe", 13f, Palette.muted),
            columnParams(24),
        )
        pageContainer.addView(content)
    }

    // ---------- home (ticket) ----------

    private fun searchRow(hint: String): LinearLayout {
        val searchField = inputField(hint).apply { setText(searchQuery) }
        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s.toString().trim()
                refreshList()
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        val row = row()
        row.addView(searchField, weightParams())
        row.addView(
            actionButton("پینگ همه") { pingAllServers() }.apply {
                textSize = 15f
                background = rounded(Palette.yellow, 28)
                setPadding(dp(18), dp(13), dp(18), dp(13))
            },
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginStart = dp(10) },
        )
        return row
    }

    private fun showHome() {
        clearTicketRefs()
        val content = column()
        content.addView(header("ویندبرو", "سفر امن · نسخه 1.0.5", showExit = true))

        val ticket = column().apply {
            background = rounded(Palette.green, 28)
            setPadding(dp(22), dp(20), dp(22), dp(20))
        }
        val ticketTop = row()
        ticketTop.addView(
            textView("بلیط اتصال", 15f, Palette.white),
            weightParams(),
        )
        ticketStatus = textView("قطع", 15f, Palette.white).also { ticketTop.addView(it) }
        ticket.addView(ticketTop)

        val route = row().apply { setPadding(0, dp(14), 0, 0) }
        val from = column()
        from.addView(textView("شما", 30f, Palette.white, bold = true))
        from.addView(textView("این گوشی", 14f, Palette.chip))
        route.addView(from)
        route.addView(
            textView("← - - - - - - -", 18f, Palette.white).apply { gravity = Gravity.CENTER },
            weightParams(),
        )
        val to = column()
        ticketCode = textView("--", 30f, Palette.white, bold = true).also {
            it.gravity = Gravity.END
            to.addView(it)
        }
        ticketCity = textView("", 14f, Palette.chip).also {
            it.gravity = Gravity.END
            to.addView(it)
        }
        route.addView(to)
        ticket.addView(route)

        ticket.addView(
            textView("- ".repeat(42).trim(), 12f, Palette.chip).apply {
                gravity = Gravity.CENTER
                maxLines = 1
            },
            columnParams(16),
        )

        val meta = row()
        ticketServer = textView("", 14f, Palette.white).also { meta.addView(it, weightParams()) }
        ticketPing = textView("", 14f, Palette.white).also { meta.addView(it) }
        ticket.addView(meta, columnParams(10))
        ticketDetail = textView("", 13f, Palette.chip).also {
            ticket.addView(it, columnParams(6))
        }

        powerButton = actionButton("اتصال") {
            when (WindTunnelService.state) {
                TunnelState.CONNECTED, TunnelState.CONNECTING -> disconnect()
                else -> (selected ?: fastestServer() ?: servers.firstOrNull())?.let { choose(it) }
                    ?: Toast.makeText(this, "اول فهرست سرورها باید بارگذاری شود", Toast.LENGTH_SHORT).show()
            }
        }.also {
            it.textSize = 19f
            ticket.addView(it, columnParams(18))
        }
        content.addView(ticket, columnParams(16))

        content.addView(searchRow("کجا می‌خوای بری؟"), columnParams(16))

        val tableCard = column().apply {
            background = rounded(Palette.darkGreen, 24)
            setPadding(dp(20), dp(14), dp(20), dp(8))
        }
        val tableHeader = row()
        tableHeader.addView(textView("مقصد", 13f, Palette.muted), weightParams())
        tableHeader.addView(
            textView("شهر", 13f, Palette.muted).apply { gravity = Gravity.CENTER },
            weightParams(),
        )
        tableHeader.addView(textView("ms", 13f, Palette.muted))
        tableCard.addView(tableHeader)
        homeTable = column().also { tableCard.addView(it) }
        content.addView(tableCard, columnParams(14))

        scaffold(0, content)
        renderStatus()
        refreshList()
        loadServersOnce()
    }

    private fun rebuildHomeTable() {
        val table = homeTable ?: return
        table.removeAllViews()
        val top = visibleServers.take(4)
        if (top.isEmpty()) {
            table.addView(
                textView("در حال بارگذاری سرورها…", 14f, Palette.chip),
                columnParams(12),
            )
            return
        }
        for (server in top) {
            val ping = pingResults[server]
            val isSelected = server == (selected ?: fastestServer())
            val color = if (isSelected) Palette.yellow else Palette.white
            val rowView = row().apply {
                setPadding(0, dp(13), 0, dp(13))
                setOnClickListener { choose(server) }
            }
            rowView.addView(textView(server.countryFa(), 16f, color, bold = true), weightParams())
            rowView.addView(
                textView(server.cityFa(), 15f, color).apply { gravity = Gravity.CENTER },
                weightParams(),
            )
            rowView.addView(
                textView(
                    when {
                        ping == null -> "—"
                        ping < 0 -> "بدون پاسخ"
                        else -> ping.toString()
                    },
                    16f,
                    color,
                    bold = true,
                ),
            )
            table.addView(rowView)
            table.addView(
                View(this).apply { setBackgroundColor(Color.parseColor("#1E3A30")) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)),
            )
        }
    }

    // ---------- servers page ----------

    private fun showServersPage() {
        clearTicketRefs()
        val content = column()
        content.addView(header("سرورها", null, showExit = false))
        content.addView(searchRow("جست‌وجوی کشور یا شهر"), columnParams(16))
        val list = ListView(this).apply {
            divider = null
            dividerHeight = dp(10)
            adapter = serverAdapter
            setOnItemClickListener { _, _, position, _ -> choose(visibleServers[position]) }
        }
        content.addView(
            list,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
                .apply { topMargin = dp(14) },
        )
        scaffold(1, content)
        refreshList()
        loadServersOnce()
    }

    // ---------- settings page ----------

    private fun settingsCard(title: String): LinearLayout {
        val card = column().apply {
            background = rounded(Palette.white, 24)
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        card.addView(textView(title, 14f, Palette.green, bold = true))
        return card
    }

    private fun settingsRow(
        title: String,
        subtitle: String,
        trailing: View,
    ): LinearLayout {
        val rowView = row().apply { setPadding(0, dp(12), 0, dp(4)) }
        val texts = column()
        texts.addView(textView(title, 16f, bold = true))
        texts.addView(textView(subtitle, 13f, Palette.muted))
        rowView.addView(texts, weightParams())
        rowView.addView(trailing)
        return rowView
    }

    private fun showSettings() {
        clearTicketRefs()
        val prefs = getSharedPreferences("windbro", MODE_PRIVATE)
        val content = column()
        content.addView(header("تنظیمات", null, showExit = false))

        val scroll = ScrollView(this).apply { isFillViewport = true }
        val body = column()

        val connectionCard = settingsCard("اتصال")
        val protocolDescriptions = mapOf(
            TunnelProtocol.AUTO to "خودکار بهترین پروتکل و پورت را تست می‌کند",
            TunnelProtocol.HTTPS to "پروکسی امن روی پورت 443 · بدون UDP",
            TunnelProtocol.WIREGUARD to "UDP روی پورت 443 · سریع، UDP دارد",
            TunnelProtocol.OPENVPN_TCP to "TCP روی پورت 443 · پایدارتر در ایران",
            TunnelProtocol.OPENVPN_UDP to "UDP روی پورت 443 · UDP دارد",
        )
        for (protocol in TunnelProtocol.entries) {
            val isChosen = protocol == selectedProtocol()
            connectionCard.addView(
                settingsRow(
                    protocol.label,
                    protocolDescriptions[protocol] ?: "",
                    textView(if (isChosen) "انتخاب‌شده" else "انتخاب", 14f,
                        if (isChosen) Palette.white else Palette.green, bold = true).apply {
                        background = rounded(if (isChosen) Palette.green else Palette.chip, 14)
                        setPadding(dp(16), dp(10), dp(16), dp(10))
                        setOnClickListener {
                            prefs.edit().putString("protocol", protocol.key).apply()
                            showSettings()
                        }
                    },
                ),
            )
        }
        connectionCard.addView(
            textView(
                "Stealth و WStunnel هنوز در این نسخه نیستند؛ هر چهار پروتکل بالا با حساب رایگان کار می‌کنند.",
                12f, Palette.muted,
            ).apply { setPadding(0, dp(10), 0, 0) },
        )
        connectionCard.addView(
            settingsRow(
                "قطع اضطراری",
                "بستن اینترنت با قطع اتصال · در این نسخه فعال نیست",
                CheckBox(this).apply {
                    isChecked = false
                    isEnabled = false
                    alpha = 0.45f
                },
            ),
        )
        body.addView(connectionCard, columnParams(16))

        val appCard = settingsCard("برنامه")
        appCard.addView(
            settingsRow(
                "زبان",
                "زبان رابط",
                textView("فارسی  ⌄", 15f, Palette.green, bold = true).apply {
                    background = rounded(Palette.chip, 14)
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                },
            ),
        )
        appCard.addView(
            settingsRow(
                "اعلان‌ها",
                "وضعیت اتصال",
                CheckBox(this).apply {
                    isChecked = prefs.getBoolean("notifications", true)
                    setOnCheckedChangeListener { _, checked ->
                        prefs.edit().putBoolean("notifications", checked).apply()
                        if (checked && Build.VERSION.SDK_INT >= 33) {
                            requestPermissions(
                                arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                                2,
                            )
                        }
                    }
                },
            ),
        )
        body.addView(appCard, columnParams(14))

        val updateCard = settingsCard("بروزرسانی")
        updateStatus = textView("نسخه فعلی: 1.0.5", 13f, Palette.muted)
        updateButton = actionButton("بروزرسانی") { checkForUpdate() }.apply {
            textSize = 15f
            background = rounded(Palette.yellow, 28)
            setPadding(dp(22), dp(11), dp(22), dp(11))
        }
        val updateRow = row().apply { setPadding(0, dp(12), 0, dp(4)) }
        val updateTexts = column()
        updateTexts.addView(textView("بررسی نسخه جدید", 16f, bold = true))
        updateTexts.addView(updateStatus)
        updateRow.addView(updateTexts, weightParams())
        updateRow.addView(updateButton)
        updateCard.addView(updateRow)
        body.addView(updateCard, columnParams(14))

        body.addView(
            actionButton("خروج از حساب", Palette.white) { signOut() }.apply {
                setTextColor(Palette.danger)
                background = rounded(Palette.white, 18, Palette.danger)
            },
            columnParams(18),
        )

        scroll.addView(body)
        content.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        scaffold(2, content)
    }

    // ---------- in-app update ----------

    private data class UpdateInfo(
        val versionName: String,
        val versionCode: Long?,
        val downloadUrl: String,
        val sizeBytes: Long,
        val digest: String?,
    )

    private fun setUpdateBusy(busy: Boolean, status: String) {
        updateBusy = busy
        updateButton?.isEnabled = !busy
        updateButton?.alpha = if (busy) 0.55f else 1f
        updateStatus?.text = status
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun currentVersionName(): String =
        packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0.5"

    private fun currentVersionCode(): Long {
        val info = packageManager.getPackageInfo(packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode
        else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    /** Numeric dotted-version compare: negative / zero / positive. */
    private fun compareVersions(left: String, right: String): Int {
        fun parts(version: String) = version.trim().removePrefix("v")
            .substringBefore('-').substringBefore('+')
            .split('.').map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
        val a = parts(left)
        val b = parts(right)
        for (i in 0 until maxOf(a.size, b.size)) {
            val diff = a.getOrElse(i) { 0 } - b.getOrElse(i) { 0 }
            if (diff != 0) return diff
        }
        return 0
    }

    private fun fetchUpdateInfo(): UpdateInfo {
        val connection = URL(
            "https://api.github.com/repos/mahd3v/WindBroFA/releases/latest",
        ).openConnection() as HttpURLConnection
        connection.connectTimeout = 15_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = true
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "WindBroFA/${currentVersionName()}")
        try {
            val code = connection.responseCode
            if (code != 200) {
                throw Exception(
                    when (code) {
                        403, 429 -> "محدودیت موقت گیت‌هاب؛ چند دقیقه بعد دوباره تلاش کن ($code)"
                        404 -> "ریلیز جدیدی روی گیت‌هاب پیدا نشد (404)"
                        else -> "بررسی بروزرسانی ناموفق بود؛ پاسخ سرور $code"
                    },
                )
            }
            val release = org.json.JSONObject(
                connection.inputStream.bufferedReader().readText(),
            )
            val tag = release.optString("tag_name").trim()
            if (tag.isEmpty()) throw Exception("نسخه آخرین ریلیز مشخص نیست")
            val versionName = tag.removePrefix("v").substringBefore('-').substringBefore('+')
            // Optional versionCode in tags like v1.0.6+109 or v1.0.6-109.
            val versionCode = Regex("""[+-](\d+)$""").find(tag)
                ?.groupValues?.getOrNull(1)?.toLongOrNull()
            val assets = release.optJSONArray("assets")
                ?: throw Exception("فایل بروزرسانی در آخرین ریلیز پیدا نشد")
            var fallback: UpdateInfo? = null
            for (i in 0 until assets.length()) {
                val asset = assets.getJSONObject(i)
                val name = asset.optString("name")
                if (!name.endsWith(".apk", ignoreCase = true)) continue
                val info = UpdateInfo(
                    versionName = versionName,
                    versionCode = versionCode,
                    downloadUrl = asset.getString("browser_download_url"),
                    sizeBytes = asset.optLong("size"),
                    digest = asset.optString("digest")
                        .removePrefix("sha256:").ifEmpty { null },
                )
                if (name == "WindBroFA-v$versionName.apk") return info
                if (fallback == null) fallback = info
            }
            return fallback ?: throw Exception("فایل بروزرسانی در آخرین ریلیز پیدا نشد")
        } finally {
            connection.disconnect()
        }
    }

    private fun checkForUpdate() {
        if (updateBusy) return
        setUpdateBusy(true, "در حال بررسی نسخه جدید…")
        Toast.makeText(this, "در حال بررسی بروزرسانی…", Toast.LENGTH_SHORT).show()
        updateExecutor.execute {
            try {
                val info = fetchUpdateInfo()
                val newerByName = compareVersions(info.versionName, currentVersionName()) > 0
                val newerByCode = info.versionCode != null &&
                    info.versionCode > currentVersionCode()
                val isNewer = newerByName || newerByCode
                runOnUiThread {
                    if (!isNewer) {
                        setUpdateBusy(false, "آخرین نسخه را دارید (${currentVersionName()})")
                        Toast.makeText(
                            this,
                            "آخرین نسخه را دارید",
                            Toast.LENGTH_SHORT,
                        ).show()
                    } else {
                        setUpdateBusy(false, "نسخه ${info.versionName} آماده است")
                        val sizeMb = if (info.sizeBytes > 0) {
                            " (حجم: ${info.sizeBytes / (1024 * 1024)} مگابایت)"
                        } else {
                            ""
                        }
                        AlertDialog.Builder(this)
                            .setTitle("بروزرسانی")
                            .setMessage(
                                "نسخه ${info.versionName} ویندبرو آماده است$sizeMb. " +
                                    "دانلود و نصب شود؟",
                            )
                            .setPositiveButton("دانلود و نصب") { _, _ -> downloadUpdate(info) }
                            .setNegativeButton("بعداً", null)
                            .show()
                    }
                }
            } catch (e: Exception) {
                val message = e.message?.takeIf { it.isNotBlank() }
                    ?: "بررسی بروزرسانی ناموفق بود؛ اینترنت را بررسی کن"
                runOnUiThread {
                    setUpdateBusy(false, message)
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun downloadUpdate(info: UpdateInfo) {
        if (!packageManager.canRequestPackageInstalls()) {
            AlertDialog.Builder(this)
                .setTitle("مجوز نصب")
                .setMessage("برای نصب بروزرسانی، اجازه نصب از این برنامه را فعال کن.")
                .setPositiveButton("رفتن به تنظیمات") { _, _ ->
                    startActivity(
                        Intent(
                            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            android.net.Uri.parse("package:$packageName"),
                        ),
                    )
                }
                .setNegativeButton("لغو", null)
                .show()
            return
        }
        updateCancelled = false
        setUpdateBusy(true, "در حال دانلود بروزرسانی…")
        val progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            setPadding(dp(24), dp(18), dp(24), dp(6))
        }
        val progressText = textView("۰٪", 15f, Palette.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        val dialogContent = column()
        dialogContent.addView(progressBar)
        dialogContent.addView(progressText)
        val dialog = AlertDialog.Builder(this)
            .setTitle("دانلود بروزرسانی")
            .setView(dialogContent)
            .setCancelable(false)
            .setNegativeButton("لغو") { _, _ -> updateCancelled = true }
            .show()

        updateExecutor.execute {
            try {
                val target = File(cacheDir, UpdateFileProvider.UPDATE_FILE_NAME)
                val connection = URL(info.downloadUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 20_000
                connection.readTimeout = 30_000
                connection.setRequestProperty("User-Agent", "WindBroFA")
                try {
                    if (connection.responseCode != 200) {
                        throw Exception("دانلود ناموفق بود (${connection.responseCode})")
                    }
                    val total = if (info.sizeBytes > 0) info.sizeBytes else connection.contentLengthLong
                    var downloaded = 0L
                    connection.inputStream.use { input ->
                        target.outputStream().use { output ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                if (updateCancelled) throw Exception("دانلود لغو شد")
                                val read = input.read(buffer)
                                if (read < 0) break
                                output.write(buffer, 0, read)
                                downloaded += read
                                if (total > 0) {
                                    val percent = (downloaded * 100 / total).toInt()
                                    runOnUiThread {
                                        progressBar.progress = percent
                                        progressText.text = "$percent٪"
                                    }
                                }
                            }
                        }
                    }
                } finally {
                    connection.disconnect()
                }
                if (info.digest != null &&
                    !sha256Hex(target).equals(info.digest, ignoreCase = true)
                ) {
                    target.delete()
                    throw Exception("فایل دانلودشده سالم نیست؛ دوباره تلاش کن")
                }
                val archive = packageManager.getPackageArchiveInfo(target.absolutePath, 0)
                    ?: throw Exception("فایل دانلودشده قابل نصب نیست؛ دوباره تلاش کن")
                if (archive.packageName != packageName) {
                    target.delete()
                    throw Exception("فایل دانلودشده مربوط به این برنامه نیست")
                }
                val archiveCode = if (Build.VERSION.SDK_INT >= 28) {
                    archive.longVersionCode
                } else {
                    @Suppress("DEPRECATION") archive.versionCode.toLong()
                }
                if (archiveCode <= currentVersionCode() &&
                    compareVersions(archive.versionName ?: "", currentVersionName()) <= 0
                ) {
                    target.delete()
                    throw Exception("نسخه دانلودشده جدیدتر از نسخه فعلی نیست")
                }
                runOnUiThread {
                    dialog.dismiss()
                    setUpdateBusy(false, "دانلود تمام شد؛ نصب را تأیید کن")
                    installUpdate()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    dialog.dismiss()
                    setUpdateBusy(false, e.message ?: "دانلود بروزرسانی ناموفق بود")
                    Toast.makeText(
                        this,
                        e.message ?: "دانلود بروزرسانی ناموفق بود",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }
    }

    private fun installUpdate() {
        val uri = UpdateFileProvider.uri()
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            setUpdateBusy(false, "نصب‌کننده باز نشد؛ دوباره تلاش کن")
            Toast.makeText(this, "نصب‌کننده باز نشد؛ دوباره تلاش کن", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- data / actions ----------

    private fun loadServersOnce() {
        if (serversLoaded) return
        val hash = vault.sessionHash ?: return
        serversLoaded = true
        runInBackground({
            val session = client.fetchSession(hash)
            client.fetchServers(session).filter { session.isPremium || !it.premiumOnly }
        }, onDone = { loaded ->
            servers = loaded
            if (selected == null) selected = loaded.firstOrNull()
            refreshList()
            renderStatus()
            if (loaded.isEmpty()) {
                Toast.makeText(this, "سروری پیدا نشد", Toast.LENGTH_LONG).show()
            }
        }, onError = { serversLoaded = false })
    }

    private fun signOut() {
        val hash = vault.sessionHash
        disconnect()
        vault.sessionHash = null
        selected = null
        servers = emptyList()
        visibleServers = emptyList()
        serversLoaded = false
        pingResults.clear()
        searchQuery = ""
        showLogin()
        if (hash != null) runInBackground({ client.endSession(hash) }, onDone = {})
    }

    private fun renderStatus() {
        val state = WindTunnelService.state
        val server = selected ?: fastestServer() ?: servers.firstOrNull()
        ticketStatus?.text = attemptStatus ?: when (state) {
            TunnelState.CONNECTED -> "وصل شد"
            TunnelState.CONNECTING -> "در حال وصل شدن…"
            TunnelState.FAILED -> "وصل نشد"
            TunnelState.DISCONNECTED -> "قطع"
        }
        ticketCode?.text = server?.code() ?: "--"
        ticketCity?.text = server?.cityFa() ?: "سروری انتخاب نشده"
        ticketServer?.text = when {
            state == TunnelState.FAILED && WindTunnelService.failureMessage != null ->
                WindTunnelService.failureMessage
            server != null -> "سرور: ${server.nick().ifEmpty { server.cityEn() }}"
            else -> "سرور: —"
        }
        val ping = server?.let { pingResults[it] }
        ticketPing?.text = when {
            ping == null -> "پینگ: —"
            ping < 0 -> "پینگ: بدون پاسخ"
            else -> "پینگ: $ping ms"
        }
        ticketDetail?.text = attemptDetail ?: if (state == TunnelState.CONNECTED || state == TunnelState.CONNECTING) {
            val host = WindTunnelService.activeHost ?: server?.hostnames?.firstOrNull() ?: ""
            "پروتکل: ${WindTunnelService.activeProtocol}   پورت: ${WindTunnelService.activePort}" +
                if (host.isNotEmpty()) "   میزبان: $host" else ""
        } else {
            val protocol = selectedProtocol()
            if (protocol == TunnelProtocol.AUTO) "پروتکل: خودکار"
            else "پروتکل: ${protocol.label}   پورت: ${protocol.port}"
        }
        val busy = state == TunnelState.CONNECTED || state == TunnelState.CONNECTING || attemptStatus == "در حال وصل شدن…"
        powerButton?.text = if (busy) "قطع اتصال" else "اتصال"
        powerButton?.background = rounded(if (busy) Palette.danger else Palette.yellow, 18)
        powerButton?.setTextColor(if (busy) Palette.white else Palette.ink)
    }

    private fun selectedProtocol(): TunnelProtocol = TunnelProtocol.fromKey(
        getSharedPreferences("windbro", MODE_PRIVATE).getString("protocol", null),
    )

    private fun fastestServer(): ServerLocation? =
        pingResults.filterValues { it >= 0 }.minByOrNull { it.value }?.key

    private fun refreshList() {
        visibleServers = servers
            .filter {
                searchQuery.isEmpty() ||
                    it.title.contains(searchQuery, ignoreCase = true) ||
                    it.countryFa().contains(searchQuery) ||
                    it.cityFa().contains(searchQuery) ||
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
        rebuildHomeTable()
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
                    renderStatus()
                }
            }
        }
    }

    private fun choose(server: ServerLocation) {
        selected = server
        renderStatus()
        refreshList()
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

    private data class Attempt(val protocol: TunnelProtocol, val port: Int)

    private fun connect() {
        val server = selected ?: return
        val hash = vault.sessionHash ?: return
        val generation = ++connectGeneration
        val prefs = getSharedPreferences("windbro", MODE_PRIVATE)
        val chosen = selectedProtocol()
        val attempts = if (chosen != TunnelProtocol.AUTO) {
            listOf(Attempt(chosen, chosen.port))
        } else {
            val smart = listOf(
                Attempt(TunnelProtocol.OPENVPN_TCP, 443),
                Attempt(TunnelProtocol.HTTPS, 443),
                Attempt(TunnelProtocol.WIREGUARD, 443),
                Attempt(TunnelProtocol.OPENVPN_UDP, 443),
                Attempt(TunnelProtocol.OPENVPN_TCP, 80),
                Attempt(TunnelProtocol.WIREGUARD, 53),
                Attempt(TunnelProtocol.OPENVPN_UDP, 53),
            )
            val lastKey = prefs.getString("last_protocol", null)
            val lastPort = prefs.getInt("last_port", 443)
            val last = smart.firstOrNull { it.protocol.key == lastKey && it.port == lastPort }
            if (last != null) listOf(last) + smart.filter { it != last } else smart
        }
        attemptStatus = "در حال وصل شدن…"
        renderStatus()
        ioExecutor.execute {
            var lastError = "هیچ پروتکلی جواب نداد"
            // Fetch shared credentials once, lazily per protocol family.
            var httpsCreds: TunnelCredentials? = null
            var ovpnCreds: TunnelCredentials? = null
            var ovpnTemplate: String? = null
            var wgRegistration: WgRegistration? = null
            var wgPrivateKey: String? = null
            for (attempt in attempts) {
                if (generation != connectGeneration) return@execute
                attemptStatus = "در حال وصل شدن…"
                attemptDetail = "در حال تست ${attempt.protocol.label} · پورت ${attempt.port}"
                runOnUiThread { renderStatus() }
                try {
                    val intent = Intent(this, WindTunnelService::class.java)
                        .putExtra(WindTunnelService.EXTRA_LABEL, server.title)
                        .putExtra(WindTunnelService.EXTRA_PROTOCOL, attempt.protocol.label)
                        .putExtra(WindTunnelService.EXTRA_PORT, attempt.port)
                    when (attempt.protocol) {
                        TunnelProtocol.HTTPS -> {
                            val credentials = httpsCreds
                                ?: client.fetchTunnelCredentials(hash).also { httpsCreds = it }
                            val config = buildTunnelConfig(server.hostnames, credentials, attempt.port)
                            intent.putExtra(WindTunnelService.EXTRA_CONFIG, config.toString())
                                .putExtra(WindTunnelService.EXTRA_HOST, server.hostnames.firstOrNull())
                        }
                        TunnelProtocol.WIREGUARD -> {
                            val privateKey = wgPrivateKey ?: (vault.wgPrivateKey
                                ?: WireGuardKeys.generatePrivateKey().also { vault.wgPrivateKey = it })
                                .also { wgPrivateKey = it }
                            val registration = wgRegistration ?: client.registerWireGuardKey(
                                hash, WireGuardKeys.publicKey(privateKey), vault.deviceId,
                            ).also { wgRegistration = it }
                            val config = buildWireGuardConfig(server, privateKey, registration, attempt.port)
                            intent.putExtra(WindTunnelService.EXTRA_CONFIG, config.toString())
                                .putExtra(WindTunnelService.EXTRA_HOST, server.wgEndpoint)
                        }
                        TunnelProtocol.OPENVPN_TCP, TunnelProtocol.OPENVPN_UDP -> {
                            val credentials = ovpnCreds
                                ?: client.fetchOpenVpnCredentials(hash).also { ovpnCreds = it }
                            val template = ovpnTemplate
                                ?: client.fetchOpenVpnTemplate(hash).also { ovpnTemplate = it }
                            val config = buildOpenVpnConfig(
                                server, credentials, template,
                                udp = attempt.protocol == TunnelProtocol.OPENVPN_UDP,
                                port = attempt.port,
                            )
                            intent.putExtra(WindTunnelService.EXTRA_CONFIG, config.toString())
                                .putExtra(WindTunnelService.EXTRA_HOST, server.ovpnHostname)
                        }
                        TunnelProtocol.AUTO -> error("unreachable")
                    }
                    startForegroundService(intent)
                    // Wait for the engine, then verify real traffic via the
                    // local SOCKS inbound (which routes through the tunnel).
                    val deadline = System.currentTimeMillis() + 12_000
                    while (!WindTunnelService.engineReady &&
                        WindTunnelService.state != TunnelState.FAILED &&
                        System.currentTimeMillis() < deadline &&
                        generation == connectGeneration
                    ) Thread.sleep(200)
                    if (generation != connectGeneration) return@execute
                    if (!WindTunnelService.engineReady) {
                        lastError = WindTunnelService.failureMessage
                            ?: "${attempt.protocol.label} شروع نشد"
                        stopTunnelAndWait()
                        continue
                    }
                    if (verifyThroughTunnel()) {
                        prefs.edit()
                            .putString("last_protocol", attempt.protocol.key)
                            .putInt("last_port", attempt.port)
                            .putString("last_server", server.title)
                            .apply()
                        attemptStatus = null
                        attemptDetail = null
                        WindTunnelService.markVerified()
                        runOnUiThread { renderStatus() }
                        return@execute
                    }
                    lastError = "${attempt.protocol.label} پورت ${attempt.port} وصل شد ولی اینترنت رد نشد"
                    stopTunnelAndWait()
                } catch (e: Exception) {
                    lastError = e.message ?: "${attempt.protocol.label} ناموفق بود"
                    stopTunnelAndWait()
                }
            }
            if (generation != connectGeneration) return@execute
            attemptStatus = "وصل نشد"
            attemptDetail = lastError
            WindTunnelService.markFailed(lastError)
            runOnUiThread {
                renderStatus()
                Toast.makeText(this, "وصل نشد: $lastError", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun stopTunnelAndWait() {
        startService(Intent(this, WindTunnelService::class.java))
        val deadline = System.currentTimeMillis() + 4_000
        while (WindTunnelService.state != TunnelState.DISCONNECTED &&
            WindTunnelService.state != TunnelState.FAILED &&
            System.currentTimeMillis() < deadline
        ) Thread.sleep(150)
    }

    /** Real connectivity check through the tunnel's local SOCKS inbound. */
    private fun verifyThroughTunnel(): Boolean {
        val proxy = java.net.Proxy(
            java.net.Proxy.Type.SOCKS,
            InetSocketAddress.createUnresolved("127.0.0.1", VERIFY_SOCKS_PORT),
        )
        val urls = listOf(
            "https://www.gstatic.com/generate_204",
            "http://cp.cloudflare.com/generate_204",
        )
        repeat(2) {
            for (url in urls) {
                val ok = runCatching {
                    val connection = URL(url).openConnection(proxy) as HttpURLConnection
                    connection.connectTimeout = 6_000
                    connection.readTimeout = 6_000
                    connection.instanceFollowRedirects = false
                    val code = connection.responseCode
                    connection.disconnect()
                    code == 204 || code == 200
                }.getOrDefault(false)
                if (ok) return true
            }
            Thread.sleep(800)
        }
        return false
    }

    private fun disconnect() {
        connectGeneration++
        attemptStatus = null
        attemptDetail = null
        startService(Intent(this, WindTunnelService::class.java))
        renderStatus()
    }

    private inner class ServerAdapter : BaseAdapter() {
        override fun getCount(): Int = visibleServers.size
        override fun getItem(position: Int): ServerLocation = visibleServers[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val rowView = row().apply {
                setPadding(dp(18), dp(16), dp(18), dp(16))
            }
            val server = visibleServers[position]
            val ping = pingResults[server]
            val isSelected = server == selected
            rowView.background = rounded(
                Palette.white,
                22,
                if (isSelected) Palette.green else null,
            )
            rowView.addView(
                textView(server.code(), 15f, Palette.green, bold = true).apply {
                    gravity = Gravity.CENTER
                    background = rounded(Palette.chip, 14)
                    setPadding(dp(14), dp(12), dp(14), dp(12))
                },
            )
            val texts = column().apply { setPadding(dp(14), 0, dp(14), 0) }
            texts.addView(
                textView(
                    server.countryFa() + if (server == fastestServer()) "  ⭐" else "",
                    17f,
                    bold = true,
                ),
            )
            texts.addView(
                textView(
                    listOf(server.cityEn(), server.nick())
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    13f,
                    Palette.muted,
                ).apply {
                    layoutDirection = View.LAYOUT_DIRECTION_LTR
                    textDirection = View.TEXT_DIRECTION_LTR
                    gravity = Gravity.START
                },
            )
            rowView.addView(texts, weightParams())
            rowView.addView(
                textView(
                    when {
                        ping == null -> "— ms"
                        ping < 0 -> "بدون پاسخ"
                        else -> "$ping ms"
                    },
                    15f,
                    Palette.green,
                    bold = true,
                ),
            )
            return rowView
        }
    }

    private companion object {
        const val VPN_REQUEST_CODE = 1
    }
}
