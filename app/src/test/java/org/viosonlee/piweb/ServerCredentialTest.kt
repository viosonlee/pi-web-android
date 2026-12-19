package org.viosonlee.piweb

import org.junit.Assert.*
import org.junit.Test

class ServerCredentialTest {
    @Test fun decryptFailureCannotConnectAndKeepsOriginalValue() {
        val value = "enc:broken"
        val credential = ServerCredential.load(value) { error("unreadable") }
        assertFalse(credential.canConnect)
        assertEquals("", credential.cookie)
        assertEquals(value, credential.storedValue { error("must not run") })
    }

    @Test fun emptyAndValidCredentialsHaveDifferentEligibility() {
        assertFalse(ServerCredential.entered(" ").canConnect)
        val credential = ServerCredential.load("enc:previous") { "authenticated" }
        assertTrue(credential.canConnect)
        assertEquals("authenticated", credential.cookie)
        assertEquals("re-encrypted", credential.storedValue { "re-encrypted" })
    }
}
