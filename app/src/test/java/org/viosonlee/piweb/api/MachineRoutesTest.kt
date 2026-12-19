package org.viosonlee.piweb.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class MachineRoutesTest {
    @Test
    fun projectSessionAndWorkspaceRoutesStayOnSelectedMachine() {
        val machine = "remote/north #1"
        assertEquals("api/machines/remote%2Fnorth%20%231/projects", "${machineApiPath(machine)}/projects")
        assertEquals(
            "api/machines/remote%2Fnorth%20%231/sessions/session%2B1/events",
            "${machineSessionPath(machine, "session+1")}/events",
        )
        assertEquals(
            "api/machines/remote%2Fnorth%20%231/projects/proj/workspaces/work%20tree/file",
            "${machineWorkspacePath(machine, "proj", "work tree")}/file",
        )
    }

    @Test
    fun terminalUsesSeparateLocalAndRemoteProxyPaths() {
        val local = "api/paired-plugin-backends/pi-web.terminal/projects/proj/workspaces/work"
        assertEquals(local, machineTerminalPath(LOCAL_MACHINE_ID, "pi-web.terminal", "proj", "work"))
        assertEquals(
            "api/machines/remote${local.removePrefix("api")}",
            machineTerminalPath("remote", "pi-web.terminal", "proj", "work"),
        )
    }

    @Test
    fun selectingRemoteKeepsSameGatewayAndCookie() {
        val gateway = PiWebClient(ServerProfile("gateway", "https://gateway.example", "pi_auth=test"))
        val remote = gateway.forMachine("remote")
        assertEquals(LOCAL_MACHINE_ID, gateway.defaultMachineId)
        assertEquals("remote", remote.defaultMachineId)
        assertSame(remote, remote.forMachine("remote"))
        assertEquals(gateway.cookieHeader(), remote.cookieHeader())
        assertEquals("wss://gateway.example/api/machines/remote/events", remote.wsUrl("api/machines/remote/events"))
    }
}
