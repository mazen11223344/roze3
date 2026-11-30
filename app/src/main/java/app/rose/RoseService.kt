package app.rose

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.BatteryManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope

/**
 * خدمة أمامية: تبقي روز حية، وتراقب الشحن والبطارية وUSB، وتعيد الوجه عند إيقاظ الشاشة،
 * وتستضيف النافذة الدائرية العائمة (وجه روز فوق التطبيقات الأخرى).
 */
class RoseService : LifecycleService() {
    companion object { @Volatile var instance: RoseService? = null }

    private val h = Handler(Looper.getMainLooper())
    private var lastPowerMsg = 0L
    private val fired = mutableSetOf<Int>()
    private var wasFull = false
    private var firstBattery = true
    private var usbConnected: Boolean? = null

    // النافذة العائمة
    private var overlay: View? = null
    private var ovFace: FaceView? = null
    private var ovBrain: RoseBrain? = null
    private var ovStatus: TextView? = null

    private val rx = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.action) {
                Intent.ACTION_SCREEN_ON -> Events.showFace(c)
                Intent.ACTION_POWER_CONNECTED -> onPower(true)
                Intent.ACTION_POWER_DISCONNECTED -> onPower(false)
                Intent.ACTION_BATTERY_CHANGED -> onBattery(i)
                "android.hardware.usb.action.USB_STATE" -> onUsb(i)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("rose", "Rose", NotificationManager.IMPORTANCE_LOW))
        startForeground(1, Notification.Builder(this, "rose")
            .setContentTitle("روز تعمل").setSmallIcon(android.R.drawable.ic_btn_speak_now).setOngoing(true).build())
        val f = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED); addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction("android.hardware.usb.action.USB_STATE")
        }
        registerReceiver(rx, f)
        Notes.rescheduleAll(this)
        onForeground(RoseApp.fg > 0)
    }

    // ------------------------------------------------------------------ النافذة الدائرية العائمة
    /** تُستدعى عند ظهور/اختفاء شاشات روز: الدائرة تظهر فقط حين تكون خارج روز (فوق تطبيق آخر) */
    fun onForeground(fg: Boolean) {
        val mode = Prefs.str("overlay_mode", "off")
        if (fg || mode == "off" || !Settings.canDrawOverlays(this)) { stopOverlayBrain(); return }
        if (ovBrain == null) startOverlayBrain()
        if (mode == "always") showOverlay()
    }

    private fun startOverlayBrain() {
        val f = FaceView(this); ovFace = f
        val b = RoseBrain(this, lifecycleScope, f, CameraEye(this, this))
        b.onActive = { showOverlay() }
        b.onStatus = { s -> ovStatus?.text = s }
        ovBrain = b
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) b.start()
    }

    private fun stopOverlayBrain() {
        hideOverlay()
        ovBrain?.destroy(); ovBrain = null; ovFace = null
    }

    fun showOverlay() {
        if (overlay != null) return
        val f = ovFace ?: return
        val d = resources.displayMetrics.density
        val size = (150 * d).toInt()
        (f.parent as? ViewGroup)?.removeView(f)

        val circle = FrameLayout(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.BLACK); setStroke((2 * d).toInt(), 0xFF86D7FF.toInt()) }
            clipToOutline = true; outlineProvider = ViewOutlineProvider.BACKGROUND
            addView(f, FrameLayout.LayoutParams(-1, -1))
            // اضغط مع الاستمرار على الدائرة لتتحدث
            setOnTouchListener { _, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> ovBrain?.holdDown()
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> ovBrain?.holdUp()
                }
                true
            }
        }
        val close = TextView(this).apply {
            text = "✕"; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xCC222222.toInt()) }
            setOnClickListener { hideOverlay() }
        }
        val frame = FrameLayout(this).apply {
            addView(circle, FrameLayout.LayoutParams(size, size))
            addView(close, FrameLayout.LayoutParams((30 * d).toInt(), (30 * d).toInt(), Gravity.TOP or Gravity.END))
        }
        val status = TextView(this).apply {
            setTextColor(0xFF86D7FF.toInt()); textSize = 12f; gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = 12 * d; setColor(0xAA000000.toInt()) }
            setPadding((10 * d).toInt(), (3 * d).toInt(), (10 * d).toInt(), (3 * d).toInt())
        }
        ovStatus = status
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(status, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = (4 * d).toInt() })
            addView(frame, LinearLayout.LayoutParams(-2, -2))
        }
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL; y = (36 * d).toInt() }
        try {
            (getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(root, lp)
            overlay = root
        } catch (e: Exception) { overlay = null }
    }

    fun hideOverlay() {
        val v = overlay ?: return
        try { (getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (e: Exception) { }
        (ovFace?.parent as? ViewGroup)?.removeView(ovFace)
        overlay = null
    }

    // ------------------------------------------------------------------ الشحن والبطارية وUSB
    private fun batt(level: Int) = "البطارية عند ${Ar.num(level)} بالمئة"

    /** الوضع الهادئ يكتم الإعلانات العادية، أما الحرجة فتُعلن دائماً */
    private fun announce(msg: String, critical: Boolean = false) {
        if (Quiet.active() && !critical && !Prefs.bool("quiet_events", false)) return
        Events.post(msg)
        Events.wake(this)
    }

    private fun onPower(connected: Boolean) {
        lastPowerMsg = System.currentTimeMillis()
        h.postDelayed({
            if (!Prefs.bool("ann_charge", true)) return@postDelayed
            val b = Phone.battery(this)
            announce(when {
                connected && b.plugged == BatteryManager.BATTERY_PLUGGED_USB -> "[happy] وصلت كابل USB وبدأ الشحن. ${batt(b.level)}."
                connected -> "[happy] بدأ الشحن، شكراً! ${batt(b.level)}."
                else -> "[neutral] فصلت الشاحن. ${batt(b.level)}."
            })
        }, 1200)
    }

    private fun onUsb(i: Intent) {
        val connected = i.getBooleanExtra("connected", false)
        if (usbConnected == null) { usbConnected = connected; return }
        if (connected == usbConnected) return
        usbConnected = connected
        if (!Prefs.bool("ann_usb", true)) return
        h.postDelayed({
            if (System.currentTimeMillis() - lastPowerMsg < 3000) return@postDelayed
            announce(if (connected) "[neutral] تم توصيل كابل USB. إذا تبيني أفتح لك إعدادات USB قل: غيري وضع USB."
                     else "[neutral] انفصل كابل USB.")
        }, 1500)
    }

    private fun onBattery(i: Intent) {
        val lv = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val sc = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        if (lv < 0) return
        val pct = lv * 100 / sc
        val st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = st == BatteryManager.BATTERY_STATUS_CHARGING || st == BatteryManager.BATTERY_STATUS_FULL
        val first = firstBattery; firstBattery = false

        val l1 = Prefs.int("low1", 20); val l2 = Prefs.int("low2", 10)
        val th = listOf(l1, l2).filter { it in 1..99 }.distinct()
        if (charging) fired.clear() else fired.removeAll { pct > it }
        if (!charging && !first) {
            val hit = th.filter { pct <= it }.minOrNull()
            if (hit != null && hit !in fired) {
                fired.addAll(th.filter { it >= hit })
                if (hit <= l2) announce("[surprised] البطارية ضعيفة جداً، ${batt(pct)}! وصّليني بالشاحن بسرعة.", critical = true)
                else announce("[sad] البطارية بدأت تخلص، ${batt(pct)}. وصّليني بالشاحن إذا تقدر.")
            }
        } else if (first) fired.addAll(th.filter { pct <= it })
        if (charging && pct >= 100) {
            if (!wasFull && !first && Prefs.bool("ann_full", true)) announce("[happy] اكتمل الشحن! تقدر تفصل الشاحن.")
            wasFull = true
        } else if (pct < 100) wasFull = false
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder? { super.onBind(intent); return null }

    override fun onDestroy() {
        stopOverlayBrain()
        instance = null
        unregisterReceiver(rx)
        super.onDestroy()
    }
}
