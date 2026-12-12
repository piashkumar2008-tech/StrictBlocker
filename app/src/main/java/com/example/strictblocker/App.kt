package com.piash.focuslock

import android.accessibilityservice.AccessibilityService
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.Normalizer
import java.util.Locale

private val Bg1 = Color(0xFF060A16)
private val Bg2 = Color(0xFF101C40)
private val Green = Color(0xFF22C55E)
private val Indigo = Color(0xFF6366F1)
private val Violet = Color(0xFF8B5CF6)
private val Red = Color(0xFFEF4444)
private val Slate = Color(0xFF94A3B8)
private val GlassC = Color(0x14FFFFFF)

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

    fun reels(c: Context) = p(c).getBoolean("reels", false)
    fun strict(c: Context) = p(c).getBoolean("strict", false)
    fun endTime(c: Context): Long = p(c).getLong("end", 0L)
    fun total(c: Context): Long = p(c).getLong("total", 0L)
    fun cooldownEnd(c: Context): Long = p(c).getLong("cd", 0L)

    fun isActive(c: Context, now: Long = System.currentTimeMillis()): Boolean {
        val cd = cooldownEnd(c)
        if (cd > 0 && now >= cd) return false
        return now < endTime(c)
    }

    fun msLeft(c: Context, now: Long = System.currentTimeMillis()): Long =
        if (isActive(c, now)) (endTime(c) - now).coerceAtLeast(0) else 0L

    fun minutesLeft(c: Context): Long = msLeft(c) / 60000 + 1

    fun start(c: Context, apps: Set<String>, reels: Boolean, minutes: Long, strict: Boolean) {
        val now = System.currentTimeMillis()
        p(c).edit()
            .putStringSet("blocked", HashSet(apps))
            .putBoolean("reels", reels)
            .putBoolean("strict", strict)
            .putLong("end", now + minutes * 60000)
            .putLong("total", minutes * 60000)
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
        p(c).edit().putString("dbg", (s + "\n\n" + log(c)).take(20000)).apply()
    }

    fun clearLog(c: Context) {
        p(c).edit().putString("dbg", "").apply()
    }
}

fun accessibilityOn(c: Context): Boolean {
    val v = Settings.Secure.getString(
        c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    return v.contains("${c.packageName}/")
}

// ---------- ব্লক করার সার্ভিস ----------
class BlockService : AccessibilityService() {
    private var lastBlock = 0L
    private var lastScan = 0L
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
        if (key != null && Store.reels(this)) scan(pkg, key)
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

    private fun scan(pkg: String, key: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastScan < 350) return
        lastScan = now
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return
        if (inReels(root, key)) leave(root, pkg, key)
    }

    private fun leave(root: AccessibilityNodeInfo, pkg: String, key: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastLeave < 1200) return
        val repeat = now - lastLeave < 4000
        lastLeave = now
        Toast.makeText(
            this,
            L.t(this, "🚫 Reels ব্লকড", "🚫 Reels blocked"),
            Toast.LENGTH_SHORT
        ).show()
        if (repeat) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            return
        }
        if (key == "ig" && clickById(root, pkg, "feed_tab")) return
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    private fun clickById(root: AccessibilityNodeInfo, pkg: String, id: String): Boolean {
        val list = root.findAccessibilityNodeInfosByViewId("$pkg:id/$id") ?: return false
        for (n in list) {
            var cur: AccessibilityNodeInfo? = n
            var depth = 0
            while (cur != null && depth < 5) {
                if (cur.isClickable && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
                cur = cur.parent
                depth++
            }
        }
        return false
    }

    private fun walk(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Boolean): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        var count = 0
        while (stack.isNotEmpty() && count < 700) {
            val n = stack.removeLast()
            count++
            if (visit(n)) return true
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { stack.addLast(it) }
            }
        }
        return false
    }

    private fun inReels(root: AccessibilityNodeInfo, key: String): Boolean {
        val ids = when (key) {
            "yt" -> listOf("reel_recycler", "reel_player_page_container", "reel_watch_player",
                "shorts_player", "shorts_container")
            "ig" -> listOf("clips_ufi_component", "clips_media_component", "clips_viewer_video_layout",
                "clips_video_container", "clips_author_info_component")
            else -> listOf("reels_viewer", "reel_viewer", "fbreels", "reels_ufi", "reel_player")
        }
        return walk(root) { n ->
            val id = n.viewIdResourceName ?: ""
            val label = (n.contentDescription ?: n.text)?.toString()?.trim()?.lowercase() ?: ""
            (id.isNotEmpty() && ids.any { id.contains(it) }) ||
                (key != "ig" && n.isSelected &&
                    (label.startsWith("shorts") || label.startsWith("reels") ||
                        label.startsWith("রিলস") || label.startsWith("শর্টস")))
        }
    }

    // ডিবাগ: স্ক্রিনের তথ্য লগে রাখে, যাতে ডিটেকশন ঠিক করা যায়
    private fun debugSnap(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastSnap < 1500) return
        lastSnap = now
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != pkg) return
        val ids = linkedSetOf<String>()
        val sel = linkedSetOf<String>()
        val txt = linkedSetOf<String>()
        val cls = linkedSetOf<String>()
        walk(root) { n ->
            n.viewIdResourceName?.substringAfter(":id/")?.let { if (ids.size < 120) ids.add(it) }
            n.className?.toString()?.substringAfterLast('.')?.let { if (cls.size < 15) cls.add(it) }
            val l = (n.contentDescription ?: n.text)?.toString()
            if (!l.isNullOrBlank()) {
                if (n.isSelected) sel.add(l.take(30))
                if (txt.size < 40) txt.add(l.take(30))
            }
            false
        }
        val text = "[$pkg]\nselected: ${sel.joinToString(" | ")}\nids: ${ids.joinToString(",")}" +
            "\ntexts: ${txt.joinToString(" | ")}\nclasses: ${cls.joinToString(",")}"
        if (lastSnapText[pkg] != text) {
            lastSnapText[pkg] = text
            Store.addLog(this, text)
        }
    }

    override fun onInterrupt() {}
}

// ---------- ব্লক স্ক্রিন (রিমাইন্ডার) ----------
class BlockActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val red = android.graphics.Color.parseColor("#7F1D1D")
        window.statusBarColor = red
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
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(android.graphics.Color.WHITE)
            setBackgroundColor(red)
        }
        setContentView(t)
        t.postDelayed({ finish() }, 2500)
    }
}

// ---------- অ্যাপ লিস্ট ----------
class AppInfo(val label: String, val pkg: String, val icon: ImageBitmap?)

private val hiddenPkgs = setOf(
    "com.android.dialer", "com.google.android.dialer", "com.android.phone",
    "com.android.server.telecom", "com.samsung.android.dialer", "com.android.mms",
    "com.google.android.apps.messaging", "com.samsung.android.messaging",
    "com.android.settings", "com.android.emergency"
)

fun loadApps(ctx: Context): List<AppInfo> {
    val pm = ctx.packageManager
    val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(launcher, 0)
        .map { ri ->
            val icon = try {
                ri.loadIcon(pm).toBitmap(96, 96).asImageBitmap()
            } catch (e: Exception) {
                null
            }
            AppInfo(ri.loadLabel(pm).toString(), ri.activityInfo.packageName, icon)
        }
        .filter { it.pkg != ctx.packageName && it.pkg !in hiddenPkgs }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

// ---------- টাইপিং চ্যালেঞ্জের লেখা ----------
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

private fun fmtHms(ms: Long): String {
    val s = ms / 1000
    return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
}

private fun fmtMs(ms: Long): String {
    val s = ms / 1000
    return String.format(Locale.US, "%02d:%02d", s / 60, s % 60)
}

// ---------- UI ----------
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        )
        setContent { AppScreen() }
    }
}

@Composable
fun AppScreen() {
    val ctx = LocalContext.current
    val haptic = LocalHapticFeedback.current
    var bn by remember { mutableStateOf(L.isBn(ctx)) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var accOn by remember { mutableStateOf(accessibilityOn(ctx)) }
    var ovrOn by remember { mutableStateOf(Settings.canDrawOverlays(ctx)) }
    var minutesText by remember { mutableStateOf("") }
    var strictSel by remember { mutableStateOf(false) }
    var reelsSel by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var query by remember { mutableStateOf("") }
    var dlg by remember { mutableStateOf("") }
    var showAdv by remember { mutableStateOf(false) }
    var dbg by remember { mutableStateOf(Store.dbgOn(ctx)) }

    val apps by produceState(initialValue = emptyList<AppInfo>()) {
        value = withContext(Dispatchers.Default) { loadApps(ctx) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            accOn = accessibilityOn(ctx)
            ovrOn = Settings.canDrawOverlays(ctx)
            delay(1000)
        }
    }

    fun t(b: String, e: String) = if (bn) b else e
    fun toast(s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    val active = Store.isActive(ctx, now)
    val strict = Store.strict(ctx)
    val msLeft = Store.msLeft(ctx, now)
    val total = Store.total(ctx)
    val cd = Store.cooldownEnd(ctx)
    val cdRunning = active && cd > now
    val blockedNow = Store.blocked(ctx)
    val mins = minutesText.toLongOrNull() ?: 0L

    fun tryStart() {
        if (mins <= 0L || (selected.isEmpty() && !reelsSel)) {
            toast(t("অ্যাপ বা Reels বাছাই করো আর সময় দাও", "Pick apps or Reels and set the time"))
        } else if (mins > 1440L) {
            toast(t("সর্বোচ্চ ২৪ ঘণ্টা (১৪৪০ মিনিট)", "Maximum 24 hours (1440 min)"))
        } else {
            dlg = "start"
        }
    }

    MaterialTheme(colorScheme = darkColorScheme(primary = Indigo)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Bg1, Bg2)))
        ) {
            val filtered = apps.filter { query.isBlank() || it.label.contains(query, ignoreCase = true) }

            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding(),
                contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // হেডার
                item {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Strict Blocker", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(GlassC)
                                .clickable {
                                    bn = !bn
                                    L.set(ctx, if (bn) "bn" else "en")
                                }
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(if (bn) "EN" else "বাংলা", color = Color.White, fontSize = 14.sp)
                        }
                    }
                }

                if (!accOn) {
                    item {
                        PermCard(
                            t("⚠️ ব্লক কাজ করার জন্য Accessibility চালু করতে হবে।",
                                "⚠️ Accessibility must be on for blocking to work."),
                            t("না খুললে: অ্যাপ ইনফো → ⋮ → Restricted settings অনুমতি দাও।",
                                "If it won't open: App info → ⋮ → Allow restricted settings."),
                            t("Accessibility চালু করো", "Turn on Accessibility"),
                            Color(0x33F59E0B)
                        ) {
                            ctx.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }
                if (!ovrOn) {
                    item {
                        PermCard(
                            t("⚠️ ব্লক স্ক্রিন দেখাতে \"অন্য অ্যাপের উপরে দেখানো\" পারমিশন দরকার।",
                                "⚠️ \"Display over other apps\" is needed for the block screen."),
                            "",
                            t("পারমিশন দাও", "Grant permission"),
                            Color(0x33F59E0B)
                        ) {
                            ctx.startActivity(
                                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}"))
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }
                    }
                }

                // হিরো
                item {
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                        Hero(
                            active = active,
                            progress = if (total > 0) (msLeft.toFloat() / total).coerceIn(0f, 1f) else 0f,
                            timeText = fmtHms(msLeft),
                            caption = if (strict) t("🔒 Strict • বাকি", "🔒 Strict • left") else t("বাকি সময়", "time left")
                        )
                    }
                }

                if (active) {
                    item {
                        val names = apps.filter { it.pkg in blockedNow }.map { it.label }
                        val sb = StringBuilder()
                        if (names.isNotEmpty()) {
                            sb.append(names.take(4).joinToString(", "))
                            if (names.size > 4) sb.append(" +${names.size - 4}")
                        }
                        if (Store.reels(ctx)) {
                            if (sb.isNotEmpty()) sb.append(" • ")
                            sb.append("Reels/Shorts")
                        }
                        GlassCard {
                            Text(t("ব্লক চলছে", "Blocking now"), color = Slate, fontSize = 13.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(sb.toString(), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    item {
                        if (strict) {
                            GlassCard {
                                Text(
                                    t("Strict মোড অফ করতে চাও? (শুধু জরুরি অবস্থায়)", "Turn off Strict mode? (emergencies only)"),
                                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(12.dp))
                                if (cdRunning) {
                                    Text(
                                        t("⏳ কুলডাউন চলছে: ${fmtMs(cd - now)}। শেষ হলে ব্লক নিজে অফ হবে।",
                                            "⏳ Cooldown: ${fmtMs(cd - now)}. Blocking ends when it finishes."),
                                        color = Slate, fontSize = 14.sp
                                    )
                                    Spacer(Modifier.height(12.dp))
                                    ActionButton(t("কুলডাউন বাতিল", "Cancel cooldown"), Color(0x33FFFFFF)) {
                                        Store.cancelCooldown(ctx)
                                    }
                                } else {
                                    ActionButton(t("⌨️ টাইপিং চ্যালেঞ্জ", "⌨️ Typing challenge"), Color(0x33FFFFFF)) {
                                        dlg = "typing"
                                    }
                                    Spacer(Modifier.height(10.dp))
                                    ActionButton(t("⏳ ১৫ মিনিট কুলডাউন", "⏳ 15-minute cooldown"), Color(0x33FFFFFF)) {
                                        dlg = "cooldown"
                                    }
                                }
                            }
                        } else {
                            ActionButton(t("⏹ টাইমার বন্ধ করো", "⏹ Stop timer"), Red) {
                                Store.stop(ctx)
                            }
                        }
                    }
                } else {
                    // টাইমার সেটআপ
                    item {
                        GlassCard {
                            Text(t("কত সময়ের জন্য?", "For how long?"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(15 to t("১৫ মি", "15m"), 30 to t("৩০ মি", "30m"),
                                    60 to t("১ ঘণ্টা", "1h"), 120 to t("২ ঘণ্টা", "2h")).forEach { (m, label) ->
                                    Pill(label, minutesText == m.toString()) { minutesText = m.toString() }
                                }
                            }
                            Spacer(Modifier.height(12.dp))
                            OutlinedTextField(
                                value = minutesText,
                                onValueChange = { v -> minutesText = v.filter { it.isDigit() }.take(4) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                placeholder = { Text(t("অথবা নিজে লেখো (মিনিট)", "or type minutes")) }
                            )
                            Spacer(Modifier.height(8.dp))
                            ToggleRow(
                                t("🔒 Strict মোড", "🔒 Strict mode"),
                                t("Settings ব্লক, বন্ধ করতে চ্যালেঞ্জ লাগবে", "Blocks Settings, challenge needed to stop"),
                                strictSel
                            ) { strictSel = it }
                            ToggleRow(
                                t("🎬 Reels / Shorts ব্লক", "🎬 Block Reels / Shorts"),
                                t("YouTube, Instagram, Facebook ও Lite", "YouTube, Instagram, Facebook & Lite"),
                                reelsSel
                            ) { reelsSel = it }
                            Spacer(Modifier.height(12.dp))
                            GradientButton(t("🔒 টাইমার শুরু করো", "🔒 Start timer"), true) { tryStart() }
                        }
                    }

                    // অ্যাপ লিস্ট
                    item {
                        Column {
                            Text(t("ব্লক করার অ্যাপ", "Apps to block"), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                t("${selected.size}টা বাছাই করা হয়েছে", "${selected.size} selected"),
                                color = Slate, fontSize = 13.sp
                            )
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                placeholder = { Text(t("🔍 অ্যাপ খুঁজো", "🔍 Search apps")) }
                            )
                        }
                    }
                    items(filtered, key = { it.pkg }) { app ->
                        val isSel = app.pkg in selected
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp))
                                .background(if (isSel) Color(0x226366F1) else GlassC)
                                .clickable {
                                    selected = if (isSel) selected - app.pkg else selected + app.pkg
                                }
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (app.icon != null) {
                                Image(bitmap = app.icon, contentDescription = null, modifier = Modifier.size(40.dp))
                            } else {
                                Spacer(Modifier.size(40.dp))
                            }
                            Spacer(Modifier.width(14.dp))
                            Text(app.label, color = Color.White, fontSize = 16.sp, modifier = Modifier.weight(1f))
                            Checkbox(
                                checked = isSel,
                                onCheckedChange = null,
                                colors = CheckboxDefaults.colors(checkedColor = Green)
                            )
                        }
                    }
                }

                // Advanced
                item {
                    Column {
                        TextButton(onClick = { showAdv = !showAdv }) {
                            Text(if (showAdv) "Advanced ▴" else "Advanced ▾", color = Slate)
                        }
                        if (showAdv) {
                            GlassCard {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        t("ডিবাগ লগ রেকর্ড করো", "Record debug log"),
                                        color = Color.White, modifier = Modifier.weight(1f)
                                    )
                                    Switch(checked = dbg, onCheckedChange = {
                                        dbg = it
                                        Store.setDbg(ctx, it)
                                    })
                                }
                                Row {
                                    TextButton(onClick = {
                                        val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                        cm.setPrimaryClip(ClipData.newPlainText("log", Store.log(ctx)))
                                        toast(t("কপি হয়েছে", "Copied"))
                                    }) { Text(t("লগ কপি", "Copy log")) }
                                    TextButton(onClick = {
                                        Store.clearLog(ctx)
                                        toast(t("মুছে গেছে", "Cleared"))
                                    }) { Text(t("লগ মুছো", "Clear log")) }
                                }
                            }
                        }
                        Spacer(Modifier.height(24.dp))
                    }
                }
            }
        }

        when (dlg) {
            "start" -> ConfirmDialog(
                title = t("নিশ্চিত?", "Sure?"),
                message = t(
                    "${selected.size}টা অ্যাপ" + (if (reelsSel) " আর Reels/Shorts" else "") +
                        " $mins মিনিটের জন্য ব্লক হবে।\n" +
                        (if (strictSel) "Strict মোড: বন্ধ করতে চ্যালেঞ্জ লাগবে।" else "সাধারণ মোড: যেকোনো সময় বন্ধ করা যাবে।"),
                    "${selected.size} apps" + (if (reelsSel) " and Reels/Shorts" else "") +
                        " will be blocked for $mins min.\n" +
                        (if (strictSel) "Strict mode: a challenge is needed to stop." else "Normal mode: you can stop anytime.")
                ),
                yes = t("শুরু করো", "Start"),
                no = t("বাতিল", "Cancel"),
                onYes = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    Store.start(ctx, selected, reelsSel, mins, strictSel)
                    dlg = ""
                },
                onNo = { dlg = "" }
            )
            "cooldown" -> ConfirmDialog(
                title = t("১৫ মিনিট কুলডাউন", "15-minute cooldown"),
                message = t("১৫ মিনিট পরে Strict ব্লক নিজে অফ হবে। এর মধ্যে ব্লক চলতেই থাকবে। শুরু করবে?",
                    "Blocking turns off after 15 minutes and stays active until then. Start?"),
                yes = t("শুরু করো", "Start"),
                no = t("বাতিল", "Cancel"),
                onYes = {
                    Store.startCooldown(ctx)
                    dlg = ""
                },
                onNo = { dlg = "" }
            )
            "typing" -> ChallengeDialog(
                bnInit = bn,
                onDismiss = { dlg = "" },
                onSuccess = {
                    Store.stop(ctx)
                    dlg = ""
                    toast(t("Strict মোড অফ হয়েছে", "Strict mode is off"))
                }
            )
        }
    }
}

// ---------- ছোট UI অংশ ----------
@Composable
fun GlassCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(GlassC)
            .padding(16.dp),
        content = content
    )
}

@Composable
fun PermCard(text: String, hint: String, button: String, bg: Color, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(bg)
            .padding(16.dp)
    ) {
        Text(text, color = Color.White, fontSize = 14.sp)
        if (hint.isNotEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(hint, color = Slate, fontSize = 12.sp)
        }
        Spacer(Modifier.height(12.dp))
        GradientButton(button, true, onClick = onClick)
    }
}

@Composable
fun GradientButton(text: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(54.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Brush.horizontalGradient(listOf(Indigo, Violet)))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun ActionButton(text: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(50.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(color)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
fun ToggleRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Slate, fontSize = 12.sp)
        }
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Green)
        )
    }
}

@Composable
fun Pill(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Indigo else Color(0x33FFFFFF))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(text, color = Color.White, fontSize = 14.sp)
    }
}

private fun DrawScope.drawLock(c: Offset, r: Float, lift: Float, hole: Color) {
    val w = r * 0.86f
    val h = r * 0.70f
    val topY = c.y - h * 0.08f
    drawRoundRect(
        Color.White,
        topLeft = Offset(c.x - w / 2f, topY),
        size = Size(w, h),
        cornerRadius = CornerRadius(w * 0.16f)
    )
    val sr = w * 0.28f
    val arcY = topY - r * 0.26f
    val open = lift * r * 0.22f
    val p = Path().apply {
        moveTo(c.x - sr, topY)
        lineTo(c.x - sr, arcY)
        arcTo(Rect(c.x - sr, arcY - sr, c.x + sr, arcY + sr), 180f, 180f, false)
        lineTo(c.x + sr, topY - open)
    }
    drawPath(
        p, Color.White,
        style = Stroke(width = r * 0.12f, cap = StrokeCap.Round, join = StrokeJoin.Round)
    )
    drawCircle(hole, radius = w * 0.07f, center = Offset(c.x, topY + h * 0.40f))
    drawRoundRect(
        hole,
        topLeft = Offset(c.x - w * 0.025f, topY + h * 0.40f),
        size = Size(w * 0.05f, h * 0.22f),
        cornerRadius = CornerRadius(w * 0.025f)
    )
}

@Composable
fun Hero(active: Boolean, progress: Float, timeText: String, caption: String) {
    val inf = rememberInfiniteTransition(label = "pulse")
    val pulse by inf.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Restart),
        label = "p"
    )
    val color by animateColorAsState(if (active) Green else Indigo, tween(500), label = "c")
    val prog by animateFloatAsState(progress, tween(900), label = "prog")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.97f else 1f, spring(), label = "s")

    Box(
        Modifier
            .size(250.dp)
            .scale(scale)
            .clickable(interactionSource = source, indication = null, onClick = {}),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val base = size.minDimension / 2f
            if (active) {
                drawCircle(
                    color.copy(alpha = 0.22f * (1f - pulse)),
                    radius = base * (0.70f + 0.30f * pulse),
                    center = c
                )
                val stroke = base * 0.10f
                val d = base * 2f - stroke * 2f - base * 0.16f
                val tl = Offset(c.x - d / 2f, c.y - d / 2f)
                drawArc(
                    Color(0x22FFFFFF), -90f, 360f, false,
                    topLeft = tl, size = Size(d, d),
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                drawArc(
                    color, -90f, 360f * prog, false,
                    topLeft = tl, size = Size(d, d),
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
            } else {
                drawCircle(color.copy(alpha = 0.10f), radius = base * 0.92f, center = c)
                val r = base * 0.62f
                drawCircle(
                    brush = Brush.radialGradient(
                        listOf(color, color.copy(alpha = 0.55f)), center = c, radius = r
                    ),
                    radius = r,
                    center = c
                )
                drawLock(c, r, 1f, color)
            }
        }
        if (active) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(timeText, color = Color.White, fontSize = 36.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(caption, color = Slate, fontSize = 13.sp, textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
fun ConfirmDialog(
    title: String, message: String, yes: String, no: String,
    onYes: () -> Unit, onNo: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onYes) { Text(yes) } },
        dismissButton = { TextButton(onClick = onNo) { Text(no) } }
    )
}

@Composable
fun ChallengeDialog(bnInit: Boolean, onDismiss: () -> Unit, onSuccess: () -> Unit) {
    var bn by remember { mutableStateOf(bnInit) }
    var target by remember { mutableStateOf(randomText(bnInit)) }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }

    fun t(b: String, e: String) = if (bn) b else e

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("এই লেখাটা হুবহু টাইপ করো", "Type this text exactly")) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill("বাংলা", bn) {
                        bn = true
                        target = randomText(true)
                        typed = ""
                        error = false
                    }
                    Pill("English", !bn) {
                        bn = false
                        target = randomText(false)
                        typed = ""
                        error = false
                    }
                }
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(GlassC)
                        .padding(12.dp)
                ) {
                    Text(target, color = Color.White, fontSize = 17.sp, lineHeight = 26.sp)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { v ->
                        if (v.length - typed.length > 12) {
                            typed = ""
                        } else {
                            typed = v
                            error = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 3,
                    isError = error,
                    placeholder = { Text(t("এখানে টাইপ করো", "Type here")) }
                )
                if (error) {
                    Spacer(Modifier.height(6.dp))
                    Text(t("মেলেনি, আবার দেখো", "Doesn't match, check again"), color = Color(0xFFF87171), fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val clean = typed.trim().replace(Regex("\\s+"), " ")
                val ok = Normalizer.normalize(clean, Normalizer.Form.NFC) ==
                    Normalizer.normalize(target, Normalizer.Form.NFC)
                if (ok) onSuccess() else error = true
            }) { Text(t("যাচাই", "Check")) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(t("বাতিল", "Cancel")) }
        }
    )
}
