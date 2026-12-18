package org.schabi.newpipe.slop

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ed25519Test {
    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    // RFC 8032 section 7.1, TEST 1 (empty message)
    private val pub = hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a")
    private val sigEmpty = hex(
        "e5564300c360ac729086e2cc806e828a84877f1eb8e5d974d873e06522490155" +
            "5fb8821590a33bacc61e39701cf9b46bd25bf5f0595bbe24655141438e7a100b"
    )

    // same key, signed with Node's crypto.sign (as tools/sign-rules.js does)
    private val msg = "slop rules test message".toByteArray()
    private val sigMsg = hex(
        "3bba4b61a6f35e990187de96ac73dd492118d5b4196bf6a616649660ba31d0ee" +
            "d53a04d0a2696fea3d85c373dae8d53bdfd2ffa31c7059b19bcf68cd0247e402"
    )

    @Test
    fun `rfc 8032 test vector verifies`() {
        assertTrue(Ed25519.verify(pub, ByteArray(0), sigEmpty))
    }

    @Test
    fun `node signature verifies`() {
        assertTrue(Ed25519.verify(pub, msg, sigMsg))
    }

    @Test
    fun `tampered message or signature is rejected`() {
        assertFalse(Ed25519.verify(pub, "slop rules test messagf".toByteArray(), sigMsg))
        val bad = sigMsg.copyOf().also { it[10] = (it[10].toInt() xor 1).toByte() }
        assertFalse(Ed25519.verify(pub, msg, bad))
        assertFalse(Ed25519.verify(pub, msg, sigEmpty))
    }

    @Test
    fun `wrong sizes are rejected`() {
        assertFalse(Ed25519.verify(pub.copyOf(31), msg, sigMsg))
        assertFalse(Ed25519.verify(pub, msg, sigMsg.copyOf(63)))
    }
}
