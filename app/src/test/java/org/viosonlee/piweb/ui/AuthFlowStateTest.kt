package org.viosonlee.piweb.ui

import org.junit.Assert.*
import org.junit.Test

class AuthFlowStateTest {
    @Test fun cancelInvalidatesLateResponseAndPoll() {
        val requests = AuthFlowRequests()
        val poll = requireNotNull(requests.pollTicket())
        val respond = requests.begin(AuthFlowRequests.Operation.RESPOND)
        assertNull(requests.pollTicket())
        val cancel = requests.begin(AuthFlowRequests.Operation.CANCEL)
        assertFalse(requests.acceptsPoll(poll))
        assertTrue(requests.finish(cancel))
        assertFalse(requests.finish(respond))
        assertFalse(requests.acceptsPoll(poll))
        assertNotNull(requests.pollTicket())
    }

    @Test fun newFlowInvalidatesEarlierStartAndSelectResults() {
        val requests = AuthFlowRequests()
        val first = requests.begin(AuthFlowRequests.Operation.START)
        val second = requests.begin(AuthFlowRequests.Operation.START)
        assertFalse(requests.finish(first))
        assertTrue(requests.finish(second))
        val select = requests.begin(AuthFlowRequests.Operation.RESPOND)
        requests.invalidate()
        assertFalse(requests.finish(select))
    }

    @Test fun draftsAndFailedRestoreBelongToExactPrompt() {
        val p1 = AuthPromptIdentity("A", "request-1")
        val p2 = AuthPromptIdentity("A", "request-2")
        val p3 = AuthPromptIdentity("B", "request-1")
        val submitted = AuthPromptDraft().forPrompt(p1).edit(p1, "input from A")
        assertEquals("input from A", submitted.forPrompt(p1).text)
        assertEquals("", submitted.forPrompt(p2).restore(p1, submitted.text).text)
        assertEquals("", submitted.forPrompt(p3).restore(p1, submitted.text).text)
        assertEquals("", submitted.forPrompt(null).text)
        assertEquals("input from A", submitted.edit(p1, "").restore(p1, submitted.text).text)
        assertEquals("new", submitted.edit(p1, "new").restore(p1, submitted.text).text)
    }
}
