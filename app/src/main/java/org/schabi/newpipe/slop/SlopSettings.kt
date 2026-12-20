package org.schabi.newpipe.slop

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager

/** Preference keys (also used literally in res/xml/slop_settings.xml) and accessors. */
object SlopSettings {
    // filter (off by default; switching it on requires accepting the privacy notice)
    const val FILTER_ENABLED = "slop_filter_enabled"
    const val FILTER_ACTION = "slop_filter_action" // "badge" | "hide"
    const val FILTER_STRENGTH = "slop_filter_strength" // "relaxed" | "balanced" | "strong"
    const val USE_AI_LABEL = "slop_use_ai_label"
    const val SURFACE_FEED = "slop_surface_feed"
    const val SURFACE_SEARCH = "slop_surface_search"
    const val SURFACE_RELATED = "slop_surface_related"
    const val SURFACE_LIST = "slop_surface_list"

    // rules
    const val RULES_INFO = "slop_rules_info"
    const val RULES_AUTO_UPDATE = "slop_rules_auto_update"
    const val RULES_MAX_VERSION = "slop_rules_max_version"
    const val RULES_LAST_CHECK = "slop_rules_last_check"

    /** Rule-set versions applied so far (comma-separated, debug info sent with batches). */
    const val RULES_APPLIED = "slop_rules_applied"

    /** Rule-set load/update error codes not yet sent (comma-separated, fixed codes only). */
    const val RULES_ERRORS = "slop_rules_errors"

    // privacy notice
    const val NOTICE_VERSION = "slop_notice_accepted_version"
    const val PRIVACY = "slop_privacy_statement"

    /**
     * Keys of removed features (server URL, http switch, separate contribution opt-in with
     * per-surface switches, access key, install token). Old values are ignored; the install
     * token and the old consent are deleted at startup by [dropLegacyKeys].
     */
    private val LEGACY_KEYS = listOf(
        "slop_server_url", "slop_allow_http", "slop_upload_enabled", "slop_upload_consent_version",
        "slop_upload_key", "slop_upload_related", "slop_upload_search", "slop_upload_list",
        "slop_upload_page", "slop_install_token"
    )

    @JvmStatic
    fun prefs(context: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

    @JvmStatic
    fun dropLegacyKeys(context: Context) {
        val p = prefs(context)
        if (LEGACY_KEYS.any { p.contains(it) }) {
            p.edit { LEGACY_KEYS.forEach { remove(it) } }
        }
    }

    /** Effective state: switched on AND the current privacy notice accepted. */
    @JvmStatic
    fun filterEnabled(context: Context): Boolean = prefs(context).getBoolean(FILTER_ENABLED, false) && SlopConsent.isAccepted(context)

    @JvmStatic
    fun surfaceEnabled(context: Context, surface: FilterSurface): Boolean {
        val p = prefs(context)
        return when (surface) {
            FilterSurface.FEED -> p.getBoolean(SURFACE_FEED, true)
            FilterSurface.SEARCH -> p.getBoolean(SURFACE_SEARCH, true)
            FilterSurface.RELATED -> p.getBoolean(SURFACE_RELATED, true)
            FilterSurface.LIST -> p.getBoolean(SURFACE_LIST, true)
            FilterSurface.PAGE -> true
            FilterSurface.UNKNOWN -> false
        }
    }

    @JvmStatic
    fun allowHide(context: Context): Boolean = prefs(context).getString(FILTER_ACTION, "badge") == "hide"

    @JvmStatic
    fun strength(context: Context): Double = when (prefs(context).getString(FILTER_STRENGTH, "balanced")) {
        "relaxed" -> 1.5
        "strong" -> 0.75
        else -> 1.0
    }

    @JvmStatic
    fun useAiLabel(context: Context): Boolean = prefs(context).getBoolean(USE_AI_LABEL, true)
}
