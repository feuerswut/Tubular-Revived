package org.schabi.newpipe.slop

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.io.File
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
 */
object SlopRuleStore {
    private const val TAG = "SlopRuleStore"
    private const val ASSET = "slop/rules-default.json"
    private const val CACHE = "slop/rules.signed.json"
    private const val FORMAT = "slop-rules-signed/1"
    private const val AUTO_UPDATE_INTERVAL_MS = 24L * 60 * 60 * 1000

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
            null
        }
        // a cached set below the highest accepted version means the file was replaced: ignore it
        remoteActive = cached != null && cached.version > bundled.version && cached.version >= maxVersion
        return SlopEngine(if (remoteActive) cached!! else bundled)
    }

    /** Verifies a signed envelope against the pinned key and returns the parsed payload. */
    @JvmStatic
    fun verify(context: Context, envelopeBytes: ByteArray): SlopRuleSet {
        require(envelopeBytes.size <= SlopRuleSet.MAX_BYTES * 2) { "envelope too large" }
        val pinned = context.getString(R.string.slop_rules_public_key).trim()
        require(pinned.isNotEmpty()) { "no public key pinned in this build" }
        val env = json.decodeFromString(Envelope.serializer(), String(envelopeBytes, Charsets.UTF_8))
        require(env.format == FORMAT) { "unknown envelope format" }
        val payload = Base64.decode(env.payload, Base64.DEFAULT)
        val signature = Base64.decode(env.signature, Base64.DEFAULT)
        val key = Base64.decode(pinned, Base64.DEFAULT)
        require(Ed25519.verify(key, payload, signature)) { "bad signature" }
        // parse only after the signature has been verified
        return SlopRuleSet.parse(payload)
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
        val base = SlopSettings.serverUrl(app) ?: return UpdateResult.Failed("no server URL")
        SlopSettings.prefs(app).edit { putLong(SlopSettings.RULES_LAST_CHECK, System.currentTimeMillis()) }
        return try {
            val request = Request.Builder().url("$base/rules").get().build()
            val bytes = http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return UpdateResult.Failed("HTTP ${response.code}")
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
            UpdateResult.Updated(remote.version)
        } catch (e: Exception) {
            Log.w(TAG, "Rule update failed", e)
            UpdateResult.Failed(e.message ?: e.javaClass.simpleName)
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
}
