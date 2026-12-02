package neth.iecal.curbox.relay

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

/** The few GitHub contents API calls the relay needs. Talks only to api.github.com. */
class GitHubContents(private val repository: String, private val token: String) {

    data class RemoteFile(val sha: String, val content: String)

    /** The file at [path] on the default branch, or null when it does not exist. */
    fun get(path: String): RemoteFile? {
        val connection = open(path, "GET")
        try {
            val code = connection.responseCode
            if (code == 404) return null
            if (code != 200) throw IOException("GitHub said $code for $path: ${errorText(connection)}")
            val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val encoded = json.optString("content").replace("\n", "")
            val content = if (encoded.isEmpty()) "" else String(Base64.getDecoder().decode(encoded))
            return RemoteFile(json.getString("sha"), content)
        } finally {
            connection.disconnect()
        }
    }

    /** Creates or replaces the file at [path]. */
    fun put(path: String, content: String, message: String) {
        val existingSha = get(path)?.sha
        val body = JSONObject().apply {
            put("message", message)
            put("content", Base64.getEncoder().encodeToString(content.toByteArray()))
            if (existingSha != null) put("sha", existingSha)
        }
        val connection = open(path, "PUT")
        try {
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = connection.responseCode
            if (code != 200 && code != 201) throw IOException("GitHub said $code for $path: ${errorText(connection)}")
        } finally {
            connection.disconnect()
        }
    }

    private fun open(path: String, method: String): HttpURLConnection {
        require(Regex("^[\\w.-]+/[\\w.-]+$").matches(repository)) { "Repository must look like owner/name" }
        val url = URL("https://api.github.com/repos/$repository/contents/$path")
        return (url.openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
            setRequestProperty("User-Agent", "curbox-relay")
        }
    }

    private fun errorText(connection: HttpURLConnection): String =
        runCatching { connection.errorStream?.bufferedReader()?.use { it.readText() }?.take(200) }.getOrNull().orEmpty()
}
