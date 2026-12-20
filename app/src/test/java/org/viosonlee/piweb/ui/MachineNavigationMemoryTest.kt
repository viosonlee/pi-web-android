package org.viosonlee.piweb.ui

import java.util.UUID
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MachineNavigationMemoryTest {
    private val a = UUID.fromString("c617212c-dfa1-48ac-94d1-128265227c68")
    private val b = UUID.fromString("627d52a2-354d-4109-ae63-4896be5ec2b9")
    private fun blank() = checkNotNull(MachineNavigationMemory.empty(a))
    private fun target(machine: String, session: String = "same-session") =
        MachineNavigationSelection(machine, "same-project", "same-workspace", NavigationLanding.Chat, session)

    @Test fun exactMachinesAndProfilesRemainIndependentAcrossSavedState() {
        val one = target("local")
        val two = target("遠端")
        val remembered = blank().remember(a, one).remember(a, two)
        val loaded = checkNotNull(MachineNavigationMemory.decode(remembered.encode(), a))
        assertEquals(one, loaded.latest(a, "local"))
        assertEquals(two, loaded.latest(a, "遠端"))
        assertNull(loaded.latest(a, "其他"))
        assertNull(loaded.latest(b, "local"))
        assertNull(MachineNavigationMemory.decode(remembered.encode(), b))
    }

    @Test fun aliasesMalformedAndTemporarySessionsDoNotGainNavigationAuthority() {
        val old = target("local")
        val mem = blank().remember(a, old)
        assertSame(mem, mem.remember(b, target("local", "other-user")))
        assertSame(mem, mem.remember(a, target("local", "creating:new")))
        assertSame(mem, mem.remember(a, target("local", "..")))
        val encoded = JSONObject(mem.encode())
        encoded.getJSONArray("rows").getJSONObject(0).put("session", 1234)
        assertNull(MachineNavigationMemory.decode(encoded.toString(), a))
        assertEquals(old, mem.latest(a, "local"))
    }

    @Test fun storageIsBoundedAndAPreviouslyUsedMachineMovesToRecent() {
        var mem = blank()
        for (i in 0..11) mem = mem.remember(a, target("machine-$i"))
        mem = mem.remember(a, target("machine-0", "new"))
        mem = mem.remember(a, target("machine-12"))
        assertEquals("new", mem.latest(a, "machine-0")?.session)
        assertNull(mem.latest(a, "machine-1"))
        assertEquals(12, JSONObject(mem.encode()).getJSONArray("rows").length())
        assertNull(mem.forget(a, "machine-0").latest(a, "machine-0"))
        assertEquals("new", mem.forget(b, "machine-0").latest(a, "machine-0")?.session)
    }

    @Test fun terminalIdsBelongOnlyToAnExactTerminalSurface() {
        val terminal = MachineNavigationSelection("far", "p", "w", NavigationLanding.Terminal, terminal = "exact")
        val valid = blank().remember(a, terminal)
        assertEquals(terminal, MachineNavigationMemory.decode(valid.encode(), a)?.latest(a, "far"))
        assertSame(valid, valid.remember(a, terminal.copy(landing = NavigationLanding.Files)))
        assertSame(valid, valid.remember(a, terminal.copy(terminal = "..")))
        assertSame(valid, valid.remember(a, terminal.copy(session = "not-a-terminal-id")))
    }

    @Test fun verifiedFileHintsOnlyBelongToTheSavedFilesSurface() {
        val file = checkNotNull(rememberedFileLocation("目录", "目录/readme.md"))
        val selection = MachineNavigationSelection("far", "p", "w", NavigationLanding.Files, files = file)
        val saved = blank().remember(a, selection)
        assertEquals(selection, MachineNavigationMemory.decode(saved.encode(), a)?.latest(a, "far"))
        assertSame(saved, saved.remember(a, selection.copy(landing = NavigationLanding.Git)))
        assertSame(saved, saved.remember(a, selection.copy(files = RememberedFileLocation("dir", "elsewhere/f"))))
    }

    @Test fun gitDiffLocationRoundTripsOnlyOnItsOwnPanel() {
        val item = MachineNavigationSelection("far", "p", "w", NavigationLanding.Git,
            git = RememberedGitChange("docs/差分.md"))
        val memory = blank().remember(a, item)
        assertEquals(item, MachineNavigationMemory.decode(memory.encode(), a)?.latest(a, "far"))
        assertNull(MachineNavigationMemory.decode(memory.encode(), a)?.latest(a, "local"))
        assertSame(memory, memory.remember(a, item.copy(landing = NavigationLanding.Files)))
        assertSame(memory, memory.remember(a, item.copy(git = RememberedGitChange("../other"))))
    }
}
