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
import neth.iecal.curbox.hardcoded.CHAT_APP_PACKAGES
import neth.iecal.curbox.hardcoded.CHAT_SITE_DOMAINS
import neth.iecal.curbox.hardcoded.PRIVATE_MODE_MARKERS
import neth.iecal.curbox.hardcoded.SEARCH_RESULT_BOX_IDS
import neth.iecal.curbox.hardcoded.TOPIC_TYPING_PACKAGES
import neth.iecal.curbox.services.AppBlockerService
import neth.iecal.curbox.topics.ResultsCheck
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
    private var pendingPackage: String? = null
    @Volatile private var resultBoxCheckQueued = false
    private var lastResultQuery: String? = null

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
        val packageName = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            LeaveGuard.onWindowChanged(service, packageName)
        }
        if (packageName !in TOPIC_TYPING_PACKAGES || event.isPassword) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                // Some apps leave the event text empty; the source node holds it without walking a tree.
                val text = event.text?.joinToString(" ")?.takeIf { it.isNotBlank() }
                    ?: event.source?.text?.toString().orEmpty()
                // A box that empties itself was just sent, like a Claude message.
                if (text.isBlank()) {
                    handler.post { checkPendingNow(packageName) }
                    if (isChat(packageName)) handler.post { scheduleChatScan(packageName) }
                } else {
                    handler.post { onTyped(packageName, text) }
                }
            }
            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                // A tap on a past search, a suggestion, a link, or a search or send button.
                val tapped = event.text?.joinToString(" ")?.takeIf { it.isNotBlank() }
                    ?: event.contentDescription?.toString().orEmpty()
                handler.post {
                    checkPendingNow(packageName)
                    if (tapped.isNotBlank()) checkSubmitted(tapped)
                }
            }
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED -> queueResultBoxCheck(packageName)
            // The screen changed, so whatever was typed has been submitted.
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                handler.post { checkPendingNow(packageName) }
                queueResultBoxCheck(packageName)
            }
        }
    }

    // The site being timed for the daily summary. Never set for a private tab.
    private var visitDomain: String? = null
    private var visitStartMs = 0L
    // Bumped by every page change, so a results scan for an old page never runs. Topic thread only.
    private var resultsScanToken = 0
    // The main domain of the page in front, private tabs included. Only used to spot a chat site.
    @Volatile private var currentDomain: String? = null
    // Bumped by every sent chat message, so scans for an older message stop. Topic thread only.
    private var chatScanToken = 0
    // Sentences on the chat screen when the message was sent. Topic thread only.
    private var chatBaseline: Set<String> = emptySet()

    /** Runs on the website observation worker, so reading the window here is allowed. */
    fun onWebsiteObserved(observation: WebsiteObservation?) {
        if (observation == null) {
            currentDomain = null
            finishVisit()
            return
        }
        // The address bar reports what is being typed too. That is a search in progress, not a site.
        if (!WebText.looksLikeAddress(observation.urlIdentifier)) {
            handler.post { onTyped(observation.packageName, observation.urlIdentifier) }
            return
        }
        val query = WebText.searchQuery(observation.urlIdentifier)
        currentDomain = WebText.mainDomain(observation.domain)
        finishVisit()
        if (!isPrivateWindow()) {
            val domain = WebText.mainDomain(observation.domain)
            history.recordVisit(domain)
            query?.let { history.recordSearch(it) }
            visitDomain = domain
            visitStartMs = System.currentTimeMillis()
        }
        handler.post {
            // A page loaded after typing, so the typed text was submitted.
            checkPendingNow(observation.packageName)
            reloadIfChanged()
            resultsScanToken++
            val topic = matcher.matchDomain(observation.domain)
                ?: query?.let { matcher.matchText(it) }
            if (topic != null) {
                block(topic, query.orEmpty(), clearTypedText = false)
            } else if (query != null) {
                scheduleResultsScan(query)
            }
        }
    }

    /**
     * Reads a results page a few times while it loads. The engine's own correction and titles
     * name the topic even when the search was misspelled or abbreviated. Only results pages are
     * read: ordinary sites, like news sites, follow their website group limits instead.
     */
    private fun scheduleResultsScan(query: String) {
        val token = resultsScanToken
        for (delay in RESULTS_SCAN_DELAYS_MS) {
            handler.postDelayed({ if (token == resultsScanToken) scanResults(query) }, delay)
        }
    }

    private fun scanResults(query: String) {
        if (SystemClock.uptimeMillis() < blockedUntilMs || matcher.isEmpty) return
        val root = service.rootInActiveWindow ?: return
        if (root.packageName?.toString() !in TOPIC_TYPING_PACKAGES) return
        val texts = pageTexts(root)
        val hit = ResultsCheck.find(matcher, texts, query)
        Log.d(TAG, "Results scan: ${texts.size} texts, ${if (hit == null) "no topic" else "blocked"}")
        hit ?: return
        resultsScanToken++
        block(hit.topic, hit.text, clearTypedText = false)
    }

    private fun isChat(packageName: String) =
        packageName in CHAT_APP_PACKAGES || currentDomain in CHAT_SITE_DOMAINS

    /**
     * Reads a chat assistant's answer while it streams in, after the user sent a message. The
     * answer spells the topic out even when the question was split or misspelled. What was on
     * screen before sending is left out, so an old answer in the same chat does not count.
     */
    private fun scheduleChatScan(packageName: String) {
        if (matcher.isEmpty) return
        val token = ++chatScanToken
        chatBaseline = service.rootInActiveWindow
            ?.takeIf { it.packageName?.toString() == packageName }
            ?.let { ResultsCheck.chatSentenceKeys(pageTexts(it)) }
            .orEmpty()
        for (delay in CHAT_SCAN_DELAYS_MS) {
            handler.postDelayed({ if (token == chatScanToken) scanChat(packageName) }, delay)
        }
    }

    private fun scanChat(packageName: String) {
        if (SystemClock.uptimeMillis() < blockedUntilMs) return
        val root = service.rootInActiveWindow ?: return
        // The user left the chat, so nothing more to read for this message.
        if (root.packageName?.toString() != packageName || !isChat(packageName)) return
        val texts = pageTexts(root)
        val hit = ResultsCheck.findInChat(matcher, texts, chatBaseline)
        Log.d(TAG, "Chat scan: ${texts.size} texts, ${if (hit == null) "no topic" else "blocked"}")
        hit ?: return
        chatScanToken++
        block(hit.topic, hit.text, clearTypedText = false)
    }

    /** The window's text in reading order, leaving out what the user can edit. */
    private fun pageTexts(root: AccessibilityNodeInfo): List<String> {
        val texts = ArrayList<String>()
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.push(root)
        var visited = 0
        while (stack.isNotEmpty() && visited < RESULTS_SCAN_LIMIT) {
            val node = stack.pop()
            visited++
            if (!node.isEditable) {
                val text = node.text?.toString() ?: node.contentDescription?.toString()
                if (!text.isNullOrBlank()) texts.add(text)
            }
            for (i in node.childCount - 1 downTo 0) node.getChild(i)?.let { stack.push(it) }
        }
        return texts
    }

    /** Adds the time since the current site loaded. Observations arrive one at a time on one worker. */
    private fun finishVisit() {
        val domain = visitDomain ?: return
        visitDomain = null
        history.recordTime(domain, visitStartMs, System.currentTimeMillis())
    }

    fun onDestroy() {
        finishVisit()
        if (::thread.isInitialized) thread.quitSafely()
    }

    private fun onTyped(packageName: String, text: String) {
        if (SystemClock.uptimeMillis() < blockedUntilMs) return
        reloadIfChanged()
        if (matcher.isEmpty) return
        cancelPending()

        matcher.matchText(text, includeLastWord = false)?.let {
            block(it, text, clearTypedText = true)
            return
        }
        // The last word counts once the user pauses or submits, so "stock" on the way to
        // "stockholm" passes.
        val check = Runnable {
            pendingLastWordCheck = null
            pendingPackage = null
            matcher.matchText(text, includeLastWord = true)?.let { block(it, text, clearTypedText = true) }
        }
        pendingLastWordCheck = check
        pendingPackage = packageName
        handler.postDelayed(check, LAST_WORD_PAUSE_MS)
    }

    /**
     * Apps like the Google app show results with the query in a box at the top, whether it was
     * typed, picked from past searches, or tapped as a suggestion. That box is read like a
     * browser address bar. Checks are spaced out, because content changes arrive in bursts.
     */
    private fun queueResultBoxCheck(packageName: String) {
        val viewId = SEARCH_RESULT_BOX_IDS[packageName] ?: return
        if (resultBoxCheckQueued) return
        resultBoxCheckQueued = true
        handler.postDelayed({
            resultBoxCheckQueued = false
            checkResultBox(viewId)
        }, RESULT_BOX_CHECK_MS)
    }

    private fun checkResultBox(viewId: String) {
        val root = service.rootInActiveWindow ?: return
        val query = root.findAccessibilityNodeInfosByViewId(viewId)
            ?.firstNotNullOfOrNull { it.text?.toString()?.takeIf { text -> text.isNotBlank() } }
        if (query == null) {
            lastResultQuery = null
            return
        }
        if (query == lastResultQuery) return
        lastResultQuery = query
        history.recordSearch(query)
        resultsScanToken++
        if (!checkSubmitted(query)) scheduleResultsScan(query)
    }

    /** Runs the waiting last word check at once, because the user pressed search or send. */
    private fun checkPendingNow(packageName: String) {
        val check = pendingLastWordCheck ?: return
        if (pendingPackage != packageName) return
        handler.removeCallbacks(check)
        check.run()
    }

    /** Text the user chose as a whole, like a tapped past search. Every word counts. Returns true when blocked. */
    private fun checkSubmitted(text: String): Boolean {
        if (SystemClock.uptimeMillis() < blockedUntilMs) return false
        reloadIfChanged()
        val topic = matcher.matchText(text, includeLastWord = true) ?: return false
        block(topic, text, clearTypedText = false)
        return true
    }

    private fun cancelPending() {
        pendingLastWordCheck?.let { handler.removeCallbacks(it) }
        pendingLastWordCheck = null
        pendingPackage = null
    }

    private fun block(topic: Topic, text: String, clearTypedText: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (now < blockedUntilMs) return
        blockedUntilMs = now + BLOCK_PAUSE_MS
        cancelPending()
        // Reopening the same results page must block again.
        lastResultQuery = null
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
            LeaveGuard.start(packageName)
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
        private const val RESULT_BOX_CHECK_MS = 300L
        /** Results pages fill in over a few seconds, and Chrome exposes their text a bit later still. */
        private val RESULTS_SCAN_DELAYS_MS = longArrayOf(1000L, 2000L, 3000L, 4000L, 5500L, 8000L, 12000L)
        private const val RESULTS_SCAN_LIMIT = 2500
        /** Answers stream in over many seconds; long ones keep naming their topic as they go. */
        private val CHAT_SCAN_DELAYS_MS = longArrayOf(2000L, 4000L, 7000L, 11000L, 16000L, 23000L, 32000L, 45000L)
    }
}
