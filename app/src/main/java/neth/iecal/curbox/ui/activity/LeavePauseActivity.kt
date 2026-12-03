package neth.iecal.curbox.ui.activity

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import neth.iecal.curbox.R
import neth.iecal.curbox.blockers.LeaveGuard
import neth.iecal.curbox.databinding.ActivityLeavePauseBinding
import neth.iecal.curbox.ui.fragments.main.reducers.accessRequirements.appLabel

/**
 * The pause shown when leaving the alternative app soon after a topic block. Going back is one
 * tap; leaving waits for a short countdown. Runs in the blocker service process.
 */
class LeavePauseActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLeavePauseBinding
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            render()
            if (remainingMs() > 0) handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLeavePauseBinding.inflate(layoutInflater)
        setContentView(binding.root)
        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowCompat.getInsetsController(window, binding.root).apply {
            isAppearanceLightStatusBars = !isNight
            isAppearanceLightNavigationBars = !isNight
        }
        val alternative = LeaveGuard.alternativePackage
        val label = if (alternative.isBlank()) "" else appLabel(alternative)
        binding.btnBack.text = getString(R.string.leave_pause_back, label)
        binding.btnBack.setOnClickListener { goBack() }
        binding.btnLeave.setOnClickListener {
            if (remainingMs() > 0) return@setOnClickListener
            LeaveGuard.release()
            finish()
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = goBack()
        })
    }

    override fun onResume() {
        super.onResume()
        handler.removeCallbacks(tick)
        handler.post(tick)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(tick)
    }

    private fun remainingMs(): Long {
        val endsAt = LeaveGuard.pauseEndsAtMs
        if (endsAt == 0L) return 0L
        return (endsAt - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    private fun render() {
        val remaining = remainingMs()
        val seconds = ((remaining + 999) / 1000).toInt()
        binding.tvCountdown.text = if (remaining > 0) seconds.toString() else ""
        binding.btnLeave.isEnabled = remaining == 0L
        binding.btnLeave.text = if (remaining > 0) {
            getString(R.string.leave_pause_leave_in, seconds)
        } else {
            getString(R.string.leave_pause_leave)
        }
    }

    private fun goBack() {
        LeaveGuard.returnToAlternative()
        val intent = packageManager.getLaunchIntentForPackage(LeaveGuard.alternativePackage)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
        }
        finish()
    }
}
