package app.rose

import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.AudioManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** أوامر النظام المحلية: تنفَّذ فوراً على الجهاز دون أي اتصال بالإنترنت. */
object Actions {
    fun volume(c: Context, kind: Int) {
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val s = AudioManager.STREAM_MUSIC
        when (kind) {
            1 -> { am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, 0); am.adjustStreamVolume(s, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI) }
            -1 -> { am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, 0); am.adjustStreamVolume(s, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI) }
            0 -> am.setStreamVolume(s, 0, AudioManager.FLAG_SHOW_UI)
            else -> am.setStreamVolume(s, am.getStreamMaxVolume(s), AudioManager.FLAG_SHOW_UI)
        }
    }

    @Suppress("DEPRECATION")
    fun wifi(c: Context, on: Boolean): Boolean = try {
        (c.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).setWifiEnabled(on)
    } catch (e: Exception) { false }

    @Suppress("DEPRECATION")
    fun bluetooth(on: Boolean): Boolean {
        return try {
            val a = BluetoothAdapter.getDefaultAdapter() ?: return false
            if (on) a.enable() else a.disable()
        } catch (e: Exception) { false }
    }

    private fun part(h24: Int) = when {
        h24 < 12 -> "صباحاً"; h24 < 15 -> "ظهراً"; h24 < 18 -> "عصراً"; h24 < 21 -> "مساءً"; else -> "ليلاً"
    }

    /** الوقت بالحروف لينطق بشكل سليم، ويعمل بدون إنترنت */
    fun timeWords(h24: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY), m: Int = Calendar.getInstance().get(Calendar.MINUTE)): String {
        var h = h24 % 12; if (h == 0) h = 12
        return "الساعة الآن ${Ar.num(h)}" + (if (m == 0) " تماماً" else " و${Ar.num(m)} دقيقة") + " ${part(h24)}"
    }

    fun dateWords(): String {
        val d = Date(); val l = Locale("ar")
        val day = Calendar.getInstance().get(Calendar.DAY_OF_MONTH)
        return "اليوم ${SimpleDateFormat("EEEE", l).format(d)}، ${Ar.num(day)} ${SimpleDateFormat("MMMM", l).format(d)} ${SimpleDateFormat("yyyy", l).format(d)}"
    }

    // ------------------------------------------------------------------ فتح التطبيقات
    private val alias = mapOf("يوتيوب" to "youtube", "واتساب" to "whatsapp", "واتس" to "whatsapp", "كروم" to "chrome",
        "جوجل" to "google", "قوقل" to "google", "خرائط" to "maps", "جيميل" to "gmail", "تيليجرام" to "telegram",
        "تلجرام" to "telegram", "انستقرام" to "instagram", "انستا" to "instagram", "فيسبوك" to "facebook", "فيس بوك" to "facebook",
        "تويتر" to "twitter", "تيك توك" to "tiktok", "سناب" to "snapchat", "نتفليكس" to "netflix", "سبوتيفاي" to "spotify",
        "حاسبه" to "calculator", "الحاسبه" to "calculator", "ساعه" to "clock", "منبه" to "clock", "صور" to "photos",
        "معرض" to "gallery", "هاتف" to "phone", "جهات" to "contacts", "رسايل" to "messag", "رسائل" to "messag",
        "ملفات" to "files", "متجر" to "play store", "بلاي ستور" to "play store", "ماسنجر" to "messenger", "تقويم" to "calendar")

    private fun special(ctx: Context, q: String): Pair<String, Intent>? = when {
        q == "روز" || q == "شات" || q == "محادثه" || q == "الشات" -> "شات روز" to Intent(ctx, ChatActivity::class.java)
        q == "وجه" || q == "الوجه" -> "وجه روز" to Intent(ctx, MainActivity::class.java)
        q == "كاميره" || q == "كاميرا" -> "الكاميرا" to Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        q == "اعدادات" || q == "الاعدادات" -> "الإعدادات" to Intent(Settings.ACTION_SETTINGS)
        q.contains("واي فاي") || q.contains("وايفاي") -> "إعدادات الواي فاي" to Intent(Settings.ACTION_WIFI_SETTINGS)
        q.contains("بلوتوث") -> "إعدادات البلوتوث" to Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
        else -> null
    }

    /** يفتح تطبيقاً بالاسم (عربي أو إنجليزي) ويعيد اسمه، أو null إذا لم يوجد */
    fun openApp(ctx: Context, name: String): String? {
        val q = Cmds.norm(name).removePrefix("ال").trim()
        if (q.isBlank()) return null
        special(ctx, q)?.let { (label, i) ->
            return try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); label } catch (e: Exception) { null }
        }
        val pm = ctx.packageManager
        val list: List<ResolveInfo> = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
        val a = alias.entries.firstOrNull { q.contains(it.key) }?.value
        var best: ResolveInfo? = null; var bs = 0
        for (r in list) {
            val pkg = r.activityInfo.packageName
            if (pkg == ctx.packageName) continue
            val label = Cmds.norm(r.loadLabel(pm).toString())
            var s = 0
            for (k in listOfNotNull(q, a)) {
                s = maxOf(s, when {
                    label == k -> 4
                    label.startsWith(k) -> 3
                    label.contains(k) -> 2
                    pkg.lowercase().contains(k) -> 1
                    else -> 0
                })
            }
            if (s > bs) { bs = s; best = r }
        }
        val r = best ?: return null
        return try {
            ctx.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .setClassName(r.activityInfo.packageName, r.activityInfo.name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            r.loadLabel(pm).toString()
        } catch (e: Exception) { null }
    }

    // ------------------------------------------------------------------ الاتصال
    const val NO_PERM = "__NOPERM"

    /** يتصل برقم أو باسم من جهات الاتصال. يعيد الاسم، أو NO_PERM، أو null إن لم يوجد */
    fun call(ctx: Context, target: String): String? {
        val digits = target.filter { it.isDigit() || it == '+' }
        var number = digits; var label = digits
        if (digits.length < 5) {
            if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return NO_PERM
            val phoneUri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val displayName = ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
            val phoneNumber = ContactsContract.CommonDataKinds.Phone.NUMBER
            var found = false
            ctx.contentResolver.query(phoneUri, arrayOf(displayName, phoneNumber), "$displayName LIKE ?",
                arrayOf("%${target.trim()}%"), null)?.use { c ->
                if (c.moveToFirst()) { label = c.getString(0); number = c.getString(1); found = true }
            }
            if (!found) return null
        }
        val canCall = ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        ctx.startActivity(Intent(if (canCall) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number)))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return label
    }
}
