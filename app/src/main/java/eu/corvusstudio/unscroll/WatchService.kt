package eu.corvusstudio.unscroll

import android.accessibilityservice.AccessibilityService
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

/**
 * Watches which app is in the foreground. When a watched app has been open
 * for its session length, sends the user to the home screen.
 * Every new open starts a fresh countdown.
 */
class WatchService : AccessibilityService(),
    SharedPreferences.OnSharedPreferenceChangeListener {

    private val handler = Handler(Looper.getMainLooper())
    private var current: String? = null
    private var timerFor: String? = null
    private var ignored: Set<String> = emptySet()

    private val timeUp = Runnable { onTimeUp() }
    private val pauseOver = Runnable { restartTimer() }

    override fun onServiceConnected() {
        super.onServiceConnected()
        Prefs.get(this).registerOnSharedPreferenceChangeListener(this)
        ignored = buildIgnoredPackages()
    }

    override fun onDestroy() {
        Prefs.get(this).unregisterOnSharedPreferenceChangeListener(this)
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    /** Things that pop up over an app but don't mean you left it. */
    private fun buildIgnoredPackages(): Set<String> {
        val set = mutableSetOf(packageName, "com.android.systemui")
        val imm = getSystemService(InputMethodManager::class.java)
        imm?.inputMethodList?.forEach { set.add(it.packageName) }
        return set
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        if (pkg in ignored || pkg == current) return
        current = pkg
        restartTimer()
    }

    private fun restartTimer() {
        handler.removeCallbacks(timeUp)
        handler.removeCallbacks(pauseOver)
        timerFor = null
        val pkg = current ?: return
        if (!Prefs.isWatched(this, pkg)) return

        if (Prefs.isPaused(this)) {
            // When the pause ends while you're still in the app, start counting then.
            val wait = Prefs.pauseUntil(this) - System.currentTimeMillis()
            handler.postDelayed(pauseOver, wait.coerceAtLeast(0))
            return
        }
        timerFor = pkg
        handler.postDelayed(timeUp, Prefs.minutes(this, pkg) * 60_000L)
    }

    private fun onTimeUp() {
        if (current != null && current == timerFor && !Prefs.isPaused(this)) {
            performGlobalAction(GLOBAL_ACTION_HOME)
            Toast.makeText(this, "Time's up. Open it again if you really need it.", Toast.LENGTH_LONG).show()
            current = null
            timerFor = null
        }
    }

    override fun onSharedPreferenceChanged(p: SharedPreferences?, key: String?) {
        restartTimer()
    }

    override fun onInterrupt() {}
}
