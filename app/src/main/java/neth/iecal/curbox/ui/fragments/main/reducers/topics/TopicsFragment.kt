package neth.iecal.curbox.ui.fragments.main.reducers.topics

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.data.models.KeywordGroup
import neth.iecal.curbox.utils.DataStoreManager
import neth.iecal.curbox.databinding.FragmentTopicsBinding
import neth.iecal.curbox.databinding.ItemTopicBinding
import neth.iecal.curbox.databinding.ItemTopicHeaderBinding
import neth.iecal.curbox.topics.SearchHistory
import neth.iecal.curbox.topics.Topic
import neth.iecal.curbox.topics.TopicLibrary
import neth.iecal.curbox.topics.TopicStore
import neth.iecal.curbox.topics.exchange.ExchangeHub
import neth.iecal.curbox.topics.exchange.ExchangeKeys
import neth.iecal.curbox.topics.exchange.RecoveryCode
import neth.iecal.curbox.ui.fragments.main.reducers.accessRequirements.appLabel

/**
 * The topic library: topics grouped by category, with a search box that also looks inside each
 * topic's words and sites, and category chips to narrow the list.
 */
class TopicsFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "topics"
    }

    private var _binding: FragmentTopicsBinding? = null
    private val binding get() = _binding!!
    private val adapter = TopicAdapter()
    private lateinit var store: TopicStore

    private var library = TopicLibrary()
    private var blockCounts: Map<String, Int> = emptyMap()
    private var websiteGroups: List<KeywordGroup> = emptyList()
    private var selectedCategory: String? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTopicsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = TopicStore(requireContext())
        binding.rvTopics.layoutManager = LinearLayoutManager(requireContext())
        binding.rvTopics.adapter = adapter
        binding.fabAddTopic.setOnClickListener { requireContext().openTopicScreen(TopicEditorFragment.FRAGMENT_ID) }
        binding.btnSuggestions.setOnClickListener {
            requireContext().openTopicScreen(TopicSuggestionsFragment.FRAGMENT_ID)
        }
        binding.btnBackup.setOnClickListener { showBackup() }
        binding.btnAlternativeApp.setOnClickListener { pickAlternativeApp() }
        binding.btnNewsGroup.setOnClickListener { pickNewsGroup() }
        binding.etSearch.doAfterTextChanged { render() }
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        viewLifecycleOwner.lifecycleScope.launch {
            val context = requireContext()
            val (loaded, counts) = withContext(Dispatchers.IO) {
                store.ensureSaved()
                store.read() to SearchHistory(context).blockCounts()
            }
            val groups = websiteGroups()
            if (_binding == null) return@launch
            library = loaded
            blockCounts = counts
            websiteGroups = groups
            renderChips()
            renderHeaderButtons()
            render()
        }
    }

    private fun renderHeaderButtons() {
        val pending = library.pendingSuggestions.size
        binding.btnSuggestions.isVisible = pending > 0
        binding.btnSuggestions.text = getString(R.string.topics_suggestions_button, pending)
        val alternative = library.alternativeAppPackage
        binding.btnAlternativeApp.text = if (alternative.isBlank()) {
            getString(R.string.topics_alternative_none)
        } else {
            getString(R.string.topics_alternative_button, requireContext().appLabel(alternative))
        }
        val newsGroup = websiteGroups.find { it.id == library.newsGroupId }
        binding.btnNewsGroup.text = if (newsGroup == null) {
            getString(R.string.topics_news_group_none)
        } else {
            getString(R.string.topics_news_group_button, newsGroup.name)
        }
    }

    private suspend fun websiteGroups(): List<KeywordGroup> = withContext(Dispatchers.IO) {
        DataStoreManager(requireContext().applicationContext).settings.first().keywordBlockerConfig.keywordGroups
    }

    private fun pickNewsGroup() {
        val groups = websiteGroups
        if (groups.isEmpty()) {
            Toast.makeText(requireContext(), R.string.topics_news_group_no_groups, Toast.LENGTH_LONG).show()
            return
        }
        val labels = listOf(getString(R.string.topics_news_group_nothing)) + groups.map { it.name }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.topics_news_group_pick)
            .setItems(labels.toTypedArray()) { _, which ->
                val id = if (which == 0) "" else groups[which - 1].id
                saveLibrary { it.copy(newsGroupId = id) }
            }
            .show()
    }

    private fun categoryOf(topic: Topic) = topic.category.ifBlank { getString(R.string.topic_uncategorized) }

    private fun renderChips() {
        val group = binding.chipCategories
        group.removeAllViews()
        val categories = library.topics.map(::categoryOf).distinct().sorted()
        if (selectedCategory != null && selectedCategory !in categories) selectedCategory = null
        (listOf<String?>(null) + categories).forEach { category ->
            val chip = Chip(requireContext()).apply {
                text = category ?: getString(R.string.topics_all)
                isCheckable = true
                isChecked = category == selectedCategory
                setOnClickListener {
                    selectedCategory = category
                    render()
                }
            }
            group.addView(chip)
        }
    }

    private fun render() {
        val query = binding.etSearch.text?.toString().orEmpty()
        val rows = mutableListOf<Row>()
        library.topics
            .filter { selectedCategory == null || categoryOf(it) == selectedCategory }
            .mapNotNull { topic -> searchMatch(topic, query)?.let { topic to it } }
            .groupBy { categoryOf(it.first) }
            .toSortedMap()
            .forEach { (category, topics) ->
                rows += Row.Header(category)
                topics.sortedBy { it.first.name.lowercase() }.forEach { (topic, match) ->
                    rows += Row.Item(topic, match)
                }
            }
        adapter.submit(rows)
        binding.tvEmpty.isVisible = rows.isEmpty()
        binding.tvEmpty.setText(if (library.topics.isEmpty()) R.string.topics_empty else R.string.topics_no_match)
    }

    private fun summary(topic: Topic, match: String): String {
        val parts = mutableListOf<String>()
        if (!topic.isEnabled) parts += getString(R.string.topic_summary_off)
        if (match.isNotEmpty()) parts += getString(R.string.topic_summary_match, match)
        parts += getString(R.string.topic_summary_words, topic.terms.size)
        if (topic.domains.isNotEmpty()) parts += getString(R.string.topic_summary_sites, topic.domains.size)
        blockCounts[topic.id]?.takeIf { it > 0 }?.let { parts += getString(R.string.topic_summary_blocked, it) }
        if (topic.source == Topic.SOURCE_SUGGESTED) parts += getString(R.string.topic_summary_suggested)
        return parts.joinToString(" · ")
    }

    private fun pickAlternativeApp() {
        viewLifecycleOwner.lifecycleScope.launch {
            val apps = requireContext().loadLaunchableApps()
            if (_binding == null) return@launch
            val labels = listOf(getString(R.string.topics_alternative_nothing)) + apps.map { it.second }
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.topics_alternative_pick)
                .setItems(labels.toTypedArray()) { _, which ->
                    val packageName = if (which == 0) "" else apps[which - 1].first
                    saveLibrary { it.copy(alternativeAppPackage = packageName) }
                }
                .show()
        }
    }

    private fun saveLibrary(transform: (TopicLibrary) -> TopicLibrary) {
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { store.update(transform) }
            if (_binding == null) return@launch
            requireContext().showTopicResult(result)
            load()
        }
    }

    private fun showBackup() {
        val context = requireContext()
        viewLifecycleOwner.lifecycleScope.launch {
            val (code, canRestore) = withContext(Dispatchers.IO) {
                RecoveryCode.format(ExchangeKeys(context).recoveryKey()) to ExchangeHub(context).hasPendingRestore
            }
            if (_binding == null) return@launch
            val dialog = MaterialAlertDialogBuilder(context)
                .setTitle(R.string.topic_backup_title)
                .setMessage(getString(R.string.topic_backup_message, code))
                .setPositiveButton(R.string.topic_backup_copy) { _, _ ->
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("Curbox recovery code", code))
                    Toast.makeText(context, R.string.topic_backup_copied, Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(android.R.string.cancel, null)
            if (canRestore) dialog.setNeutralButton(R.string.topic_backup_restore) { _, _ -> askRecoveryCode() }
            dialog.show()
        }
    }

    private fun askRecoveryCode() {
        val context = requireContext()
        val input = EditText(context).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        }
        val padding = (24 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(context).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(context)
            .setTitle(R.string.topic_restore_title)
            .setMessage(R.string.topic_restore_message)
            .setView(container)
            .setPositiveButton(R.string.topic_backup_restore) { _, _ ->
                val key = RecoveryCode.parse(input.text.toString())
                if (key == null) {
                    Toast.makeText(context, R.string.topic_restore_bad_code, Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                restore(key)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun restore(key: ByteArray) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { ExchangeHub(context).restore(key) }.getOrNull()
            }
            if (_binding == null) return@launch
            when (result) {
                null -> Toast.makeText(context, R.string.topic_restore_failed, Toast.LENGTH_LONG).show()
                else -> context.showTopicResult(result) {
                    Toast.makeText(context, R.string.topic_restore_done, Toast.LENGTH_LONG).show()
                }
            }
            load()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private sealed class Row {
        data class Header(val title: String) : Row()
        data class Item(val topic: Topic, val match: String) : Row()
    }

    private inner class TopicAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var rows: List<Row> = emptyList()

        fun submit(newRows: List<Row>) {
            rows = newRows
            notifyDataSetChanged()
        }

        inner class HeaderHolder(val binding: ItemTopicHeaderBinding) : RecyclerView.ViewHolder(binding.root)
        inner class ItemHolder(val binding: ItemTopicBinding) : RecyclerView.ViewHolder(binding.root)

        override fun getItemViewType(position: Int) = if (rows[position] is Row.Header) 0 else 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == 0) HeaderHolder(ItemTopicHeaderBinding.inflate(inflater, parent, false))
            else ItemHolder(ItemTopicBinding.inflate(inflater, parent, false))
        }

        override fun getItemCount() = rows.size

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val row = rows[position]) {
                is Row.Header -> (holder as HeaderHolder).binding.tvHeader.text = row.title
                is Row.Item -> {
                    val item = holder as ItemHolder
                    item.binding.tvTopicName.text = row.topic.name
                    item.binding.tvTopicSummary.text = summary(row.topic, row.match)
                    item.binding.root.alpha = if (row.topic.isEnabled) 1f else 0.6f
                    item.binding.root.setOnClickListener {
                        it.context.openTopicScreen(TopicEditorFragment.FRAGMENT_ID, row.topic.id)
                    }
                }
            }
        }
    }
}
