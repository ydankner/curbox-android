package neth.iecal.curbox.topics

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.first
import neth.iecal.curbox.R
import neth.iecal.curbox.blockers.KeywordBlocker
import neth.iecal.curbox.utils.DataStoreManager

/** Approving, rejecting and describing a suggestion. Shared by the suggestions screen and its notifications. */
object TopicSuggestions {

    /** What happened to a decision, for the toast. */
    enum class Outcome { APPROVED, REJECTED, WAITS_FOR_DELAY, NO_NEWS_GROUP }

    /**
     * Applies or rejects a pending suggestion. Approving one that removes words blocks less, so it
     * waits for the settings change delay like any other loosening. Approving news sites adds them
     * to the chosen news group, which only ever blocks more.
     */
    suspend fun decide(context: Context, store: TopicStore, suggestion: TopicSuggestion, approve: Boolean): Outcome {
        if (approve && suggestion.kind == TopicSuggestion.KIND_ADD_TO_NEWS_GROUP) {
            if (!addToNewsGroup(context, store.read().newsGroupId, suggestion.domains)) return Outcome.NO_NEWS_GROUP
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
            result == TopicStore.Result.WAITS_FOR_DELAY -> Outcome.WAITS_FOR_DELAY
            approve -> Outcome.APPROVED
            else -> Outcome.REJECTED
        }
    }

    fun message(outcome: Outcome): Int = when (outcome) {
        Outcome.APPROVED -> R.string.topic_suggestion_approved
        Outcome.REJECTED -> R.string.topic_suggestion_rejected
        Outcome.WAITS_FOR_DELAY -> R.string.topic_waits_for_delay
        Outcome.NO_NEWS_GROUP -> R.string.topic_suggestion_no_news_group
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
            else -> suggestion.kind
        }
    }

    fun items(suggestion: TopicSuggestion): String = when (suggestion.kind) {
        TopicSuggestion.KIND_NEW_TOPIC -> suggestion.topic?.let { (it.terms + it.domains).joinToString(", ") }.orEmpty()
        TopicSuggestion.KIND_ADD_DOMAINS, TopicSuggestion.KIND_ADD_TO_NEWS_GROUP -> suggestion.domains.joinToString(", ")
        else -> suggestion.terms.joinToString(", ")
    }

    /** One notification per suggestion, so its Approve and Reject buttons act on that suggestion only. */
    fun notificationId(suggestionId: String): Int = 7400 + (suggestionId.hashCode() and 0x7fffffff) % 500
}
