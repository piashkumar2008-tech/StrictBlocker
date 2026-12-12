package com.piash.focuslock

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import java.text.Normalizer

private val Bg1 = Color(0xFF060A16)
private val Bg2 = Color(0xFF101C40)
private val Green = Color(0xFF22C55E)
private val Indigo = Color(0xFF6366F1)
private val Slate = Color(0xFF94A3B8)
private val Glass = Color(0x14FFFFFF)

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

    fun isOn(c: Context) = p(c).getBoolean("on", false)
    fun setOn(c: Context, b: Boolean) {
        p(c).edit().putBoolean("on", b).apply()
    }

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

// ---------- Reels ব্লক করার সার্ভিস ----------
class BlockService : AccessibilityService() {
    private var lastScan = 0L
    private var lastLeave = 0L
    private var lastSnap = 0L
    private val lastSnapText = HashMap<String, String>()

    private fun keyFor(pkg: String): String? = when (pkg) {
        "com.google.android.youtube" -> "yt"
        "com.instagram.android" -> "ig"
        "com.facebook.katana", "com.facebook.lite" -> "fb"
        else -> null
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        if (e == null) return
        val pkg = e.packageName?.toString() ?: return
        val key = keyFor(pkg) ?: return
        if (Store.dbgOn(this)) debugSnap(pkg)
        if (!Store.isOn(this)) return
        scan(pkg, key)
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
    var on by remember { mutableStateOf(Store.isOn(ctx)) }
    var accOn by remember { mutableStateOf(accessibilityOn(ctx)) }
    var showDialog by remember { mutableStateOf(false) }
    var showAdv by remember { mutableStateOf(false) }
    var dbg by remember { mutableStateOf(Store.dbgOn(ctx)) }

    LaunchedEffect(Unit) {
        while (true) {
            accOn = accessibilityOn(ctx)
            on = Store.isOn(ctx)
            delay(1000)
        }
    }

    fun t(b: String, e: String) = if (bn) b else e

    MaterialTheme(colorScheme = darkColorScheme(primary = Indigo)) {
        Box(
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Bg1, Bg2)))
        ) {
            Column(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .padding(horizontal = 24.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                // হেডার
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Strict Blocker", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                    Box(
                        Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Glass)
                            .clickable {
                                bn = !bn
                                L.set(ctx, if (bn) "bn" else "en")
                            }
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                    ) {
                        Text(if (bn) "EN" else "বাংলা", color = Color.White, fontSize = 14.sp)
                    }
                }

                // পারমিশন
                if (!accOn) {
                    Spacer(Modifier.height(20.dp))
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Color(0x33F59E0B))
                            .padding(16.dp)
                    ) {
                        Text(
                            t("⚠️ ব্লক কাজ করার জন্য Accessibility চালু করতে হবে।",
                                "⚠️ Accessibility must be on for blocking to work."),
                            color = Color.White, fontSize = 14.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            t("খুলতে না দিলে: অ্যাপ ইনফো → ⋮ → Restricted settings অনুমতি দাও।",
                                "If it won't open: App info → ⋮ → Allow restricted settings."),
                            color = Slate, fontSize = 12.sp
                        )
                        Spacer(Modifier.height(10.dp))
                        Button(onClick = {
                            ctx.startActivity(
                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            )
                        }) { Text(t("চালু করো", "Turn on")) }
                    }
                }

                Spacer(Modifier.height(36.dp))

                PowerButton(on = on) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    if (on) {
                        showDialog = true
                    } else if (!accOn) {
                        ctx.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    } else {
                        Store.setOn(ctx, true)
                        on = true
                    }
                }

                Spacer(Modifier.height(24.dp))

                Crossfade(targetState = on, label = "status") { isOn ->
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            if (isOn) t("Reels ব্লক চালু", "Reels block is ON")
                            else t("Reels ব্লক বন্ধ", "Reels block is OFF"),
                            color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            if (isOn) t("বন্ধ করতে টাইপিং চ্যালেঞ্জ লাগবে 🔒", "Turning off needs a typing challenge 🔒")
                            else t("চালু করতে বাটনে চাপো", "Tap the button to turn on"),
                            color = Slate, fontSize = 14.sp, textAlign = TextAlign.Center
                        )
                    }
                }

                Spacer(Modifier.height(32.dp))

                AppRow("YouTube Shorts", t("সব Shorts আটকানো", "All Shorts blocked"), on)
                Spacer(Modifier.height(10.dp))
                AppRow("Instagram Reels", t("ট্যাব, ফিড, DM সব জায়গায়", "Tab, feed, DMs, everywhere"), on)
                Spacer(Modifier.height(10.dp))
                AppRow("Facebook Reels", t("Facebook ও Facebook Lite", "Facebook & Facebook Lite"), on)

                Spacer(Modifier.height(16.dp))
                Text(
                    t("গ্যালারির ছবি-ভিডিও আর অন্য অ্যাপ অক্ষত থাকে।",
                        "Your gallery photos/videos and other apps stay untouched."),
                    color = Slate, fontSize = 12.sp, textAlign = TextAlign.Center
                )

                Spacer(Modifier.height(12.dp))
                TextButton(onClick = { showAdv = !showAdv }) {
                    Text(if (showAdv) "Advanced ▴" else "Advanced ▾", color = Slate)
                }
                if (showAdv) {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .background(Glass)
                            .padding(16.dp)
                    ) {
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
                                Toast.makeText(ctx, t("কপি হয়েছে", "Copied"), Toast.LENGTH_SHORT).show()
                            }) { Text(t("লগ কপি", "Copy log")) }
                            TextButton(onClick = {
                                Store.clearLog(ctx)
                                Toast.makeText(ctx, t("মুছে গেছে", "Cleared"), Toast.LENGTH_SHORT).show()
                            }) { Text(t("লগ মুছো", "Clear log")) }
                        }
                    }
                }
                Spacer(Modifier.height(32.dp))
            }
        }

        if (showDialog) {
            ChallengeDialog(
                bnInit = bn,
                onDismiss = { showDialog = false },
                onSuccess = {
                    Store.setOn(ctx, false)
                    on = false
                    showDialog = false
                    Toast.makeText(ctx, t("Reels ব্লক বন্ধ হয়েছে", "Reels block is off"), Toast.LENGTH_SHORT).show()
                }
            )
        }
    }
}

@Composable
fun PowerButton(on: Boolean, onClick: () -> Unit) {
    val inf = rememberInfiniteTransition(label = "pulse")
    val pulse by inf.animateFloat(
        0f, 1f,
        infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
        label = "p"
    )
    val color by animateColorAsState(if (on) Green else Indigo, tween(500), label = "c")
    val lift by animateFloatAsState(if (on) 0f else 1f, tween(450), label = "lift")
    val source = remember { MutableInteractionSource() }
    val pressed by source.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed) 0.94f else 1f, spring(), label = "s")

    Box(
        Modifier
            .size(260.dp)
            .scale(scale)
            .clickable(interactionSource = source, indication = null, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val base = size.minDimension / 2f
            if (on) {
                drawCircle(
                    color.copy(alpha = 0.30f * (1f - pulse)),
                    radius = base * (0.62f + 0.38f * pulse),
                    center = c
                )
            }
            drawCircle(color.copy(alpha = 0.10f), radius = base * 0.84f, center = c)
            val r = base * 0.62f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(color, color.copy(alpha = 0.55f)), center = c, radius = r
                ),
                radius = r,
                center = c
            )
            // তালা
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
            drawCircle(color, radius = w * 0.07f, center = Offset(c.x, topY + h * 0.40f))
            drawRoundRect(
                color,
                topLeft = Offset(c.x - w * 0.025f, topY + h * 0.40f),
                size = Size(w * 0.05f, h * 0.22f),
                cornerRadius = CornerRadius(w * 0.025f)
            )
        }
    }
}

@Composable
fun AppRow(name: String, sub: String, active: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Glass)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(50))
                .background(if (active) Green else Slate.copy(alpha = 0.5f))
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(name, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Slate, fontSize = 12.sp)
        }
        Text(
            if (active) "ON" else "OFF",
            color = if (active) Green else Slate,
            fontSize = 12.sp, fontWeight = FontWeight.Bold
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
                        .background(Glass)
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
