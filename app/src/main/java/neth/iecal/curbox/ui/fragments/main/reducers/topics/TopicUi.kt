package neth.iecal.curbox.ui.fragments.main.reducers.topics

import android.content.Context
import android.content.Intent
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.topics.Topic
import neth.iecal.curbox.topics.TopicMatcher
import neth.iecal.curbox.topics.TopicStore
import neth.iecal.curbox.ui.activity.FragmentActivity

internal fun Context.openTopicScreen(fragmentId: String, topicId: String? = null) {
    startActivity(
        Intent(this, FragmentActivity::class.java)
            .putExtra("fragment", fragmentId)
            .putExtra(TopicEditorFragment.EXTRA_TOPIC_ID, topicId)
    )
}

/** Tells the user when a change was refused because it blocks less during the change delay. */
internal fun Context.showTopicResult(result: TopicStore.Result, onApplied: () -> Unit = {}) {
    when (result) {
        TopicStore.Result.WAITS_FOR_DELAY ->
            Toast.makeText(this, R.string.topic_waits_for_delay, Toast.LENGTH_LONG).show()
        else -> onApplied()
    }
}

/**
 * Whether [topic] fits a search typed in the library. Looks at the name, the category, the words
 * and the sites, so typing "טהרן" finds the Iran topic. Returns the matching word for display, an
 * empty string for a name match, or null for no match.
 */
internal fun searchMatch(topic: Topic, query: String): String? {
    val q = TopicMatcher.normalize(query.trim())
    if (q.isEmpty()) return ""
    if (TopicMatcher.normalize(topic.name).contains(q) || TopicMatcher.normalize(topic.category).contains(q)) return ""
    return (topic.terms + topic.domains).firstOrNull { TopicMatcher.normalize(it).contains(q) }
}

internal suspend fun Context.loadLaunchableApps(): List<Pair<String, String>> {
    val pm = packageManager
    val own = packageName
    return withContext(Dispatchers.IO) {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        pm.queryIntentActivities(launcher, 0)
            .map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
            .filter { it.first != own }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }
}
