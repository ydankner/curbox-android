package neth.iecal.curbox.topics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TopicMatcherTest {
    private val matcher = TopicMatcher(SeedTopics.all(0L))

    private fun topicOf(text: String, includeLastWord: Boolean = true) =
        matcher.matchText(text, includeLastWord)?.id

    @Test
    fun englishAndHebrewTermsMatch() {
        assertEquals("seed_iran", topicOf("latest iran news"))
        assertEquals("seed_iran", topicOf("מה קורה באיראן"))
        assertEquals("seed_coalition", topicOf("הרכבת הממשלה החדשה"))
        assertEquals("seed_stocks", topicOf("NVDA stock price"))
    }

    @Test
    fun hebrewPrefixesFinalLettersAndNiqqudAreIgnored() {
        assertEquals("seed_stocks", topicOf("והבורסה היום"))
        assertEquals("seed_iran", topicOf("אִירָן"))
        assertEquals("seed_stocks", topicOf("נאסדק"))
        assertEquals("seed_stocks", topicOf("מדד ת״א"))
    }

    @Test
    fun pluralsAndPunctuationMatch() {
        assertEquals("seed_stocks", topicOf("best stocks?"))
        assertEquals("seed_stocks", topicOf("S&P 500 today"))
    }

    @Test
    fun wordsInsideOtherWordsDoNotMatch() {
        assertNull(topicOf("stockholm weather"))
        assertNull(topicOf("iraq"))
        assertNull(topicOf("pirate"))
    }

    @Test
    fun halfTypedLastWordWaitsForAPause() {
        assertNull(topicOf("weather stock", includeLastWord = false))
        assertEquals("seed_stocks", topicOf("weather stock ", includeLastWord = false))
        assertEquals("seed_stocks", topicOf("weather stock", includeLastWord = true))
    }

    @Test
    fun multiWordTermsNeedEveryWord() {
        assertNull(topicOf("coalition of the willing"))
        assertEquals("seed_coalition", topicOf("israel coalition talks"))
    }

    @Test
    fun domainsMatchSubdomainsButNotLookalikes() {
        assertEquals("seed_stocks", matcher.matchDomain("www.investing.com")?.id)
        assertEquals("seed_stocks", matcher.matchDomain("il.investing.com")?.id)
        assertNull(matcher.matchDomain("notinvesting.com"))
        assertNull(matcher.matchDomain("yahoo.com"))
        assertEquals("seed_stocks", matcher.matchDomain("finance.yahoo.com")?.id)
    }

    @Test
    fun disabledTopicsDoNotMatch() {
        val off = TopicMatcher(SeedTopics.all(0L).map { it.copy(isEnabled = false) })
        assertTrue(off.isEmpty)
        assertNull(off.matchText("iran"))
    }

    @Test
    fun manyTopicsStayFast() {
        val many = (0 until 2000).map { i ->
            Topic(id = "t$i", name = "t$i", terms = (0 until 20).map { j -> "word$i x$j" })
        } + SeedTopics.all(0L)
        val big = TopicMatcher(many)
        val text = "a long search about many different things and then iran at the end"
        val start = System.nanoTime()
        repeat(10_000) { big.matchText(text) }
        val perCallMicros = (System.nanoTime() - start) / 10_000 / 1000
        assertEquals("seed_iran", big.matchText(text)?.id)
        assertTrue("took $perCallMicros µs per check", perCallMicros < 200)
    }

    @Test
    fun looseningIsDetected() {
        val seeds = SeedTopics.all(0L)
        val iran = seeds.first { it.id == "seed_iran" }
        assertFalse(TopicRules.isLoosening(seeds, seeds + Topic(id = "new", terms = listOf("x"))))
        assertFalse(TopicRules.isLoosening(seeds, seeds.map { if (it.id == iran.id) it.copy(terms = it.terms + "persia") else it }))
        assertTrue(TopicRules.isLoosening(seeds, seeds.filterNot { it.id == iran.id }))
        assertTrue(TopicRules.isLoosening(seeds, seeds.map { if (it.id == iran.id) it.copy(isEnabled = false) else it }))
        assertTrue(TopicRules.isLoosening(seeds, seeds.map { if (it.id == iran.id) it.copy(terms = it.terms.drop(1)) else it }))
    }

    @Test
    fun suggestionsApply() {
        val seeds = SeedTopics.all(0L)
        val added = TopicRules.apply(
            seeds,
            TopicSuggestion(id = "s1", kind = TopicSuggestion.KIND_ADD_TERMS, topicId = "seed_iran", terms = listOf("persian gulf")),
            1L
        )
        assertEquals("seed_iran", TopicMatcher(added).matchText("persian gulf news")?.id)
        val newTopic = TopicRules.apply(
            seeds,
            TopicSuggestion(id = "s2", kind = TopicSuggestion.KIND_NEW_TOPIC, topic = Topic(name = "Crypto", terms = listOf("bitcoin"))),
            1L
        )
        val crypto = newTopic.first { it.name == "Crypto" }
        assertEquals("s2", crypto.id)
        assertEquals(Topic.SOURCE_SUGGESTED, crypto.source)
    }
}
