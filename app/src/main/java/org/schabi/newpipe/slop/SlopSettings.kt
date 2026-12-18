package org.schabi.newpipe.slop

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import java.util.UUID

/** Preference keys (also used literally in res/xml/slop_settings.xml) and accessors. */
object SlopSettings {
    // filter (all off by default)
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

    // server
    const val SERVER_URL = "slop_server_url"
    const val ALLOW_HTTP = "slop_allow_http"

    // contribution (opt-in)
    const val UPLOAD_ENABLED = "slop_upload_enabled"
    const val UPLOAD_CONSENT_VERSION = "slop_upload_consent_version"
    const val UPLOAD_KEY = "slop_upload_key"
    const val UPLOAD_RELATED = "slop_upload_related"
    const val UPLOAD_SEARCH = "slop_upload_search"
    const val UPLOAD_LIST = "slop_upload_list"
    const val UPLOAD_PAGE = "slop_upload_page"
    const val INSTALL_TOKEN = "slop_install_token"
    const val PRIVACY = "slop_privacy_statement"
    const val RESET_TOKEN = "slop_reset_token"
    const val DELETE_DATA = "slop_delete_data"

    @JvmStatic
    fun prefs(context: Context): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(context)

    @JvmStatic
    fun filterEnabled(context: Context): Boolean = prefs(context).getBoolean(FILTER_ENABLED, false)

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

    /** Base URL without trailing slash, or null if unset or not allowed (http without opt-in). */
    @JvmStatic
    fun serverUrl(context: Context): String? {
        val raw = prefs(context).getString(SERVER_URL, null)?.trim()?.trimEnd('/')
        if (raw.isNullOrEmpty()) {
            return null
        }
        return when {
            raw.startsWith("https://") -> raw
            raw.startsWith("http://") && prefs(context).getBoolean(ALLOW_HTTP, false) -> raw
            else -> null
        }
    }

    /** Random, resettable token; created lazily, only when something is about to be sent. */
    @JvmStatic
    fun installToken(context: Context): String {
        val p = prefs(context)
        p.getString(INSTALL_TOKEN, null)?.let { return it }
        val token = UUID.randomUUID().toString()
        p.edit { putString(INSTALL_TOKEN, token) }
        return token
    }

    @JvmStatic
    fun resetInstallToken(context: Context) {
        prefs(context).edit { remove(INSTALL_TOKEN) }
    }
}
