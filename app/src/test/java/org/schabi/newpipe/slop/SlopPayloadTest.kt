package org.schabi.newpipe.slop

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.schabi.newpipe.extractor.stream.AiContentLabel

class SlopPayloadTest {
    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }

    private fun subject(url: String, label: AiContentLabel = AiContentLabel.NOT_LABELED) = FilterSubject(
        serviceId = 0, url = url, isChannel = false, title = "t",
        channelName = "c", channelUrl = "https://www.youtube.com/channel/UCx", description = "not sent",
        durationSeconds = 61, viewCount = null, uploadAgeDays = 3, uploadDate = "2026-12-15", isShort = true,
        channelVerified = null, aiLabel = label, category = null, uploadsPerWeek = 4.0,
        surface = FilterSurface.RELATED
    )

    private fun batch(n: Int) = IngestBatch(
        app = AppInfo("Tubular-Revived", "0.29.4"),
        ruleSet = RuleSetInfo(active = 2, source = "bundled", applied = listOf(1, 2), errors = listOf("http_404")),
        items = (0 until n).map {
            IngestItem("related", IngestVideo.of(subject("https://www.youtube.com/watch?v=v$it")), 1.0, listOf("r"), 2)
        }
    )

    @Test
    fun `batch contains only declared fields and no identifiers`() {
        val text = json.encodeToString(IngestBatch.serializer(), batch(SlopBatcher.MIN_BATCH))
        // written for the server-side validator test (the private repo feuerswut/hfs-tubular-antislop/test)
        File("build/slop-sample-batch.json").apply { parentFile?.mkdirs() }.writeText(text)

        val root = json.parseToJsonElement(text).jsonObject
        assertEquals(setOf("schemaVersion", "app", "ruleSet", "items"), root.keys)
        assertEquals(setOf("active", "source", "applied", "errors"), (root["ruleSet"] as JsonObject).keys)
        val item = (root["items"] as JsonArray)[0].jsonObject
        assertEquals(setOf("surface", "video", "slopScore", "matchedRules", "ruleSetVersion"), item.keys)
        assertEquals(
            setOf(
                "serviceId", "url", "isChannel", "title", "channelName", "channelUrl", "durationSeconds",
                "uploadDate", "isShort", "aiLabel"
            ),
            (item["video"] as JsonObject).keys
        )
        for (forbidden in listOf("installToken", "token", "sentAt", "contextUrl", "position", "description", "uploadsPerWeek")) {
            assertFalse(forbidden, text.contains(forbidden))
        }
        assertFalse(text.contains("not sent"))
    }

    @Test
    fun `NOT_LABELED is sent as UNKNOWN, ALTERED_OR_SYNTHETIC as is`() {
        assertEquals("UNKNOWN", IngestVideo.of(subject("u", AiContentLabel.NOT_LABELED)).aiLabel)
        assertEquals("UNKNOWN", IngestVideo.of(subject("u", AiContentLabel.UNKNOWN)).aiLabel)
        assertEquals("ALTERED_OR_SYNTHETIC", IngestVideo.of(subject("u", AiContentLabel.ALTERED_OR_SYNTHETIC)).aiLabel)
    }
}
