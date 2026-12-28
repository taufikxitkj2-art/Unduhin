package com.jax.unduhin

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.jax.unduhin.databinding.ItemDownloadBinding
import kotlin.math.roundToInt

class QueueAdapter(
    private val onAction: (DownloadTask) -> Unit
) : ListAdapter<DownloadTask, QueueAdapter.VH>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val binding = ItemDownloadBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return VH(binding)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        holder.bind(getItem(position))
    }

    inner class VH(
        private val binding: ItemDownloadBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(task: DownloadTask) {
            val context = binding.root.context
            binding.title.text = task.displayTitle
            val active = task.status == TaskStatus.QUEUED || task.status == TaskStatus.RUNNING
            binding.action.text = context.getString(
                if (active) R.string.action_queue_active else R.string.action_queue_close
            )
            binding.action.setOnClickListener { onAction(task) }

            when (task.status) {
                TaskStatus.QUEUED -> {
                    binding.status.text = context.getString(R.string.status_queued)
                    binding.progress.isVisible = false
                    binding.detail.isVisible = false
                }
                TaskStatus.RUNNING -> {
                    binding.status.text = if (task.progress >= 0f) {
                        val percent = task.progress.roundToInt().coerceIn(0, 100)
                        val eta = if (task.etaSeconds > 0) {
                            " · sisa " + formatEta(task.etaSeconds)
                        } else {
                            ""
                        }
                        "$percent%$eta"
                    } else {
                        context.getString(R.string.status_downloading)
                    }
                    binding.progress.isVisible = true
                    binding.progress.isIndeterminate = task.progress < 0f
                    if (task.progress >= 0f) {
                        binding.progress.setProgressCompat(
                            task.progress.roundToInt().coerceIn(0, 100),
                            true
                        )
                    }
                    binding.detail.isVisible = !task.detail.isNullOrBlank()
                    binding.detail.text = task.detail
                }
                TaskStatus.FAILED -> {
                    binding.status.text = context.getString(R.string.status_failed)
                    binding.progress.isVisible = false
                    binding.detail.isVisible = true
                    binding.detail.text = task.error
                        ?: context.getString(R.string.task_failed_generic)
                }
                TaskStatus.CANCELLED -> {
                    binding.status.text = context.getString(R.string.status_cancelled)
                    binding.progress.isVisible = false
                    binding.detail.isVisible = false
                }
            }
            binding.status.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (task.status == TaskStatus.FAILED) R.color.danger else R.color.text_secondary
                )
            )
        }
    }

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<DownloadTask>() {
            override fun areItemsTheSame(oldItem: DownloadTask, newItem: DownloadTask): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(oldItem: DownloadTask, newItem: DownloadTask): Boolean =
                oldItem == newItem
        }
    }
}
