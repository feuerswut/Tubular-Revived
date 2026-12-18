package org.schabi.newpipe.slop

import android.util.Log
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.regex.Pattern
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/** Compiled form of a [SlopRuleSet]. Thread-safe and immutable. */
class SlopEngine(val ruleSet: SlopRuleSet) {

    private class CompiledRule(val id: String, val weight: Double, val conditions: List<(Fields) -> Boolean>)

    /** Lazily resolved view of a subject's fields for one evaluation. */
    private inner class Fields(val s: FilterSubject) {
        val channel: SlopRuleSet.ChannelData? = s.channelUrl?.let { ruleSet.channels[it] }

        fun string(name: String): String? = when (name) {
            "title" -> s.title
            "description" -> s.description
            "text" -> listOfNotNull(s.title, s.description).joinToString("\n")
            "channelName" -> s.channelName
            "channelUrl" -> s.channelUrl
            "url" -> s.url
            "surface" -> s.surface.wireName
            "category" -> s.category ?: channel?.category
            "aiLabel" -> s.aiLabel.name
            else -> null
        }

        fun number(name: String): Double? = when (name) {
            "durationSeconds" -> s.durationSeconds?.toDouble()

            "viewCount" -> s.viewCount?.toDouble()

            "uploadAgeDays" -> s.uploadAgeDays?.toDouble()

            "uploadsPerWeek" -> s.uploadsPerWeek ?: channel?.uploadsPerWeek

            "channelAgeDays" -> channel?.createdAt?.let { created ->
                runCatching {
                    ChronoUnit.DAYS.between(
                        LocalDate.parse(created.take(10)),
                        LocalDate.now(ZoneOffset.UTC)
                    ).toDouble()
                }.getOrNull()
            }

            else -> null
        }

        fun bool(name: String): Boolean? = when (name) {
            "isShort" -> s.isShort
            "channelVerified" -> s.channelVerified
            else -> null
        }
    }

    private val rules: List<CompiledRule> = ruleSet.rules.filter { it.enabled }.mapNotNull { rule ->
        try {
            CompiledRule(rule.id, rule.weight, rule.conditions.map { compile(it) })
        } catch (e: Exception) {
            Log.w(TAG, "Skipping slop rule ${rule.id}: ${e.message}")
            null
        }
    }

    private fun compile(c: SlopRuleSet.Condition): (Fields) -> Boolean {
        val field = c.field
        return when (c.op) {
            "regex" -> {
                val raw = (c.value as JsonPrimitive).content
                require(raw.length <= SlopRuleSet.MAX_PATTERN) { "pattern too long" }
                val p = Pattern.compile(raw, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE)
                ({ f -> f.string(field)?.let { p.matcher(it).find() } == true })
            }

            "contains" -> {
                val needle = (c.value as JsonPrimitive).content.lowercase(Locale.ROOT)
                ({ f -> f.string(field)?.lowercase(Locale.ROOT)?.contains(needle) == true })
            }

            "lt", "gt" -> {
                val limit = (c.value as JsonPrimitive).doubleOrNull ?: error("not a number")
                val lt = c.op == "lt"
                ({ f -> f.number(field)?.let { if (lt) it < limit else it > limit } == true })
            }

            "eq" -> {
                val v = c.value as JsonPrimitive
                ({ f -> matchesValue(f, field, v) })
            }

            "in" -> {
                val values = (c.value as JsonArray).map { it as JsonPrimitive }
                ({ f -> values.any { matchesValue(f, field, it) } })
            }

            else -> error("unknown op ${c.op}")
        }
    }

    private fun matchesValue(f: Fields, field: String, v: JsonPrimitive): Boolean {
        f.bool(field)?.let { return v.booleanOrNull == it }
        f.number(field)?.let { return v.doubleOrNull == it }
        return f.string(field)?.equals(v.content, ignoreCase = true) == true
    }

    /**
     * @param strength multiplier for the thresholds (higher = more lenient)
     * @param allowHide false caps the action at [FilterAction.BADGE]
     */
    fun evaluate(subject: FilterSubject, strength: Double, allowHide: Boolean): FilterVerdict {
        val fields = Fields(subject)
        var score = 0.0
        val matched = ArrayList<String>(2)
        for (rule in rules) {
            if (rule.conditions.all { it(fields) }) {
                score += rule.weight
                matched.add(rule.id)
            }
        }
        val action = when {
            allowHide && score >= ruleSet.thresholds.hide * strength -> FilterAction.HIDE
            score >= ruleSet.thresholds.badge * strength -> FilterAction.BADGE
            else -> FilterAction.NONE
        }
        return FilterVerdict(action, score, matched)
    }

    companion object {
        private const val TAG = "SlopEngine"
    }
}
