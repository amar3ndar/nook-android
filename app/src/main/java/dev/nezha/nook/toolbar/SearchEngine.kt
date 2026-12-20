package dev.nezha.nook.toolbar

import android.net.Uri
import androidx.annotation.DrawableRes
import dev.nezha.nook.R

/**
 * Fixed list; icons are the engines' own favicons bundled in res/drawable-nodpi (like Firefox's bundled engines),
 * so the picker works offline and isn't at the mercy of icon URLs or bot checks.
 * ponytail: AC feature-search (region-aware list) if this grows.
 */
enum class SearchEngine(val label: String, @param:DrawableRes val icon: Int, private val template: String) {
    DUCKDUCKGO("DuckDuckGo", R.drawable.engine_duckduckgo, "https://duckduckgo.com/?q=%s"),
    GOOGLE("Google", R.drawable.engine_google, "https://www.google.com/search?q=%s"),
    BING("Bing", R.drawable.engine_bing, "https://www.bing.com/search?q=%s"),
    STARTPAGE("Startpage", R.drawable.engine_startpage, "https://www.startpage.com/do/search?q=%s"),
    BRAVE("Brave", R.drawable.engine_brave, "https://search.brave.com/search?q=%s");

    fun url(query: String) = template.replace("%s", Uri.encode(query))
}
