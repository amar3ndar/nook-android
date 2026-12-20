package dev.nezha.nook.importer

import dev.nezha.nook.sidebar.Sidebar
import dev.nezha.nook.sidebar.Space
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MozLz4Test {
    @Test fun `decodes literals and overlapping matches`() {
        // "abc" + match(offset 3, len 9) -> "abcabcabcabc", then literal-only last sequence "xy".
        val block = byteArrayOf(0x35, 'a'.code.toByte(), 'b'.code.toByte(), 'c'.code.toByte(), 3, 0, 0x20, 'x'.code.toByte(), 'y'.code.toByte())
        val file = "mozLz40\u0000".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(14, 0, 0, 0) + block
        assertEquals("abcabcabcabcxy", String(decodeMozLz4(file)))
    }
}

class ZenImportTest {
    private val json = """
    {
      "spaces": [
        {"uuid": "{w1}", "name": "Work", "icon": "chrome://browser/skin/zen-icons/selectable/briefcase.svg", "containerTabId": 2, "position": 0,
         "theme": {"type": "gradient", "gradientColors": [{"c": [255, 0, 0], "isPrimary": true}], "opacity": 0.5, "texture": 0}},
        {"uuid": "{w2}", "name": "Fun", "icon": "🎉", "position": 1}
      ],
      "folders": [
        {"id": "f1", "name": "Docs", "workspaceId": "{w1}", "collapsed": true, "parentId": null, "pinned": true},
        {"id": "split", "splitViewGroup": true, "parentId": "f1", "workspaceId": "{w1}"}
      ],
      "tabs": [
        {"zenSyncId": "t1", "pinned": true, "zenWorkspace": "{w1}", "zenStaticLabel": "Mail",
         "_zenPinnedInitialState": {"entry": {"url": "https://mail.example", "title": "Mail"}},
         "entries": [{"url": "https://mail.example/inbox/42"}], "index": 1},
        {"zenSyncId": "t2", "pinned": true, "zenWorkspace": "{w1}", "groupId": "split", "entries": [{"url": "https://docs.example"}], "index": 1},
        {"zenSyncId": "t3", "pinned": true, "zenEssential": true, "userContextId": 0, "entries": [{"url": "https://essential.example"}], "index": 1},
        {"zenSyncId": "t4", "pinned": false, "zenWorkspace": "{w2}", "entries": [{"url": "https://regular.example"}], "index": 1},
        {"zenSyncId": "t5", "pinned": true, "zenWorkspace": "{w2}", "entries": [{"url": "about:preferences"}], "index": 1}
      ]
    }
    """.trimIndent()

    private val base = Sidebar(spaces = listOf(Space("phone", "Space")), activeSpaceId = "phone")

    @Test fun `maps spaces, folders, pins and essentials, skips regular and non-web tabs`() {
        val r = base.importZenSession(json)
        val s = r.sidebar
        assertEquals(listOf("phone", "{w1}", "{w2}"), s.spaces.map { it.uuid })
        val work = s.spaces.first { it.uuid == "{w1}" }
        assertEquals("zen-container-2", work.contextId)
        assertEquals(listOf(0xFFFF0000L), work.theme!!.gradientColors)
        assertEquals(listOf("f1"), s.folders.map { it.id }) // split view group dropped
        assertTrue(s.folders.single().collapsed)

        assertEquals(setOf("t1", "t2", "t3"), s.tabMeta.keys)
        assertEquals("https://mail.example", s.tabMeta.getValue("t1").homeUrl) // pinned home, not current page
        assertEquals("Mail", s.tabMeta.getValue("t1").zenStaticLabel)
        assertEquals("f1", s.tabMeta.getValue("t2").folderId) // split group -> enclosing folder
        assertTrue(s.tabMeta.getValue("t3").essential)
        assertNull(r.toCreate.first { it.id == "t3" }.contextId)
        assertEquals("zen-container-2", r.toCreate.first { it.id == "t1" }.contextId)
        assertEquals("phone", s.activeSpaceId)
    }

    @Test fun `importing the same file twice adds nothing`() {
        val once = base.importZenSession(json)
        val twice = once.sidebar.importZenSession(json)
        assertEquals(once.sidebar, twice.sidebar)
        assertEquals(0, twice.tabs)
        assertEquals(0, twice.spaces)
    }
}
