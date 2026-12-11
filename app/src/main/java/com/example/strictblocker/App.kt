package com.example.strictblocker

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import android.widget.*

// ---------- ডেটা সেভ ----------
object Store {
    private fun p(c: Context) = c.getSharedPreferences("sb", Context.MODE_PRIVATE)

    fun blocked(c: Context): Set<String> =
        p(c).getStringSet("blocked", emptySet()) ?: emptySet()

    fun endTime(c: Context): Long = p(c).getLong("end", 0L)

    fun isActive(c: Context) = System.currentTimeMillis() < endTime(c)

    fun minutesLeft(c: Context): Long =
        ((endTime(c) - System.currentTimeMillis()) / 60000 + 1).coerceAtLeast(0)

    fun start(c: Context, pkgs: Set<String>, minutes: Long) {
        p(c).edit()
            .putStringSet("blocked", HashSet(pkgs))
            .putLong("end", System.currentTimeMillis() + minutes * 60000)
            .apply()
    }
}

// ---------- ব্লক করার সার্ভিস ----------
class BlockService : AccessibilityService() {
    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = e.packageName?.toString() ?: return
        if (pkg == packageName) return
        if (!Store.isActive(this)) return
        if (pkg in Store.blocked(this)) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            startActivity(
                Intent(this, BlockActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    override fun onInterrupt() {}
}

// ---------- ব্লক স্ক্রিন ----------
class BlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val t = TextView(this).apply {
            text = "🚫 ব্লকড!\nআর ${Store.minutesLeft(this@BlockActivity)} মিনিট বাকি"
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.parseColor("#B71C1C"))
        }
        setContentView(t)
        t.postDelayed({ finish() }, 2500)
    }
}

// ---------- মূল স্ক্রিন ----------
class MainActivity : Activity() {
    private val checks = mutableListOf<Pair<CheckBox, String>>()
    private lateinit var status: TextView
    private lateinit var minutes: EditText
    private lateinit var startBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        status = TextView(this).apply { textSize = 18f }
        val permBtn = Button(this).apply {
            text = "১. Accessibility চালু করো"
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        minutes = EditText(this).apply {
            hint = "কত মিনিটের জন্য ব্লক?"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        startBtn = Button(this).apply {
            text = "২. টাইমার শুরু করো"
            setOnClickListener { startTimer() }
        }

        root.addView(status)
        root.addView(permBtn)
        root.addView(minutes)
        root.addView(startBtn)

        val pm = packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
            .map { it.loadLabel(pm).toString() to it.activityInfo.packageName }
            .filter { it.second != packageName }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        for ((label, pkg) in apps) {
            val cb = CheckBox(this).apply { text = label }
            checks.add(cb to pkg)
            root.addView(cb)
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val active = Store.isActive(this)
        status.text = if (active) "🔒 টাইমার চলছে: ${Store.minutesLeft(this)} মিনিট বাকি"
        else "টাইমার বন্ধ আছে"
        startBtn.isEnabled = !active
        minutes.isEnabled = !active
        checks.forEach { it.first.isEnabled = !active }
    }

    private fun startTimer() {
        val m = minutes.text.toString().toLongOrNull() ?: 0L
        val selected = checks.filter { it.first.isChecked }.map { it.second }.toSet()
        if (m <= 0 || selected.isEmpty()) {
            Toast.makeText(this, "অ্যাপ বাছাই করো আর মিনিট দাও", Toast.LENGTH_SHORT).show()
            return
        }
        Store.start(this, selected, m)
        refresh()
    }
}
