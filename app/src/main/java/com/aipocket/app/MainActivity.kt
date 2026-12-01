package com.aipocket.app

import android.content.Intent
import android.os.Bundle
import android.widget.ImageButton
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator

class MainActivity : AppCompatActivity() {

    private lateinit var pager: ViewPager2
    private lateinit var tabs: TabLayout
    private lateinit var subtitle: TextView
    private lateinit var title: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        setTheme(R.style.Theme_AIPocket)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        title = findViewById(R.id.title)
        subtitle = findViewById(R.id.subtitle)
        tabs = findViewById(R.id.tabs)
        pager = findViewById(R.id.pager)

        pager.adapter = object : FragmentStateAdapter(this) {
            override fun getItemCount(): Int = 2

            override fun createFragment(position: Int): Fragment =
                if (position == 0) ChatFragment() else CodeAgentFragment()
        }
        TabLayoutMediator(tabs, pager) { tab, position ->
            tab.text = getString(if (position == 0) R.string.tab_chat else R.string.tab_code)
            tab.setIcon(if (position == 0) R.drawable.ic_chat else R.drawable.ic_code)
        }.attach()

        pager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                Settings.setStartTab(this@MainActivity, position)
                updateHead()
            }
        })

        findViewById<ImageButton>(R.id.btn_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        val start = Settings.startTab(this).coerceIn(0, 1)
        pager.setCurrentItem(start, false)
        title.text = getString(R.string.app_name)
    }

    override fun onResume() {
        super.onResume()
        updateHead()
        val trace = Crashes.take(this)
        if (trace != null) Crashes.showDialog(this, trace)
    }

    private fun updateHead() {
        val p = Settings.provider(this)
        val model = Settings.model(this)
        val keyMissing = Settings.keyRequired(this) && Settings.apiKey(this).isBlank()
        val sb = StringBuilder(p.name)
        if (model.isNotBlank()) sb.append(" · ").append(model)
        sb.append(" · 🧠 ").append(Settings.reasoningLabel(this))
        if (keyMissing) sb.append(" · нужен ключ")
        subtitle.text = sb.toString()
        subtitle.setTextColor(
            androidx.core.content.ContextCompat.getColor(
                this,
                if (keyMissing) R.color.error else R.color.text_secondary
            )
        )
    }

    override fun onBackPressed() {
        if (pager.currentItem != 0) {
            pager.currentItem = 0
            return
        }
        super.onBackPressed()
    }
}
