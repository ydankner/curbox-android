package neth.iecal.curbox.topics

import java.text.Normalizer

/**
 * Finds which topic a piece of text or a site belongs to.
 *
 * Every term of every enabled topic is indexed once by its first word, so checking text costs a
 * few map lookups per typed word no matter how many topics exist. Sites are looked up by walking
 * the host's parent domains, which costs one lookup per dot.
 *
 * Typed text may also be split or misspelled on purpose ("anthr opik sto ck"). A loose match first
 * rewrites such words to the term words they stand for: neighboring pieces are joined, and long
 * words one typo away from a term word count as that word. Typo candidates come from an index of
 * single letter deletions, so this also stays a handful of lookups per word.
 */
class TopicMatcher(topics: List<Topic>) {

    private class Term(val words: List<String>, val topicId: String)

    private val termsByFirstWord = HashMap<String, MutableList<Term>>()
    private val topicByDomain = HashMap<String, String>()
    private val topicsById = topics.associateBy { it.id }

    /** Term words, and multi word terms written as one word, mapped to the words they stand for. */
    private val knownWords = HashMap<String, List<String>>()
    /** Each long known word and its single letter deletions, mapped to that known word. */
    private val typoIndex = HashMap<String, MutableSet<String>>()

    init {
        for (topic in topics) {
            if (!topic.isEnabled) continue
            for (term in topic.terms) {
                val words = words(term)
                if (words.isEmpty()) continue
                termsByFirstWord.getOrPut(words[0]) { mutableListOf() }.add(Term(words, topic.id))
                for (word in words) addKnownWord(word, listOf(word))
                if (words.size > 1) addKnownWord(words.joinToString(""), words)
            }
            for (domain in topic.domains) {
                val host = normalizeHost(domain)
                if (host.isNotEmpty()) topicByDomain.putIfAbsent(host, topic.id)
            }
        }
    }

    private fun addKnownWord(key: String, words: List<String>) {
        if (key.length < MIN_JOINED_LENGTH) return
        knownWords.putIfAbsent(key, words)
        if (key.length >= MIN_TYPO_LENGTH) {
            for (variant in deletions(key) + key) typoIndex.getOrPut(variant) { HashSet() }.add(key)
        }
    }

    val isEmpty: Boolean get() = termsByFirstWord.isEmpty() && topicByDomain.isEmpty()

    /**
     * The first topic named in [text]. While the user is still typing, the last word may be half
     * written ("stock" on the way to "stockholm"), so [includeLastWord] false skips a last word
     * that has no space after it. [loose] also accepts split and misspelled words; text written by
     * others, like a results page, is matched exactly.
     */
    fun matchText(text: String, includeLastWord: Boolean = true, loose: Boolean = true): Topic? {
        var words = words(text)
        if (words.isEmpty()) return null
        if (!includeLastWord && !endsWithSeparator(text)) words = words.dropLast(1)
        if (loose && knownWords.isNotEmpty()) words = rewriteLoose(words)

        for (start in words.indices) {
            for (candidate in variants(words[start])) {
                val terms = termsByFirstWord[candidate] ?: continue
                for (term in terms) {
                    if (restMatches(term.words, words, start)) return topicsById[term.topicId]
                }
            }
        }
        return null
    }

    /** The topic that lists [host] or one of its parent domains. */
    fun matchDomain(host: String): Topic? {
        var current = normalizeHost(host)
        while (current.contains('.')) {
            topicByDomain[current]?.let { return topicsById[it] }
            current = current.substringAfter('.')
        }
        return null
    }

    /**
     * Replaces split and misspelled words with the term words they stand for: "sto ck" becomes
     * "stock", "anthropik" becomes "anthropic", "anthropicstock" becomes "anthropic stock".
     * Pieces of one letter are never joined, so "i ran" stays two words.
     */
    internal fun rewriteLoose(words: List<String>): List<String> {
        val result = ArrayList<String>(words.size)
        var i = 0
        while (i < words.size) {
            var taken = 0
            for (count in MAX_JOINED_PIECES downTo 1) {
                if (i + count > words.size) continue
                val pieces = words.subList(i, i + count)
                if (count > 1 && pieces.any { it.length < 2 }) continue
                val replacement = lookUpLoose(pieces.joinToString("")) ?: continue
                result.addAll(replacement)
                taken = count
                break
            }
            if (taken == 0) {
                result.add(words[i])
                taken = 1
            }
            i += taken
        }
        return result
    }

    private fun lookUpLoose(joined: String): List<String>? {
        for (variant in variants(joined)) {
            knownWords[variant]?.let { return it }
        }
        for (variant in variants(joined)) {
            if (variant.length < MIN_TYPO_LENGTH - 1) continue
            val candidates = HashSet<String>()
            for (deleted in deletions(variant) + variant) typoIndex[deleted]?.let { candidates.addAll(it) }
            val best = candidates.firstOrNull { isOneTypoApart(variant, it) } ?: continue
            return knownWords[best]
        }
        return null
    }

    private fun restMatches(termWords: List<String>, words: List<String>, start: Int): Boolean {
        if (start + termWords.size > words.size) return false
        for (i in 1 until termWords.size) {
            if (termWords[i] !in variants(words[start + i])) return false
        }
        return true
    }

    companion object {
        /** Joined pieces and known words shorter than this are ignored, so "ta se" is not joined. */
        private const val MIN_JOINED_LENGTH = 4
        /** Words shorter than this have too many real neighbors ("stock", "stick") for typos. */
        private const val MIN_TYPO_LENGTH = 7
        private const val MAX_JOINED_PIECES = 3

        private fun deletions(word: String): List<String> =
            word.indices.map { word.removeRange(it, it + 1) }

        /** One letter changed, added, removed, or two neighbors swapped. */
        internal fun isOneTypoApart(a: String, b: String): Boolean {
            if (a == b) return true
            val (short, long) = if (a.length <= b.length) a to b else b to a
            if (long.length - short.length > 1) return false
            var start = 0
            while (start < short.length && short[start] == long[start]) start++
            if (short.length == long.length) {
                if (short.substring(start + 1) == long.substring(start + 1)) return true
                return start + 1 < short.length &&
                    short[start] == long[start + 1] && short[start + 1] == long[start] &&
                    short.substring(start + 2) == long.substring(start + 2)
            }
            return short.substring(start) == long.substring(start + 1)
        }

        private val HEBREW_FINALS = mapOf('ך' to 'כ', 'ם' to 'מ', 'ן' to 'נ', 'ף' to 'פ', 'ץ' to 'צ')
        /** Letters Hebrew attaches to the front of a word: and, the, in, to, from, that, as. */
        private const val HEBREW_PREFIXES = "והבלמשכ"
        /** Removed instead of splitting words, so "נאסד"ק", "s&p" and "don't" stay one word. */
        private val JOINERS = setOf('\'', '"', '׳', '״', '’', '‘', '`', '&')
        private val COMBINING_MARKS = Regex("\\p{M}+")

        fun normalize(text: String): String {
            val decomposed = Normalizer.normalize(text, Normalizer.Form.NFKD)
            val withoutMarks = COMBINING_MARKS.replace(decomposed, "")
            val sb = StringBuilder(withoutMarks.length)
            for (c in withoutMarks.lowercase()) {
                if (c in JOINERS) continue
                sb.append(HEBREW_FINALS[c] ?: c)
            }
            return sb.toString()
        }

        fun words(text: String): List<String> =
            normalize(text).split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }

        private fun endsWithSeparator(text: String): Boolean {
            val last = text.lastOrNull() ?: return false
            return !last.isLetterOrDigit() && last !in JOINERS
        }

        /**
         * The forms a typed word may take for an indexed term: itself, without up to two Hebrew
         * prefix letters ("והבורסה" → "בורסה"), and without an English plural "s".
         */
        internal fun variants(word: String): List<String> {
            val result = ArrayList<String>(4)
            result.add(word)
            var stripped = word
            repeat(2) {
                if (stripped.length > 3 && stripped[0] in HEBREW_PREFIXES) {
                    stripped = stripped.substring(1)
                    result.add(stripped)
                }
            }
            if (word.length > 3 && word.endsWith('s') && word[0] in 'a'..'z') {
                result.add(word.dropLast(1))
            }
            return result
        }

        fun normalizeHost(host: String): String = host.trim().lowercase()
            .removePrefix("https://").removePrefix("http://")
            .substringBefore('/').substringBefore(':')
            .removePrefix("www.").trimEnd('.')
    }
}
