#!/usr/bin/env python3
"""Strict মোড অফ: টাইপিং চ্যালেঞ্জ বাদ, Authenticator (TOTP) কোড + ১ ঘণ্টা কুলডাউন।
update.zip / patch.zip খোলার পরে, বিল্ডের আগে চালাতে হবে।"""
import pathlib, re, sys

DIR = pathlib.Path("app/src/main/java/com/piash/focuslock")
APP = DIR / "App.kt"

TOTP_KT = r'''package com.piash.focuslock

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.sp
import java.security.SecureRandom
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object Totp {
    private const val ABC = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private fun p(c: Context) = c.getSharedPreferences("sb", Context.MODE_PRIVATE)

    fun secret(c: Context): String = p(c).getString("totp", "") ?: ""
    fun ready(c: Context) = secret(c).isNotEmpty()
    fun save(c: Context, s: String) {
        p(c).edit().putString("totp", s).putInt("totpFail", 0).putLong("totpLock", 0L).apply()
    }

    fun newSecret(): String {
        val r = SecureRandom()
        return String(CharArray(32) { ABC[r.nextInt(32)] })
    }

    private fun decode(s: String): ByteArray {
        val out = ArrayList<Byte>()
        var buf = 0
        var bits = 0
        for (ch in s) {
            buf = ((buf shl 5) or ABC.indexOf(ch)) and 0xFFF
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.add((buf shr bits).toByte())
            }
        }
        return out.toByteArray()
    }

    private fun code(key: ByteArray, step: Long): String {
        val msg = ByteArray(8) { i -> (step shr (56 - 8 * i)).toByte() }
        val mac = Mac.getInstance("HmacSHA1")
        mac.init(SecretKeySpec(key, "HmacSHA1"))
        val h = mac.doFinal(msg)
        val o = h[h.size - 1].toInt() and 0x0F
        val n = ((h[o].toInt() and 0x7F) shl 24) or ((h[o + 1].toInt() and 0xFF) shl 16) or
            ((h[o + 2].toInt() and 0xFF) shl 8) or (h[o + 3].toInt() and 0xFF)
        return (n % 1000000).toString().padStart(6, '0')
    }

    fun matches(secret: String, typed: String): Boolean {
        if (secret.isEmpty() || typed.length != 6) return false
        val key = decode(secret)
        val step = TimeSync.now() / 30000L
        return (-1L..1L).any { code(key, step + it) == typed }
    }

    fun lockedMs(c: Context): Long =
        (p(c).getLong("totpLock", 0L) - TimeSync.now()).coerceAtLeast(0L)

    fun fail(c: Context) {
        val n = p(c).getInt("totpFail", 0) + 1
        val e = p(c).edit()
        if (n >= 5) e.putInt("totpFail", 0).putLong("totpLock", TimeSync.now() + 5 * 60000L)
        else e.putInt("totpFail", n)
        e.apply()
    }
}

private fun digits(v: String) = v.filter { it in '0'..'9' }.take(6)

@Composable
fun TotpSetupDialog(bn: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val secret = rememberSaveable { Totp.newSecret() }
    var typed by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    fun t(b: String, e: String) = if (bn) b else e

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Authenticator সেটআপ", "Authenticator setup")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(t("বিশ্বস্ত কারও Authenticator অ্যাপে এই key বসাও (Time based)। নিজে কপি বা স্ক্রিনশট রাখবে না।",
                    "Enter this key in a trusted person's authenticator app (Time based). Do not keep a copy."))
                Text(secret.chunked(4).joinToString(" "), fontSize = 20.sp)
                Text(t("তার অ্যাপের ৬ সংখ্যার কোড লেখো:", "Type the 6-digit code from their app:"))
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = digits(it); error = false },
                    singleLine = true,
                    isError = error,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                if (error) Text(t("কোড মেলেনি", "Wrong code"))
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (Totp.matches(secret, typed)) {
                    Totp.save(ctx, secret)
                    onDismiss()
                } else error = true
            }) { Text(t("সেভ করো", "Save")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("বাতিল", "Cancel")) } }
    )
}

@Composable
fun TotpDialog(bn: Boolean, onDismiss: () -> Unit, onSuccess: () -> Unit) {
    val ctx = LocalContext.current
    var typed by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    fun t(b: String, e: String) = if (bn) b else e

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(t("Authenticator কোড", "Authenticator code")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    if (Totp.ready(ctx)) t("৬ সংখ্যার কোডটা চেয়ে নাও।", "Ask for the 6-digit code.")
                    else t("Authenticator সেট করা নেই। কুলডাউন ব্যবহার করো।", "Not set up. Use the cooldown.")
                )
                OutlinedTextField(
                    value = typed,
                    onValueChange = { typed = digits(it); msg = "" },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)
                )
                if (msg.isNotEmpty()) Text(msg)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                when {
                    Totp.lockedMs(ctx) > 0 -> msg = t("৫ বার ভুল হয়েছে। ৫ মিনিট অপেক্ষা করো।", "5 wrong tries. Wait 5 minutes.")
                    Totp.matches(Totp.secret(ctx), typed) -> { Totp.save(ctx, Totp.secret(ctx)); onSuccess() }
                    else -> { Totp.fail(ctx); msg = t("কোড মেলেনি", "Wrong code") }
                }
            }) { Text(t("যাচাই", "Check")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(t("বাতিল", "Cancel")) } }
    )
}
'''

src = APP.read_text(encoding="utf-8")

def sub(pattern, new, count=1):
    global src
    src, n = re.subn(pattern, lambda m: new(m), src)
    if n != count:
        sys.exit(f"totp_patch: App.kt বদলে গেছে, মেলেনি ({n}/{count}): {pattern}")

def lit(old, new, count=1):
    sub(re.escape(old), lambda m: new, count)

# ১ ঘণ্টার কুলডাউন চালু
src, n = re.subn(r"fun startCooldown\(c: Context\) \{[^{}]*\}",
    lambda m: 'fun startCooldown(c: Context) {\n'
              '        p(c).edit().putLong("cd", TimeSync.now() + 60 * 60000L).apply()\n'
              '        schedule(c)\n'
              '    }', src)
if n != 1:
    sys.exit("totp_patch: startCooldown পাওয়া যায়নি")

# টাইপিং বাটনের জায়গায় Authenticator + কুলডাউন
sub(r'QuietButton\(t\("টাইপিং চ্যালেঞ্জ", "Typing challenge"\)\) \{ dlg = "typing" \}', lambda m:
    'QuietButton(t("Authenticator কোড", "Authenticator code")) { dlg = "typing" }\n'
    '                                    Spacer(Modifier.height(10.dp))\n'
    '                                    QuietButton(t("১ ঘণ্টা কুলডাউন", "1-hour cooldown")) { dlg = "cooldown" }')
lit('"typing" -> ChallengeDialog(\n                bnInit = bn,', '"typing" -> TotpDialog(\n                bn = bn,')
lit("১৫ মিনিট", "১ ঘণ্টা", 2)
lit("15-minute cooldown", "1-hour cooldown")
lit("after 15 minutes", "after 1 hour")
lit("বন্ধ করতে চ্যালেঞ্জ লাগবে", "বন্ধ করতে Authenticator কোড লাগবে", 2)
lit("challenge needed to stop", "authenticator code needed to stop")
lit("a challenge is needed to stop", "an authenticator code is needed to stop")

# সেটআপ ছাড়া Strict শুরু হবে না
sub(r'\} else \{\s*dlg = "start"\s*\}', lambda m:
    '} else if (strictSel && !Totp.ready(ctx)) {\n'
    '            dlg = "setup"\n'
    '        } else {\n'
    '            dlg = "start"\n'
    '        }')
sub(r'\) \{ strictSel = it \}', lambda m:
    ') { strictSel = it }\n'
    '                                if (Totp.ready(ctx)) {\n'
    '                                    TextButton(onClick = { dlg = "setup" }) { Text(t("Authenticator বদলাও", "Change authenticator")) }\n'
    '                                }')
sub(r'when \(dlg\) \{\n', lambda m:
    'when (dlg) {\n            "setup" -> TotpSetupDialog(bn = bn, onDismiss = { dlg = "" })\n')

APP.write_text(src, encoding="utf-8")
(DIR / "Totp.kt").write_text(TOTP_KT, encoding="utf-8")
print("totp_patch: ঠিকমতো বসেছে")
