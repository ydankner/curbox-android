package neth.iecal.curbox.topics.exchange

import android.content.Context
import neth.iecal.curbox.data.models.AccessCondition
import neth.iecal.curbox.data.models.FocusBlockMode
import neth.iecal.curbox.data.models.ScheduledUsageConfig
import neth.iecal.curbox.data.models.Settings
import neth.iecal.curbox.data.models.upgradeLegacyConfig
import neth.iecal.curbox.topics.GroupChanges
import neth.iecal.curbox.ui.fragments.main.reducers.accessRequirements.appLabel

/**
 * The phone's blocking setup in plain words, so the daily review can see what the person set up,
 * guess why, and suggest changes. Times are "HH:MM-HH:MM" keyed by "everyday" or a weekday name;
 * minutes are per time window. Apps are written as "Label (package)". Holds no usage and no
 * addresses beyond the sites the person typed into their own groups.
 */
data class SetupSummary(
    val websiteBlockerOn: Boolean = false,
    val websiteGroups: List<GroupSummary> = emptyList(),
    val appGroups: List<GroupSummary> = emptyList(),
    val shortVideos: ShortVideoSummary? = null,
    val accessRequirements: List<RequirementSummary> = emptyList(),
    val grayscale: List<TimedAppsSummary> = emptyList(),
    val autoDnd: List<TimedAppsSummary> = emptyList(),
    val focusModes: List<FocusModeSummary> = emptyList(),
    /** Minutes a loosening change waits before it applies; 0 when changes apply at once. */
    val changeDelayMinutes: Int = 0,
    /** The app a topic block opens, like a journal. */
    val topicAlternativeApp: String = "",
) {
    data class GroupSummary(
        val id: String = "",
        val name: String = "",
        val isActive: Boolean = false,
        val windows: Map<String, List<String>> = emptyMap(),
        /** Allowance in each window separately; 0 means fully blocked during the windows. */
        val limitMinutes: Map<String, Long> = emptyMap(),
        /** Sites for website groups, apps for app groups. */
        val items: List<String> = emptyList(),
        val accessRequirement: String = "",
    )

    data class ShortVideoSummary(
        val isActive: Boolean = false,
        val windows: Map<String, List<String>> = emptyMap(),
        val limitMinutes: Map<String, Long> = emptyMap(),
        val videoLimit: Map<String, Int> = emptyMap(),
    )

    data class RequirementSummary(
        val name: String = "",
        val allRequired: Boolean = false,
        val conditions: List<String> = emptyList(),
    )

    data class TimedAppsSummary(
        val name: String = "",
        val isActive: Boolean = true,
        val windows: Map<String, List<String>> = emptyMap(),
        val apps: List<String> = emptyList(),
    )

    data class FocusModeSummary(
        val name: String = "",
        /** "block selected" or "block everything except selected". */
        val mode: String = "",
        val apps: List<String> = emptyList(),
        val sites: List<String> = emptyList(),
        val canStopEarly: Boolean = true,
    )

    companion object {
        fun build(context: Context, settings: Settings): SetupSummary {
            fun app(packageName: String) = "${context.appLabel(packageName)} ($packageName)"
            val requirements = settings.accessRequirements.associateBy { it.id }
            fun requirementName(id: String) = requirements[id]?.name.orEmpty()
            fun groupSummary(
                id: String, name: String, isActive: Boolean, config: ScheduledUsageConfig?,
                items: List<String>, requirementId: String,
            ): GroupSummary {
                val c = config ?: ScheduledUsageConfig()
                return GroupSummary(
                    id, name, isActive,
                    GroupChanges.formatWindows(c.schedule),
                    GroupChanges.formatLimits(c.usage),
                    items,
                    requirementName(requirementId)
                )
            }

            val reels = settings.reelBlockerConfig.upgradeLegacyConfig()
            val reelConfig = reels.config
            return SetupSummary(
                websiteBlockerOn = settings.keywordBlockerConfig.isActive,
                websiteGroups = settings.keywordBlockerConfig.keywordGroups.map {
                    groupSummary(it.id, it.name, it.isActive, it.config, it.selectedKeywords, it.accessRequirementId)
                },
                appGroups = settings.blockedAppGroups.map {
                    groupSummary(it.id, it.name, it.isActive, it.config, it.selectedPackages.map(::app), it.accessRequirementId)
                },
                shortVideos = reelConfig?.let { c ->
                    ShortVideoSummary(
                        isActive = reels.isActive,
                        windows = GroupChanges.formatWindows(c.schedule.isEveryday, c.schedule.everydayIntervals, c.schedule.dailyIntervals),
                        limitMinutes = GroupChanges.formatLimits(c.usage.isDailyUniform, c.usage.uniformLimit, c.usage.dailyLimits.toList()),
                        videoLimit = GroupChanges.formatLimits(c.reelCount.isDailyUniform, c.reelCount.uniformLimit, c.reelCount.dailyLimits.toList()),
                    )
                },
                accessRequirements = settings.accessRequirements.map { r ->
                    RequirementSummary(r.name, r.isAllRequired, r.conditions.map { condition ->
                        when (condition.type) {
                            AccessCondition.TYPE_ANKI_CLEARED -> "AnkiDroid cards done for today"
                            AccessCondition.TYPE_APP_USAGE -> "${condition.minutes} minutes in ${app(condition.packageName)}"
                            else -> condition.type
                        }
                    })
                },
                grayscale = settings.grayscaleGroups.map {
                    TimedAppsSummary(it.groupName, it.isActive, GroupChanges.formatWindows(it.timeConfig), it.packages.sorted().map(::app))
                },
                autoDnd = settings.autoDndGroups.map {
                    TimedAppsSummary(it.groupName, it.autoTurnOnDnd, GroupChanges.formatWindows(it.timeConfig))
                },
                focusModes = settings.manualFocusGroups.map {
                    FocusModeSummary(
                        it.groupName,
                        if (it.blockMode == FocusBlockMode.BLOCK_SELECTED) "block selected" else "block everything except selected",
                        it.packages.sorted().map(::app),
                        it.keywords.sorted(),
                        it.exitable
                    )
                },
                changeDelayMinutes = settings.settingsChangeDelayConfig2.let { if (it.isEnabled) it.delayMinutes else 0 },
            )
        }
    }
}
