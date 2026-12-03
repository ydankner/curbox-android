package neth.iecal.curbox.topics.exchange

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.edit
import com.google.gson.Gson
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.ScheduledUsageConfig
import neth.iecal.curbox.data.models.TimeInterval
import neth.iecal.curbox.topics.SearchHistory
import neth.iecal.curbox.topics.SuggestionActionReceiver
import neth.iecal.curbox.topics.Topic
import neth.iecal.curbox.topics.TopicLibrary
import neth.iecal.curbox.topics.TopicStore
import neth.iecal.curbox.topics.TopicSuggestion
import neth.iecal.curbox.topics.TopicSuggestions
import neth.iecal.curbox.ui.activity.FragmentActivity
import neth.iecal.curbox.ui.fragments.main.reducers.topics.TopicSuggestionsFragment
import neth.iecal.curbox.utils.DataStoreManager
import kotlinx.coroutines.flow.first
import java.io.File
import java.security.MessageDigest

/**
 * Prepares what the relay app uploads and takes in what it downloads. Runs in the main process.
 *
 * Repository layout (paths are shared with the relay and the review):
 * - `keys/phone.pub.pem`: the phone's public key, so the review can encrypt suggestions.
 * - `inbox/digest-YYYY-MM-DD.json`: one finished day, for the review and the recovery key.
 * - `backup/library.json`: the topic library, for the review and the recovery key.
 * - `backup/settings.json`: all other Curbox settings, for the recovery key only.
 * - `outbox/suggestions.json`: signed suggestions from the review, encrypted to the phone.
 */
class ExchangeHub(context: Context) {

    data class OutFile(val path: String, val content: String, val token: String)

    data class SuggestionsPayload(
        val issuedAtMs: Long = 0L,
        val suggestions: List<TopicSuggestion> = emptyList(),
    )

    data class LibraryBackup(
        val createdAtMs: Long = 0L,
        val library: TopicLibrary = TopicLibrary(),
        /** The website group chosen for news, for the review only. A restore ignores it. */
        val newsGroup: NewsGroupSummary? = null,
    )

    /**
     * What the review needs to know about the news group. [windows] are the times its allowance
     * applies, as "HH:MM-HH:MM", and [limitMinutes] is the allowance in each window separately; 0 means the sites
     * are fully blocked then. Keys are "everyday" or a weekday name. Outside the windows the sites
     * are open.
     */
    data class NewsGroupSummary(
        val name: String = "",
        val isActive: Boolean = false,
        val windows: Map<String, List<String>> = emptyMap(),
        val limitMinutes: Map<String, Long> = emptyMap(),
        val sites: List<String> = emptyList(),
    )

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("topic_exchange_state", Context.MODE_PRIVATE)
    private val keys = ExchangeKeys(appContext)
    private val store = TopicStore(appContext)
    private val history = SearchHistory(appContext)
    private val gson = Gson()
    private val pendingRestoreFile = File(appContext.filesDir, "topics/pending_restore.json")

    /**
     * Everything that changed since the relay last confirmed an upload. With [includeToday], today's
     * digest so far is added under a separate "-partial" name, so the full day still goes up once it
     * is over. The user asks for this from the relay.
     */
    suspend fun outbox(includeToday: Boolean = false): List<OutFile> {
        val files = mutableListOf<OutFile>()
        val recipients = keys.reviewAndRecoveryRecipients()

        val phonePem = ExchangeCrypto.publicKeyToPem(keys.phonePublicKey)
        addIfChanged(files, PATH_PHONE_KEY, phonePem) { phonePem }

        for (day in history.finishedDays()) {
            val path = "inbox/digest-${day.day}.json"
            if (prefs.getBoolean(sentKey(path), false)) continue
            val plain = gson.toJson(day)
            files += OutFile(path, ExchangeCrypto.seal(plain.toByteArray(), "digest:${day.day}", recipients), "$path|sent")
        }

        if (includeToday) {
            history.today()?.let { day ->
                val name = "${day.day}-partial"
                val plain = gson.toJson(day)
                addIfChanged(files, "inbox/digest-$name.json", plain) {
                    ExchangeCrypto.seal(plain.toByteArray(), "digest:$name", recipients)
                }
            }
        }

        store.ensureSaved()
        val library = store.read()
        val newsGroup = newsGroupSummary(library.newsGroupId)
        val libraryPlain = gson.toJson(library) + gson.toJson(newsGroup)
        addIfChanged(files, PATH_LIBRARY_BACKUP, libraryPlain) {
            ExchangeCrypto.seal(
                gson.toJson(LibraryBackup(System.currentTimeMillis(), library, newsGroup)).toByteArray(),
                PURPOSE_LIBRARY,
                recipients
            )
        }

        val settingsPlain = DataStoreManager(appContext).exportSettingsBackup()
        addIfChanged(files, PATH_SETTINGS_BACKUP, settingsPlain) {
            ExchangeCrypto.seal(
                settingsPlain.toByteArray(),
                PURPOSE_SETTINGS,
                listOf(ExchangeCrypto.Recipient.Secret(ExchangeCrypto.KID_RECOVERY, keys.recoveryKey()))
            )
        }
        return files
    }

    /** The relay calls this with the tokens of files it uploaded. */
    fun acknowledge(tokens: List<String>) {
        prefs.edit {
            for (token in tokens) {
                val path = token.substringBefore('|')
                val value = token.substringAfter('|')
                if (value == "sent") putBoolean(sentKey(path), true) else putString(hashKey(path), value)
            }
        }
    }

    /** Checks, decrypts and queues suggestions. Returns how many are new. */
    fun receiveSuggestions(signedJson: String): Int {
        val envelope = ExchangeCrypto.verify(signedJson, keys.signingKey)
        val plain = ExchangeCrypto.openWithPrivateKey(
            envelope, ExchangeCrypto.KID_PHONE, keys.phonePrivateKey, PURPOSE_SUGGESTIONS
        )
        val payload = gson.fromJson(plain.decodeToString(), SuggestionsPayload::class.java) ?: return 0
        var fresh = emptyList<TopicSuggestion>()
        var topics = emptyList<Topic>()
        store.update(isDelayEnabled = false) { library ->
            if (payload.issuedAtMs <= library.lastSuggestionsIssuedAtMs) return@update library
            val known = library.approvedSuggestionIds.toSet() +
                library.rejectedSuggestions.map { it.id } +
                library.pendingSuggestions.map { it.id }
            fresh = payload.suggestions.map(::sanitize).filter { it.id.isNotBlank() && it.id !in known }
            topics = library.topics
            library.copy(
                pendingSuggestions = library.pendingSuggestions + fresh,
                lastSuggestionsIssuedAtMs = payload.issuedAtMs
            )
        }
        if (fresh.isNotEmpty()) notifySuggestions(fresh, topics)
        return fresh.size
    }

    fun receiveRestore(envelopeJson: String) {
        pendingRestoreFile.parentFile?.mkdirs()
        pendingRestoreFile.writeText(envelopeJson)
    }

    val hasPendingRestore: Boolean get() = pendingRestoreFile.exists()

    /**
     * Restores the library and, when the relay also fetched it, the settings backup. Changes that
     * block less still wait for the settings change delay.
     */
    suspend fun restore(recoveryKey: ByteArray): TopicStore.Result {
        val bundle = gson.fromJson(pendingRestoreFile.readText(), RestoreBundle::class.java)
        val libraryPlain = ExchangeCrypto.openWithSecret(
            bundle.library, ExchangeCrypto.KID_RECOVERY, recoveryKey, PURPOSE_LIBRARY
        )
        val backup = gson.fromJson(libraryPlain.decodeToString(), LibraryBackup::class.java)
        if (bundle.settings.isNotBlank()) {
            val settingsPlain = ExchangeCrypto.openWithSecret(
                bundle.settings, ExchangeCrypto.KID_RECOVERY, recoveryKey, PURPOSE_SETTINGS
            )
            DataStoreManager(appContext).importSettingsBackup(settingsPlain.decodeToString())
        }
        val isDelayEnabled = DataStoreManager(appContext).settings.first().settingsChangeDelayConfig2.isEnabled
        val result = store.replace(backup.library, isDelayEnabled)
        keys.storeRecoveryKey(recoveryKey)
        pendingRestoreFile.delete()
        return result
    }

    /** What the relay hands over for a restore: both backup envelopes as downloaded. */
    data class RestoreBundle(val library: String = "", val settings: String = "")

    private suspend fun newsGroupSummary(groupId: String): NewsGroupSummary? {
        if (groupId.isBlank()) return null
        val group = DataStoreManager(appContext).settings.first().keywordBlockerConfig.keywordGroups
            .find { it.id == groupId } ?: return null
        val config = group.config ?: ScheduledUsageConfig()
        val schedule = config.schedule
        val windows = if (schedule.isEveryday) {
            mapOf(EVERYDAY to schedule.everydayIntervals.map(::formatInterval))
        } else {
            WEEKDAYS.indices.associate { day ->
                WEEKDAYS[day] to schedule.dailyIntervals[day].orEmpty().map(::formatInterval)
            }
        }
        val usage = config.usage
        val limits = if (usage.isDailyUniform) {
            mapOf(EVERYDAY to usage.uniformLimit)
        } else {
            WEEKDAYS.indices.associate { day -> WEEKDAYS[day] to usage.dailyLimits.getOrElse(day) { 0L } }
        }
        return NewsGroupSummary(group.name, group.isActive, windows, limits, group.selectedKeywords)
    }

    private fun formatInterval(i: TimeInterval) =
        "%02d:%02d-%02d:%02d".format(i.startHour, i.startMinute, i.endHour, i.endMinute)

    private fun addIfChanged(files: MutableList<OutFile>, path: String, plain: String, seal: () -> String) {
        val hash = sha256(plain)
        if (prefs.getString(hashKey(path), null) == hash) return
        files += OutFile(path, seal(), "$path|$hash")
    }

    @Suppress("SENSELESS_COMPARISON", "USELESS_ELVIS")
    private fun sanitize(s: TopicSuggestion): TopicSuggestion = s.copy(
        id = s.id ?: "",
        kind = s.kind ?: "",
        topicId = s.topicId ?: "",
        terms = s.terms ?: emptyList(),
        domains = s.domains ?: emptyList(),
        reason = s.reason ?: "",
        evidence = s.evidence ?: "",
        topic = s.topic?.let { t ->
            t.copy(
                id = t.id ?: "",
                name = t.name ?: "",
                category = t.category ?: "",
                terms = t.terms ?: emptyList(),
                domains = t.domains ?: emptyList(),
            )
        }
    )

    /** One notification per new suggestion, with Approve and Reject buttons that work without opening Curbox. */
    private fun notifySuggestions(fresh: List<TopicSuggestion>, topics: List<Topic>) {
        try {
            val manager = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    appContext.getString(R.string.topic_suggestions_channel_name),
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
            val open = PendingIntent.getActivity(
                appContext,
                1,
                Intent(appContext, FragmentActivity::class.java)
                    .putExtra("fragment", TopicSuggestionsFragment.FRAGMENT_ID)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            for (suggestion in fresh) {
                val id = TopicSuggestions.notificationId(suggestion.id)
                val items = TopicSuggestions.items(suggestion)
                val details = listOf(items, suggestion.reason).filter { it.isNotBlank() }.joinToString("\n")
                val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
                    .setSmallIcon(R.drawable.icon)
                    .setContentTitle(TopicSuggestions.title(appContext, topics, suggestion))
                    .setContentText(items)
                    .setStyle(NotificationCompat.BigTextStyle().bigText(details))
                    .setContentIntent(open)
                    .setGroup(CHANNEL_ID)
                    .addAction(0, appContext.getString(R.string.topic_suggestion_approve), decisionIntent(suggestion.id, id, true))
                    .addAction(0, appContext.getString(R.string.topic_suggestion_reject), decisionIntent(suggestion.id, id, false))
                    .build()
                manager.notify(id, notification)
            }
        } catch (e: Exception) {
            Log.w("ExchangeHub", "Could not show the suggestions notification", e)
        }
    }

    private fun decisionIntent(suggestionId: String, notificationId: Int, approve: Boolean): PendingIntent =
        PendingIntent.getBroadcast(
            appContext,
            notificationId * 2 + if (approve) 1 else 0,
            Intent(appContext, SuggestionActionReceiver::class.java)
                .putExtra(SuggestionActionReceiver.EXTRA_SUGGESTION_ID, suggestionId)
                .putExtra(SuggestionActionReceiver.EXTRA_APPROVE, approve),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun sentKey(path: String) = "sent_$path"
    private fun hashKey(path: String) = "hash_$path"

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        const val PATH_PHONE_KEY = "keys/phone.pub.pem"
        const val PATH_LIBRARY_BACKUP = "backup/library.json"
        const val PATH_SETTINGS_BACKUP = "backup/settings.json"
        const val PATH_SUGGESTIONS = "outbox/suggestions.json"
        const val PURPOSE_LIBRARY = "backup:library"
        const val PURPOSE_SETTINGS = "backup:settings"
        const val PURPOSE_SUGGESTIONS = "suggestions"
        private const val CHANNEL_ID = "topic_suggestions"
        private const val EVERYDAY = "everyday"
        /** Index 0 is Sunday, like the website blocker's own settings. */
        private val WEEKDAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")
    }
}
