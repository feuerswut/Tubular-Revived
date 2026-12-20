package org.schabi.newpipe.slop

import android.content.Context
import android.util.Log
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.BuildConfig

/**
 * Anonymous contribution of public video metadata plus the local classification; part of the
 * slop filter (see [SlopPayload.kt] for every field, docs/privacy.html for the statement).
 *
 * - Nothing is queued or sent unless [SlopConsent.uploadAllowed] (filter on, privacy notice
 *   accepted, server built in). The gate is checked when items are queued AND again right
 *   before every request.
 * - Only search results, related lists and other lists (trending, channels, playlists); never
 *   the subscription feed and never the watch page itself. No list URL, query or position.
 * - [SlopBatcher]: once per video per day, deduplicated, shuffled, sent only once at least
 *   [SlopBatcher.MIN_BATCH] items are waiting, after a random delay.
 * - The queue lives in memory only and is dropped on switch-off, failure or process death.
 * - Uses [SlopRuleStore.http]: no cookies, no cache, no redirects, no YouTube session headers.
 */
object SlopReporter {
    private const val TAG = "SlopReporter"
    private const val MIN_DELAY_S = 30
    private const val MAX_DELAY_S = 600

    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()
    private val random = SecureRandom()
    private val batcher = SlopBatcher(random = random)

    private var generation = 0
    private var scheduled: ScheduledFuture<*>? = null
    private var inFlight: Call? = null

    /** Cheap pre-check for callers, to avoid building subjects when nothing will be sent. */
    @JvmStatic
    fun wants(context: Context, surface: FilterSurface): Boolean {
        val reportable = surface == FilterSurface.SEARCH || surface == FilterSurface.RELATED || surface == FilterSurface.LIST
        return reportable && SlopSettings.surfaceEnabled(context, surface) && SlopConsent.uploadAllowed(context)
    }

    @JvmStatic
    fun reportList(context: Context, surface: FilterSurface, subjects: List<FilterSubject>) {
        if (subjects.isEmpty() || !wants(context, surface)) {
            return
        }
        val ruleSetVersion = SlopRuleStore.engine(context).ruleSet.version
        for (s in subjects) {
            val v = SlopFilter.score(context, s)
            batcher.offer(
                IngestItem(surface.wireName, IngestVideo.of(s), v.score, v.matchedRules.take(100), ruleSetVersion)
            )
        }
        scheduleIfReady(context.applicationContext)
    }

    private fun scheduleIfReady(app: Context) {
        synchronized(this) {
            if (!batcher.ready || (scheduled != null && !scheduled!!.isDone)) {
                return
            }
            val delay = MIN_DELAY_S + random.nextInt(MAX_DELAY_S - MIN_DELAY_S + 1)
            scheduled = scheduler.schedule({ flush(app) }, delay.toLong(), TimeUnit.SECONDS)
        }
    }

    /** Drops everything queued and cancels a request in flight. Called when the filter is switched off. */
    @JvmStatic
    fun clear() {
        synchronized(this) {
            batcher.clear()
            generation++
            scheduled?.cancel(false)
            scheduled = null
            inFlight?.cancel()
            inFlight = null
        }
    }

    private fun flush(context: Context) {
        val gen = synchronized(this) {
            scheduled = null // this run; lets scheduleIfReady plan the next one
            generation
        }
        if (!SlopConsent.uploadAllowed(context)) {
            batcher.clear() // switched off meanwhile: drop
            return
        }
        val base = SlopApi.baseUrl(context) ?: return
        val items = batcher.take() ?: return
        val ruleSet = SlopRuleStore.debugInfo(context)
        val batch = IngestBatch(
            app = AppInfo("Tubular-Revived", BuildConfig.VERSION_NAME),
            ruleSet = ruleSet,
            items = items
        )
        val builder = Request.Builder()
            .url(base + SlopApi.INGEST_PATH)
            .post(json.encodeToString(IngestBatch.serializer(), batch).toRequestBody(mediaType))
        SlopApi.accessKey(context)?.let { builder.header("X-Slop-Key", it) }
        val call: Call
        synchronized(this) {
            if (gen != generation) {
                return // switched off while building the batch
            }
            call = SlopRuleStore.http.newCall(builder.build())
            inFlight = call
        }
        try {
            call.execute().use { response ->
                if (response.isSuccessful) {
                    SlopRuleStore.errorsSent(context, ruleSet.errors)
                } else {
                    Log.w(TAG, "Upload rejected: HTTP ${response.code}")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Upload failed, batch dropped: ${e.message}")
        } finally {
            synchronized(this) {
                if (inFlight === call) {
                    inFlight = null
                }
            }
        }
        scheduleIfReady(context)
    }
}
