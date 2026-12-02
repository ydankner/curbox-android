package neth.iecal.curbox.topics.exchange

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.util.Log
import kotlinx.coroutines.runBlocking

/**
 * The only door between Curbox and the relay app. Curbox has no internet permission; the relay
 * has nothing but internet. Everything that passes here is already encrypted or signed.
 *
 * Protected by a signature permission, so only apps signed with the Curbox key can call it.
 * Uses [call] instead of tables: each method takes and returns a Bundle.
 */
class ExchangeProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val context = context ?: return error("No context")
        // Android does not apply the provider's manifest permission to call(), so check it here.
        if (context.checkCallingPermission(PERMISSION) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            return error("Permission denied")
        }
        val hub = ExchangeHub(context)
        return try {
            when (method) {
                METHOD_OUTBOX -> {
                    val files = runBlocking { hub.outbox(includeToday = extras?.getBoolean(KEY_INCLUDE_TODAY) == true) }
                    Bundle().apply {
                        putStringArrayList(KEY_PATHS, ArrayList(files.map { it.path }))
                        putStringArrayList(KEY_CONTENTS, ArrayList(files.map { it.content }))
                        putStringArrayList(KEY_TOKENS, ArrayList(files.map { it.token }))
                    }
                }
                METHOD_ACK -> {
                    hub.acknowledge(extras?.getStringArrayList(KEY_TOKENS).orEmpty())
                    ok()
                }
                METHOD_SUGGESTIONS -> {
                    val added = hub.receiveSuggestions(extras?.getString(KEY_CONTENT) ?: return error("Empty"))
                    ok().apply { putInt(KEY_COUNT, added) }
                }
                METHOD_RESTORE -> {
                    val bundle = ExchangeHub.RestoreBundle(
                        library = extras?.getString(KEY_LIBRARY) ?: return error("Empty"),
                        settings = extras.getString(KEY_SETTINGS).orEmpty()
                    )
                    hub.receiveRestore(com.google.gson.Gson().toJson(bundle))
                    ok()
                }
                else -> error("Unknown method $method")
            }
        } catch (e: Exception) {
            Log.e("ExchangeProvider", "Call $method failed", e)
            error(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun ok() = Bundle().apply { putBoolean(KEY_OK, true) }

    private fun error(message: String) = Bundle().apply {
        putBoolean(KEY_OK, false)
        putString(KEY_ERROR, message)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    companion object {
        // Shared with the relay app. Keep the values stable.
        const val PERMISSION = "neth.iecal.curbox.permission.TOPIC_EXCHANGE"
        const val METHOD_OUTBOX = "outbox"
        const val METHOD_ACK = "ack"
        const val METHOD_SUGGESTIONS = "suggestions"
        const val METHOD_RESTORE = "restore"
        const val KEY_OK = "ok"
        const val KEY_ERROR = "error"
        const val KEY_PATHS = "paths"
        const val KEY_CONTENTS = "contents"
        const val KEY_TOKENS = "tokens"
        const val KEY_INCLUDE_TODAY = "includeToday"
        const val KEY_CONTENT = "content"
        const val KEY_COUNT = "count"
        const val KEY_LIBRARY = "library"
        const val KEY_SETTINGS = "settings"
    }
}
