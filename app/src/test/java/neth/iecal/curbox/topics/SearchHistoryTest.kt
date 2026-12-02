package neth.iecal.curbox.topics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SearchHistoryTest {
    @Test
    fun onlyPlainDomainsCount() {
        assertTrue(SearchHistory.isDomain("ynet.co.il"))
        assertTrue(SearchHistory.isDomain("google.com"))
        assertFalse(SearchHistory.isDomain("latest iran news"))
        assertFalse(SearchHistory.isDomain("search google or type url"))
        assertFalse(SearchHistory.isDomain("latest"))
        assertFalse(SearchHistory.isDomain("example.com/path"))
    }
}
