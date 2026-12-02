package neth.iecal.curbox.ui.fragments.main.reducers.topics

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import neth.iecal.curbox.R
import neth.iecal.curbox.databinding.FragmentTopicEditorBinding
import neth.iecal.curbox.topics.Topic
import neth.iecal.curbox.topics.TopicRules
import neth.iecal.curbox.topics.TopicStore
import java.util.UUID

class TopicEditorFragment : Fragment() {

    companion object {
        const val FRAGMENT_ID = "topic_editor"
        const val EXTRA_TOPIC_ID = "topic_id"
    }

    private var _binding: FragmentTopicEditorBinding? = null
    private val binding get() = _binding!!
    private lateinit var store: TopicStore
    private var existing: Topic? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentTopicEditorBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        store = TopicStore(requireContext())
        val topicId = requireActivity().intent.getStringExtra(EXTRA_TOPIC_ID)
        binding.fabSaveTopic.setOnClickListener { save() }
        binding.btnDeleteTopic.setOnClickListener { confirmDelete() }

        viewLifecycleOwner.lifecycleScope.launch {
            val library = withContext(Dispatchers.IO) { store.read() }
            if (_binding == null) return@launch
            val categories = library.topics.map { it.category }.filter { it.isNotBlank() }.distinct().sorted()
            binding.etTopicCategory.setAdapter(
                ArrayAdapter(requireContext(), android.R.layout.simple_list_item_1, categories)
            )
            existing = library.topics.find { it.id == topicId }
            // Restored text fields already hold the user's unsaved edits after a rotation.
            if (savedInstanceState == null) existing?.let(::fill)
            binding.tvTitle.setText(if (existing == null) R.string.topics_new else R.string.topic_edit)
            binding.btnDeleteTopic.isVisible = existing != null
        }
    }

    private fun fill(topic: Topic) {
        binding.etTopicName.setText(topic.name)
        binding.etTopicCategory.setText(topic.category, false)
        binding.etTopicTerms.setText(topic.terms.joinToString("\n"))
        binding.etTopicDomains.setText(topic.domains.joinToString("\n"))
        binding.switchTopicEnabled.isChecked = topic.isEnabled
    }

    private fun save() {
        val name = binding.etTopicName.text?.toString()?.trim().orEmpty()
        if (name.isEmpty()) {
            Toast.makeText(requireContext(), R.string.topic_name_required, Toast.LENGTH_SHORT).show()
            return
        }
        val base = existing ?: Topic(id = UUID.randomUUID().toString(), createdAtMs = System.currentTimeMillis())
        val topic = base.copy(
            name = name,
            category = binding.etTopicCategory.text?.toString()?.trim().orEmpty(),
            terms = TopicRules.mergeTerms(emptyList(), TopicRules.parseList(binding.etTopicTerms.text?.toString().orEmpty())),
            domains = TopicRules.parseList(binding.etTopicDomains.text?.toString().orEmpty()),
            isEnabled = binding.switchTopicEnabled.isChecked,
        )
        commit { topics -> topics.filterNot { it.id == topic.id } + topic }
    }

    private fun confirmDelete() {
        val topic = existing ?: return
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.topic_delete_confirm)
            .setPositiveButton(R.string.delete) { _, _ -> commit { topics -> topics.filterNot { it.id == topic.id } } }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun commit(change: (List<Topic>) -> List<Topic>) {
        val context = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) {
                store.update { library -> library.copy(topics = change(library.topics)) }
            }
            if (_binding == null) return@launch
            context.showTopicResult(result) {
                if (result == TopicStore.Result.APPLIED) {
                    Toast.makeText(context, R.string.topic_saved, Toast.LENGTH_SHORT).show()
                }
                requireActivity().finish()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
