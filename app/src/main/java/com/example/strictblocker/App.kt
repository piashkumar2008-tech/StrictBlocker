package com.piash.focuslock

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import java.text.Normalizer
import java.util.Locale

private const val MP = ViewGroup.LayoutParams.MATCH_PARENT
private const val WC = ViewGroup.LayoutParams.WRAP_CONTENT

private val BG = Color.parseColor("#0F172A")
private val CARD = Color.parseColor("#1E293B")
private val CHIP = Color.parseColor("#334155")
private val ACCENT = Color.parseColor("#6366F1")
private val SUB = Color.parseColor("#94A3B8")

// ---------- ভাষা ----------
object L {
    fun isBn(c: Context) =
        c.getSharedPreferences("sb", Context.MODE_PRIVATE).getString("lang", "bn") == "bn"

    fun set(c: Context, lang: String) {
        c.getSharedPreferences("sb", Context.MODE_PRIVATE).edit().putString("lang", lang).apply()
    }

    fun t(c: Context, bn: String, en: String) = if (isBn(c)) bn else en
}

// ---------- ডেটা সেভ ----------
object Store {
    private fun p(c: Context) = c.getSharedPreferences("sb", Context.MODE_PRIVATE)

    fun blocked(c: Context): Set<String> =
        p(c).getStringSet("blocked", emptySet()) ?: emptySet()

    fun shorts(c: Context): Set<String> =
        p(c).getStringSet("shorts", emptySet()) ?: emptySet()

    fun strict(c: Context) = p(c).getBoolean("strict", false)
    fun endTime(c: Context): Long = p(c).getLong("end", 0L)
    fun cooldownEnd(c: Context): Long = p(c).getLong("cd", 0L)

    fun isActive(c: Context): Boolean {
        val now = System.currentTimeMillis()
        val cd = cooldownEnd(c)
        if (cd > 0 && now >= cd) return false
        return now < endTime(c)
    }

    fun msLeft(c: Context): Long =
        if (isActive(c)) (endTime(c) - System.currentTimeMillis()).coerceAtLeast(0) else 0L

    fun minutesLeft(c: Context): Long = msLeft(c) / 60000 + 1

    fun start(c: Context, apps: Set<String>, shorts: Set<String>, minutes: Long, strict: Boolean) {
        p(c).edit()
            .putStringSet("blocked", HashSet(apps))
            .putStringSet("shorts", HashSet(shorts))
            .putBoolean("strict", strict)
            .putLong("end", System.currentTimeMillis() + minutes * 60000)
            .putLong("cd", 0L)
            .apply()
    }

    fun startCooldown(c: Context) {
        p(c).edit().putLong("cd", System.currentTimeMillis() + 15 * 60000L).apply()
    }

    fun cancelCooldown(c: Context) {
        p(c).edit().putLong("cd", 0L).apply()
    }

    fun stop(c: Context) {
        p(c).edit().putLong("end", 0L).putLong("cd", 0L).apply()
    }

    // ডিবাগ লগ
    fun dbgOn(c: Context) = p(c).getBoolean("dbgon", false)
    fun setDbg(c: Context, b: Boolean) {
        p(c).edit().putBoolean("dbgon", b).apply()
    }

    fun log(c: Context): String = p(c).getString("dbg", "") ?: ""
    fun addLog(c: Context, s: String) {
        p(c).edit().putString("dbg", (s + "\n\n" + log(c)).take(6000)).apply()
    }

    fun clearLog(c: Context) {
        p(c).edit().putString("dbg", "").apply()
    }
}

// ---------- ব্লক করার সার্ভিস ----------
class BlockService : AccessibilityService() {
    private var lastBlock = 0L
    private var lastCheck = 0L
    private var lastLeave = 0L
    private var lastSnap = 0L
    private val lastSnapText = HashMap<String, String>()

    private val shield = setOf(
        "com.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller"
    )

    private fun keyFor(pkg: String): String? = when (pkg) {
        "com.google.android.youtube" -> "yt"
        "com.instagram.android" -> "ig"
        "com.facebook.katana", "com.facebook.lite" -> "fb"
        else -> null
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        val isState = e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
        val key = keyFor(pkg)

        if (key != null && Store.dbgOn(this)) debugSnap(pkg)

        if (!Store.isActive(this)) return

        val fullBlock = pkg in Store.blocked(this) || (Store.strict(this) && pkg in shield)
        if (fullBlock) {
            if (isState || activePkg() == pkg) blockNow()
            return
        }
        if (key != null && key in Store.shorts(this)) checkShorts(pkg, key)
    }

    private fun activePkg(): String? = rootInActiveWindow?.packageName?.toString()

    private fun blockNow() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastBlock < 1200) return
        lastBlock = now
        performGlobalAction(GLOBAL_ACTION_HOME)
        startActivity(
            Intent(this, BlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun checkShorts(pkg: String, key: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastCheck < 400) return
        lastCheck = now
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return
        if (inShortsUi(root, key)) leaveShorts()
    }

    private fun leaveShorts() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLeave < 1200) return
        val repeat = now - lastLeave < 4000
        lastLeave = now
        Toast.makeText(
            this,
            L.t(this, "🚫 Shorts/Reels ব্লকড", "🚫 Shorts/Reels blocked"),
            Toast.LENGTH_SHORT
        ).show()
        performGlobalAction(if (repeat) GLOBAL_ACTION_HOME else GLOBAL_ACTION_BACK)
    }

    private fun walk(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Boolean): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var count = 0
        while (stack.isNotEmpty() && count < 600) {
            val n = stack.removeLast()
            count++
            if (visit(n)) return true
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { stack.addLast(it) }
            }
        }
        return false
    }

    private fun inShortsUi(root: AccessibilityNodeInfo, key: String): Boolean {
        val ids = when (key) {
            "yt" -> listOf("reel_recycler", "reel_player_page_container", "reel_watch_player")
            "ig" -> listOf("clips_viewer_view_pager", "clips_viewer_fragment", "clips_viewer_clips_tab")
            else -> listOf("reels_viewer", "reel_viewer", "fbreels")
        }
        return walk(root) { n ->
            val id = n.viewIdResourceName ?: ""
            val label = (n.contentDescription ?: n.text)?.toString()?.trim()?.lowercase() ?: ""
            (id.isNotEmpty() && ids.any { id.contains(it) }) ||
                (n.isSelected && (label.startsWith("shorts") || label.startsWith("reels") ||
                    label.startsWith("reel ") || label.startsWith("রিলস") || label.startsWith("শর্টস")))
        }
    }

    // ডিবাগ: স্ক্রিনের view id গুলো লগে রাখে, যাতে ডিটেকশন ঠিক করা যায়
    private fun debugSnap(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSnap < 1500) return
        lastSnap = now
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return
        val ids = linkedSetOf<String>()
        val sel = linkedSetOf<String>()
        walk(root) { n ->
            n.viewIdResourceName?.substringAfter(":id/")?.let { ids.add(it) }
            if (n.isSelected) {
                val l = (n.contentDescription ?: n.text)?.toString()
                if (!l.isNullOrBlank()) sel.add(l.take(30))
            }
            false
        }
        val text = "[$pkg]\nselected: ${sel.joinToString(" | ")}\nids: ${ids.joinToString(",")}"
        if (lastSnapText[pkg] != text) {
            lastSnapText[pkg] = text
            Store.addLog(this, text)
        }
    }

    override fun onInterrupt() {}
}
// ---------- ব্লক স্ক্রিন ----------
class BlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.parseColor("#7F1D1D")
        val left = Store.minutesLeft(this)
        val msg = L.t(
            this,
            "🚫\nব্লকড!\n\nআর $left মিনিট বাকি\nফোকাস ধরে রাখো 💪",
            "🚫\nBlocked!\n\n$left min left\nStay focused 💪"
        )
        val t = TextView(this).apply {
            text = msg
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#7F1D1D"))
        }
        setContentView(t)
        t.postDelayed({ finish() }, 2500)
    }
}

// ---------- মূল স্ক্রিন ----------
private class Row(val view: View, val cb: CheckBox, val label: String, val pkg: String)

class MainActivity : Activity() {
    private val rows = mutableListOf<Row>()
    private val handler = Handler(Looper.getMainLooper())

    private lateinit var statusLabel: TextView
    private lateinit var timerText: TextView
    private lateinit var countText: TextView
    private lateinit var permAcc: LinearLayout
    private lateinit var permOvr: LinearLayout
    private lateinit var setupCard: LinearLayout
    private lateinit var offCard: LinearLayout
    private lateinit var cdInfo: TextView
    private lateinit var typingBtn: Button
    private lateinit var cdBtn: Button
    private lateinit var cdCancelBtn: Button
    private lateinit var stopBtn: Button
    private lateinit var minutes: EditText
    private lateinit var strictSw: Switch
    private lateinit var swYt: Switch
    private lateinit var swIg: Switch
    private lateinit var swFb: Switch

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private val hiddenPkgs = setOf(
        "com.android.dialer", "com.google.android.dialer", "com.android.phone",
        "com.android.server.telecom", "com.samsung.android.dialer", "com.android.mms",
        "com.google.android.apps.messaging", "com.samsung.android.messaging",
        "com.android.settings", "com.android.emergency"
    )

    private fun t(bn: String, en: String) = L.t(this, bn, en)
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun vis(b: Boolean) = if (b) View.VISIBLE else View.GONE

    private fun bg(color: Int, r: Int = 16) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
    }

    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = bg(CARD)
        setPadding(dp(16), dp(16), dp(16), dp(16))
        layoutParams = LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(12) }
    }

    private fun btn(label: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = label
        setAllCaps(false)
        textSize = 16f
        setTextColor(Color.WHITE)
        background = bg(color, 12)
        layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(12) }
        setOnClickListener { onClick() }
    }

    private fun sw(label: String) = Switch(this).apply {
        text = label
        setTextColor(Color.WHITE)
        textSize = 15f
        setPadding(0, dp(6), 0, dp(6))
    }

    private fun fmtHms(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun fmtMs(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(24), dp(16), dp(24))
        }

        // হেডার + ভাষা
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(tv("Focus Lock", 28f, Color.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WC, 1f)
        })
        header.addView(TextView(this).apply {
            text = if (L.isBn(this@MainActivity)) "EN" else "বাংলা"
            setTextColor(Color.WHITE)
            background = bg(CHIP, 10)
            setPadding(dp(14), dp(8), dp(14), dp(8))
            setOnClickListener {
                L.set(this@MainActivity, if (L.isBn(this@MainActivity)) "en" else "bn")
                recreate()
            }
        })
        root.addView(header)
        root.addView(tv(t("সময় ঠিক করো, ফোকাস ধরে রাখো", "Set the time, stay focused"), 14f, SUB).apply {
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(16) }
        })

        // পারমিশন কার্ড
        permAcc = card()
        permAcc.background = bg(Color.parseColor("#7F1D1D"))
        permAcc.addView(tv(t("⚠️ Accessibility চালু নেই। এটা ছাড়া ব্লক কাজ করবে না।",
            "⚠️ Accessibility is off. Blocking won't work without it."), 14f, Color.WHITE))
        permAcc.addView(btn(t("Accessibility চালু করো", "Turn on Accessibility"), ACCENT) {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        })
        root.addView(permAcc)

        permOvr = card()
        permOvr.background = bg(Color.parseColor("#78350F"))
        permOvr.addView(tv(t("⚠️ \"অন্য অ্যাপের উপরে দেখানো\" পারমিশন দরকার, নইলে ব্লক স্ক্রিন আসবে না।",
            "⚠️ \"Display over other apps\" permission is needed for the block screen."), 14f, Color.WHITE))
        permOvr.addView(btn(t("পারমিশন দাও", "Grant permission"), ACCENT) {
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        })
        root.addView(permOvr)

        // স্ট্যাটাস কার্ড
        val statusCard = card()
        statusLabel = tv("", 14f, SUB)
        timerText = tv("--:--", 44f, Color.WHITE, true)
        statusCard.addView(statusLabel)
        statusCard.addView(timerText)
        root.addView(statusCard)

        // Strict অফ করার কার্ড
        offCard = card()
        offCard.addView(tv(t("Strict মোড অফ করতে চাও? (শুধু জরুরি অবস্থায়)",
            "Turn off Strict mode? (emergencies only)"), 15f, Color.WHITE, true))
        cdInfo = tv("", 14f, SUB).apply {
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(8) }
        }
        typingBtn = btn(t("⌨️ টাইপিং চ্যালেঞ্জ", "⌨️ Typing challenge"), CHIP) { typingChallenge() }
        cdBtn = btn(t("⏳ ১৫ মিনিট কুলডাউন", "⏳ 15-minute cooldown"), CHIP) { confirmCooldown() }
        cdCancelBtn = btn(t("কুলডাউন বাতিল", "Cancel cooldown"), CHIP) {
            Store.cancelCooldown(this)
            refresh()
        }
        offCard.addView(cdInfo)
        offCard.addView(typingBtn)
        offCard.addView(cdBtn)
        offCard.addView(cdCancelBtn)
        root.addView(offCard)

        // সাধারণ মোডে বন্ধ করার বাটন
        stopBtn = btn(t("⏹ টাইমার বন্ধ করো", "⏹ Stop timer"), Color.parseColor("#B91C1C")) {
            Store.stop(this)
            refresh()
        }
        stopBtn.layoutParams = LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(12) }
        root.addView(stopBtn)

        // টাইমার সেটআপ
        setupCard = card()
        setupCard.addView(tv(t("কত সময়ের জন্য?", "For how long?"), 16f, Color.WHITE, true))

        minutes = EditText(this).apply {
            hint = t("অথবা নিজে লেখো (মিনিট)", "or type minutes")
            setHintTextColor(SUB)
            setTextColor(Color.WHITE)
            inputType = InputType.TYPE_CLASS_NUMBER
            background = bg(CHIP, 10)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(10) }
        }

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(10) }
        }
        val presets = listOf(
            15 to t("১৫ মি", "15m"), 30 to t("৩০ মি", "30m"),
            60 to t("১ ঘণ্টা", "1h"), 120 to t("২ ঘণ্টা", "2h")
        )
        for ((m, label) in presets) {
            chips.addView(TextView(this).apply {
                text = label
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE)
                background = bg(CHIP, 10)
                setPadding(dp(4), dp(10), dp(4), dp(10))
                layoutParams = LinearLayout.LayoutParams(0, WC, 1f).apply { marginEnd = dp(6) }
                setOnClickListener { minutes.setText(m.toString()) }
            })
        }
        setupCard.addView(chips)
        setupCard.addView(minutes)

        strictSw = sw(t("🔒 Strict মোড (Settings ব্লক, বন্ধ করতে চ্যালেঞ্জ লাগবে)",
            "🔒 Strict mode (blocks Settings, challenge needed to stop)"))
        setupCard.addView(strictSw.apply {
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(12) }
        })
        setupCard.addView(btn(t("🔒 টাইমার শুরু করো", "🔒 Start timer"), ACCENT) { confirmStart() })
        root.addView(setupCard)

        // Shorts / Reels
        val shortsCard = card()
        shortsCard.addView(tv(t("শুধু Shorts / Reels ব্লক", "Block only Shorts / Reels"), 16f, Color.WHITE, true))
        shortsCard.addView(tv(t("অ্যাপ খোলা থাকবে, শুধু Shorts/Reels সরিয়ে দেবে",
            "The app stays usable, only Shorts/Reels get blocked"), 13f, SUB))
        swYt = sw("YouTube Shorts")
        swIg = sw("Instagram Reels")
        swFb = sw(t("Facebook ও Facebook Lite Reels", "Facebook & Facebook Lite Reels"))
        shortsCard.addView(swYt)
        shortsCard.addView(swIg)
        shortsCard.addView(swFb)
        root.addView(shortsCard)

        // অ্যাপ লিস্ট
        root.addView(tv(t("পুরো অ্যাপ ব্লক", "Block whole apps"), 16f, Color.WHITE, true))
        countText = tv("", 13f, SUB).apply {
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(8) }
        }
        root.addView(countText)

        val search = EditText(this).apply {
            hint = t("🔍 অ্যাপ খুঁজো", "🔍 Search apps")
            setHintTextColor(SUB)
            setTextColor(Color.WHITE)
            background = bg(CARD, 12)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(10) }
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { filter(s?.toString().orEmpty()) }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        root.addView(search)

        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { Triple(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .filter { it.second != packageName && it.second !in hiddenPkgs }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        for ((label, pkg, drawable) in apps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = bg(CARD, 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(MP, WC).apply { bottomMargin = dp(6) }
            }
            val icon = ImageView(this).apply {
                setImageDrawable(drawable)
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
            }
            val name = tv(label, 16f, Color.WHITE).apply {
                layoutParams = LinearLayout.LayoutParams(0, WC, 1f).apply { marginStart = dp(12) }
            }
            val cb = CheckBox(this)
            cb.setOnCheckedChangeListener { _, _ -> updateCount() }
            row.setOnClickListener { if (cb.isEnabled) cb.isChecked = !cb.isChecked }
            row.addView(icon)
            row.addView(name)
            row.addView(cb)
            root.addView(row)
            rows.add(Row(row, cb, label, pkg))
        }

        // ডিবাগ
        val dbg = card().apply {
            layoutParams = LinearLayout.LayoutParams(MP, WC).apply { topMargin = dp(16) }
        }
        dbg.addView(tv(t("🛠 ডিবাগ (Shorts/Reels ধরা না পড়লে)", "🛠 Debug (if Shorts/Reels isn't detected)"),
            14f, Color.WHITE, true))
        val dbgSw = sw(t("লগ রেকর্ড করো", "Record log")).apply {
            isChecked = Store.dbgOn(this@MainActivity)
            setOnCheckedChangeListener { _, on -> Store.setDbg(this@MainActivity, on) }
        }
        dbg.addView(dbgSw)
        dbg.addView(btn(t("লগ কপি করো", "Copy log"), CHIP) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("log", Store.log(this)))
            Toast.makeText(this, t("কপি হয়েছে", "Copied"), Toast.LENGTH_SHORT).show()
        })
        dbg.addView(btn(t("লগ মুছো", "Clear log"), CHIP) {
            Store.clearLog(this)
            Toast.makeText(this, t("মুছে গেছে", "Cleared"), Toast.LENGTH_SHORT).show()
        })
        root.addView(dbg)

        setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(root)
        })
        updateCount()
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun filter(q: String) {
        val k = q.trim().lowercase()
        rows.forEach {
            it.view.visibility = vis(k.isEmpty() || it.label.lowercase().contains(k))
        }
    }

    private fun updateCount() {
        val n = rows.count { it.cb.isChecked }
        countText.text = t("${n}টা অ্যাপ বাছাই করা হয়েছে", "$n apps selected")
    }

    private fun isServiceOn(): Boolean {
        val v = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return v.contains("$packageName/")
    }

    private fun refresh() {
        val active = Store.isActive(this)
        val strict = Store.strict(this)
        val now = System.currentTimeMillis()
        val cd = Store.cooldownEnd(this)
        val cdRunning = active && cd > now

        setupCard.visibility = vis(!active)
        permAcc.visibility = vis(!isServiceOn())
        permOvr.visibility = vis(!Settings.canDrawOverlays(this))
        offCard.visibility = vis(active && strict)
        stopBtn.visibility = vis(active && !strict)
        cdInfo.visibility = vis(cdRunning)
        cdCancelBtn.visibility = vis(cdRunning)
        typingBtn.visibility = vis(!cdRunning)
        cdBtn.visibility = vis(!cdRunning)

        statusLabel.text = when {
            active && strict -> t("🔒 Strict ব্লক চলছে, বাকি সময়", "🔒 Strict block running, time left")
            active -> t("🔒 ব্লক চলছে, বাকি সময়", "🔒 Block running, time left")
            else -> t("ব্লক বন্ধ আছে", "Blocking is off")
        }
        timerText.text = if (active) fmtHms(Store.msLeft(this)) else "--:--"
        if (cdRunning) {
            cdInfo.text = t(
                "⏳ কুলডাউন চলছে: ${fmtMs(cd - now)}। শেষ হলে ব্লক নিজে অফ হবে।",
                "⏳ Cooldown: ${fmtMs(cd - now)}. Blocking turns off when it ends."
            )
        }

        val blocked = Store.blocked(this)
        val shorts = Store.shorts(this)
        if (active) {
            swYt.isChecked = "yt" in shorts
            swIg.isChecked = "ig" in shorts
            swFb.isChecked = "fb" in shorts
        }
        swYt.isEnabled = !active
        swIg.isEnabled = !active
        swFb.isEnabled = !active
        rows.forEach {
            if (active) it.cb.isChecked = it.pkg in blocked
            it.cb.isEnabled = !active
            it.view.alpha = if (active) 0.6f else 1f
        }
    }

    private fun confirmStart() {
        val m = minutes.text.toString().toLongOrNull() ?: 0L
        val apps = rows.filter { it.cb.isChecked }.map { it.pkg }.toSet()
        val shorts = mutableSetOf<String>()
        if (swYt.isChecked) shorts.add("yt")
        if (swIg.isChecked) shorts.add("ig")
        if (swFb.isChecked) shorts.add("fb")
        val strict = strictSw.isChecked

        if (m <= 0 || (apps.isEmpty() && shorts.isEmpty())) {
            Toast.makeText(this, t("কিছু বাছাই করো আর সময় দাও", "Pick something and set the time"),
                Toast.LENGTH_SHORT).show()
            return
        }
        if (m > 1440) {
            Toast.makeText(this, t("সর্বোচ্চ ২৪ ঘণ্টা (১৪৪০ মিনিট)", "Maximum 24 hours (1440 min)"),
                Toast.LENGTH_SHORT).show()
            return
        }
        val extra = if (strict) t("Strict মোড: বন্ধ করতে চ্যালেঞ্জ লাগবে।", "Strict mode: a challenge is needed to stop.")
        else t("সাধারণ মোড: যেকোনো সময় বন্ধ করা যাবে।", "Normal mode: you can stop anytime.")
        AlertDialog.Builder(this)
            .setTitle(t("নিশ্চিত?", "Sure?"))
            .setMessage(t("${apps.size}টা অ্যাপ আর ${shorts.size}টা Shorts/Reels $m মিনিটের জন্য ব্লক হবে।\n$extra",
                "${apps.size} apps and ${shorts.size} Shorts/Reels will be blocked for $m min.\n$extra"))
            .setPositiveButton(t("শুরু করো", "Start")) { _, _ ->
                Store.start(this, apps, shorts, m, strict)
                refresh()
            }
            .setNegativeButton(t("বাতিল", "Cancel"), null)
            .show()
    }

    private fun confirmCooldown() {
        AlertDialog.Builder(this)
            .setTitle(t("১৫ মিনিট কুলডাউন", "15-minute cooldown"))
            .setMessage(t("১৫ মিনিট পরে Strict ব্লক নিজে অফ হবে। এর মধ্যে ব্লক চলতেই থাকবে। শুরু করবে?",
                "Blocking turns off after 15 minutes. It stays active until then. Start?"))
            .setPositiveButton(t("শুরু করো", "Start")) { _, _ ->
                Store.startCooldown(this)
                refresh()
            }
            .setNegativeButton(t("বাতিল", "Cancel"), null)
            .show()
    }

    private val bnWords = listOf(
        "আকাশ", "নদী", "মাঠ", "বই", "গান", "ফুল", "পাখি", "চাঁদ", "সকাল", "রাত",
        "খাতা", "কলম", "মেঘ", "বাতাস", "গাছ", "ঘর", "পথ", "আলো", "ছবি", "জল",
        "মাছ", "ভাত", "দিন", "মন", "হাত", "চোখ", "শহর", "নৌকা", "তারা", "সাগর", "পুকুর", "বাগান"
    )
    private val enWords = listOf(
        "river", "mountain", "window", "garden", "silver", "morning", "bridge", "cloud", "forest",
        "candle", "pencil", "ocean", "market", "winter", "yellow", "island", "basket", "mirror",
        "planet", "bottle", "carpet", "ladder", "pocket", "rocket", "stone", "thunder", "violin",
        "walnut", "zebra", "anchor", "button", "castle", "dragon", "engine", "feather", "guitar"
    )
    
    private fun randomText(bn: Boolean): String =
        List(25) { (if (bn) bnWords else enWords).random() }.joinToString(" ")

    private fun typingChallenge() {
        var bn = L.isBn(this)
        var target = randomText(bn)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun chip(label: String) = TextView(this).apply {
            text = label
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, WC, 1f).apply { marginEnd = dp(6) }
        }
        val chipBn = chip("বাংলা")
        val chipEn = chip("English")
        langRow.addView(chipBn)
        langRow.addView(chipEn)

        val targetView = TextView(this).apply {
            text = target
            textSize = 18f
            setTextColor(Color.parseColor("#111111"))
            setPadding(0, dp(12), 0, dp(12))
        }

        val input = EditText(this).apply {
            hint = t("এখানে হুবহু টাইপ করো", "Type it exactly here")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 3
            gravity = Gravity.TOP
            isLongClickable = false
        }
        val noMenu = object : ActionMode.Callback {
            override fun onCreateActionMode(m: ActionMode?, menu: Menu?) = false
            override fun onPrepareActionMode(m: ActionMode?, menu: Menu?) = false
            override fun onActionItemClicked(m: ActionMode?, item: MenuItem?) = false
            override fun onDestroyActionMode(m: ActionMode?) {}
        }
        input.customSelectionActionModeCallback = noMenu
        input.customInsertionActionModeCallback = noMenu
        input.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) {}
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, before: Int, count: Int) {
                if (count - before > 12) input.post { input.setText("") }
            }
        })

        fun styleChips() {
            chipBn.background = bg(if (bn) ACCENT else Color.LTGRAY, 10)
            chipBn.setTextColor(if (bn) Color.WHITE else Color.BLACK)
            chipEn.background = bg(if (!bn) ACCENT else Color.LTGRAY, 10)
            chipEn.setTextColor(if (!bn) Color.WHITE else Color.BLACK)
        }
        fun pick(isBn: Boolean) {
            bn = isBn
            target = randomText(bn)
            targetView.text = target
            input.setText("")
            styleChips()
        }
        chipBn.setOnClickListener { pick(true) }
        chipEn.setOnClickListener { pick(false) }
        styleChips()

        box.addView(langRow)
        box.addView(targetView)
        box.addView(input)

        val dlg = AlertDialog.Builder(this)
            .setTitle(t("এই লেখাটা হুবহু টাইপ করো", "Type this text exactly"))
            .setView(box)
            .setPositiveButton(t("যাচাই", "Check"), null)
            .setNegativeButton(t("বাতিল", "Cancel"), null)
            .create()
        dlg.show()
        dlg.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val typed = input.text.toString().trim().replace(Regex("\\s+"), " ")
            val ok = Normalizer.normalize(typed, Normalizer.Form.NFC) ==
                Normalizer.normalize(target, Normalizer.Form.NFC)
            if (ok) {
                Store.stop(this)
                dlg.dismiss()
                refresh()
                Toast.makeText(this, t("Strict মোড অফ হয়েছে", "Strict mode is off"), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, t("মেলেনি, আবার দেখো", "Doesn't match, check again"), Toast.LENGTH_SHORT).show()
            }
        }
    }
}
