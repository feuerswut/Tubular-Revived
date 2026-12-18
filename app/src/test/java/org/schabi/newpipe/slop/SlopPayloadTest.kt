package org.schabi.newpipe.slop

import java.io.File
import kotlinx.serialization.json.Json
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

    private val subject = FilterSubject(
        serviceId = 0, url = "https://www.youtube.com/watch?v=a", isChannel = false, title = "t",
        channelName = "c", channelUrl = "https://www.youtube.com/channel/UCx", description = "not sent in lists",
        durationSeconds = 61, viewCount = null, uploadAgeDays = 3, uploadDate = "2026-12-15", isShort = true,
        channelVerified = null, aiLabel = AiContentLabel.NOT_LABELED, category = null, uploadsPerWeek = 4.0,
        surface = FilterSurface.RELATED
    )

    @Test
    fun `list batch contains only declared fields`() {
        val batch = IngestBatch(
            installToken = "0f8c9a52-3b1e-4c2d-9a7b-1234567890ab",
            app = AppInfo("Tubular-Revived", "0.29.4"),
            ruleSetVersion = 1,
            sentAtHour = "2026-12-18T15:00:00Z",
            events = listOf(
                IngestEvent(
                    type = "list",
                    surface = "related",
                    contextUrl = "https://www.youtube.com/watch?v=src",
                    items = listOf(IngestListItem(0, IngestVideo.of(subject), 1.0, listOf("r")))
                )
            )
        )
        val text = json.encodeToString(IngestBatch.serializer(), batch)
        // written for the server-side validator check (node lib/ingest-check.js)
        File("build/slop-sample-batch.json").apply { parentFile?.mkdirs() }.writeText(text)

        val video = json.parseToJsonElement(text).jsonObject["events"]!!
            .let { (it as kotlinx.serialization.json.JsonArray)[0].jsonObject["items"]!! }
            .let { (it as kotlinx.serialization.json.JsonArray)[0].jsonObject["video"] as JsonObject }
        assertEquals(
            setOf(
                "serviceId", "url", "isChannel", "title", "channelName", "channelUrl", "durationSeconds",
                "uploadDate", "isShort", "aiLabel"
            ),
            video.keys
        )
        assertFalse(text.contains("not sent in lists"))
        assertFalse(text.contains("uploadsPerWeek"))
    }
}
