package app.rose

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.Handler
import android.os.Looper

class RoseApp : Application() {
    companion object { @Volatile var fg = 0 }   // عدد شاشات روز الظاهرة الآن
    private val h = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: Activity) { fg++; notifyFg() }
            override fun onActivityPaused(a: Activity) { fg--; notifyFg() }
            override fun onActivityCreated(a: Activity, b: Bundle?) {}
            override fun onActivityStarted(a: Activity) {}
            override fun onActivityStopped(a: Activity) {}
            override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
            override fun onActivityDestroyed(a: Activity) {}
        })
    }

    private fun notifyFg() {
        h.removeCallbacksAndMessages(null)
        h.postDelayed({ RoseService.instance?.onForeground(fg > 0) }, 500)
    }
}
