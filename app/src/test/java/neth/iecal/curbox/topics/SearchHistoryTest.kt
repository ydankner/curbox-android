package neth.iecal.curbox.topics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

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

    private val zone = ZoneId.of("Europe/Berlin")
    private val day = LocalDate.of(2026, 12, 2)
    private fun at(hour: Int, minute: Int, plusDays: Long = 0) =
        LocalDateTime.of(day.plusDays(plusDays), java.time.LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun splitsTimeAcrossHours() {
        val buckets = SearchHistory.secondsByHour(at(9, 50), at(11, 5), zone, day)
        assertEquals(600, buckets[9])
        assertEquals(3600, buckets[10])
        assertEquals(300, buckets[11])
        assertEquals(4500, buckets.sum())
    }

    @Test
    fun dropsTimeOutsideTheDay() {
        val buckets = SearchHistory.secondsByHour(at(23, 40), at(0, 20, plusDays = 1), zone, day)
        assertEquals(1200, buckets[23])
        assertEquals(1200, buckets.sum())
    }
}
