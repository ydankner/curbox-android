package neth.iecal.curbox.topics

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.first
import neth.iecal.curbox.R
import neth.iecal.curbox.blockers.AppBlocker
import neth.iecal.curbox.blockers.KeywordBlocker
import neth.iecal.curbox.data.models.GatedSettingsField
import neth.iecal.curbox.utils.DataStoreManager

/** Approving, rejecting and describing a suggestion. Shared by the suggestions screen and its notifications. */
object TopicSuggestions {

    /** What happened to a decision, for the toast. */
    enum class Outcome { APPROVED, REJECTED, WAITS_FOR_DELAY, NO_NEWS_GROUP, NOT_APPLIED }

    /**
     * Applies or rejects a pending suggestion. Approving one that removes words blocks less, so it
     * waits for the settings change delay like any other loosening. Approving news sites adds them
     * to the chosen news group, which only ever blocks more.
     */
    suspend fun decide(context: Context, store: TopicStore, suggestion: TopicSuggestion, approve: Boolean): Outcome {
        if (approve && suggestion.kind == TopicSuggestion.KIND_ADD_TO_NEWS_GROUP) {
            if (!addToNewsGroup(context, store.read().newsGroupId, suggestion.domains)) return Outcome.NO_NEWS_GROUP
        }
        var groupChangeWaits = false
        if (approve && suggestion.kind == TopicSuggestion.KIND_CHANGE_GROUP) {
            groupChangeWaits = changeGroups(context, suggestion) ?: return Outcome.NOT_APPLIED
        }
        val result = store.update { current ->
            val pending = current.pendingSuggestions.filterNot { it.id == suggestion.id }
            if (approve) {
                current.copy(
                    topics = TopicRules.apply(current.topics, suggestion, System.currentTimeMillis()),
                    pendingSuggestions = pending,
                    approvedSuggestionIds = current.approvedSuggestionIds + suggestion.id
                )
            } else {
                current.copy(
                    pendingSuggestions = pending,
                    rejectedSuggestions = current.rejectedSuggestions + suggestion
                )
            }
        }
        return when {
            result == TopicStore.Result.WAITS_FOR_DELAY || groupChangeWaits -> Outcome.WAITS_FOR_DELAY
            approve -> Outcome.APPROVED
            else -> Outcome.REJECTED
        }
    }

    fun message(outcome: Outcome): Int = when (outcome) {
        Outcome.APPROVED -> R.string.topic_suggestion_approved
        Outcome.REJECTED -> R.string.topic_suggestion_rejected
        Outcome.WAITS_FOR_DELAY -> R.string.topic_waits_for_delay
        Outcome.NO_NEWS_GROUP -> R.string.topic_suggestion_no_news_group
        Outcome.NOT_APPLIED -> R.string.topic_suggestion_not_applied
    }

    /**
     * Applies a group change through the settings change delay, like an edit made by hand.
     * Returns true when it waits for the delay, false when it applied, and null when none of its
     * groups exist any more or the change is malformed.
     */
    private suspend fun changeGroups(context: Context, s: TopicSuggestion): Boolean? {
        val appContext = context.applicationContext
        val dataStore = DataStoreManager(appContext)
        val settings = dataStore.settings.first()
        val startedAtMs = System.currentTimeMillis()
        val field = when (s.groupType) {
            TopicSuggestion.GROUP_WEBSITE -> {
                GroupChanges.changeWebsiteGroups(settings.keywordBlockerConfig.keywordGroups, s) ?: return null
                dataStore.updateKeywordBlockerConfig { config ->
                    config.copy(keywordGroups = GroupChanges.changeWebsiteGroups(config.keywordGroups, s) ?: config.keywordGroups)
                }
                appContext.sendBroadcast(Intent(KeywordBlocker.INTENT_ACTION_REFRESH_CONFIG).setPackage(appContext.packageName))
                GatedSettingsField.KEYWORD_BLOCKER
            }
            TopicSuggestion.GROUP_APP -> {
                val changed = GroupChanges.changeAppGroups(settings.blockedAppGroups, s) ?: return null
                dataStore.updateAppGroups(changed)
                appContext.sendBroadcast(Intent(AppBlocker.INTENT_ACTION_REFRESH_APP_BLOCKER).setPackage(appContext.packageName))
                GatedSettingsField.APP_GROUPS
            }
            else -> return null
        }
        return dataStore.settings.first().settingsChangeDelayConfig2.pendingChanges
            .any { it.field == field.name && it.requestedAtMs >= startedAtMs }
    }

    /** Returns false when no news group is chosen or it was deleted. */
    private suspend fun addToNewsGroup(context: Context, groupId: String, domains: List<String>): Boolean {
        if (groupId.isBlank()) return false
        val dataStore = DataStoreManager(context.applicationContext)
        if (dataStore.settings.first().keywordBlockerConfig.keywordGroups.none { it.id == groupId }) return false
        val sites = domains.map { TopicMatcher.normalizeHost(it) }.filter { it.isNotBlank() }
        dataStore.updateKeywordBlockerConfig { config ->
            config.copy(keywordGroups = config.keywordGroups.map { group ->
                if (group.id != groupId) group
                else group.copy(selectedKeywords = (group.selectedKeywords + sites).distinct())
            })
        }
        context.sendBroadcast(Intent(KeywordBlocker.INTENT_ACTION_REFRESH_CONFIG).setPackage(context.packageName))
        return true
    }

    fun title(context: Context, topics: List<Topic>, suggestion: TopicSuggestion): String {
        val topicName = topics.find { it.id == suggestion.topicId }?.name
            ?: context.getString(R.string.topic_suggestion_unknown_topic)
        return when (suggestion.kind) {
            TopicSuggestion.KIND_NEW_TOPIC -> context.getString(R.string.topic_suggestion_new_topic, suggestion.topic?.name.orEmpty())
            TopicSuggestion.KIND_ADD_TERMS -> context.getString(R.string.topic_suggestion_add_terms, topicName)
            TopicSuggestion.KIND_ADD_DOMAINS -> context.getString(R.string.topic_suggestion_add_domains, topicName)
            TopicSuggestion.KIND_REMOVE_TERMS -> context.getString(R.string.topic_suggestion_remove_terms, topicName)
            TopicSuggestion.KIND_ADD_TO_NEWS_GROUP -> context.getString(R.string.topic_suggestion_add_to_news_group)
            TopicSuggestion.KIND_CHANGE_GROUP -> context.getString(
                if (suggestion.groupType == TopicSuggestion.GROUP_APP) R.string.topic_suggestion_change_app_group
                else R.string.topic_suggestion_change_website_group,
                suggestion.groupNames.ifEmpty { suggestion.groupIds }.joinToString(", ")
            )
            else -> suggestion.kind
        }
    }

    fun items(context: Context, suggestion: TopicSuggestion): String = when (suggestion.kind) {
        TopicSuggestion.KIND_NEW_TOPIC -> suggestion.topic?.let { (it.terms + it.domains).joinToString(", ") }.orEmpty()
        TopicSuggestion.KIND_ADD_DOMAINS, TopicSuggestion.KIND_ADD_TO_NEWS_GROUP -> suggestion.domains.joinToString(", ")
        TopicSuggestion.KIND_CHANGE_GROUP -> groupChangeItems(context, suggestion)
        else -> suggestion.terms.joinToString(", ")
    }

    /** One line per part of the change, like "Add: haaretz.co.il" and "Minutes per window: every day 3". */
    private fun groupChangeItems(context: Context, s: TopicSuggestion): String {
        fun day(key: String) =
            if (key.lowercase() == GroupChanges.EVERYDAY) context.getString(R.string.topic_suggestion_every_day)
            else key.replaceFirstChar { it.uppercase() }
        val lines = mutableListOf<String>()
        if (s.add.isNotEmpty()) lines += context.getString(R.string.topic_suggestion_change_add, s.add.joinToString(", "))
        if (s.remove.isNotEmpty()) lines += context.getString(R.string.topic_suggestion_change_remove, s.remove.joinToString(", "))
        if (s.limitMinutes.isNotEmpty()) {
            val text = s.limitMinutes.entries.joinToString(", ") { "${day(it.key)} ${it.value}" }
            lines += context.getString(R.string.topic_suggestion_change_limit, text)
        }
        if (s.windows.isNotEmpty()) {
            val text = s.windows.entries.joinToString("; ") { (key, windows) ->
                val times = windows.joinToString(", ") { it.replace("-", " to ") }
                "${day(key)} ${times.ifEmpty { context.getString(R.string.topic_suggestion_no_times) }}"
            }
            lines += context.getString(R.string.topic_suggestion_change_windows, text)
        }
        return lines.joinToString("\n")
    }

    /** One notification per suggestion, so its Approve and Reject buttons act on that suggestion only. */
    fun notificationId(suggestionId: String): Int = 7400 + (suggestionId.hashCode() and 0x7fffffff) % 500
}
