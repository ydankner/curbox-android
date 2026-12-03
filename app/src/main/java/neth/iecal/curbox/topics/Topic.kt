package neth.iecal.curbox.topics

/**
 * A subject the user does not want to look up, such as "Iran" or "Stocks". Curbox blocks it
 * while it is being typed into a search box or the Claude app, in search result addresses,
 * and on the listed sites.
 */
data class Topic(
    val id: String = "",
    val name: String = "",
    val category: String = "",
    /** Words or short phrases, in any language. Matching ignores case, niqqud and Hebrew prefixes. */
    val terms: List<String> = emptyList(),
    /** Site addresses such as "investing.com". Subdomains are included. */
    val domains: List<String> = emptyList(),
    val isEnabled: Boolean = true,
    /** [SOURCE_MANUAL] or [SOURCE_SUGGESTED]. */
    val source: String = SOURCE_MANUAL,
    val createdAtMs: Long = 0L,
) {
    companion object {
        const val SOURCE_MANUAL = "manual"
        const val SOURCE_SUGGESTED = "suggested"
    }
}

/**
 * A rule change proposed by the daily review. It only takes effect after the user approves it.
 * [kind] says what it does; the other fields hold what it needs.
 */
data class TopicSuggestion(
    val id: String = "",
    val kind: String = KIND_NEW_TOPIC,
    /** The topic it changes, for every kind except [KIND_NEW_TOPIC]. */
    val topicId: String = "",
    /** The complete topic, for [KIND_NEW_TOPIC]. */
    val topic: Topic? = null,
    val terms: List<String> = emptyList(),
    val domains: List<String> = emptyList(),
    /** Why the review proposes it, in plain words. */
    val reason: String = "",
    /** What it saw, for example "searched 'ta35 today' 3 times around 7 to 8". */
    val evidence: String = "",
) {
    companion object {
        const val KIND_NEW_TOPIC = "new_topic"
        const val KIND_ADD_TERMS = "add_terms"
        const val KIND_ADD_DOMAINS = "add_domains"
        /** Loosens a topic after a wrong block, so it waits for the settings change delay. */
        const val KIND_REMOVE_TERMS = "remove_terms"
        /** Adds news sites to the website group chosen as [TopicLibrary.newsGroupId]. */
        const val KIND_ADD_TO_NEWS_GROUP = "add_to_news_group"
    }
}

/** Everything the topic feature stores. Lives in its own file so large rule sets never slow settings. */
data class TopicLibrary(
    val topics: List<Topic> = emptyList(),
    /** Suggestions waiting for a decision. */
    val pendingSuggestions: List<TopicSuggestion> = emptyList(),
    /** Ids already approved or rejected, so the review does not propose them again. */
    val approvedSuggestionIds: List<String> = emptyList(),
    val rejectedSuggestions: List<TopicSuggestion> = emptyList(),
    /** The app Curbox opens after it blocks something. Empty opens nothing. */
    val alternativeAppPackage: String = DEFAULT_ALTERNATIVE_APP,
    /** Issue time of the newest suggestion file applied, so an old file is never applied again. */
    val lastSuggestionsIssuedAtMs: Long = 0L,
    val isSeeded: Boolean = false,
    /**
     * Id of the website group that limits news. The review sees its times and sites, and may suggest
     * adding news sites that are missing from it. Empty means none.
     */
    val newsGroupId: String = "",
) {
    companion object {
        const val DEFAULT_ALTERNATIVE_APP = "com.dayoneapp.dayone"
    }
}
