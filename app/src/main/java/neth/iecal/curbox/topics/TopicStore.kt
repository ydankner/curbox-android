package neth.iecal.curbox.topics

import android.content.Context
import android.util.Log
import com.google.gson.Gson
import kotlinx.coroutines.flow.first
import neth.iecal.curbox.utils.DataStoreManager
import java.io.File

/**
 * Keeps the [TopicLibrary] in its own JSON file instead of the settings DataStore, so a large
 * library never makes settings writes heavy or wakes every settings listener.
 *
 * Only the main process writes. The blocker service re-reads the file when its modification time
 * changes, which works across processes without a broadcast.
 */
class TopicStore(context: Context) {

    enum class Result { APPLIED, UNCHANGED, WAITS_FOR_DELAY }

    private val appContext = context.applicationContext
    private val file = File(appContext.filesDir, "topics/library.json")

    fun lastModified(): Long = file.lastModified()

    fun read(): TopicLibrary = synchronized(LOCK) {
        val stored = readFile()
        if (stored != null) return stored
        TopicLibrary(topics = SeedTopics.all(System.currentTimeMillis()), isSeeded = true)
    }

    /**
     * Applies [transform]. A change that blocks less is refused while the settings change delay is
     * on, the same way Curbox handles temporary disables.
     */
    suspend fun update(transform: (TopicLibrary) -> TopicLibrary): Result {
        val isDelayEnabled = DataStoreManager(appContext).settings.first().settingsChangeDelayConfig2.isEnabled
        return update(isDelayEnabled, transform)
    }

    fun update(isDelayEnabled: Boolean, transform: (TopicLibrary) -> TopicLibrary): Result = synchronized(LOCK) {
        val current = read()
        val proposed = transform(current)
        if (proposed == current && file.exists()) return Result.UNCHANGED
        if (isDelayEnabled && TopicRules.isLoosening(current.topics, proposed.topics)) {
            return Result.WAITS_FOR_DELAY
        }
        write(proposed)
        Result.APPLIED
    }

    /** Writes the starting topics to disk so their creation time stops changing between reads. */
    fun ensureSaved() = synchronized(LOCK) {
        if (!file.exists()) write(read())
    }

    /** Replaces everything, for a restore. A restore can only add rules while the delay is on. */
    fun replace(library: TopicLibrary, isDelayEnabled: Boolean): Result =
        update(isDelayEnabled) { library }

    fun toJson(library: TopicLibrary): String = GSON.toJson(library)

    fun fromJson(json: String): TopicLibrary = GSON.fromJson(json, TopicLibrary::class.java) ?: TopicLibrary()

    private fun readFile(): TopicLibrary? {
        if (!file.exists()) return null
        return try {
            fromJson(file.readText())
        } catch (e: Exception) {
            Log.e("TopicStore", "Could not read the topic library", e)
            null
        }
    }

    private fun write(library: TopicLibrary) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "library.json.tmp")
        temp.writeText(toJson(library))
        if (!temp.renameTo(file)) {
            file.delete()
            temp.renameTo(file)
        }
    }

    companion object {
        private val LOCK = Any()
        private val GSON = Gson()
    }
}
