package com.example.strictblocker

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import java.util.Locale
import java.util.TimeZone

private const val MP = ViewGroup.LayoutParams.MATCH_PARENT
private const val WC = ViewGroup.LayoutParams.WRAP_CONTENT

private val BG = Color.parseColor("#0B0B0C")
private val SURFACE = Color.parseColor("#161618")
private val LINE = Color.parseColor("#2A2A2D")
private val FG = Color.WHITE
private val SUB = Color.parseColor("#8E8E93")
private val WARN = Color.parseColor("#FF6B6B")

// ---------- ডেটা সেভ ----------
object Store {
    private fun p(c: Context) = c.getSharedPreferences("sb", Context.MODE_PRIVATE)

    fun blocked(c: Context): Set<String> =
        p(c).getStringSet("blocked", emptySet()) ?: emptySet()

    fun lastSelection(c: Context): Set<String> =
        p(c).getStringSet("sel", emptySet()) ?: emptySet()

    fun endTime(c: Context): Long = p(c).getLong("end", 0L)
    fun isActive(c: Context) = System.currentTimeMillis() < endTime(c)
    fun msLeft(c: Context): Long = (endTime(c) - System.currentTimeMillis()).coerceAtLeast(0)
    fun minutesLeft(c: Context): Long = msLeft(c) / 60000 + 1

    fun strict(c: Context) = p(c).getBoolean("strict", true)
    fun totalMinutes(c: Context) = p(c).getLong("total", 0L)

    private fun today(): Long {
        val now = System.currentTimeMillis()
        return (now + TimeZone.getDefault().getOffset(now)) / 86400000L
    }

    fun hitsToday(c: Context): Int {
        val pr = p(c)
        return if (pr.getLong("hitDay", -1L) == today()) pr.getInt("hits", 0) else 0
    }

    fun addHit(c: Context) {
        p(c).edit().putLong("hitDay", today()).putInt("hits", hitsToday(c) + 1).apply()
    }

    fun start(c: Context, pkgs: Set<String>, minutes: Long, strict: Boolean) {
        p(c).edit()
            .putStringSet("blocked", HashSet(pkgs))
            .putStringSet("sel", HashSet(pkgs))
            .putBoolean("strict", strict)
            .putLong("total", totalMinutes(c) + minutes)
            .putLong("end", System.currentTimeMillis() + minutes * 60000)
            .apply()
    }
}

// ---------- ব্লক করার সার্ভিস ----------
class BlockService : AccessibilityService() {
    private var lastHit = 0L

    // স্ট্রিক্ট মোডে এগুলোও ব্লক হবে, যাতে সার্ভিস বন্ধ/আনইনস্টল করা না যায়
    private val guarded = setOf(
        "com.android.settings",
        "com.google.android.packageinstaller",
        "com.android.packageinstaller"
    )

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName || !Store.isActive(this)) return
        val hit = pkg in Store.blocked(this) || (Store.strict(this) && pkg in guarded)
        if (!hit) return

        performGlobalAction(GLOBAL_ACTION_HOME)
        val now = System.currentTimeMillis()
        if (now - lastHit > 1500) {
            lastHit = now
            Store.addHit(this)
        }
        startActivity(
            Intent(this, BlockActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("app", labelOf(pkg))
        )
    }

    private fun labelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) {
        pkg
    }

    override fun onInterrupt() {}
}

// ---------- ব্লক স্ক্রিন ----------
class BlockActivity : Activity() {
    private lateinit var msg: TextView
    private val h = Handler(Looper.getMainLooper())
    private val close = Runnable { finish() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        msg = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 20f
            setTextColor(FG)
            setLineSpacing(0f, 1.3f)
            setBackgroundColor(BG)
            setPadding(48, 48, 48, 48)
        }
        setContentView(msg)
        render()
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        render()
    }

    private fun render() {
        val app = intent.getStringExtra("app") ?: "এই অ্যাপ"
        msg.text = "$app ব্লক করা আছে\n\nআর ${Store.minutesLeft(this)} মিনিট"
        h.removeCallbacks(close)
        h.postDelayed(close, 2500)
    }

    override fun onDestroy() {
        h.removeCallbacks(close)
        super.onDestroy()
    }
}

// ---------- মূল স্ক্রিন ----------
private class Row(val view: View, val cb: CheckBox, val label: String, val pkg: String)

class MainActivity : Activity() {
    private val rows = mutableListOf<Row>()
    private val chips = mutableListOf<Pair<Long, TextView>>()
    private val handler = Handler(Looper.getMainLooper())
    private var query = ""

    private lateinit var statusLabel: TextView
    private lateinit var timerText: TextView
    private lateinit var statsText: TextView
    private lateinit var countText: TextView
    private lateinit var permView: TextView
    private lateinit var setupBox: LinearLayout
    private lateinit var toolsRow: LinearLayout
    private lateinit var minutes: EditText
    private lateinit var strictSwitch: Switch

    private val tick = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun bg(color: Int, r: Int = 12, outline: Boolean = false) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(r).toFloat()
        if (outline) setStroke(dp(1), LINE)
    }

    private fun tv(s: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    private fun lp(w: Int = MP, h: Int = WC, top: Int = 0, bottom: Int = 0) =
        LinearLayout.LayoutParams(w, h).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
        }

    private fun textBtn(label: String, onClick: () -> Unit) = tv(label, 13f, FG).apply {
        background = bg(SURFACE, 10, true)
        setPadding(dp(14), dp(8), dp(14), dp(8))
        layoutParams = lp().apply { marginEnd = dp(8) }
        setOnClickListener { onClick() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = BG
        window.navigationBarColor = BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(28))
        }

        // হেডার
        root.addView(tv("Strict Blocker", 22f, FG, true))
        root.addView(tv("ফোকাস ধরে রাখো", 13f, SUB))

        // টাইমার
        timerText = tv("--:--:--", 52f, FG).apply {
            typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)
            layoutParams = lp(top = 28)
        }
        statusLabel = tv("", 13f, SUB)
        statsText = tv("", 12f, SUB).apply { layoutParams = lp(top = 4, bottom = 20) }
        root.addView(timerText)
        root.addView(statusLabel)
        root.addView(statsText)

        // পারমিশন
        permView = tv("Accessibility চালু নেই — চালু করতে ট্যাপ করো", 13f, WARN).apply {
            background = bg(SURFACE, 10, true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(bottom = 16)
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        root.addView(permView)

        // টাইমার সেটআপ
        setupBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = lp(bottom = 20)
        }

        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for ((m, label) in listOf(15L to "১৫ মি", 30L to "৩০ মি", 60L to "১ ঘণ্টা", 120L to "২ ঘণ্টা")) {
            val chip = TextView(this).apply {
                text = label
                textSize = 14f
                gravity = Gravity.CENTER
                setPadding(dp(4), dp(12), dp(4), dp(12))
                layoutParams = LinearLayout.LayoutParams(0, WC, 1f).apply { marginEnd = dp(6) }
                setOnClickListener { minutes.setText(m.toString()) }
            }
            chips.add(m to chip)
            chipRow.addView(chip)
        }
        setupBox.addView(chipRow)

        minutes = EditText(this).apply {
            hint = "অথবা নিজে লেখো (মিনিট)"
            setHintTextColor(SUB)
            setTextColor(FG)
            textSize = 14f
            inputType = InputType.TYPE_CLASS_NUMBER
            background = bg(SURFACE, 10, true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(top = 10)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) { updateChips() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
        setupBox.addView(minutes)
        updateChips()

        // স্ট্রিক্ট মোড
        val strictRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = lp(top = 14)
        }
        val strictText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, WC, 1f)
        }
        strictText.addView(tv("স্ট্রিক্ট মোড", 14f, FG))
        strictText.addView(tv("টাইমার চলাকালীন Settings ব্লক থাকবে", 12f, SUB))
        strictSwitch = Switch(this).apply { isChecked = Store.strict(this@MainActivity) }
        strictRow.addView(strictText)
        strictRow.addView(strictSwitch)
        setupBox.addView(strictRow)

        // স্টার্ট বাটন
        setupBox.addView(Button(this).apply {
            text = "টাইমার শুরু করো"
            setAllCaps(false)
            textSize = 15f
            setTextColor(BG)
            background = bg(FG, 12)
            layoutParams = lp(top = 14)
            setOnClickListener { confirmStart() }
        })
        root.addView(setupBox)

        // অ্যাপ লিস্ট হেডার
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = lp(bottom = 10)
        }
        head.addView(tv("অ্যাপ", 16f, FG, true).apply {
            layoutParams = LinearLayout.LayoutParams(0, WC, 1f)
        })
        countText = tv("০ বাছাই", 12f, SUB)
        head.addView(countText)
        root.addView(head)

        // টুলস
        toolsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = lp(bottom = 10)
        }
        toolsRow.addView(textBtn("সব বাছাই") { setVisibleChecked(true) })
        toolsRow.addView(textBtn("মুছো") { rows.forEach { it.cb.isChecked = false } })
        toolsRow.addView(textBtn("আগেরটা") {
            val last = Store.lastSelection(this)
            if (last.isEmpty()) toast("আগের কোনো বাছাই নেই")
            else rows.forEach { it.cb.isChecked = it.pkg in last }
        })
        root.addView(toolsRow)

        // সার্চ
        root.addView(EditText(this).apply {
            hint = "অ্যাপ খুঁজো"
            setHintTextColor(SUB)
            setTextColor(FG)
            textSize = 14f
            isSingleLine = true
            background = bg(SURFACE, 10, true)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = lp(bottom = 10)
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    query = s?.toString().orEmpty()
                    applyFilter()
                }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        })

        // অ্যাপ সারি
        val tint = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(FG, SUB)
        )
        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { Triple(it.loadLabel(pm).toString(), it.activityInfo.packageName, it.loadIcon(pm)) }
            .filter { it.second != packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        for ((label, pkg, drawable) in apps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(8), dp(4), dp(8))
                layoutParams = lp()
            }
            val icon = ImageView(this).apply {
                setImageDrawable(drawable)
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            }
            val name = tv(label, 15f, FG).apply {
                layoutParams = LinearLayout.LayoutParams(0, WC, 1f).apply { marginStart = dp(14) }
            }
            val cb = CheckBox(this).apply { buttonTintList = tint }
            cb.setOnCheckedChangeListener { _, _ -> updateCount() }
            row.setOnClickListener { if (cb.isEnabled) cb.isChecked = !cb.isChecked }
            row.addView(icon)
            row.addView(name)
            row.addView(cb)
            root.addView(row)
            rows.add(Row(row, cb, label, pkg))
        }

        setContentView(ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun vis(show: Boolean) = if (show) View.VISIBLE else View.GONE

    private fun updateChips() {
        val cur = minutes.text.toString().toLongOrNull()
        for ((m, v) in chips) {
            val on = cur == m
            v.background = if (on) bg(FG, 10) else bg(SURFACE, 10, true)
            v.setTextColor(if (on) BG else FG)
        }
    }

    private fun applyFilter() {
        val active = Store.isActive(this)
        val blocked = if (active) Store.blocked(this) else emptySet()
        val k = query.trim().lowercase()
        rows.forEach {
            val show = (!active || it.pkg in blocked) &&
                (k.isEmpty() || it.label.lowercase().contains(k))
            it.view.visibility = vis(show)
        }
    }

    private fun setVisibleChecked(v: Boolean) {
        rows.filter { it.view.visibility == View.VISIBLE }.forEach { it.cb.isChecked = v }
    }

    private fun updateCount() {
        countText.text = "${rows.count { it.cb.isChecked }} বাছাই"
    }

    private fun isServiceOn(): Boolean {
        val v = Settings.Secure.getString(
            contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        return v.contains("$packageName/")
    }

    private fun fmt(ms: Long): String {
        val s = ms / 1000
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun refresh() {
        val active = Store.isActive(this)
        setupBox.visibility = vis(!active)
        toolsRow.visibility = vis(!active)
        permView.visibility = vis(!isServiceOn())
        statusLabel.text = if (active) "ব্লক চলছে" else "ব্লক বন্ধ"
        timerText.text = if (active) fmt(Store.msLeft(this)) else "--:--:--"

        val total = Store.totalMinutes(this)
        statsText.text = "আজ ${Store.hitsToday(this)} বার আটকানো · মোট ফোকাস ${total / 60} ঘণ্টা ${total % 60} মিনিট"

        val blocked = Store.blocked(this)
        rows.forEach {
            if (active) {
                val want = it.pkg in blocked
                if (it.cb.isChecked != want) it.cb.isChecked = want
            }
            it.cb.isEnabled = !active
            it.view.alpha = if (active) 0.6f else 1f
        }
        applyFilter()
    }

    private fun confirmStart() {
        val m = minutes.text.toString().toLongOrNull() ?: 0L
        val selected = rows.filter { it.cb.isChecked }.map { it.pkg }.toSet()
        if (m <= 0 || selected.isEmpty()) {
            toast("অ্যাপ বাছাই করো আর সময় দাও")
            return
        }
        if (m > 1440) {
            toast("সর্বোচ্চ ২৪ ঘণ্টা (১৪৪০ মিনিট)")
            return
        }
        AlertDialog.Builder(this)
            .setTitle("নিশ্চিত?")
            .setMessage("${selected.size}টা অ্যাপ $m মিনিটের জন্য ব্লক হবে। শুরু হলে আর বন্ধ করা যাবে না।")
            .setPositiveButton("শুরু করো") { _, _ ->
                Store.start(this, selected, m, strictSwitch.isChecked)
                refresh()
            }
            .setNegativeButton("বাতিল", null)
            .show()
    }
}
