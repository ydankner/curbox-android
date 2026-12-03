package neth.iecal.curbox.topics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LooseMatchTest {
    private val matcher = TopicMatcher(
        listOf(
            Topic(id = "ai", name = "AI stocks", terms = listOf("anthropic stock", "stock", "ta35")),
            Topic(id = "politics", name = "Politics", terms = listOf("netanyahu", "iran", "קואליציה")),
        )
    )

    private fun topicOf(text: String) = matcher.matchText(text)?.id

    @Test
    fun splitWordsAreJoined() {
        assertEquals("ai", topicOf("sto ck"))
        assertEquals("ai", topicOf("st ock price"))
        assertEquals("ai", topicOf("ta 35 today"))
        assertEquals("politics", topicOf("ir an news"))
    }

    @Test
    fun longWordsWithOneTypoMatch() {
        assertEquals("politics", topicOf("netanyhu"))
        assertEquals("politics", topicOf("netnayahu speech"))
        assertEquals("politics", topicOf("netanyahuu"))
        assertEquals("politics", topicOf("קואלציה"))
    }

    @Test
    fun splitAndMisspelledTogether() {
        assertEquals("ai", topicOf("anthr opik sto ck"))
        assertEquals("ai", topicOf("anthropikstock"))
    }

    @Test
    fun ordinaryTextStaysUnblocked() {
        assertNull(topicOf("i ran home"))
        assertNull(topicOf("st o ck"))
        assertNull(topicOf("stick figure"))
        assertNull(topicOf("stockholm weather"))
        assertNull(topicOf("anthropic careers"))
        assertNull(topicOf("netflix"))
    }

    @Test
    fun exactModeIgnoresTyposAndSplits() {
        assertNull(matcher.matchText("netanyhu", loose = false))
        assertNull(matcher.matchText("sto ck", loose = false))
    }

    @Test
    fun oneTypoApart() {
        assertTrue(TopicMatcher.isOneTypoApart("anthropic", "anthropik"))
        assertTrue(TopicMatcher.isOneTypoApart("anthropic", "anthrpic"))
        assertTrue(TopicMatcher.isOneTypoApart("anthropic", "antrhopic"))
        assertTrue(TopicMatcher.isOneTypoApart("anthropic", "anthropics"))
        assertFalse(TopicMatcher.isOneTypoApart("anthropic", "antropik"))
        assertFalse(TopicMatcher.isOneTypoApart("anthropic", "philanthropic"))
    }
}
