package org.schabi.newpipe.slop

import android.content.Context
import android.util.Log
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.BuildConfig
import org.schabi.newpipe.extractor.stream.StreamInfo

/**
 * Opt-in upload of public video metadata (see [SlopPayload.kt] for every field).
 *
 * - Nothing is queued or sent unless [SlopConsent.uploadAllowed]; the gate is checked when an
 *   event is queued AND again right before every request.
 * - The queue lives in memory only and is dropped on revocation, failure or process death.
 * - Uses [SlopRuleStore.http]: no cookies, no cache, no redirects, no YouTube session headers.
 */
object SlopReporter {
    private const val TAG = "SlopReporter"
    private const val MAX_QUEUED_EVENTS = 200
    private const val FLUSH_ITEMS = 100
    private const val FLUSH_DELAY_S = 60L
    private const val MAX_DESCRIPTION = 2000
    private const val MAX_TAGS = 30

    private val json = Json {
        explicitNulls = false
        encodeDefaults = true
    }
    private val mediaType = "application/json; charset=utf-8".toMediaType()
    private val scheduler = Executors.newSingleThreadScheduledExecutor()

    private val queue = ArrayList<IngestEvent>()
    private var queuedItems = 0
    private var generation = 0
    private var scheduled: ScheduledFuture<*>? = null
    private var inFlight: Call? = null

    private fun surfaceAllowed(context: Context, surface: FilterSurface): Boolean {
        val p = SlopSettings.prefs(context)
        return when (surface) {
            FilterSurface.RELATED -> p.getBoolean(SlopSettings.UPLOAD_RELATED, true)

            FilterSurface.SEARCH -> p.getBoolean(SlopSettings.UPLOAD_SEARCH, true)

            FilterSurface.LIST -> p.getBoolean(SlopSettings.UPLOAD_LIST, true)

            FilterSurface.PAGE -> p.getBoolean(SlopSettings.UPLOAD_PAGE, true)

            // never: the subscription feed would reveal the user's subscriptions
            FilterSurface.FEED, FilterSurface.UNKNOWN -> false
        }
    }

    /** Cheap pre-check for callers, to avoid building subjects when nothing will be sent. */
    @JvmStatic
    fun wants(context: Context, surface: FilterSurface): Boolean = surfaceAllowed(context, surface) && SlopConsent.uploadAllowed(context)

    /**
     * @param contextUrl related: the opened video; list: the list URL; search: ignored (never sent)
     * @param firstPosition position of the first subject in the shown list
     */
    @JvmStatic
    fun reportList(
        context: Context,
        surface: FilterSurface,
        contextUrl: String?,
        firstPosition: Int,
        subjects: List<FilterSubject>
    ) {
        if (subjects.isEmpty() || !wants(context, surface)) {
            return
        }
        val items = subjects.take(200).mapIndexed { i, s ->
            val v = SlopFilter.score(context, s)
            IngestListItem(firstPosition + i, IngestVideo.of(s), v.score, v.matchedRules.take(100))
        }
        enqueue(
            context,
            IngestEvent(
                type = "list",
                surface = surface.wireName,
                contextUrl = if (surface == FilterSurface.SEARCH) null else contextUrl?.take(2048),
                items = items
            ),
            items.size
        )
    }

    @JvmStatic
    fun reportPage(context: Context, info: StreamInfo) {
        if (!wants(context, FilterSurface.PAGE)) {
            return
        }
        val subject = FilterSubjects.fromStreamInfo(info)
        val v = SlopFilter.score(context, subject)
        enqueue(
            context,
            IngestEvent(
                type = "page",
                surface = FilterSurface.PAGE.wireName,
                video = IngestVideo.of(subject),
                description = info.description?.content?.take(MAX_DESCRIPTION),
                category = info.category?.takeIf { it.isNotEmpty() }?.take(100),
                tags = info.tags?.take(MAX_TAGS)?.map { it.take(200) },
                aiLabelText = info.aiContentLabelText?.takeIf { it.isNotEmpty() }?.take(200),
                channelSubscriberCount = info.uploaderSubscriberCount.takeIf { it >= 0 },
                slopScore = v.score,
                matchedRules = v.matchedRules.take(100)
            ),
            1
        )
    }

    private fun enqueue(context: Context, event: IngestEvent, itemCount: Int) {
        val app = context.applicationContext
        synchronized(this) {
            if (queue.size >= MAX_QUEUED_EVENTS) {
                return
            }
            queue.add(event)
            queuedItems += itemCount
            if (queuedItems >= FLUSH_ITEMS) {
                scheduled?.cancel(false)
                scheduled = scheduler.schedule({ flush(app) }, 0, TimeUnit.SECONDS)
            } else if (scheduled == null || scheduled!!.isDone) {
                scheduled = scheduler.schedule({ flush(app) }, FLUSH_DELAY_S, TimeUnit.SECONDS)
            }
        }
    }

    /** Drops everything queued and cancels a request in flight. Called on revocation. */
    @JvmStatic
    fun clear() {
        synchronized(this) {
            queue.clear()
            queuedItems = 0
            generation++
            scheduled?.cancel(false)
            scheduled = null
            inFlight?.cancel()
            inFlight = null
        }
    }

    private fun flush(context: Context) {
        val events: List<IngestEvent>
        val gen: Int
        synchronized(this) {
            events = ArrayList(queue)
            queue.clear()
            queuedItems = 0
            gen = generation
        }
        if (events.isEmpty()) {
            return
        }
        val base = SlopSettings.serverUrl(context)
        if (base == null || !SlopConsent.uploadAllowed(context)) {
            return // consent revoked or server removed meanwhile: drop
        }
        val batch = IngestBatch(
            installToken = SlopSettings.installToken(context),
            app = AppInfo("Tubular-Revived", BuildConfig.VERSION_NAME),
            ruleSetVersion = SlopRuleStore.engine(context).ruleSet.version,
            sentAtHour = ZonedDateTime.now(ZoneOffset.UTC).truncatedTo(ChronoUnit.HOURS)
                .format(DateTimeFormatter.ISO_INSTANT),
            events = events
        )
        val builder = Request.Builder()
            .url("$base/ingest")
            .post(json.encodeToString(IngestBatch.serializer(), batch).toRequestBody(mediaType))
        SlopSettings.prefs(context).getString(SlopSettings.UPLOAD_KEY, null)
            ?.takeIf { it.isNotBlank() }
            ?.let { builder.header("X-Slop-Key", it.trim()) }
        val call: Call
        synchronized(this) {
            if (gen != generation) {
                return // revoked while building the batch
            }
            call = SlopRuleStore.http.newCall(builder.build())
            inFlight = call
        }
        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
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
    }

    /**
     * Asks the server to delete everything stored for the current install token. Allowed without
     * consent (it is the user's deletion request). Blocking; call from a background thread.
     * @return null on success, otherwise an error message
     */
    @JvmStatic
    fun requestDeletion(context: Context): String? {
        val base = SlopSettings.serverUrl(context) ?: return "no server URL"
        val token = SlopSettings.prefs(context).getString(SlopSettings.INSTALL_TOKEN, null)
            ?: return null // never sent anything with a token
        val body = JsonObject(mapOf("installToken" to JsonPrimitive(token))).toString()
        val builder = Request.Builder().url("$base/delete").post(body.toRequestBody(mediaType))
        SlopSettings.prefs(context).getString(SlopSettings.UPLOAD_KEY, null)
            ?.takeIf { it.isNotBlank() }
            ?.let { builder.header("X-Slop-Key", it.trim()) }
        return try {
            SlopRuleStore.http.newCall(builder.build()).execute().use { r ->
                if (r.isSuccessful) null else "HTTP ${r.code}"
            }
        } catch (e: Exception) {
            e.message ?: e.javaClass.simpleName
        }
    }
}
