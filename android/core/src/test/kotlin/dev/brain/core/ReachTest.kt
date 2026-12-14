package dev.brain.core

import org.junit.Assert.assertTrue
import org.junit.Test

class ReachTest {
    @Test fun nameLookupOnTailnetPointsAtPrivateDns() {
        val t = Reach.explain(Reach.HOST_LOOKUP, "net::ERR_NAME_NOT_RESOLVED", "https://codex.example.ts.net:8443/")
        assertTrue(t, "Private DNS" in t && "Split tunneling" in t && "ERR_NAME_NOT_RESOLVED" in t)
    }

    @Test fun missingPortOnTailnet() {
        val t = Reach.explain(Reach.CONNECT, "net::ERR_CONNECTION_REFUSED", "https://codex.example.ts.net/")
        assertTrue(t, ":8443" in t && "Change address" in t)
    }

    @Test fun refusedWithPort() {
        val t = Reach.explain(Reach.CONNECT, "net::ERR_CONNECTION_REFUSED", "https://codex.example.ts.net:8443/")
        assertTrue(t, "codex.example.ts.net:8443 was found" in t)
    }

    @Test fun certificate() =
        assertTrue(Reach.explain(Reach.SSL, "", "https://a.b/").contains("certificate"))

    @Test fun showsTheAddressAlways() =
        assertTrue(Reach.explain(-1, "", "https://a.b:1/").contains("Address: https://a.b:1/"))
}
