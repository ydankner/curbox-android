package neth.iecal.curbox.topics

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R

/**
 * Handles Approve and Reject on a suggestion notification. It works without opening Curbox, so the
 * user can decide even while Curbox itself is blocked.
 */
class SuggestionActionReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val suggestionId = intent.getStringExtra(EXTRA_SUGGESTION_ID) ?: return
        val approve = intent.getBooleanExtra(EXTRA_APPROVE, false)
        val appContext = context.applicationContext
        val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notificationId = TopicSuggestions.notificationId(suggestionId)
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val store = TopicStore(appContext)
                val suggestion = store.read().pendingSuggestions.find { it.id == suggestionId }
                if (suggestion == null) {
                    manager.cancel(notificationId)
                    return@launch
                }
                val result = TopicSuggestions.decide(store, suggestion, approve)
                val message = when {
                    result == TopicStore.Result.WAITS_FOR_DELAY -> R.string.topic_waits_for_delay
                    approve -> R.string.topic_suggestion_approved
                    else -> R.string.topic_suggestion_rejected
                }
                if (result != TopicStore.Result.WAITS_FOR_DELAY) manager.cancel(notificationId)
                withContext(Dispatchers.Main) {
                    Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                Log.w("SuggestionAction", "Could not apply the decision", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_SUGGESTION_ID = "suggestion_id"
        const val EXTRA_APPROVE = "approve"
    }
}
