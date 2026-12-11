package com.vapp.app.view.apps

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.fragment.app.Fragment
import androidx.recyclerview.widget.GridLayoutManager
import com.vapp.app.R
import com.vapp.app.databinding.FragmentAppsBinding
import com.vapp.core.VAppCore
import com.vapp.core.bean.AppInfo
import kotlin.concurrent.thread

/**
 * One page of the app grid. Four columns, like the reference design.
 */
class AppsFragment : Fragment() {

    private var _binding: FragmentAppsBinding? = null
    private val binding get() = requireNotNull(_binding)

    private val adapter by lazy { AppsAdapter(::onAppTap) }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentAppsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.recyclerView.layoutManager = GridLayoutManager(requireContext(), SPAN_COUNT)
        binding.recyclerView.adapter = adapter

        loadApps()
    }

    /**
     * Tap = run the clone. A first tap installs a slot and launches it; later
     * taps reuse the existing slot instead of piling up copies.
     */
    private fun onAppTap(item: AppInfo) {
        val context = context ?: return

        thread {
            // Reuse the existing slot, or make one on the first tap.
            val slot = VAppCore.users(item.packageName).firstOrNull()
                ?: VAppCore.clonePackage(item.packageName)

            val launched = slot != null && VAppCore.launchClone(item.packageName, slot)

            activity?.runOnUiThread {
                val message = when {
                    slot == null -> getString(R.string.install_failed, item.label)
                    launched -> getString(R.string.cloned_as, item.label, slot)
                    else -> getString(R.string.launch_failed, item.label)
                }
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
                loadApps()
            }
        }
    }

    private fun loadApps() {
        // PackageManager queries are IO-ish; keep them off the main thread.
        thread {
            val apps = VAppCore.getInstalledApplications()
            activity?.runOnUiThread {
                if (_binding == null) return@runOnUiThread
                adapter.submitList(apps)
                binding.emptyView.visibility = if (apps.isEmpty()) {
                    View.VISIBLE
                } else {
                    View.GONE
                }
            }
        }
    }

    override fun onDestroyView() {
        binding.recyclerView.adapter = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        private const val SPAN_COUNT = 4

        fun newInstance(@Suppress("UNUSED_PARAMETER") page: Int): AppsFragment = AppsFragment()
    }
}
