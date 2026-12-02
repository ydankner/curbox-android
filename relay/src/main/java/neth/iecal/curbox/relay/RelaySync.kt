package neth.iecal.curbox.relay

import android.content.Context
import android.net.Uri
import android.os.Bundle
import java.text.DateFormat
import java.util.Date

/**
 * One round trip: ask Curbox for its encrypted files, upload them, then hand Curbox any new
 * signed suggestions. The relay never sees plain text. Curbox encrypts before handing files over
 * and checks the signature and decrypts after receiving them.
 */
class RelaySync(private val context: Context) {

    private val config = RelayConfig(context)

    /** [includeToday] also sends today's searches so far, when the user asks for it. */
    fun run(includeToday: Boolean = false): String {
        val status = try {
            check(config.isComplete) { "Set the repository and token first." }
            val github = GitHubContents(config.repository, config.token)
            val uploaded = upload(github, includeToday)
            val suggestions = download(github)
            "Uploaded $uploaded, new suggestions $suggestions"
        } catch (e: Exception) {
            "Failed: ${e.message ?: e.javaClass.simpleName}"
        }
        val stamped = "${DateFormat.getDateTimeInstance().format(Date())}: $status"
        config.lastStatus = stamped
        return stamped
    }

    /** Fetches both backups and gives them to Curbox, which asks for the recovery code. */
    fun fetchBackupForRestore(): String = try {
        val github = GitHubContents(config.repository, config.token)
        val library = github.get(PATH_LIBRARY) ?: throw IllegalStateException("No backup in the repository yet.")
        val settings = github.get(PATH_SETTINGS)
        val result = call(METHOD_RESTORE, Bundle().apply {
            putString(KEY_LIBRARY, library.content)
            putString(KEY_SETTINGS, settings?.content.orEmpty())
        })
        if (result.getBoolean(KEY_OK)) "Backup handed to Curbox. Open Curbox, Topics, Backup, Restore."
        else "Curbox refused: ${result.getString(KEY_ERROR)}"
    } catch (e: Exception) {
        "Failed: ${e.message ?: e.javaClass.simpleName}"
    }

    private fun upload(github: GitHubContents, includeToday: Boolean): Int {
        val outbox = call(METHOD_OUTBOX, Bundle().apply { putBoolean(KEY_INCLUDE_TODAY, includeToday) })
        if (!outbox.getBoolean(KEY_OK, true)) throw IllegalStateException("Curbox: ${outbox.getString(KEY_ERROR)}")
        val paths = outbox.getStringArrayList(KEY_PATHS).orEmpty()
        val contents = outbox.getStringArrayList(KEY_CONTENTS).orEmpty()
        val tokens = outbox.getStringArrayList(KEY_TOKENS).orEmpty()
        val done = ArrayList<String>()
        for (i in paths.indices) {
            github.put(paths[i], contents[i], "phone: ${paths[i]}")
            done += tokens[i]
        }
        if (done.isNotEmpty()) call(METHOD_ACK, Bundle().apply { putStringArrayList(KEY_TOKENS, done) })
        return done.size
    }

    private fun download(github: GitHubContents): Int {
        val file = github.get(PATH_SUGGESTIONS) ?: return 0
        if (file.sha == config.lastSuggestionsSha) return 0
        val result = call(METHOD_SUGGESTIONS, Bundle().apply { putString(KEY_CONTENT, file.content) })
        if (!result.getBoolean(KEY_OK)) throw IllegalStateException("Curbox refused the suggestions: ${result.getString(KEY_ERROR)}")
        config.lastSuggestionsSha = file.sha
        return result.getInt(KEY_COUNT)
    }

    private fun call(method: String, extras: Bundle?): Bundle =
        context.contentResolver.call(Uri.parse("content://$AUTHORITY"), method, null, extras)
            ?: throw IllegalStateException("Curbox did not answer. Is it installed and signed with the same key?")

    companion object {
        // Shared with Curbox's ExchangeProvider and ExchangeHub. Keep in step.
        private const val AUTHORITY = "neth.iecal.curbox.topicexchange"
        private const val METHOD_OUTBOX = "outbox"
        private const val METHOD_ACK = "ack"
        private const val METHOD_SUGGESTIONS = "suggestions"
        private const val METHOD_RESTORE = "restore"
        private const val KEY_OK = "ok"
        private const val KEY_ERROR = "error"
        private const val KEY_PATHS = "paths"
        private const val KEY_INCLUDE_TODAY = "includeToday"
        private const val KEY_CONTENTS = "contents"
        private const val KEY_TOKENS = "tokens"
        private const val KEY_CONTENT = "content"
        private const val KEY_COUNT = "count"
        private const val KEY_LIBRARY = "library"
        private const val KEY_SETTINGS = "settings"
        private const val PATH_SUGGESTIONS = "outbox/suggestions.json"
        private const val PATH_LIBRARY = "backup/library.json"
        private const val PATH_SETTINGS = "backup/settings.json"
    }
}
