package neth.iecal.curbox.topics

import java.net.URLDecoder

/** Reduces addresses to what may leave the phone. Pure, so it can be unit tested. */
object WebText {

    /** Second level names that act like a top level one, so "ynet.co.il" stays whole. */
    private val TWO_PART_SUFFIXES = setOf(
        "co.il", "org.il", "ac.il", "gov.il", "net.il", "muni.il", "k12.il", "idf.il",
        "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk",
        "com.au", "net.au", "org.au", "co.nz", "co.jp", "co.za", "com.br", "com.tr", "com.cn"
    )

    /** "news.ynet.co.il/article/123" becomes "ynet.co.il". */
    fun mainDomain(hostOrUrl: String): String {
        val host = TopicMatcher.normalizeHost(hostOrUrl)
        val parts = host.split('.').filter { it.isNotEmpty() }
        if (parts.size <= 2) return parts.joinToString(".")
        val lastTwo = parts.takeLast(2).joinToString(".")
        val keep = if (lastTwo in TWO_PART_SUFFIXES) 3 else 2
        return parts.takeLast(keep).joinToString(".")
    }

    private val SEARCH_PARAMS = mapOf(
        "google." to "q",
        "bing.com" to "q",
        "duckduckgo.com" to "q",
        "search.brave.com" to "q",
        "startpage.com" to "query",
        "ecosia.org" to "q",
        "yandex." to "text",
        "youtube.com" to "search_query",
    )

    /**
     * The search text in a results address such as "google.com/search?q=iran+news", or null when
     * the address is not a search. Accepts the "host/path?query" form the website tracker emits.
     */
    fun searchQuery(urlIdentifier: String): String? {
        val withoutScheme = urlIdentifier.substringAfter("://")
        val host = withoutScheme.substringBefore('/').substringBefore('?').lowercase().removePrefix("www.")
        val query = withoutScheme.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        val param = SEARCH_PARAMS.entries.firstOrNull { (marker, _) ->
            if (marker.endsWith('.')) host.startsWith(marker) || host.contains(".$marker")
            else host == marker || host.endsWith(".$marker")
        }?.value ?: return null
        val raw = query.split('&').firstOrNull { it.startsWith("$param=") }?.substringAfter('=') ?: return null
        val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrNull() ?: return null
        return decoded.trim().ifEmpty { null }
    }

    /**
     * Address bar text that is not an address is a search. "ynet.co.il" is an address,
     * "iran news" is not.
     */
    fun looksLikeAddress(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.contains(' ')) return false
        return trimmed.startsWith("http://") || trimmed.startsWith("https://") ||
            Regex("^[\\w-]+(\\.[\\w-]+)+(/.*)?$").matches(trimmed)
    }
}
