package neth.iecal.curbox.topics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResultsCheckTest {
    private val matcher = TopicMatcher(
        listOf(
            Topic(id = "stocks", name = "Stocks", terms = listOf("stock", "nasdaq")),
            Topic(id = "iran", name = "Iran", terms = listOf("iran", "איראן")),
        )
    )

    @Test
    fun correctionLineInOneText() {
        val texts = listOf("Google", "Showing results for nvidia stock", "Search instead for nvdia stok")
        assertEquals("nvidia stock", ResultsCheck.correctedSearch(texts))
        assertEquals("stocks", ResultsCheck.find(matcher, texts, "nvdia stok")?.topic?.id)
    }

    @Test
    fun correctionWordsAsSeparateLinks() {
        val texts = listOf("Did you mean:", "nvidia", "stock", "Search instead for nvdia stok", "NVIDIA drivers")
        assertEquals("nvidia stock", ResultsCheck.correctedSearch(texts))
        assertEquals("stocks", ResultsCheck.find(matcher, texts, "nvdia stok")?.topic?.id)
    }

    @Test
    fun hebrewCorrection() {
        val texts = listOf("מציג תוצאות עבור חדשות איראן", "חפש במקום חדשות אירן")
        assertEquals("iran", ResultsCheck.find(matcher, texts, "חדשות אירן")?.topic?.id)
    }

    @Test
    fun threeTitlesOnOneTopicBlock() {
        val texts = listOf(
            "NVDA Stock Price Today",
            "Is NVIDIA stock a buy?",
            "Nasdaq: NVIDIA Corporation",
            "NVIDIA drivers download",
        )
        assertEquals("stocks", ResultsCheck.find(matcher, texts, "nvda")?.topic?.id)
    }

    @Test
    fun oneOrTwoMentionsDoNotBlock() {
        val texts = listOf(
            "NVIDIA GeForce drivers",
            "Download drivers for NVIDIA products",
            "NVIDIA stock rises after earnings",
            "GeForce Experience",
        )
        assertNull(ResultsCheck.find(matcher, texts, "nvidia drivers"))
    }

    @Test
    fun repeatedTextAndTheQueryItselfAreNotCounted() {
        val texts = listOf("stock photos", "stock photos", "stock photos", "Free stock photos")
        assertNull(ResultsCheck.find(matcher, texts, "stock photos"))
    }

    @Test
    fun longSnippetsAreIgnored() {
        val snippet = "Iran ".repeat(60)
        assertNull(ResultsCheck.find(matcher, listOf(snippet, snippet + "a", snippet + "b"), "x"))
    }

    @Test
    fun chatAnswerInOneTextBlocks() {
        val texts = listOf(
            "antrhopic stok",
            "Anthropic is a private company, so it has no public stock. You cannot buy it on the Nasdaq.\n" +
                "Some funds hold a small share.",
        )
        assertEquals("stocks", ResultsCheck.findInChat(matcher, texts, emptySet())?.topic?.id)
    }

    @Test
    fun chatAnswerAsParagraphsBlocks() {
        val texts = listOf("Iran news today?", "Here is a summary.", "Talks with Iran resumed.", "Iran said it will reply.")
        assertEquals("iran", ResultsCheck.findInChat(matcher, texts, emptySet())?.topic?.id)
    }

    @Test
    fun oneMentionInAnAnswerDoesNotBlock() {
        val texts = listOf("Fix my build", "The Gradle task failed. Restore the stock config and run it again.")
        assertNull(ResultsCheck.findInChat(matcher, texts, emptySet()))
    }

    @Test
    fun oldAnswersInTheSameChatAreIgnored() {
        val before = listOf("Earlier answer about the stock market. The Nasdaq fell.")
        val after = before + listOf("Thanks, now help me with my essay.", "Sure, here is an outline.")
        val ignore = ResultsCheck.chatSentenceKeys(before)
        assertNull(ResultsCheck.findInChat(matcher, after, ignore))
        assertEquals("stocks", ResultsCheck.findInChat(matcher, after, emptySet())?.topic?.id)
    }
}
