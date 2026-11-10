package com.paddynet.app

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.appbar.MaterialToolbar

/** Links to official sources. The app does not scrape or show live news itself. */
class NewsActivity : AppCompatActivity() {

    private class Link(val titleRes: Int, val descRes: Int, val url: String)

    private val links = listOf(
        Link(R.string.news_mardi_title, R.string.news_mardi_desc, "https://www.mardi.gov.my"),
        Link(R.string.news_doa_title, R.string.news_doa_desc, "https://www.doa.gov.my"),
        Link(R.string.news_kpkm_title, R.string.news_kpkm_desc, "https://www.kpkm.gov.my"),
        Link(R.string.news_bernama_title, R.string.news_bernama_desc, "https://www.bernama.com"),
        Link(R.string.news_irri_title, R.string.news_irri_desc, "https://www.knowledgebank.irri.org"),
        Link(
            R.string.news_google_title,
            R.string.news_google_desc,
            "https://news.google.com/search?q=penyakit%20padi%20malaysia",
        ),
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_news)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<MaterialToolbar>(R.id.toolbar).setNavigationOnClickListener { finish() }

        val container = findViewById<LinearLayout>(R.id.linksContainer)
        for (link in links) {
            val card = layoutInflater.inflate(R.layout.item_link, container, false)
            card.findViewById<TextView>(R.id.linkTitle).setText(link.titleRes)
            card.findViewById<TextView>(R.id.linkDesc).setText(link.descRes)
            card.findViewById<TextView>(R.id.linkHost).text = Uri.parse(link.url).host.orEmpty()
            val openLink = { openUrl(link.url) }
            card.findViewById<android.view.View>(R.id.linkOpen).setOnClickListener { openLink() }
            card.setOnClickListener { openLink() }
            container.addView(card)
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, url, Toast.LENGTH_LONG).show()
        }
    }
}
