package com.vapp.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.vapp.app.databinding.ActivityMainBinding
import com.vapp.core.VAppCore

/**
 * Single-screen shell. It only presents state coming from the core module;
 * the cloning pipeline itself lives in `:vapp`.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.coreStatus.text = getString(
            R.string.core_status,
            VAppCore.VERSION,
            if (VAppCore.isReady) getString(R.string.core_ready) else getString(R.string.core_not_ready),
        )

        binding.placeholderButton.setOnClickListener {
            binding.placeholderButton.isEnabled = false
            binding.placeholderButton.text = getString(R.string.coming_soon)
        }
    }
}
