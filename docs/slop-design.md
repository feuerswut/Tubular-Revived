# Slop filter and private slop data service: design

Status: draft for the owner, branch `feature/slop`. Everything here is off by default.

"Slop" here means AI-made or automated, low-effort content: AI-voiced compilations,
text-to-video uploads, mass-produced "story" channels, and similar.

## 1. Research: SlopMute

- Product: "SlopMute: AI Video Blocker For YouTube", <https://www.slopmute.com/>. Version
  0.18.4 was analysed, downloaded from addons.mozilla.org (`slopmute-ai-slop-blocker`).
- **License: "All Rights Reserved"** (AMO license id 7057). There is no public source
  repository. Therefore **no code, word list or regex from SlopMute is copied** into this
  repo. Only the approach, which is not copyrightable, is reimplemented, and every pattern
  in our default rule set is written from scratch.
- How SlopMute labels slop:
  - Per video, it collects text that is visible on the page: title, channel name,
    description snippet, link aria label, badge text, the YouTube AI summary, and the
    platform's own "altered or synthetic content" disclosure.
  - About 35 built-in rules, each with an id, a weight per category, the fields it applies
    to, and a set of regexes. The first matching field counts once.
  - Three categories: `aiMade`, `automation`, `aiTopic`. Each category's score is compared
    with a threshold: Relaxed 8, Balanced 5, Strong 4.
  - YouTube's own AI disclosure weighs 8 and passes every threshold on its own.
  - Exceptions: tutorial, review or news wording, and negations such as "no AI" or
    "human-made", cancel or reduce scores.
  - Actions per category: hide, blur, dim, warn, or badge. It also offers "show once" and
    allow or mute per channel.
  - Remote rule updates: an unsigned JSON term list fetched daily from its own server,
    accepted only with a newer version (size and term limits). No telemetry.
  - It has **no** channel-age or upload-frequency heuristics.

## 2. Architecture (app)

Package `org.schabi.newpipe.slop`:

| File | Role |
|---|---|
| `ContentFilter.kt` | Small generic interface: `ContentFilter`, `FilterSubject`, `FilterVerdict`, `FilterAction`, and the registry `ContentFilters`. **This is the seam for the general keyword/regex filter being built on `dev`.** That filter should implement `ContentFilter` and register itself; the list hooks below already call `ContentFilters` and never call the slop code directly. |
| `FilterSubjects.kt` | Builds a `FilterSubject` from `StreamInfoItem`, `ChannelInfoItem`, `StreamEntity` (feed) and `StreamInfo` (watch page). |
| `SlopRuleSet.kt` | The versioned rule set model (kotlinx.serialization) and its compiled form. |
| `SlopEngine.kt` | Scores a subject against the compiled rules and turns the score into an action. |
| `SlopFilter.kt` | The `ContentFilter` implementation: reads settings and holds the active engine. |
| `SlopRuleStore.kt` | Loads the bundled rule set (`assets/slop/rules-default.json`) and the verified remote rule set. Applies rollback protection. Fetches updates. |
| `Ed25519.kt` | Small RFC 8032 Ed25519 *verifier* in pure Kotlin. It is needed because minSdk is 23, and platform Ed25519 only exists from API 33. |
| `SlopSettings.kt` | Preference keys and accessors. |
| `SlopConsent.kt` | Consent state, tied to the version of the privacy statement. |
| `SlopPayload.kt` | **The only data classes that are ever serialized for upload.** The privacy statement lists exactly these fields. |
| `SlopReporter.kt` | Opt-in upload queue: in memory, batched, with its own cookie-less OkHttp client. |
| `SlopLabelCache.kt` | Remembers platform AI labels seen on watch pages, so the same video is badged in lists. |
| `SlopHooks.kt`, `SlopFeed.kt` | One-line entry points for the existing UI code: list filtering and reporting, title badges, watch page, subscription feed. |
| `SlopSettingsFragment.kt`, `SlopConsentActivity.kt` | Settings screen and consent screen. |

Hook points (minimal edits to existing code):

- `InfoListAdapter.addInfoItemList`: drops `HIDE` items and passes the subject list to the
  reporter. This covers search, related items, channel tabs, kiosks/trending and playlists.
  The fragment gives the adapter a *surface* (search / related / list) and a context URL.
- `StreamMiniInfoItemHolder` (the base of all stream holders) and `ChannelMiniInfoItemHolder`:
  show a badge prefix on the title for `BADGE` items.
- `FeedViewModel`: filters the subscription feed on the IO thread. It computes
  `uploadsPerWeek` per channel from the feed database. `StreamItem` shows the badge.
- `VideoDetailFragment`: when the extractor reports
  `StreamInfo.aiContentLabel == ALTERED_OR_SYNTHETIC`, it shows a badge on the title and
  records the label in `SlopLabelCache`. With consent, it reports the watch-page metadata.
- Extractor (`Tubular-Extractor-Revived`, branch `feature/ai-label`): adds `AiContentLabel`,
  `StreamExtractor.getAiContentLabel()/getAiContentLabelText()` and `StreamInfo` fields.
  YouTube reads `engagementPanels[].engagementPanelSectionListRenderer.content.structuredDescriptionContentRenderer.items[].howThisWasMadeSectionViewModel`.
  A section counts as the AI disclosure only when it links YouTube help article
  `answer/15447836`, which works in every language. Auto-dub sections are ignored. Other
  services return `UNKNOWN`.

### Signals (fields a rule can test)

| Field | Type | Source | Availability |
|---|---|---|---|
| `title`, `channelName`, `description`, `text` (title + description) | string | list item / watch page | description only for search snippets and watch pages |
| `channelUrl`, `url` | string | item | always |
| `durationSeconds`, `viewCount` | number | item | usually |
| `uploadAgeDays` | number | item upload date | when known |
| `isShort`, `channelVerified` | bool | item | YouTube |
| `aiLabel` | enum `UNKNOWN`/`NOT_LABELED`/`ALTERED_OR_SYNTHETIC` | extractor / label cache | watch page, or lists after the video was opened once |
| `category` | string | watch page, or the channel table in the rule set | partial |
| `channelAgeDays` | number | channel table in the rule set (`channels[url].createdAt`) | only for listed channels |
| `uploadsPerWeek` | number | local feed DB (last 28 days), else the channel table | feed, or listed channels |
| `surface` | string | hook | always |

Unknown signals never match a condition, so a rule on a missing signal is a no-op.
Channel age is not in list items, and the extractor exposes no join date. That is why
channel age and per-category upload frequency come from the **server-built channel table
inside the signed rule set**. The server derives it from ingested data (first-seen upload,
upload cadence, dominant category).

### Scoring

`score = sum(weight of every rule whose conditions all match)`. Weights may be negative,
for exceptions such as tutorial or news wording. The rule set has
`thresholds.badge` and `thresholds.hide`. The user's strength setting scales both:
Relaxed x1.5, Balanced x1.0, Strong x0.75. The user's action setting caps the result:
"badge only" never hides.

The platform AI label is a normal rule (`aiLabel eq ALTERED_OR_SYNTHETIC`). It can also be
switched off by the user ("use platform AI labels").

## 3. Rule set (`server/hfs-slop/schema/rules.schema.json`)

```json
{
  "schemaVersion": 1,
  "version": 7,
  "issuedAt": "2026-12-18T00:00:00Z",
  "thresholds": { "badge": 4, "hide": 8 },
  "rules": [
    { "id": "title-ai-generated", "category": "aiMade", "weight": 6,
      "conditions": [ { "field": "title", "op": "regex", "value": "\\bai[- ]generated\\b" } ] },
    { "id": "new-high-cadence-channel", "category": "automation", "weight": 3,
      "conditions": [ { "field": "channelAgeDays", "op": "lt", "value": 730 },
                      { "field": "uploadsPerWeek", "op": "gt", "value": 14 } ] }
  ],
  "channels": {
    "https://www.youtube.com/channel/UC...": { "createdAt": "2024-05-01", "uploadsPerWeek": 30, "category": "Music" }
  }
}
```

Operators: `regex` (case-insensitive by default, Java regex syntax kept to the subset that
Java and JS share), `contains`, `eq`, `in`, `lt`, `gt`. All conditions of a rule are ANDed.
To get OR, write separate rules. Limits checked by the app: at most 500 rules, at most 20000
channels, patterns of at most 300 characters, payload at most 1 MiB. Regexes that do not
compile are skipped individually.

### Signing and rollback protection

- The owner generates an Ed25519 key pair once (`tools/keygen.js`). The private key stays
  offline. The base64 raw 32-byte public key is pinned in the app as
  `R.string.slop_rules_public_key`. It is empty in this branch, so remote rules are refused
  until the owner sets it.
- `tools/sign-rules.js rules.json` checks the schema, refuses a `version` not greater than
  the previously signed one, and writes the envelope:
  `{ "format": "slop-rules-signed/1", "keyId": "<hex sha256(pubkey)[0..16]>", "payload": "<base64 of the exact rules JSON bytes>", "signature": "<base64 ed25519(payloadBytes)>" }`.
- The plugin serves that file read-only at `GET <prefix>/rules`.
- The app verifies the signature over the decoded payload bytes with the pinned key
  **before** parsing. It requires `version > max(bundled, highest ever accepted)`. The
  highest accepted version is stored in a separate preference and never lowered. It stores
  the envelope and re-verifies it on every load.

## 4. Ingestion (`server/hfs-slop/schema/ingest.schema.json`)

`POST <prefix>/ingest`, `Content-Type: application/json`, optional header `X-Slop-Key`
(shared access key, only if the owner configures one). Body:

```json
{
  "schemaVersion": 1,
  "installToken": "random UUIDv4, resettable",
  "app": { "name": "Tubular-Revived", "version": "0.29.4" },
  "ruleSetVersion": 7,
  "sentAtHour": "2026-12-18T15:00:00Z",
  "events": [
    { "type": "list", "surface": "related", "contextUrl": "https://www.youtube.com/watch?v=SOURCE",
      "items": [ { "position": 0, "video": { "serviceId": 0, "url": "...", "title": "...",
        "channelName": "...", "channelUrl": "...", "durationSeconds": 61, "viewCount": 1234,
        "uploadDate": "2026-12-01", "isShort": true, "channelVerified": false,
        "aiLabel": "UNKNOWN" }, "slopScore": 6, "matchedRules": ["title-ai-generated"] } ] },
    { "type": "page", "video": { "...": "same fields" }, "description": "first 2000 chars",
      "category": "Entertainment", "tags": ["..."], "aiLabel": "ALTERED_OR_SYNTHETIC",
      "aiLabelText": "Altered or synthetic content", "channelSubscriberCount": 1200 }
  ]
}
```

- Surfaces that are sent (each one can be switched off): `related` (the watched video's
  related list, with the watched video as `contextUrl`), `search` (results only, **never the
  query**), `list` (trending/kiosk, channel tabs, playlists, with the list URL), and `page`
  (metadata of an opened video).
- Never sent: the subscription feed (it would reveal your subscriptions), search queries,
  comments, watch history or positions, playback events, account or cookie data, device
  identifiers, locale or country settings, or exact timestamps (only the hour).
- Plugin storage: append-only JSONL per UTC day in the plugin storage dir. Records older
  than `retentionDays` (default 90) are deleted. The client IP is not written, and HFS
  request logging for these routes is disabled (`ctx.state.dontLog`).
- `POST <prefix>/delete { "installToken": "..." }` removes all records for that token.
  The app's "Delete my contributed data" button calls it.

## 5. Consent

- Uploading is possible only if all of these hold: the "Contribute data" switch is on, the
  consent version stored equals the version of the bundled privacy statement
  (`<meta name="slop-privacy-version">` in `docs/privacy.html`, copied verbatim into the APK
  assets at build time), and a server URL is set.
- Turning the switch on opens `SlopConsentActivity`, which shows the statement in a WebView
  with JavaScript disabled, plus "I agree" and "Decline". Only "I agree" stores consent.
- Turning it off revokes consent, clears the queue at once and drops anything still in
  flight. The reporter checks the gate again right before each request.
- If the statement version changes, the user must consent again, because the old consent
  no longer matches.

## 6. Threat model

| Threat | Mitigation |
|---|---|
| Malicious or compromised server pushes rules (e.g. hide everything, or ReDoS) | Ed25519 signature with a pinned key, kept offline. Size and count limits. Regexes run only against short fields (title, channel, description cut to 2000 chars). Errors fail closed to the last good rule set. |
| Replay of an old signed rule set (rollback) | Monotonic `version`, highest version persisted separately from the cache. |
| Freeze attack (server keeps serving an old but valid set) | Not prevented. An `expiresAt` field is an open question. |
| Network attacker | HTTPS recommended. Rules are signed anyway. Uploads are unsigned and readable in transit if the owner runs plain HTTP. |
| Server operator profiling users | No account or cookies. Random install token that the user can reset, plus delete. Hour-granular time. No search query or subscription feed. **Remaining risk:** the related-items `contextUrl`, page events and search results let the operator infer what a token watched and roughly what it searched. The statement says so plainly, and each surface can be switched off. The IP address is visible to the server at connection time. The plugin does not store it, but a reverse proxy might. |
| Data poisoning of the ingestion DB | Optional shared key, size limits, per-token rate limit. The data only informs rules that the owner signs by hand, so nothing goes from ingestion to clients automatically. |
| Cross-contamination with YouTube cookies | The reporter uses its own `OkHttpClient` without a cookie jar, not `DownloaderImpl`. |
| False positives hiding legitimate creators | Off by default, "badge" is the default action, negative-weight exceptions. Per-channel allowlist (open item). |

## 7. Open questions for the owner

1. Server URL and hosting: is HTTPS available in front of HFS? The app requires an
   `https://` URL unless the user switches on "Allow unencrypted http" (meant for a LAN-only
   server). Should a default server URL be built in? Currently there is none.
2. Generate the production signing key and put the public key into
   `app/src/main/res/values/slop.xml` (`slop_rules_public_key`). Until then remote rules
   are refused.
3. Keep or drop the `related` / `page` surfaces? They are the most useful for
   "recommended where" research, and also the most revealing.
4. Retention (default 90 days) and whether the shared access key should be required.
5. The extractor change (`feature/ai-label`) must be released (jitpack tag) before CI can
   build the app. Locally, the composite build uses the checked-out extractor.
6. A per-channel "always allow" list and a "show once" button for hidden items are not
   implemented yet.
7. Should rule sets carry `expiresAt` (freeze protection) and support key rotation
   (several pinned keys)?
8. Reconciling with the general keyword filter on `dev`: proposed approach is that it
   implements `ContentFilter`, after which `ContentFilters` merges both, strongest action
   winning.
9. Hiding a whole page of results can stop infinite scroll from loading the next page.
   A placeholder ("N hidden") might be better than removal.
