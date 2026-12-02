package neth.iecal.curbox.topics

import android.content.Context
import neth.iecal.curbox.R

/** Approving, rejecting and describing a suggestion. Shared by the suggestions screen and its notifications. */
object TopicSuggestions {

    /**
     * Applies or rejects a pending suggestion. Approving one that removes words blocks less, so it
     * waits for the settings change delay like any other loosening.
     */
    suspend fun decide(store: TopicStore, suggestion: TopicSuggestion, approve: Boolean): TopicStore.Result =
        store.update { current ->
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

    fun title(context: Context, topics: List<Topic>, suggestion: TopicSuggestion): String {
        val topicName = topics.find { it.id == suggestion.topicId }?.name
            ?: context.getString(R.string.topic_suggestion_unknown_topic)
        return when (suggestion.kind) {
            TopicSuggestion.KIND_NEW_TOPIC -> context.getString(R.string.topic_suggestion_new_topic, suggestion.topic?.name.orEmpty())
            TopicSuggestion.KIND_ADD_TERMS -> context.getString(R.string.topic_suggestion_add_terms, topicName)
            TopicSuggestion.KIND_ADD_DOMAINS -> context.getString(R.string.topic_suggestion_add_domains, topicName)
            TopicSuggestion.KIND_REMOVE_TERMS -> context.getString(R.string.topic_suggestion_remove_terms, topicName)
            else -> suggestion.kind
        }
    }

    fun items(suggestion: TopicSuggestion): String = when (suggestion.kind) {
        TopicSuggestion.KIND_NEW_TOPIC -> suggestion.topic?.let { (it.terms + it.domains).joinToString(", ") }.orEmpty()
        TopicSuggestion.KIND_ADD_DOMAINS -> suggestion.domains.joinToString(", ")
        else -> suggestion.terms.joinToString(", ")
    }

    /** One notification per suggestion, so its Approve and Reject buttons act on that suggestion only. */
    fun notificationId(suggestionId: String): Int = 7400 + (suggestionId.hashCode() and 0x7fffffff) % 500
}
