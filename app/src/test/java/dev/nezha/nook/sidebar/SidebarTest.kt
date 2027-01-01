package dev.nezha.nook.sidebar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SidebarTest {
    private val work = Space(uuid = "work", name = "Work", containerTabId = 3)
    private val base = Sidebar(spaces = listOf(work), activeSpaceId = "work")

    @Test fun `empty sidebar gets a default active space`() {
        val s = Sidebar().withValidSpaces { "gen" }
        assertEquals(listOf("gen"), s.spaces.map { it.uuid })
        assertEquals("gen", s.activeSpaceId)
    }

    @Test fun `new tabs become regular tabs in the active space, appended`() {
        val s = base.onTabsChanged(emptySet(), listOf("a")).onTabsChanged(emptySet(), listOf("b"))
        assertEquals(TabMeta(spaceId = "work", position = 0), s.tabMeta["a"])
        assertEquals(1, s.tabMeta.getValue("b").position)
    }

    @Test fun `removed tabs lose their meta, existing meta is untouched on add`() {
        val pinned = TabMeta(spaceId = "work", pinned = true, homeUrl = "https://x")
        val s = base.copy(tabMeta = mapOf("p" to pinned, "r" to TabMeta("work")))
            .onTabsChanged(setOf("r"), listOf("p"))
        assertEquals(mapOf("p" to pinned), s.tabMeta)
    }

    @Test fun `reconcile recreates missing pins with their container and drops missing regular tabs`() {
        val s = base.copy(
            tabMeta = mapOf(
                "pin" to TabMeta("work", pinned = true, homeUrl = "https://pin"),
                "gone" to TabMeta("work"),
                "pinNoUrl" to TabMeta("work", pinned = true),
            ),
        )
        val (out, create) = s.reconcile(tabIds = emptyList())
        assertEquals(listOf(TabToCreate("pin", "https://pin", "zen-container-3")), create)
        assertEquals(setOf("pin"), out.tabMeta.keys)
    }

    @Test fun `reconcile adopts orphan tabs and re-homes dangling references`() {
        val s = base.copy(
            folders = listOf(Folder(id = "f", name = "F", workspaceId = "deleted-space")),
            tabMeta = mapOf("t" to TabMeta("deleted-space", folderId = "deleted-folder", position = 4)),
        )
        val (out, create) = s.reconcile(tabIds = listOf("t", "orphan"))
        assertTrue(create.isEmpty())
        assertEquals("work", out.folders.single().workspaceId)
        val t = out.tabMeta.getValue("t")
        assertEquals("work", t.spaceId)
        assertNull(t.folderId)
        assertFalse(t.isPersistent)
        assertEquals(TabMeta("work", position = 5), out.tabMeta["orphan"])
    }
}

class SidebarEditTest {
    private val base = Sidebar(
        spaces = listOf(Space("a", "A"), Space("b", "B", containerTabId = 2)),
        activeSpaceId = "a",
    ).onTabsChanged(emptySet(), listOf("t1", "t2", "t3"))

    @Test fun `folder child is a pin of the folder's space and keeps its first home url`() {
        val s = base.newFolder("F", spaceId = "b", id = "f")
            .pin("t1", "https://first")
            .moveToFolder("t1", "f", "https://later")
        val m = s.tabMeta.getValue("t1")
        assertEquals("b", m.spaceId)
        assertEquals("f", m.folderId)
        assertTrue(m.pinned)
        assertEquals("https://first", m.homeUrl)
    }

    @Test fun `view groups pins, folders and regular tabs, essentials follow container`() {
        val s = base.newFolder("F", "a", id = "f")      // pinned position 0
            .pin("t1", "u")                              // pinned position 1
            .moveToFolder("t2", "f", "u")
            .makeEssential("t3", "u")
        val v = s.viewFor(s.spaces[0], liveTabs = mapOf("t1" to null, "t2" to null, "t3" to null))
        assertEquals(listOf("t3"), v.essentials)
        assertEquals(listOf(PinnedEntry.FolderEntry(s.folders[0], listOf("t2")), PinnedEntry.Pin("t1", 1)), v.pinned)
        assertTrue(v.regular.isEmpty())
        // space b uses a container, so the no-container essential is not shown there
        assertTrue(s.viewFor(s.spaces[1], mapOf("t3" to null)).essentials.isEmpty())
    }

    @Test fun `deleting a space closes its tabs and never deletes the last space`() {
        val (s, close) = base.moveToSpace("t1", "b").deleteSpace("b")
        assertEquals(listOf("t1"), close)
        assertEquals(listOf("a"), s.spaces.map { it.uuid })
        assertEquals(emptyList<String>(), s.deleteSpace("a").second)
    }
}

class InactiveTabsTest {
    @Test fun `only old, unselected, regular tabs are closed`() {
        val s = Sidebar(spaces = listOf(Space("a", "A")), activeSpaceId = "a")
            .onTabsChanged(emptySet(), listOf("old", "fresh", "pin", "selected"))
            .pin("pin", "u")
        val day = 86_400_000L
        val now = 10 * day
        val lastUsed = mapOf("old" to 0L, "fresh" to now - day, "pin" to 0L, "selected" to 0L)
        assertEquals(listOf("old"), s.inactiveTabs(lastUsed, selectedId = "selected", now = now, maxAgeMs = 3 * day))
    }
}

class ContainerTest {
    @Test fun `tabs whose container differs from their space are flagged, essentials are not`() {
        val s = Sidebar(
            spaces = listOf(Space("plain", "P"), Space("iso", "I", containerTabId = 7)),
            activeSpaceId = "plain",
        ).onTabsChanged(emptySet(), listOf("ok", "moved", "ess", "isoOk"))
            .moveToSpace("moved", "iso")
            .moveToSpace("isoOk", "iso")
            .makeEssential("ess", "u")
        val live = mapOf("ok" to null, "moved" to null, "ess" to "zen-container-99", "isoOk" to "zen-container-7")
        assertEquals(listOf("moved"), s.tabsOutsideContainer(live))
    }
}

class ReorderTest {
    @Test fun `reorder interleaves pins and folders and leaves other sections alone`() {
        val space = Space("s", "S")
        val s = Sidebar(spaces = listOf(space), activeSpaceId = "s")
            .onTabsChanged(emptySet(), listOf("p1", "p2", "r1", "r2"))
            .pin("p1", "u").pin("p2", "u")
            .newFolder("F", "s", id = "f")
            .reorder(listOf("f", "p2", "p1"))
            .reorder(listOf("r2", "r1"))
        val live = mapOf("p1" to null, "p2" to null, "r1" to null, "r2" to null)
        val view = s.viewFor(space, live)
        assertEquals(listOf("f", "p2", "p1"), view.pinned.map { it.key })
        assertEquals(listOf("r2", "r1"), view.regular)
    }
}

class IsolatedTabTest {
    private val iso = newIsolatedContext()
    private val base = Sidebar(
        spaces = listOf(Space("plain", "P"), Space("boxed", "B", containerTabId = 7)),
        activeSpaceId = "plain",
    )

    @Test fun `isolated tabs keep their own container in any space`() {
        val s = base.onTabsChanged(emptySet(), listOf("i", "n"), mapOf("i" to iso, "n" to null))
            .moveToSpace("i", "boxed")
        assertEquals(emptyList<String>(), s.tabsOutsideContainer(mapOf("i" to iso, "n" to null)))
        assertEquals(listOf("i"), s.tabsOutsideContainer(mapOf("i" to null, "n" to null)))
    }

    @Test fun `isolated tabs are not auto-closed or made essential`() {
        val s = base.onTabsChanged(emptySet(), listOf("i", "n"), mapOf("i" to iso))
        assertEquals(listOf("n"), s.inactiveTabs(mapOf("i" to 0L, "n" to 0L), null, now = 100, maxAgeMs = 10))
        assertEquals(s, s.makeEssential("i", "u"))
    }

    @Test fun `data is unused only when no open or undoable tab shares it`() {
        val s = base.onTabsChanged(emptySet(), listOf("a", "b"), mapOf("a" to iso, "b" to iso))
        assertEquals(setOf(iso), s.isolatedContexts)
        val oneClosed = s.onTabsChanged(setOf("a"), emptyList())
        assertEquals(emptySet<String>(), oneClosed.unusedIsolatedContexts(listOf(iso, null)))
        val bothClosed = oneClosed.onTabsChanged(setOf("b"), emptyList())
        assertEquals(setOf(iso), bothClosed.unusedIsolatedContexts(listOf(null, "zen-container-7")))
    }

    @Test fun `a lost isolated pin is recreated isolated, not with the space's cookies`() {
        val s = base.onTabsChanged(emptySet(), listOf("i"), mapOf("i" to iso)).pin("i", "https://x")
        assertEquals(listOf(TabToCreate("i", "https://x", iso)), s.reconcile(emptyList()).second)
    }

    @Test fun `startup picks up isolated tabs missing from the sidebar file`() {
        val (s, _) = base.reconcile(listOf("i"), mapOf("i" to iso))
        assertEquals(iso, s.tabMeta.getValue("i").isolatedContextId)
        assertEquals(setOf(iso), s.isolatedContexts)
    }

    @Test fun `only tab containers count as isolated`() {
        assertEquals(true, isIsolatedContext(iso))
        assertEquals(false, isIsolatedContext("zen-container-7"))
        assertEquals(false, isIsolatedContext(null))
    }
}
