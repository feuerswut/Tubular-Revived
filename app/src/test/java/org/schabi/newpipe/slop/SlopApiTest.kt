package org.schabi.newpipe.slop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SlopApiTest {
    @Test
    fun `placeholder and plain http give no server`() {
        assertNull(SlopApi.check("https://slop.invalid/~/plugins/tubular-antislop/"))
        assertNull(SlopApi.check("http://example.org/~/plugins/tubular-antislop/"))
        assertNull(SlopApi.check(""))
        assertNull(SlopApi.check("not a url"))
    }

    @Test
    fun `real https base gets a trailing slash and the v1 paths`() {
        val base = SlopApi.check(" https://example.org/~/plugins/tubular-antislop ")
        assertEquals("https://example.org/~/plugins/tubular-antislop/", base)
        assertEquals("https://example.org/~/plugins/tubular-antislop/v1/ingest", base + SlopApi.INGEST_PATH)
        assertEquals("https://example.org/~/plugins/tubular-antislop/v1/rules", base + SlopApi.RULES_PATH)
    }
}
