package dev.brain.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ShareTest {
    @Test fun aLoneLinkBecomesTheUrl() {
        val s = ShareParse.fromText("Look", "  https://x.y/z ")
        assertEquals("https://x.y/z", s.url)
        assertEquals("", s.text)
        assertEquals("Look", s.title)
    }

    @Test fun textWithALinkStaysText() {
        val s = ShareParse.fromText(null, "read this https://x.y/z")
        assertEquals("", s.url)
        assertEquals("read this https://x.y/z", s.text)
        assertEquals("", s.title)
    }

    @Test fun awkwardTextSurvivesJson() {
        val text = "\"quotes\" \\ \n </script> 😀  "
        val j = JSONObject(ShareBundle("t", text, "", emptyList()).toJson())
        assertEquals(text, j.getString("text"))
        assertEquals(0, j.getJSONArray("files").length())
        assertFalse(j.has("more"))
    }

    @Test fun hugeTextIsCut() {
        val j = JSONObject(ShareBundle("", "x".repeat(5_000_000), "", emptyList()).toJson())
        assertEquals(100_000, j.getString("text").length)
    }

    @Test fun atMostTenFiles() {
        val files = (1..12).map { SharedFile("p$it.jpg", "data:image/jpeg;base64,AA==") }
        val j = JSONObject(ShareBundle("", "", "", files).toJson())
        assertEquals(10, j.getJSONArray("files").length())
        assertEquals("p1.jpg", j.getJSONArray("files").getJSONObject(0).getString("name"))
        assertEquals(2, j.getInt("more"))
    }
}
