package org.schabi.newpipe.slop

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.schabi.newpipe.R

/**
 * Holds the active [SlopEngine]. Sources, in order of trust:
 *  1. bundled assets/slop/rules-default.json (part of the signed APK),
 *  2. a remote rule set, accepted only if its Ed25519 signature verifies against the pinned key
 *     (R.string.slop_rules_public_key) AND its version is greater than every version accepted
 *     before (rollback protection; the highest version is kept in a separate preference).
 *
 * Also keeps the small debug record that is sent with contribution batches: the rule-set
 * versions applied so far and fixed error codes of failed loads (see [RuleSetInfo]).
 */
object SlopRuleStore {
    private const val TAG = "SlopRuleStore"
    private const val ASSET = "slop/rules-default.json"
    private const val CACHE = "slop/rules.signed.json"
    private const val FORMAT = "slop-rules-signed/1"
    private const val AUTO_UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000
    private const val MAX_HISTORY = 10

    /** Failure with a fixed, non-identifying code (sent as debug info; never a raw message). */
    class RuleError(val code: String) : Exception(code)

    @Serializable
    data class Envelope(
        val format: String,
        val keyId: String? = null,
        val version: Long? = null,
        val payload: String,
        val signature: String
    )

    private val json = Json { ignoreUnknownKeys = true }

    /** Own client: no cookies, no cache, no redirects (could downgrade to http). */
    @JvmStatic
    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    @JvmStatic
    val executor = Executors.newSingleThreadExecutor()

    @Volatile
    private var engine: SlopEngine? = null

    /** Whether the active rule set came from a verified remote envelope. */
    @Volatile
    @JvmStatic
    var remoteActive: Boolean = false
        private set

    @JvmStatic
    fun engine(context: Context): SlopEngine {
        engine?.let { return it }
        synchronized(this) {
            engine?.let { return it }
            return load(context.applicationContext).also { engine = it }
        }
    }

    private fun load(context: Context): SlopEngine {
        val bundled = SlopRuleSet.parse(context.assets.open(ASSET).use { it.readBytes() })
        val maxVersion = SlopSettings.prefs(context).getLong(SlopSettings.RULES_MAX_VERSION, 0)
        val cached = try {
            val file = File(context.filesDir, CACHE)
            if (file.exists()) verify(context, file.readBytes()) else null
        } catch (e: Exception) {
            Log.w(TAG, "Ignoring cached rule set: ${e.message}")
            recordError(context, "cache_" + codeOf(e))
            null
        }
        // a cached set below the highest accepted version means the file was replaced: ignore it
        remoteActive = cached != null && cached.version > bundled.version && cached.version >= maxVersion
        if (cached != null && !remoteActive && cached.version < maxVersion) {
            recordError(context, "cache_rollback")
        }
        val active = if (remoteActive) cached!! else bundled
        recordApplied(context, active.version)
        return SlopEngine(active)
    }

    /** Verifies a signed envelope against the pinned key and returns the parsed payload. */
    @JvmStatic
    fun verify(context: Context, envelopeBytes: ByteArray): SlopRuleSet {
        if (envelopeBytes.size > SlopRuleSet.MAX_BYTES * 2) throw RuleError("too_large")
        val pinned = context.getString(R.string.slop_rules_public_key).trim()
        if (pinned.isEmpty()) throw RuleError("no_pinned_key")
        val env = try {
            json.decodeFromString(Envelope.serializer(), String(envelopeBytes, Charsets.UTF_8))
        } catch (e: Exception) {
            throw RuleError("bad_envelope")
        }
        if (env.format != FORMAT) throw RuleError("bad_format")
        val ok = try {
            val payload = Base64.decode(env.payload, Base64.DEFAULT)
            val signature = Base64.decode(env.signature, Base64.DEFAULT)
            val key = Base64.decode(pinned, Base64.DEFAULT)
            if (Ed25519.verify(key, payload, signature)) payload else null
        } catch (e: Exception) {
            null
        } ?: throw RuleError("bad_signature")
        // parse only after the signature has been verified
        return try {
            SlopRuleSet.parse(ok)
        } catch (e: Exception) {
            throw RuleError("invalid_rule_set")
        }
    }

    sealed class UpdateResult {
        data class Updated(val version: Long) : UpdateResult()
        data class UpToDate(val version: Long) : UpdateResult()
        data class Failed(val reason: String) : UpdateResult()
    }

    /** Blocking; call from a background thread. Sends a plain GET, nothing else. */
    @JvmStatic
    fun update(context: Context): UpdateResult {
        val app = context.applicationContext
        val base = SlopApi.baseUrl(app) ?: return UpdateResult.Failed("no server in this build")
        SlopSettings.prefs(app).edit { putLong(SlopSettings.RULES_LAST_CHECK, System.currentTimeMillis()) }
        return try {
            val request = Request.Builder().url(base + SlopApi.RULES_PATH).get().build()
            val bytes = http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw RuleError("http_${response.code}")
                }
                response.body.bytes()
            }
            val remote = verify(app, bytes)
            val current = engine(app).ruleSet.version
            val maxVersion = SlopSettings.prefs(app).getLong(SlopSettings.RULES_MAX_VERSION, 0)
            if (remote.version <= current || remote.version <= maxVersion) {
                return UpdateResult.UpToDate(current)
            }
            val file = File(app.filesDir, CACHE)
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            SlopSettings.prefs(app).edit { putLong(SlopSettings.RULES_MAX_VERSION, remote.version) }
            engine = SlopEngine(remote)
            remoteActive = true
            recordApplied(app, remote.version)
            UpdateResult.Updated(remote.version)
        } catch (e: Exception) {
            Log.w(TAG, "Rule update failed", e)
            val code = codeOf(e)
            recordError(app, code)
            UpdateResult.Failed(code)
        }
    }

    /** Called from the filter; at most once per day and only if the user enabled auto update. */
    @JvmStatic
    fun maybeAutoUpdate(context: Context) {
        val p = SlopSettings.prefs(context)
        if (!p.getBoolean(SlopSettings.RULES_AUTO_UPDATE, false)) {
            return
        }
        val last = p.getLong(SlopSettings.RULES_LAST_CHECK, 0)
        if (System.currentTimeMillis() - last < AUTO_UPDATE_INTERVAL_MS) {
            return
        }
        p.edit { putLong(SlopSettings.RULES_LAST_CHECK, System.currentTimeMillis()) }
        val app = context.applicationContext
        executor.execute { update(app) }
    }

    // ---- debug record sent with batches ----

    private fun codeOf(e: Exception): String = when (e) {
        is RuleError -> e.code
        is IOException -> "network"
        else -> "internal"
    }

    private fun readList(context: Context, key: String): List<String> = SlopSettings.prefs(context).getString(key, null)
        ?.split(',')?.filter { it.isNotEmpty() } ?: emptyList()

    private fun writeList(context: Context, key: String, values: List<String>) {
        SlopSettings.prefs(context).edit { putString(key, values.joinToString(",")) }
    }

    @Synchronized
    private fun recordApplied(context: Context, version: Long) {
        val versions = readList(context, SlopSettings.RULES_APPLIED).mapNotNull { it.toLongOrNull() }
        if (version !in versions) {
            writeList(context, SlopSettings.RULES_APPLIED, (versions + version).sorted().takeLast(MAX_HISTORY).map { it.toString() })
        }
    }

    @Synchronized
    private fun recordError(context: Context, code: String) {
        val errors = readList(context, SlopSettings.RULES_ERRORS)
        if (code !in errors) {
            writeList(context, SlopSettings.RULES_ERRORS, (errors + code).takeLast(MAX_HISTORY))
        }
    }

    /** Removes error codes once a batch carrying them was accepted by the server. */
    @Synchronized
    @JvmStatic
    fun errorsSent(context: Context, sent: List<String>) {
        writeList(context, SlopSettings.RULES_ERRORS, readList(context, SlopSettings.RULES_ERRORS) - sent.toSet())
    }

    @JvmStatic
    fun debugInfo(context: Context): RuleSetInfo {
        val active = engine(context).ruleSet.version
        return RuleSetInfo(
            active = active,
            source = if (remoteActive) "remote" else "bundled",
            applied = readList(context, SlopSettings.RULES_APPLIED).mapNotNull { it.toLongOrNull() },
            errors = readList(context, SlopSettings.RULES_ERRORS)
        )
    }
}
