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

    @Test fun homeAndTailscaleNumbersUseHttp() {
        assertEquals("http://192.168.0.10:8765/", Address.normalize("192.168.0.10:8765"))
        assertEquals("http://192.168.0.10:8765/", Address.normalize(" 192.168.0.10/ "))
        assertEquals("http://100.101.102.103:8765/", Address.normalize("100.101.102.103"))
        assertEquals("http://10.1.2.3:9000/", Address.normalize("10.1.2.3:9000/#chat"))
        assertEquals("http://172.20.0.4:8765/", Address.normalize("172.20.0.4"))
        assertEquals("https://192.168.0.10/", Address.normalize("https://192.168.0.10"))     // said so: kept
        assertEquals("https://203.0.113.9/", Address.normalize("203.0.113.9"))
        assertEquals("https://100.1.2.3/", Address.normalize("100.1.2.3"))
        assertEquals("https://172.32.0.1/", Address.normalize("172.32.0.1"))
        assertEquals("https://10.1.2.3.example.net/", Address.normalize("10.1.2.3.example.net"))
    }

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
