package dev.brain.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressTest {
    @Test fun addsHttpsAndKeepsPort() =
        assertEquals("https://codex.example.ts.net:8443/", Address.normalize("codex.example.ts.net:8443"))

    @Test fun stripsPathQueryAndSpaces() =
        assertEquals("https://a.b:8443/", Address.normalize(" https://a.b:8443/notes?x=1#y "))

    @Test fun keepsHttp() = assertEquals("http://192.0.2.1:8080/", Address.normalize("http://192.0.2.1:8080"))

    @Test fun rejectsBadInput() {
        assertNull(Address.normalize("ftp://a.b"))
        assertNull(Address.normalize(""))
        assertNull(Address.normalize("   "))
        assertNull(Address.normalize("not a host"))
        assertNull(Address.normalize("https://"))
    }

    @Test fun sameOrigin() {
        assertTrue(Address.sameOrigin("https://a.b:8443/", "https://a.b:8443/api/x"))
        assertTrue(Address.sameOrigin("https://a.b:8443/", "https://A.B:8443/#chat"))
        assertFalse(Address.sameOrigin("https://a.b:8443/", "https://a.b/"))
        assertFalse(Address.sameOrigin("https://a.b:8443/", "http://a.b:8443/"))
        assertFalse(Address.sameOrigin("https://a.b:8443/", "https://evil.com/"))
        assertFalse(Address.sameOrigin("https://a.b:8443/", "javascript:alert(1)"))
    }

    @Test fun scannedLoginCodes() {
        assertEquals("https://b.example:8443/" to "https://b.example:8443/#login=ABCD-2345", Address.login("https://b.example:8443/#login=ABCD-2345"))
        assertEquals("http://b.example:8765/", Address.login(" http://b.example:8765/#login=ABCD2345 ")?.first)
        for (other in listOf("https://b.example/", "WIFI:S:home;T:WPA;P:x;;", "javascript:alert(1)#login=ABCD-2345", "#login=ABCD-2345", "https://b.example/#login=AB')"))
            assertNull(other, Address.login(other))
    }
}
