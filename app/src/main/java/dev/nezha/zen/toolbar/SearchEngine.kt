package dev.nezha.zen.toolbar

import android.net.Uri

/** ponytail: fixed list with letter badges; AC feature-search (region-aware list + icons) if this grows. */
enum class SearchEngine(val label: String, val letter: String, val color: Long, private val template: String) {
    DUCKDUCKGO("DuckDuckGo", "D", 0xFFDE5833, "https://duckduckgo.com/?q=%s"),
    GOOGLE("Google", "G", 0xFF4285F4, "https://www.google.com/search?q=%s"),
    BING("Bing", "B", 0xFF008373, "https://www.bing.com/search?q=%s"),
    STARTPAGE("Startpage", "S", 0xFF6573FF, "https://www.startpage.com/do/search?q=%s"),
    BRAVE("Brave", "B", 0xFFFB542B, "https://search.brave.com/search?q=%s");

    fun url(query: String) = template.replace("%s", Uri.encode(query))
}
