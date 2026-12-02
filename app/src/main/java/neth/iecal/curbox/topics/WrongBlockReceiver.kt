package neth.iecal.curbox.topics

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.Toast
import neth.iecal.curbox.R

/**
 * Handles "Wrong block" on a topic notification. The blocked text goes into today's history so
 * the next review can suggest a fix. Nothing is unblocked here.
 *
 * Declared in the blocker service process, which is the only process that writes history.
 */
class WrongBlockReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val topicId = intent.getStringExtra(EXTRA_TOPIC_ID) ?: return
        val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
        SearchHistory(context).recordWrongBlock(topicId, text)
        val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
        (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(notificationId)
        Toast.makeText(context, R.string.topic_wrong_block_saved, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_TOPIC_ID = "topic_id"
        const val EXTRA_TEXT = "text"
        const val EXTRA_NOTIFICATION_ID = "notification_id"
    }
}
