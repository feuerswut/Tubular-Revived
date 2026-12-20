package org.schabi.newpipe.slop

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

/**
 * Versioned, data-driven slop rule set. Schema: the private repo feuerswut/hfs-tubular-antislop/schema/rules.schema.json.
 * Nothing about what counts as slop is hard-coded in the app; the bundled default lives in
 * assets/slop/rules-default.json and newer signed versions can replace it.
 */
@Serializable
data class SlopRuleSet(
    val schemaVersion: Int,
    val version: Long,
    val issuedAt: String,
    val comment: String? = null,
    val thresholds: Thresholds,
    val rules: List<Rule>,
    val channels: Map<String, ChannelData> = emptyMap()
) {
    @Serializable
    data class Thresholds(val badge: Double, val hide: Double)

    @Serializable
    data class Rule(
        val id: String,
        val category: String = "other",
        val weight: Double,
        val description: String? = null,
        val enabled: Boolean = true,
        val conditions: List<Condition>
    )

    @Serializable
    data class Condition(val field: String, val op: String, val value: JsonElement)

    /** Server-derived channel facts (from ingested data), keyed by channel URL. */
    @Serializable
    data class ChannelData(
        val createdAt: String? = null,
        val uploadsPerWeek: Double? = null,
        val category: String? = null
    )

    companion object {
        const val SUPPORTED_SCHEMA = 1
        const val MAX_RULES = 500
        const val MAX_CHANNELS = 20000
        const val MAX_PATTERN = 300
        const val MAX_BYTES = 1024 * 1024

        private val json = Json { ignoreUnknownKeys = true }

        /** Parses and checks limits; throws [IllegalArgumentException] on invalid input. */
        @JvmStatic
        fun parse(bytes: ByteArray): SlopRuleSet {
            require(bytes.size <= MAX_BYTES) { "rule set too large" }
            val set = json.decodeFromString(serializer(), String(bytes, Charsets.UTF_8))
            require(set.schemaVersion == SUPPORTED_SCHEMA) { "unsupported schema ${set.schemaVersion}" }
            require(set.version >= 1) { "invalid version" }
            require(set.rules.size <= MAX_RULES) { "too many rules" }
            require(set.channels.size <= MAX_CHANNELS) { "too many channels" }
            require(set.thresholds.badge > 0 && set.thresholds.hide >= set.thresholds.badge) {
                "invalid thresholds"
            }
            return set
        }
    }
}
