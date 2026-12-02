package neth.iecal.curbox.blockers

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.core.app.NotificationCompat
import neth.iecal.curbox.R
import neth.iecal.curbox.hardcoded.PRIVATE_MODE_MARKERS
import neth.iecal.curbox.hardcoded.TOPIC_TYPING_PACKAGES
import neth.iecal.curbox.services.AppBlockerService
import neth.iecal.curbox.topics.SearchHistory
import neth.iecal.curbox.topics.Topic
import neth.iecal.curbox.topics.TopicMatcher
import neth.iecal.curbox.topics.TopicStore
import neth.iecal.curbox.topics.WebText
import neth.iecal.curbox.topics.WrongBlockReceiver
import neth.iecal.curbox.trackers.WebsiteObservation
import neth.iecal.curbox.ui.activity.FragmentActivity
import neth.iecal.curbox.ui.fragments.main.reducers.topics.TopicsFragment
import java.util.ArrayDeque

/**
 * Blocks topics the user does not want to look up ("Iran", "Stocks"), and records the day's
 * sites and searches for the daily review.
 *
 * Typing is read from text change events, which carry the new text, so no node tree is walked on
 * the accessibility thread. Matching and blocking run on a dedicated thread.
 */
class TopicBlocker {

    private lateinit var service: AppBlockerService
    private lateinit var store: TopicStore
    private lateinit var history: SearchHistory
    private lateinit var thread: HandlerThread
    private lateinit var handler: Handler

    @Volatile private var matcher = TopicMatcher(emptyList())
    @Volatile private var alternativeApp = ""
    private var loadedVersion = -1L
    private var lastFreshnessCheckMs = 0L
    private var blockedUntilMs = 0L
    private var pendingLastWordCheck: Runnable? = null

    fun setup(service: AppBlockerService) {
        this.service = service
        store = TopicStore(service)
        history = SearchHistory(service)
        thread = HandlerThread("TopicBlocker").also { it.start() }
        handler = Handler(thread.looper)
        createChannel()
        handler.post { reloadIfChanged(force = true) }
    }

    /** Cheap: reads the text the event carries and hands it to the topic thread. */
    fun onEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) return
        val packageName = event.packageName?.toString() ?: return
        if (packageName !in TOPIC_TYPING_PACKAGES || event.isPassword) return
        // Some apps leave the event text empty; the source node holds it without walking a tree.
        val text = event.text?.joinToString(" ")?.takeIf { it.isNotBlank() }
            ?: event.source?.text?.toString()
            ?: return
        if (text.isBlank()) return
        handler.post { onTyped(packageName, text) }
    }

    /** Runs on the website observation worker, so reading the window here is allowed. */
    fun onWebsiteObserved(observation: WebsiteObservation?) {
        observation ?: return
        // The address bar reports what is being typed too. That is a search in progress, not a site.
        if (!WebText.looksLikeAddress(observation.urlIdentifier)) {
            handler.post { onTyped(observation.packageName, observation.urlIdentifier) }
            return
        }
        val query = WebText.searchQuery(observation.urlIdentifier)
        if (!isPrivateWindow()) {
            history.recordVisit(WebText.mainDomain(observation.domain))
            query?.let { history.recordSearch(it) }
        }
        handler.post {
            reloadIfChanged()
            val topic = matcher.matchDomain(observation.domain)
                ?: query?.let { matcher.matchText(it) }
                ?: return@post
            block(topic, query.orEmpty(), clearTypedText = false)
        }
    }

    fun onDestroy() {
        if (::thread.isInitialized) thread.quitSafely()
    }

    private fun onTyped(packageName: String, text: String) {
        if (SystemClock.uptimeMillis() < blockedUntilMs) return
        reloadIfChanged()
        if (matcher.isEmpty) return
        pendingLastWordCheck?.let { handler.removeCallbacks(it) }

        matcher.matchText(text, includeLastWord = false)?.let {
            block(it, text, clearTypedText = true)
            return
        }
        // The last word counts once the user pauses, so "stock" on the way to "stockholm" passes.
        val check = Runnable {
            matcher.matchText(text, includeLastWord = true)?.let { block(it, text, clearTypedText = true) }
        }
        pendingLastWordCheck = check
        handler.postDelayed(check, LAST_WORD_PAUSE_MS)
        Log.d(TAG, "Checked typing in $packageName")
    }

    private fun block(topic: Topic, text: String, clearTypedText: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (now < blockedUntilMs) return
        blockedUntilMs = now + BLOCK_PAUSE_MS
        pendingLastWordCheck?.let { handler.removeCallbacks(it) }
        history.recordBlock(topic.id)

        if (clearTypedText) clearFocusedText()
        service.pressBack()
        service.pressHome()
        Thread.sleep(OPEN_ALTERNATIVE_DELAY_MS)
        openAlternativeApp()
        notifyBlocked(topic, text)
    }

    private fun clearFocusedText() {
        try {
            val focused = service.rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
            if (!focused.isEditable) return
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "")
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (e: Exception) {
            Log.w(TAG, "Could not clear the typed text", e)
        }
    }

    private fun openAlternativeApp() {
        val packageName = alternativeApp.ifBlank { return }
        val intent = service.packageManager.getLaunchIntentForPackage(packageName) ?: return
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            service.startActivity(intent)
        } catch (e: Exception) {
            Log.w(TAG, "Could not open $packageName", e)
        }
    }

    private fun notifyBlocked(topic: Topic, text: String) {
        val wrongBlock = PendingIntent.getBroadcast(
            service,
            topic.id.hashCode(),
            Intent(service, WrongBlockReceiver::class.java)
                .putExtra(WrongBlockReceiver.EXTRA_TOPIC_ID, topic.id)
                .putExtra(WrongBlockReceiver.EXTRA_TEXT, text)
                .putExtra(WrongBlockReceiver.EXTRA_NOTIFICATION_ID, NOTIFICATION_ID),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openLibrary = PendingIntent.getActivity(
            service,
            0,
            Intent(service, FragmentActivity::class.java)
                .putExtra("fragment", TopicsFragment.FRAGMENT_ID)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(service, CHANNEL_ID)
            .setSmallIcon(R.drawable.icon)
            .setContentTitle(service.getString(R.string.topic_blocked_title, topic.name))
            .setContentText(service.getString(R.string.topic_blocked_text))
            .setContentIntent(openLibrary)
            .setAutoCancel(true)
            .addAction(0, service.getString(R.string.topic_wrong_block), wrongBlock)
            .build()
        val manager = service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            manager.notify(NOTIFICATION_ID, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "Notifications are not allowed", e)
        }
    }

    private fun createChannel() {
        val manager = service.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                service.getString(R.string.topic_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    /** Re-reads the library when the main process saved a new version. */
    private fun reloadIfChanged(force: Boolean = false) {
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastFreshnessCheckMs < FRESHNESS_CHECK_MS) return
        lastFreshnessCheckMs = now
        val version = store.lastModified()
        if (!force && version == loadedVersion) return
        loadedVersion = version
        val library = store.read()
        matcher = TopicMatcher(library.topics)
        alternativeApp = library.alternativeAppPackage
    }

    /** True when a browser shows its private mode toolbar. Only views with ids are checked. */
    private fun isPrivateWindow(): Boolean {
        val root = service.rootInActiveWindow ?: return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < PRIVATE_SCAN_LIMIT) {
            val node = queue.removeFirst()
            visited++
            val id = node.viewIdResourceName?.lowercase()
            if (id != null) {
                val description = node.contentDescription?.toString()?.lowercase().orEmpty()
                if (PRIVATE_MODE_MARKERS.any { id.contains(it) || description.contains(it) }) return true
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { queue.add(it) }
        }
        return false
    }

    companion object {
        private const val TAG = "TopicBlocker"
        const val CHANNEL_ID = "topic_blocks"
        private const val NOTIFICATION_ID = 7301
        private const val LAST_WORD_PAUSE_MS = 1200L
        private const val BLOCK_PAUSE_MS = 3000L
        private const val OPEN_ALTERNATIVE_DELAY_MS = 700L
        private const val FRESHNESS_CHECK_MS = 1000L
        private const val PRIVATE_SCAN_LIMIT = 300
    }
}
