package neth.iecal.curbox.relay

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** One plain screen: where to sync, the token, and buttons to sync or fetch a backup. */
class MainActivity : Activity() {

    private lateinit var config: RelayConfig
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        config = RelayConfig(this)
        val pad = (20 * resources.displayMetrics.density).toInt()

        val repository = EditText(this).apply {
            hint = "Repository, like yourname/curbox-mailbox"
            setText(config.repository)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        }
        val token = EditText(this).apply {
            hint = if (config.hasToken) "Token saved. Paste a new one to replace it." else "Fine grained GitHub token"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        status = TextView(this).apply {
            setPadding(0, pad, 0, 0)
            text = config.lastStatus.ifEmpty { "Not synced yet." }
        }

        val save = Button(this).apply {
            text = "Save"
            setOnClickListener {
                config.repository = repository.text.toString()
                if (token.text.isNotBlank()) config.token = token.text.toString()
                token.text.clear()
                token.hint = "Token saved. Paste a new one to replace it."
                RelayJobService.schedule(this@MainActivity)
                status.text = "Saved. Syncs every few hours and right after the daily review."
            }
        }
        val syncNow = Button(this).apply {
            text = "Sync now"
            setOnClickListener { inBackground("Syncing…") { RelaySync(this@MainActivity).run() } }
        }
        val sendToday = Button(this).apply {
            text = "Send today so far"
            setOnClickListener { inBackground("Sending…") { RelaySync(this@MainActivity).run(includeToday = true) } }
        }
        val restore = Button(this).apply {
            text = "Fetch backup for restore"
            setOnClickListener { inBackground("Fetching…") { RelaySync(this@MainActivity).fetchBackupForRestore() } }
        }

        val explanation = TextView(this).apply {
            text = "Carries Curbox's encrypted files to your private repository and brings back " +
                "signed suggestions. It never sees what is inside them."
            setPadding(0, 0, 0, pad)
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
            listOf(explanation, repository, token, save, syncNow, sendToday, restore, status).forEach {
                addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        }
        setContentView(ScrollView(this).apply { addView(column) })
        if (config.isComplete) RelayJobService.schedule(this)
    }

    private fun inBackground(working: String, task: () -> String) {
        status.text = working
        Thread {
            val result = task()
            runOnUiThread { status.text = result }
        }.start()
    }
}
