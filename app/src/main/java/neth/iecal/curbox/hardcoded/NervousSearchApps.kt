package neth.iecal.curbox.hardcoded

/** Apps whose text boxes the topic blocker reads while the user types. */
val TOPIC_TYPING_PACKAGES: Set<String> = URL_BAR_ID_LIST.keys + setOf(
    // Google app search box and the home screen search widget.
    "com.google.android.googlequicksearchbox",
    // Claude app message box.
    "com.anthropic.claude",
)

/** Chat assistant apps whose answers are read after each message, like a results page. */
val CHAT_APP_PACKAGES: Set<String> = setOf("com.anthropic.claude")

/** The same assistants in a browser, by main domain. */
val CHAT_SITE_DOMAINS: Set<String> = setOf("claude.ai")

/**
 * Words found in the view ids or descriptions of a browser's private mode toolbar. When any of
 * them shows up, nothing from that page is recorded.
 */
val PRIVATE_MODE_MARKERS = listOf("incognito", "private")

/** Search apps that show the current query in a box above their results, by package. */
val SEARCH_RESULT_BOX_IDS: Map<String, String> = mapOf(
    "com.google.android.googlequicksearchbox" to
        "com.google.android.googlequicksearchbox:id/googleapp_srp_search_box_text",
)
