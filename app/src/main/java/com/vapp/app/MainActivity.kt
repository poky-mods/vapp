package com.vapp.app

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.vapp.app.databinding.ActivityMainBinding
import com.vapp.app.view.apps.AppsFragment
import com.vapp.app.view.list.ListActivity

/**
 * Home screen: paged grid of clonable apps with a dot indicator, plus the
 * install action.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val pagerAdapter = GridPagerAdapter(this)
        binding.viewPager.adapter = pagerAdapter
        binding.dotsIndicator.setDots(pagerAdapter.itemCount)

        binding.viewPager.registerOnPageChangeCallback(
            object : ViewPager2.OnPageChangeCallback() {
                override fun onPageSelected(position: Int) {
                    binding.dotsIndicator.setSelected(position)
                }
            },
        )

        binding.fab.setOnClickListener {
            startActivity(Intent(this, ListActivity::class.java))
        }
    }

    private class GridPagerAdapter(activity: AppCompatActivity) : FragmentStateAdapter(activity) {
        override fun getItemCount(): Int = PAGES

        override fun createFragment(position: Int): Fragment = AppsFragment.newInstance(position)

        companion object {
            private const val PAGES = 1
        }
    }
}
