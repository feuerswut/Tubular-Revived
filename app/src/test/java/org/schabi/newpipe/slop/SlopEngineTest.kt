package org.schabi.newpipe.slop

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.AiContentLabel

class SlopEngineTest {
    private val engine = SlopEngine(
        SlopRuleSet.parse(File("src/main/assets/slop/rules-default.json").readBytes())
    )

    private fun subject(
        title: String,
        channel: String = "Some Channel",
        description: String? = null,
        label: AiContentLabel = AiContentLabel.UNKNOWN,
        perWeek: Double? = null,
        verified: Boolean? = false
    ) = FilterSubject(
        serviceId = 0, url = "https://www.youtube.com/watch?v=x", isChannel = false, title = title,
        channelName = channel, channelUrl = "https://www.youtube.com/channel/UCx", description = description,
        durationSeconds = 60, viewCount = 10, uploadAgeDays = 1, uploadDate = "2026-12-17", isShort = false,
        channelVerified = verified, aiLabel = label, category = null, uploadsPerWeek = perWeek,
        surface = FilterSurface.SEARCH
    )

    private fun action(s: FilterSubject, hide: Boolean = true) = engine.evaluate(s, 1.0, hide).action

    @Test
    fun `ordinary video is not flagged`() {
        assertEquals(FilterAction.NONE, action(subject("My trip to the Alps, day 3")))
    }

    @Test
    fun `platform AI label alone hides`() {
        assertEquals(FilterAction.HIDE, action(subject("Cute cat", label = AiContentLabel.ALTERED_OR_SYNTHETIC)))
    }

    @Test
    fun `explicit ai generated title is badged and hidden with hashtags`() {
        assertEquals(FilterAction.BADGE, action(subject("AI generated movie trailer")))
        assertEquals(FilterAction.HIDE, action(subject("AI-generated movie trailer #aivideo")))
    }

    @Test
    fun `badge only setting never hides`() {
        assertEquals(
            FilterAction.BADGE,
            action(subject("Cute cat", label = AiContentLabel.ALTERED_OR_SYNTHETIC), hide = false)
        )
    }

    @Test
    fun `exceptions reduce the score`() {
        val v = engine.evaluate(subject("How to spot AI generated videos: tutorial"), 1.0, true)
        assertTrue(v.matchedRules.contains("except-explainer-or-news"))
        assertEquals(FilterAction.NONE, v.action)
    }

    @Test
    fun `cadence uses locally known uploads per week`() {
        val v = engine.evaluate(subject("Daily clip", perWeek = 30.0), 1.0, true)
        assertTrue(v.matchedRules.contains("very-high-cadence"))
    }

    @Test
    fun `unknown signals never match`() {
        val v = engine.evaluate(subject("Daily clip"), 1.0, true)
        assertTrue(v.matchedRules.none { it.contains("cadence") || it == "young-channel" })
    }
}
