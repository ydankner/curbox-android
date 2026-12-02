package neth.iecal.curbox.topics

/** Decisions about topic changes that do not need Android. */
object TopicRules {

    /**
     * True when [proposed] blocks less than [current]: an enabled topic disappears or is turned
     * off, or loses a term or a site. Such changes wait for the settings change delay, like every
     * other loosening in Curbox. Adding anything is always allowed.
     */
    fun isLoosening(current: List<Topic>, proposed: List<Topic>): Boolean {
        val proposedById = proposed.associateBy { it.id }
        for (old in current) {
            if (!old.isEnabled) continue
            val new = proposedById[old.id] ?: return true
            if (!new.isEnabled) return true
            if (!new.terms.map(::termKey).containsAll(old.terms.map(::termKey))) return true
            if (!new.domains.map(TopicMatcher::normalizeHost).containsAll(old.domains.map(TopicMatcher::normalizeHost))) return true
        }
        return false
    }

    private fun termKey(term: String) = TopicMatcher.words(term).joinToString(" ")

    /** Applies an approved suggestion. Returns the topics unchanged when it no longer fits. */
    fun apply(topics: List<Topic>, suggestion: TopicSuggestion, nowMs: Long): List<Topic> = when (suggestion.kind) {
        TopicSuggestion.KIND_NEW_TOPIC -> {
            val topic = suggestion.topic
            if (topic == null || topic.terms.isEmpty() && topic.domains.isEmpty()) {
                topics
            } else {
                val id = topic.id.ifBlank { suggestion.id }
                topics.filterNot { it.id == id } + topic.copy(
                    id = id,
                    source = Topic.SOURCE_SUGGESTED,
                    createdAtMs = nowMs,
                    isEnabled = true
                )
            }
        }
        TopicSuggestion.KIND_ADD_TERMS -> topics.map { topic ->
            if (topic.id != suggestion.topicId) topic
            else topic.copy(terms = mergeTerms(topic.terms, suggestion.terms))
        }
        TopicSuggestion.KIND_ADD_DOMAINS -> topics.map { topic ->
            if (topic.id != suggestion.topicId) topic
            else topic.copy(domains = (topic.domains + suggestion.domains).distinctBy(TopicMatcher::normalizeHost))
        }
        TopicSuggestion.KIND_REMOVE_TERMS -> topics.map { topic ->
            if (topic.id != suggestion.topicId) topic
            else {
                val removed = suggestion.terms.map(::termKey).toSet()
                topic.copy(terms = topic.terms.filterNot { termKey(it) in removed })
            }
        }
        else -> topics
    }

    fun mergeTerms(existing: List<String>, added: List<String>): List<String> =
        (existing + added.map { it.trim() }.filter { it.isNotEmpty() }).distinctBy(::termKey)

    /** Splits user input on new lines and commas, which is how the editor lists terms and sites. */
    fun parseList(text: String): List<String> =
        text.split('\n', ',').map { it.trim() }.filter { it.isNotEmpty() }
}
