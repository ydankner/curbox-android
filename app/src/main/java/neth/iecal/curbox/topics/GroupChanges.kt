package neth.iecal.curbox.topics

import neth.iecal.curbox.data.models.AppGroup
import neth.iecal.curbox.data.models.AppTimeConfig
import neth.iecal.curbox.data.models.AppUsageConfig
import neth.iecal.curbox.data.models.KeywordGroup
import neth.iecal.curbox.data.models.ScheduledUsageConfig
import neth.iecal.curbox.data.models.TimeInterval

/**
 * Reads and changes website and app groups in the plain form the daily review uses: times as
 * "HH:MM-HH:MM" and minutes per window, keyed by "everyday" or a weekday name. Pure, so it can
 * be unit tested.
 */
object GroupChanges {
    const val EVERYDAY = "everyday"
    /** Index 0 is Sunday, like the blockers' own settings. */
    val WEEKDAYS = listOf("sunday", "monday", "tuesday", "wednesday", "thursday", "friday", "saturday")

    private val INTERVAL = Regex("""^(\d{1,2}):(\d{2})-(\d{1,2}):(\d{2})$""")
    private val PACKAGE_IN_LABEL = Regex("""\(([\w.]+)\)\s*$""")

    fun formatInterval(i: TimeInterval) =
        "%02d:%02d-%02d:%02d".format(i.startHour, i.startMinute, i.endHour, i.endMinute)

    fun formatWindows(
        isEveryday: Boolean,
        everyday: List<TimeInterval>,
        daily: Map<Int, List<TimeInterval>>,
    ): Map<String, List<String>> = if (isEveryday) {
        mapOf(EVERYDAY to everyday.map(::formatInterval))
    } else {
        WEEKDAYS.indices.associate { day -> WEEKDAYS[day] to daily[day].orEmpty().map(::formatInterval) }
    }

    fun <T> formatLimits(isUniform: Boolean, uniform: T, daily: List<T>): Map<String, T> = if (isUniform) {
        mapOf(EVERYDAY to uniform)
    } else {
        WEEKDAYS.indices.filter { it < daily.size }.associate { day -> WEEKDAYS[day] to daily[day] }
    }

    fun formatWindows(schedule: AppTimeConfig) =
        formatWindows(schedule.isEveryday, schedule.everydayIntervals, schedule.dailyIntervals)

    fun formatLimits(usage: AppUsageConfig) =
        formatLimits(usage.isDailyUniform, usage.uniformLimit, usage.dailyLimits.toList())

    /**
     * Parses "HH:MM-HH:MM". A window past midnight, like "22:00-06:00", becomes two, the way the
     * schedule editor stores it. Null when the text is not a valid window.
     */
    fun parseInterval(text: String): List<TimeInterval>? {
        val match = INTERVAL.matchEntire(text.trim()) ?: return null
        val (sh, sm, eh, em) = match.destructured.toList().map { it.toInt() }
        if (sh > 24 || eh > 24 || sm > 59 || em > 59) return null
        if ((sh == 24 && sm > 0) || (eh == 24 && em > 0)) return null
        val start = sh * 60 + sm
        val end = eh * 60 + em
        return when {
            start == end -> null
            start < end -> listOf(TimeInterval(sh, sm, eh, em))
            else -> listOf(TimeInterval(sh, sm, 24, 0), TimeInterval(0, 0, eh, em))
        }
    }

    private fun parseAll(texts: List<String>): MutableList<TimeInterval>? {
        val result = mutableListOf<TimeInterval>()
        for (text in texts) result += parseInterval(text) ?: return null
        return result
    }

    /** Returns [config] with the given windows and allowances, or null when either is malformed. */
    fun changeConfig(
        config: ScheduledUsageConfig,
        windows: Map<String, List<String>>,
        limitMinutes: Map<String, Long>,
    ): ScheduledUsageConfig? {
        val schedule = if (windows.isEmpty()) config.schedule else changeWindows(config.schedule, windows) ?: return null
        val usage = if (limitMinutes.isEmpty()) config.usage else changeLimits(config.usage, limitMinutes) ?: return null
        return ScheduledUsageConfig(schedule, usage)
    }

    private fun changeWindows(old: AppTimeConfig, windows: Map<String, List<String>>): AppTimeConfig? {
        windows.entries.find { it.key.lowercase() == EVERYDAY }?.let { entry ->
            return AppTimeConfig(isEveryday = true, everydayIntervals = parseAll(entry.value) ?: return null)
        }
        val daily = mutableMapOf<Int, MutableList<TimeInterval>>()
        for (day in WEEKDAYS.indices) {
            val current = if (old.isEveryday) old.everydayIntervals else old.dailyIntervals[day].orEmpty()
            daily[day] = current.map { it.copy() }.toMutableList()
        }
        for ((name, texts) in windows) {
            val day = WEEKDAYS.indexOf(name.lowercase())
            if (day < 0) return null
            daily[day] = parseAll(texts) ?: return null
        }
        return AppTimeConfig(
            isEveryday = false,
            everydayIntervals = old.everydayIntervals.map { it.copy() }.toMutableList(),
            dailyIntervals = daily
        )
    }

    private fun changeLimits(old: AppUsageConfig, limits: Map<String, Long>): AppUsageConfig? {
        if (limits.values.any { it < 0 }) return null
        limits.entries.find { it.key.lowercase() == EVERYDAY }?.let { entry ->
            return AppUsageConfig(isDailyUniform = true, uniformLimit = entry.value, dailyLimits = LongArray(7) { entry.value })
        }
        val daily = if (old.isDailyUniform) LongArray(7) { old.uniformLimit } else old.dailyLimits.copyOf()
        for ((name, minutes) in limits) {
            val day = WEEKDAYS.indexOf(name.lowercase())
            if (day < 0) return null
            daily[day] = minutes
        }
        return AppUsageConfig(isDailyUniform = false, uniformLimit = old.uniformLimit, dailyLimits = daily)
    }

    /** Adds and removes items, compared by [key]. Added items are stored as [key] gives them. */
    fun changeItems(items: List<String>, add: List<String>, remove: List<String>, key: (String) -> String): List<String> {
        val removed = remove.map(key).toSet()
        val added = add.map(key).filter { it.isNotBlank() }
        return (items.filterNot { key(it) in removed } + added).distinctBy(key)
    }

    /**
     * A website group entry as the website blocker reads it. Patterns like "*.ynet.co.il" (the
     * site and its subdomains) and bare words like "walla" keep their meaning, so they are only
     * cleaned, not turned into plain domains.
     */
    fun siteKey(item: String): String = item.trim().lowercase()
        .removePrefix("https://").removePrefix("http://").removePrefix("www.").trimEnd('/')

    /** "Day One (com.dayoneapp.dayone)" and "com.dayoneapp.dayone" both give the package. */
    fun packageOf(item: String): String =
        PACKAGE_IN_LABEL.find(item)?.groupValues?.get(1) ?: item.trim()

    /** The website groups after [s], or null when none of its groups exist or its times are malformed. */
    fun changeWebsiteGroups(groups: List<KeywordGroup>, s: TopicSuggestion): List<KeywordGroup>? {
        if (groups.none { it.id in s.groupIds }) return null
        return groups.map { group ->
            if (group.id !in s.groupIds) return@map group
            val config = changeConfig(group.config ?: ScheduledUsageConfig(), s.windows, s.limitMinutes) ?: return null
            group.copy(
                selectedKeywords = changeItems(group.selectedKeywords, s.add, s.remove, ::siteKey),
                config = config
            )
        }
    }

    /** The app groups after [s], or null when none of its groups exist or its times are malformed. */
    fun changeAppGroups(groups: List<AppGroup>, s: TopicSuggestion): List<AppGroup>? {
        if (groups.none { it.id in s.groupIds }) return null
        return groups.map { group ->
            if (group.id !in s.groupIds) return@map group
            val config = changeConfig(group.config ?: ScheduledUsageConfig(), s.windows, s.limitMinutes) ?: return null
            group.copy(
                selectedPackages = changeItems(group.selectedPackages, s.add, s.remove, ::packageOf),
                config = config
            )
        }
    }
}
