package neth.iecal.curbox.topics

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.AppTimeConfig
import neth.iecal.curbox.data.models.AppUsageConfig
import neth.iecal.curbox.data.models.KeywordGroup
import neth.iecal.curbox.data.models.ScheduledUsageConfig
import neth.iecal.curbox.data.models.TimeInterval
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class GroupChangesTest {
    private val hourly = ScheduledUsageConfig(
        schedule = AppTimeConfig(isEveryday = true, everydayIntervals = (0 until 24).map { TimeInterval(it, 0, it + 1, 0) }.toMutableList()),
        usage = AppUsageConfig(isDailyUniform = true, uniformLimit = 3)
    )
    private val news = KeywordGroup(id = "news", name = "News", selectedKeywords = listOf("ynet.co.il"), config = hourly, isActive = true)
    private val night = KeywordGroup(
        id = "night", name = "Night block sites", selectedKeywords = listOf("ynet.co.il"), isActive = true,
        config = ScheduledUsageConfig(AppTimeConfig(true, mutableListOf(TimeInterval(22, 0, 24, 0), TimeInterval(0, 0, 6, 0))), AppUsageConfig(true, 0))
    )
    private val other = KeywordGroup(id = "other", name = "Other", selectedKeywords = listOf("x.com"))

    private fun change(vararg ids: String) = TopicSuggestion(
        kind = TopicSuggestion.KIND_CHANGE_GROUP, groupType = TopicSuggestion.GROUP_WEBSITE, groupIds = ids.toList()
    )

    @Test
    fun addsSitesToSeveralGroups() {
        val result = GroupChanges.changeWebsiteGroups(
            listOf(news, night, other), change("news", "night").copy(add = listOf("https://www.Haaretz.co.il/", "ynet.co.il"))
        )!!
        assertEquals(listOf("ynet.co.il", "haaretz.co.il"), result[0].selectedKeywords)
        assertEquals(listOf("ynet.co.il", "haaretz.co.il"), result[1].selectedKeywords)
        assertEquals(other, result[2])
        assertEquals(hourly, result[0].config)
    }

    @Test
    fun keepsSubdomainPatterns() {
        val result = GroupChanges.changeWebsiteGroups(listOf(news), change("news").copy(add = listOf("*.Haaretz.co.il", "kan")))!!
        assertEquals(listOf("ynet.co.il", "*.haaretz.co.il", "kan"), result[0].selectedKeywords)
    }

    @Test
    fun removesSites() {
        val result = GroupChanges.changeWebsiteGroups(listOf(news), change("news").copy(remove = listOf("YNET.co.il")))!!
        assertEquals(emptyList<String>(), result[0].selectedKeywords)
    }

    @Test
    fun missingGroupsGiveNull() {
        assertNull(GroupChanges.changeWebsiteGroups(listOf(news), change("gone").copy(add = listOf("a.com"))))
    }

    @Test
    fun changesTheEverydayLimit() {
        val result = GroupChanges.changeWebsiteGroups(listOf(news), change("news").copy(limitMinutes = mapOf("everyday" to 2L)))!!
        val usage = result[0].config!!.usage
        assertEquals(true, usage.isDailyUniform)
        assertEquals(2L, usage.uniformLimit)
        assertEquals(hourly.schedule, result[0].config!!.schedule)
    }

    @Test
    fun weekdayLimitKeepsTheOtherDays() {
        val usage = GroupChanges.changeConfig(hourly, emptyMap(), mapOf("saturday" to 0L))!!.usage
        assertFalse(usage.isDailyUniform)
        assertEquals(listOf(3L, 3L, 3L, 3L, 3L, 3L, 0L), usage.dailyLimits.toList())
    }

    @Test
    fun windowsPastMidnightAreSplit() {
        val schedule = GroupChanges.changeConfig(hourly, mapOf("everyday" to listOf("21:00-07:00")), emptyMap())!!.schedule
        assertEquals(listOf(TimeInterval(21, 0, 24, 0), TimeInterval(0, 0, 7, 0)), schedule.everydayIntervals)
        assertEquals(mapOf("everyday" to listOf("21:00-24:00", "00:00-07:00")), GroupChanges.formatWindows(schedule))
    }

    @Test
    fun weekdayWindowsKeepTheOtherDays() {
        val schedule = GroupChanges.changeConfig(night.config!!, mapOf("friday" to listOf("20:00-24:00")), emptyMap())!!.schedule
        assertFalse(schedule.isEveryday)
        assertEquals(listOf(TimeInterval(20, 0, 24, 0)), schedule.dailyIntervals[5])
        assertEquals(night.config!!.schedule.everydayIntervals, schedule.dailyIntervals[0])
    }

    @Test
    fun malformedChangesGiveNull() {
        assertNull(GroupChanges.changeConfig(hourly, mapOf("everyday" to listOf("25:00-26:00")), emptyMap()))
        assertNull(GroupChanges.changeConfig(hourly, mapOf("someday" to listOf("10:00-11:00")), emptyMap()))
        assertNull(GroupChanges.changeConfig(hourly, emptyMap(), mapOf("everyday" to -1L)))
        assertNull(GroupChanges.parseInterval("10:00-10:00"))
    }

    @Test
    fun appGroupsTakePackagesFromLabels() {
        val group = AppGroup(id = "social", name = "Social", selectedPackages = listOf("com.instagram.android"), isActive = true)
        val s = TopicSuggestion(
            kind = TopicSuggestion.KIND_CHANGE_GROUP, groupType = TopicSuggestion.GROUP_APP, groupIds = listOf("social"),
            add = listOf("Reddit (com.reddit.frontpage)"), remove = listOf("Instagram (com.instagram.android)")
        )
        assertEquals(listOf("com.reddit.frontpage"), GroupChanges.changeAppGroups(listOf(group), s)!![0].selectedPackages)
    }
}
