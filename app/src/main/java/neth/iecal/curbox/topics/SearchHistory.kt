package neth.iecal.curbox.topics

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * What one day of browsing looked like, already reduced to what may leave the phone: main site
 * names (never paths), search text, and how often each topic was blocked. Times are kept to the
 * hour.
 */
data class DayDigest(
    val day: String = "",
    val domains: Map<String, Int> = emptyMap(),
    /** Seconds spent on each site, in 24 buckets by local hour. Private tabs are never counted. */
    val siteSeconds: Map<String, List<Int>> = emptyMap(),
    val searches: Map<String, SearchCount> = emptyMap(),
    val blocked: Map<String, Int> = emptyMap(),
    val wrongBlocks: List<WrongBlock> = emptyList(),
)

data class SearchCount(val count: Int = 0, val hours: List<Int> = emptyList())

data class WrongBlock(val topicId: String = "", val text: String = "")

/**
 * Stores one [DayDigest] file per day for [RETENTION_DAYS] days. Only the blocker service process
 * writes, and the main process reads only finished days, so the two never touch the same file at
 * the same time.
 */
class SearchHistory(context: Context) {

    private val dir = File(context.applicationContext.filesDir, "topics/history")

    fun recordVisit(domain: String) = edit { day ->
        if (!isDomain(domain)) return@edit day
        day.copy(domains = day.domains + (domain to (day.domains[domain] ?: 0) + 1))
    }

    /** Adds the time of one visit to the hours it covered. Time past midnight is left out. */
    fun recordTime(domain: String, startMs: Long, endMs: Long) = edit { day ->
        if (!isDomain(domain)) return@edit day
        val slices = secondsByHour(startMs, minOf(endMs, startMs + MAX_VISIT_MS), ZoneId.systemDefault(), LocalDate.parse(day.day))
        if (slices.all { it == 0 }) return@edit day
        val old = day.siteSeconds[domain] ?: List(24) { 0 }
        day.copy(siteSeconds = day.siteSeconds + (domain to old.zip(slices) { a, b -> a + b }))
    }

    fun recordSearch(query: String) = edit { day ->
        val key = query.trim().lowercase().take(MAX_QUERY_LENGTH)
        if (key.isEmpty()) return@edit day
        val hour = LocalTime.now().hour
        val old = day.searches[key] ?: SearchCount()
        val updated = SearchCount(old.count + 1, (old.hours + hour).distinct().sorted())
        day.copy(searches = day.searches + (key to updated))
    }

    fun recordBlock(topicId: String) = edit { day ->
        day.copy(blocked = day.blocked + (topicId to (day.blocked[topicId] ?: 0) + 1))
    }

    fun recordWrongBlock(topicId: String, text: String) = edit { day ->
        day.copy(wrongBlocks = day.wrongBlocks + WrongBlock(topicId, text.take(MAX_QUERY_LENGTH)))
    }

    /** Finished days, oldest first. Today is still being written, so it is left out. */
    fun finishedDays(): List<DayDigest> {
        val today = LocalDate.now().toString()
        return dayFiles()
            .filter { it.nameWithoutExtension < today }
            .mapNotNull { read(it) }
            .map(::onlyDomains)
    }

    /** Today's digest so far, or null when nothing was recorded today. */
    fun today(): DayDigest? = read(File(dir, "${LocalDate.now()}.json"))?.let(::onlyDomains)

    /** Drops anything in the site list that is not a plain domain, such as text typed into a URL bar. */
    private fun onlyDomains(day: DayDigest): DayDigest = day.copy(
        domains = day.domains.filterKeys(::isDomain),
        siteSeconds = day.siteSeconds.filterKeys(::isDomain)
    )

    /** Block counts per topic over the last [days] days, for the library screen. */
    fun blockCounts(days: Int = 7): Map<String, Int> {
        val since = LocalDate.now().minusDays((days - 1).toLong()).toString()
        val totals = HashMap<String, Int>()
        dayFiles().filter { it.nameWithoutExtension >= since }.mapNotNull { read(it) }.forEach { day ->
            day.blocked.forEach { (id, n) -> totals[id] = (totals[id] ?: 0) + n }
        }
        return totals
    }

    private fun edit(change: (DayDigest) -> DayDigest) {
        synchronized(LOCK) {
            try {
                val today = LocalDate.now().toString()
                val file = File(dir, "$today.json")
                val current = read(file) ?: DayDigest(day = today)
                dir.mkdirs()
                val temp = File(dir, "$today.json.tmp")
                temp.writeText(GSON.toJson(change(current)))
                temp.renameTo(file)
                deleteOldDays()
            } catch (e: Exception) {
                Log.e("SearchHistory", "Could not update today's history", e)
            }
        }
    }

    private fun deleteOldDays() {
        val oldest = LocalDate.now().minusDays(RETENTION_DAYS.toLong()).toString()
        dayFiles().filter { it.nameWithoutExtension < oldest }.forEach { it.delete() }
    }

    private fun dayFiles(): List<File> =
        dir.listFiles { f -> f.isFile && f.name.endsWith(".json") }?.sortedBy { it.name } ?: emptyList()

    private fun read(file: File): DayDigest? {
        if (!file.exists()) return null
        return runCatching { GSON.fromJson(file.readText(), DayDigest::class.java) }.getOrNull()
    }

    companion object {
        const val RETENTION_DAYS = 7
        private const val MAX_QUERY_LENGTH = 200
        private val LOCK = Any()
        private val GSON = Gson()
        private val DOMAIN = Regex("^[a-z0-9-]+(\\.[a-z0-9-]+)+$")

        fun isDomain(text: String): Boolean = DOMAIN.matches(text)

        /** A visit longer than this most likely means the screen went off without a page change. */
        private const val MAX_VISIT_MS = 30 * 60_000L

        /** Splits a time span into seconds per local hour of [day]. Parts outside that day are dropped. */
        fun secondsByHour(startMs: Long, endMs: Long, zone: ZoneId, day: LocalDate): List<Int> {
            val buckets = IntArray(24)
            val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
            val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            var t = maxOf(startMs, dayStart)
            val end = minOf(endMs, dayEnd)
            while (t < end) {
                val hour = Instant.ofEpochMilli(t).atZone(zone).hour
                val hourEnd = Instant.ofEpochMilli(t).atZone(zone).withMinute(0).withSecond(0).withNano(0)
                    .plusHours(1).toInstant().toEpochMilli()
                val sliceEnd = minOf(end, hourEnd)
                buckets[hour] += ((sliceEnd - t) / 1000).toInt()
                t = sliceEnd
            }
            return buckets.toList()
        }
    }
}
