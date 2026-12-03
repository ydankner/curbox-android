package neth.iecal.curbox.blockers

import android.content.Context
import android.content.Intent
import android.view.inputmethod.InputMethodManager
import neth.iecal.curbox.ui.activity.LeavePauseActivity

/**
 * After a topic block opens the alternative app (Day One), leaving it soon after shows a short
 * pause first, so going back to the phone is a choice and not a reflex. Time already spent in the
 * journal counts toward the pause, so someone who stayed 20 seconds leaves freely. Lives in the blocker
 * service process, which also hosts [LeavePauseActivity], so both share this state.
 */
object LeaveGuard {
    const val GUARD_MS = 10 * 60_000L
    const val PAUSE_MS = 20_000L

    /** Windows that are not a real app switch: calls, alarms, pickers the journal opens, the system. */
    private val IGNORED_PACKAGES = setOf(
        "android",
        "com.android.systemui",
        "com.android.incallui",
        "com.samsung.android.incallui",
        "com.google.android.dialer",
        "com.samsung.android.dialer",
        "com.android.server.telecom",
        "com.sec.android.app.clockpackage",
        "com.google.android.deskclock",
        "com.google.android.documentsui",
        "com.android.documentsui",
        "com.google.android.providers.media.module",
        "com.android.providers.media.module",
        "com.google.android.photopicker",
        "com.android.photopicker",
        "com.sec.android.gallery3d",
        "com.google.android.apps.photos",
        "com.android.intentresolver",
        "com.google.android.permissioncontroller",
        "com.android.permissioncontroller",
        "com.google.android.gms",
        "com.android.camera",
        "com.sec.android.app.camera",
        "com.google.android.GoogleCamera",
    )

    @Volatile var alternativePackage = ""
        private set
    @Volatile private var guardUntilMs = 0L
    /** When the current pause may be dismissed, or 0 when no pause is waiting for a choice. */
    @Volatile var pauseEndsAtMs = 0L
        private set
    @Volatile private var pauseStartedAtMs = 0L

    /** Calm time since the block, in the journal or on the pause. Enough of it means no pause. */
    @Volatile private var calmMs = 0L
    /** When the journal came to the front, or 0 while it is not in front. */
    @Volatile private var inAlternativeSinceMs = 0L

    // Accessibility thread only.
    private var foreground: String? = null
    private var keyboards: Set<String>? = null

    /** The block just opened [packageName]. */
    fun start(packageName: String) {
        if (packageName.isBlank()) return
        val now = System.currentTimeMillis()
        alternativePackage = packageName
        guardUntilMs = now + GUARD_MS
        pauseEndsAtMs = 0L
        calmMs = 0L
        inAlternativeSinceMs = now
    }

    /** "Leave" after the countdown: the guard ends until the next block. */
    fun release() {
        guardUntilMs = 0L
        pauseEndsAtMs = 0L
    }

    /** "Back to the journal": no pause waits any more, and the time on the pause counts as calm. */
    fun returnToAlternative() {
        if (pauseStartedAtMs > 0L) calmMs += System.currentTimeMillis() - pauseStartedAtMs
        pauseStartedAtMs = 0L
        pauseEndsAtMs = 0L
    }

    /** Called for every window change, on the accessibility thread. Cheap. */
    fun onWindowChanged(context: Context, packageName: String) {
        if (packageName == context.packageName || packageName in IGNORED_PACKAGES) return
        if (packageName in keyboards(context)) return
        val previous = foreground
        foreground = packageName
        val now = System.currentTimeMillis()
        if (now > guardUntilMs) {
            pauseEndsAtMs = 0L
            return
        }
        val alternative = alternativePackage
        if (packageName == alternative) {
            if (inAlternativeSinceMs == 0L) inAlternativeSinceMs = now
            return
        }
        if (inAlternativeSinceMs > 0L) {
            calmMs += now - inAlternativeSinceMs
            inAlternativeSinceMs = 0L
        }
        // A waiting pause comes back whatever the user switches to, so Home twice does not skip it.
        if (pauseEndsAtMs > 0L) {
            showPause(context)
        } else if (previous == alternative) {
            if (calmMs >= PAUSE_MS) release() else showPause(context)
        }
    }

    private fun showPause(context: Context) {
        if (pauseEndsAtMs == 0L) {
            val now = System.currentTimeMillis()
            pauseStartedAtMs = now
            pauseEndsAtMs = now + (PAUSE_MS - calmMs).coerceAtLeast(1_000L)
        }
        val intent = Intent(context, LeavePauseActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            context.startActivity(intent)
        } catch (e: Exception) {
            android.util.Log.w("LeaveGuard", "Could not show the pause", e)
        }
    }

    private fun keyboards(context: Context): Set<String> = keyboards ?: run {
        val manager = context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        manager.enabledInputMethodList.map { it.packageName }.toSet().also { keyboards = it }
    }
}
