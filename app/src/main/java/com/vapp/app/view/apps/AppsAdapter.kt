package com.vapp.app.view.apps

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.vapp.app.R
import com.vapp.app.databinding.ItemAppBinding
import com.vapp.app.widget.CornerLabelView
import com.vapp.core.bean.AppInfo

/**
 * Grid/list adapter. The tap action is supplied by the screen: the grid clones
 * and launches, the installer only clones.
 */
class AppsAdapter(
    private val onAppClick: (AppInfo) -> Unit,
) : ListAdapter<AppInfo, AppsAdapter.AppHolder>(DIFF) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): AppHolder {
        val binding = ItemAppBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false,
        )
        return AppHolder(binding)
    }

    override fun onBindViewHolder(holder: AppHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class AppHolder(private val binding: ItemAppBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: AppInfo) {
            binding.name.text = item.label
            binding.icon.setImageDrawable(item.icon)

            if (item.cloneCount > 0) {
                binding.cornerLabel.visibility = View.VISIBLE
                binding.cornerLabel.text = item.cloneCount.toString()
                (binding.cornerLabel as CornerLabelView).setTextColor(
                    binding.root.context.getColor(R.color.white),
                )
            } else {
                binding.cornerLabel.visibility = View.INVISIBLE
            }

            binding.root.setOnClickListener { onAppClick(item) }
        }
    }

    private companion object {
        val DIFF = object : DiffUtil.ItemCallback<AppInfo>() {
            override fun areItemsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean =
                oldItem.packageName == newItem.packageName && oldItem.userId == newItem.userId

            override fun areContentsTheSame(oldItem: AppInfo, newItem: AppInfo): Boolean =
                oldItem == newItem
        }
    }
}
