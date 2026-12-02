package neth.iecal.curbox.ui.fragments.main.reducers.topics

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentTopicSuggestionsBinding
import neth.iecal.curbox.databinding.ItemTopicSuggestionBinding
import neth.iecal.curbox.topics.TopicLibrary
import neth.iecal.curbox.topics.TopicRules
import neth.iecal.curbox.topics.TopicStore
import neth.iecal.curbox.topics.TopicSuggestion

/** Lists what the daily review proposes. Nothing changes until the user approves an item. */
class TopicSuggestionsFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "topic_suggestions"
    }

    private var _binding: FragmentTopicSuggestionsBinding? = null
    private val binding get() = _binding!!
    private val adapter = SuggestionAdapter()
    private lateinit var store: TopicStore
    private var library = TopicLibrary()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTopicSuggestionsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = TopicStore(requireContext())
        binding.rvSuggestions.layoutManager = LinearLayoutManager(requireContext())
        binding.rvSuggestions.adapter = adapter
        load()
    }

    private fun load() {
        viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) { store.read() }
            if (_binding == null) return@launch
            library = loaded
            adapter.notifyDataSetChanged()
            binding.tvEmpty.isVisible = library.pendingSuggestions.isEmpty()
        }
    }

    private fun decide(suggestion: TopicSuggestion, approve: Boolean) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                store.update { current ->
                    val pending = current.pendingSuggestions.filterNot { it.id == suggestion.id }
                    if (approve) {
                        current.copy(
                            topics = TopicRules.apply(current.topics, suggestion, System.currentTimeMillis()),
                            pendingSuggestions = pending,
                            approvedSuggestionIds = current.approvedSuggestionIds + suggestion.id
                        )
                    } else {
                        current.copy(
                            pendingSuggestions = pending,
                            rejectedSuggestions = current.rejectedSuggestions + suggestion
                        )
                    }
                }
            }
            if (_binding == null) return@launch
            context.showTopicResult(result)
            load()
        }
    }

    private fun title(suggestion: TopicSuggestion): String {
        val topicName = library.topics.find { it.id == suggestion.topicId }?.name
            ?: getString(R.string.topic_suggestion_unknown_topic)
        return when (suggestion.kind) {
            TopicSuggestion.KIND_NEW_TOPIC -> getString(R.string.topic_suggestion_new_topic, suggestion.topic?.name.orEmpty())
            TopicSuggestion.KIND_ADD_TERMS -> getString(R.string.topic_suggestion_add_terms, topicName)
            TopicSuggestion.KIND_ADD_DOMAINS -> getString(R.string.topic_suggestion_add_domains, topicName)
            TopicSuggestion.KIND_REMOVE_TERMS -> getString(R.string.topic_suggestion_remove_terms, topicName)
            else -> suggestion.kind
        }
    }

    private fun items(suggestion: TopicSuggestion): String = when (suggestion.kind) {
        TopicSuggestion.KIND_NEW_TOPIC -> suggestion.topic?.let { (it.terms + it.domains).joinToString(", ") }.orEmpty()
        TopicSuggestion.KIND_ADD_DOMAINS -> suggestion.domains.joinToString(", ")
        else -> suggestion.terms.joinToString(", ")
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }

    private inner class SuggestionAdapter : RecyclerView.Adapter<SuggestionAdapter.Holder>() {
        inner class Holder(val binding: ItemTopicSuggestionBinding) : RecyclerView.ViewHolder(binding.root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            ItemTopicSuggestionBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        )

        override fun getItemCount() = library.pendingSuggestions.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val suggestion = library.pendingSuggestions[position]
            holder.binding.tvSuggestionTitle.text = title(suggestion)
            holder.binding.tvSuggestionItems.text = items(suggestion)
            holder.binding.tvSuggestionReason.text = suggestion.reason
            holder.binding.tvSuggestionReason.isVisible = suggestion.reason.isNotBlank()
            holder.binding.tvSuggestionEvidence.text = getString(R.string.topic_suggestion_evidence, suggestion.evidence)
            holder.binding.tvSuggestionEvidence.isVisible = suggestion.evidence.isNotBlank()
            holder.binding.btnApprove.setOnClickListener { decide(suggestion, approve = true) }
            holder.binding.btnReject.setOnClickListener { decide(suggestion, approve = false) }
        }
    }
}
