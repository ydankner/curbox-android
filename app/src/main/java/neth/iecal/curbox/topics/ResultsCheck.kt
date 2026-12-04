package neth.iecal.curbox.topics

/**
 * Decides whether a search results page is about a blocked topic, from the text on screen. The
 * search engine already fixes typos and abbreviations, so its correction line ("Showing results
 * for anthropic stock") and its result titles name the topic even when the typed search did not.
 * Pure, so it can be unit tested.
 */
object ResultsCheck {

    data class Hit(val topic: Topic, val text: String)

    /** Text that comes right before the engine's corrected search. Matched in lower case. */
    private val CORRECTION_MARKERS = listOf(
        "showing results for",
        "including results for",
        "did you mean",
        "search for this instead",
        "מציג תוצאות עבור",
        "מוצגות תוצאות עבור",
        "כולל תוצאות עבור",
        "האם התכוונת",
    )

    /** Text that starts the original, uncorrected search, where the corrected one ends. */
    private val CORRECTION_ENDS = listOf("search instead for", "חפש במקום", "חיפוש במקום")

    /** Longer text is a snippet or a paragraph, not a title or a correction. */
    private const val MAX_TEXT_LENGTH = 200

    /**
     * The topic the page is about, or null. [texts] is the page's text in reading order. A topic
     * counts when the corrected search names it, or when at least [minTitles] separate texts on
     * the page name the same topic, so one stray headline is not enough.
     */
    fun find(matcher: TopicMatcher, texts: List<String>, query: String, minTitles: Int = 3): Hit? {
        correctedSearch(texts)?.let { corrected ->
            matcher.matchText(corrected, includeLastWord = true, loose = false)?.let { return Hit(it, corrected) }
        }
        val queryKey = query.trim().lowercase()
        val counts = HashMap<String, Int>()
        val firstText = HashMap<String, String>()
        val seen = HashSet<String>()
        for (raw in texts) {
            val text = raw.trim()
            if (text.length > MAX_TEXT_LENGTH) continue
            val key = text.lowercase()
            if (key == queryKey || !seen.add(key)) continue
            val topic = matcher.matchText(text, includeLastWord = true, loose = false) ?: continue
            val count = (counts[topic.id] ?: 0) + 1
            counts[topic.id] = count
            firstText.putIfAbsent(topic.id, text)
            if (count >= minTitles) return Hit(topic, firstText.getValue(topic.id))
        }
        return null
    }

    /** The search the engine says it actually ran, or null when it corrected nothing. */
    fun correctedSearch(texts: List<String>): String? {
        for ((i, raw) in texts.withIndex()) {
            val lower = raw.lowercase()
            val marker = CORRECTION_MARKERS.firstOrNull { lower.contains(it) } ?: continue
            val parts = mutableListOf(cutAtEnd(raw.substring(lower.indexOf(marker) + marker.length)))
            // The corrected words are often separate links right after the marker.
            if (parts[0].isBlank() || isOnlyPunctuation(parts[0])) {
                parts.clear()
                for (next in texts.drop(i + 1).take(4)) {
                    val nextLower = next.lowercase()
                    if (CORRECTION_ENDS.any { nextLower.contains(it) } || next.length > 60) break
                    parts += next
                }
            }
            val corrected = parts.joinToString(" ").trim().trim(':', '?', '.', ' ')
            if (corrected.isNotEmpty()) return corrected
        }
        return null
    }

    /**
     * The topic a chat assistant's answer is about, or null. An answer spells the topic out even
     * when the question was misspelled. [texts] is the chat screen's text; sentences in [ignore]
     * were on screen before the message was sent, so an old answer does not block a new question.
     * A topic counts when at least [minSentences] separate sentences name it.
     */
    fun findInChat(matcher: TopicMatcher, texts: List<String>, ignore: Set<String>, minSentences: Int = 2): Hit? {
        val counts = HashMap<String, Int>()
        val firstText = HashMap<String, String>()
        for ((key, sentence) in sentences(texts)) {
            if (key in ignore) continue
            val topic = matcher.matchText(sentence, includeLastWord = true, loose = false) ?: continue
            val count = (counts[topic.id] ?: 0) + 1
            counts[topic.id] = count
            firstText.putIfAbsent(topic.id, sentence)
            if (count >= minSentences) return Hit(topic, firstText.getValue(topic.id))
        }
        return null
    }

    /** The lower case keys of every sentence in [texts], to pass to [findInChat] as `ignore`. */
    fun chatSentenceKeys(texts: List<String>): Set<String> = sentences(texts).keys

    /** Distinct sentences by lower case key. Apps put a whole answer in one text or a paragraph per text. */
    private fun sentences(texts: List<String>): Map<String, String> {
        val result = LinkedHashMap<String, String>()
        for (text in texts) {
            for (line in text.split('\n')) {
                for (part in line.split(SENTENCE_END)) {
                    val sentence = part.trim()
                    if (sentence.length >= 3) result.putIfAbsent(sentence.lowercase(), sentence)
                }
            }
        }
        return result
    }

    private val SENTENCE_END = Regex("(?<=[.!?])\\s+")

    private fun cutAtEnd(text: String): String {
        val lower = text.lowercase()
        val end = CORRECTION_ENDS.map { lower.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return text
        return text.substring(0, end)
    }

    private fun isOnlyPunctuation(text: String) = text.none { it.isLetterOrDigit() }
}
