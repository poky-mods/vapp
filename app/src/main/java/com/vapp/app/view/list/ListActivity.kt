package com.vapp.app.view.list

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import com.vapp.app.R
import com.vapp.app.databinding.ActivityListBinding
import com.vapp.app.view.apps.AppsAdapter
import com.vapp.core.VAppCore
import com.vapp.core.bean.AppInfo
import kotlin.concurrent.thread

/**
 * Installer screen: pick an app to bring into the container.
 */
class ListActivity : AppCompatActivity() {

    private lateinit var binding: ActivityListBinding
    private val adapter by lazy { AppsAdapter(::onAppTap) }

    private var allApps: List<AppInfo> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.recyclerView.layoutManager = LinearLayoutManager(this)
        binding.recyclerView.adapter = adapter

        binding.searchView.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            override fun afterTextChanged(s: Editable?) = filter(s?.toString().orEmpty())
        })

        loadApps()
    }

    /** Every tap installs one more slot, so the same app can be cloned twice. */
    private fun onAppTap(item: AppInfo) {
        thread {
            val slot = VAppCore.clonePackage(item.packageName)
            runOnUiThread {
                val message = if (slot == null) {
                    getString(R.string.install_failed, item.label)
                } else {
                    getString(R.string.cloned_as, item.label, slot)
                }
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
                loadApps()
            }
        }
    }

    private fun loadApps() {
        thread {
            val apps = VAppCore.getInstalledApplications()
            runOnUiThread {
                allApps = apps
                filter(binding.searchView.text?.toString().orEmpty())
            }
        }
    }

    private fun filter(query: String) {
        val filtered = if (query.isBlank()) {
            allApps
        } else {
            allApps.filter {
                it.label.contains(query, ignoreCase = true) ||
                    it.packageName.contains(query, ignoreCase = true)
            }
        }
        adapter.submitList(filtered)
        binding.emptyView.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }
}
