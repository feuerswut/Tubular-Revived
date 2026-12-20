# Slop filter and private slop data service: design

Status: on `dev`. The slop filter is off by default. Filter and anonymous data contribution are
one feature, switched on only after the privacy notice was accepted (section 5). Decisions: section 8.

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
| `SlopSettings.kt` | Preference keys and accessors. Drops the keys of removed settings at startup. |
| `SlopApi.kt` | The one definition of the server: base URL from resource `slop_api_base_url`, paths `v1/rules`, `v1/ingest`. No user setting. |
| `SlopConsent.kt` | Privacy-notice acceptance, tied to the version of the privacy statement; gates the whole feature. |
| `SlopPayload.kt` | **The only data classes that are ever serialized for upload.** The privacy statement lists exactly these fields. |
| `SlopBatcher.kt` | Pure batching logic: once per video per day (memory seen-cache), dedupe, threshold of 50, shuffle. Unit-tested. |
| `SlopReporter.kt` | Contribution queue: in memory, sent with a random delay, with its own cookie-less OkHttp client. |
| `SlopLabelCache.kt` | Remembers platform AI labels seen on watch pages, so the same video is badged in lists. |
| `SlopHooks.kt`, `SlopFeed.kt` | One-line entry points for the existing UI code: list filtering and reporting, title badges, watch page, subscription feed. |
| `SlopSettingsFragment.kt`, `SlopConsentActivity.kt` | Settings screen and consent screen. |

Hook points (minimal edits to existing code):

- `InfoListAdapter.addInfoItemList`: drops `HIDE` items and passes the subject list to the
  reporter. This covers search, related items, channel tabs, kiosks/trending and playlists.
  The fragment gives the adapter only a coarse *surface* (search / related / list), no URL.
- `StreamMiniInfoItemHolder` (the base of all stream holders) and `ChannelMiniInfoItemHolder`:
  show a badge prefix on the title for `BADGE` items.
- `FeedViewModel`: filters the subscription feed on the IO thread. It computes
  `uploadsPerWeek` per channel from the feed database. `StreamItem` shows the badge.
- `VideoDetailFragment`: when the extractor reports
  `StreamInfo.aiContentLabel == ALTERED_OR_SYNTHETIC`, it shows a badge on the title and
  records the label in `SlopLabelCache`. The watch page itself is never reported.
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

## 3. Rule set (`the private repo feuerswut/hfs-tubular-antislop/schema/rules.schema.json`)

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
- The plugin serves that file read-only at `GET /~/plugins/tubular-antislop/v1/rules`.
- The app verifies the signature over the decoded payload bytes with the pinned key
  **before** parsing. It requires `version > max(bundled, highest ever accepted)`. The
  highest accepted version is stored in a separate preference and never lowered. It stores
  the envelope and re-verifies it on every load.
- Failed loads/updates are recorded as fixed codes (`bad_signature`, `http_404`, `network`,
  `cache_rollback`, ...; never raw exception messages) and sent once with the next batch as
  debug info, together with the list of applied versions.

## 4. Server and ingestion (`the private repo feuerswut/hfs-tubular-antislop/schema/ingest.schema.json`)

Server: HFS plugin `tubular-antislop` (future repo `feuerswut/hfs-tubular-antislop`), only the
canonical path `/~/plugins/tubular-antislop/`, no alias. The app's base URL is the resource
`slop_api_base_url` (placeholder `https://slop.invalid/~/plugins/tubular-antislop/`, which
disables all slop network access); `SlopApi` appends `v1/rules` and `v1/ingest`. There is no
user setting for it.

`POST /~/plugins/tubular-antislop/v1/ingest`, `Content-Type: application/json`, optional
header `X-Slop-Key` (resource `slop_api_access_key`, only if the owner configures one). Body:

```json
{
  "schemaVersion": 2,
  "app": { "name": "Tubular-Revived", "version": "0.29.4" },
  "ruleSet": { "active": 7, "source": "remote", "applied": [1, 5, 7], "errors": ["http_404"] },
  "items": [
    { "surface": "related",
      "video": { "serviceId": 0, "url": "https://www.youtube.com/watch?v=...", "title": "...",
        "channelName": "...", "channelUrl": "...", "durationSeconds": 61, "viewCount": 1234,
        "uploadDate": "2026-12-01", "isShort": true, "channelVerified": false,
        "aiLabel": "UNKNOWN" },
      "slopScore": 6, "matchedRules": ["title-ai-generated"], "ruleSetVersion": 7 }
  ]
}
```

Client-side anonymisation (`SlopBatcher`, `SlopReporter`):

- No identifier of any kind: no install token, no timestamp, no list/page URL, no search query,
  no item position, no opened-video ("page") event, no related-list source video.
- `surface` is only the coarse enum `search` / `related` / `list`, because rules may test it.
  The subscription feed and the watch page are never reported.
- `aiLabel` is `UNKNOWN` or `ALTERED_OR_SYNTHETIC`; `NOT_LABELED` is sent as `UNKNOWN`, since it
  is only known for opened videos.
- Each video is accepted once per UTC day per rule-set version (in-memory seen-cache), queued
  deduplicated, and released only when at least 50 videos wait. The batch (max 500) is shuffled
  with `SecureRandom` and sent after a random delay of 30 s to 10 min.
- The queue is memory only; it is dropped on switch-off, failure or process death. No retry.

Server:

- `lib/ingest-check.js` validates strictly (unknown fields rejected), rejects duplicates and
  batches below `minItems` (default 50).
- Storage: append-only JSONL per UTC day, `{ receivedDay, batch }`. No IP, no headers, no time
  finer than the day. Records older than `retentionDays` (default 90) are deleted. The server logs all
  requests (IP, time) for security; the privacy statement says these logs are kept temporarily.
- No delete route and no per-client state (no rate limit per token): nothing identifies a
  contributor, so there is nothing to delete by or limit by.
- Tests: `node --test the private repo feuerswut/hfs-tubular-antislop/test/`. It also validates `app/build/slop-sample-batch.json`,
  which the app unit test `SlopPayloadTest` writes.

## 5. Privacy notice (one feature, one gate)

- Filter and contribution are inseparable: there is no separate contribution switch and no
  "filter only, nothing sent" mode. The filter is off by default.
- Switching the filter on the first time opens `SlopConsentActivity`: a short plain sentence
  ("The slop filter includes the data contribution described below.") plus the statement
  (`docs/privacy.html`, copied verbatim into the APK assets at build time) in a WebView with
  JavaScript disabled, and "Accept and enable" / "Not now". Only "Accept and enable" stores
  the accepted statement version (`slop_notice_accepted_version`) and switches the filter on.
- The filter counts as on only if `slop_filter_enabled` is true **and** the accepted version
  equals `<meta name="slop-privacy-version">` of the bundled statement. When the statement
  version increases, the filter is off (and nothing is sent) until the new version is accepted.
- Switching the filter off clears the queue at once and cancels a request in flight. The
  reporter checks the gate again right before each request. Re-enabling at the same statement
  version does not show the notice again.
- The privacy statement stays reachable in the slop settings at all times.
- Existing installs: the keys of the removed settings (`slop_server_url`, `slop_allow_http`,
  `slop_upload_*`, `slop_install_token`) are deleted at startup; the old opt-in consent does
  not carry over (statement version 2, new key), so an old "filter on" stays off until accepted.

## 6. Threat model

| Threat | Mitigation |
|---|---|
| Malicious or compromised server pushes rules (e.g. hide everything, or ReDoS) | Ed25519 signature with a pinned key, kept offline. Size and count limits. Regexes run only against short fields (title, channel, description cut to 2000 chars). Errors fail closed to the last good rule set. |
| Replay of an old signed rule set (rollback) | Monotonic `version`, highest version persisted separately from the cache. |
| Freeze attack (server keeps serving an old but valid set) | Not prevented. An `expiresAt` field is an open question. |
| Network attacker | The app only uses an `https://` base URL. Rules are signed anyway. |
| Server operator profiling users | No identifier, no timestamp, no URLs of lists or pages, no query, no opened videos, no feed. Day-granular storage. Shuffled, deduplicated batches of at least 50. **Remaining risk:** one batch is still a set of videos shown to one device in a limited time, so its content hints at searched topics and watched kinds of video; `ALTERED_OR_SYNTHETIC` labels are only known for videos opened on the device. The IP address is visible at connection time; the plugin does not store it, a reverse proxy might. The statement says all of this. |
| Data poisoning of the ingestion DB | Optional shared key, size limits, minimum batch size, duplicate check. No per-client rate limit by design. The data only informs rules that the owner signs by hand, so nothing goes from ingestion to clients automatically. |
| Cross-contamination with YouTube cookies | The reporter uses its own `OkHttpClient` without a cookie jar, not `DownloaderImpl`. |
| False positives hiding legitimate creators | Off by default, "badge" is the default action, negative-weight exceptions. Per-channel allowlist (open item). |

## 7. Open questions for the owner

1. The real API base URL: set `slop_api_base_url` in `app/src/main/res/values/slop.xml`
   (must be `https://`, end with `/~/plugins/tubular-antislop/`). Until then nothing is sent
   and no rule updates are fetched.
2. Generate the production signing key and put the public key into
   `app/src/main/res/values/slop.xml` (`slop_rules_public_key`). Until then remote rules
   are refused.
3. Legal wording of `docs/privacy.html`: operator name and contact (controller), legal basis
   for processing (the IP address is personal data while the connection lasts), and how data
   subject rights are answered given that records cannot be attributed. Not decided here.
4. Retention (default 90 days) and whether the shared access key should be required.
5. Whether the server should store items unlinked from their batch (e.g. a mixing buffer), so
   that even stored records do not group one device's videos.
6. Whether `ALTERED_OR_SYNTHETIC` labels should be sent at all (they imply the video was opened
   on the device at some point).
7. A per-channel "always allow" list and a "show once" button for hidden items are not
   implemented yet.
8. Should rule sets carry `expiresAt` (freeze protection) and support key rotation
   (several pinned keys)?
9. Reconciling with the general keyword filter on `dev`: proposed approach is that it
   implements `ContentFilter`, after which `ContentFilters` merges both, strongest action
   winning.
10. Hiding a whole page of results can stop infinite scroll from loading the next page.
    A placeholder ("N hidden") might be better than removal.

## 8. Decisions

There is no `docs/DECISIONS.md` in this repo, so decisions are recorded here.

| Date | Decision | Reason |
|---|---|---|
| 2026-12-20 | No user-facing backend URL settings: SponsorBlock API and proxy URLs are constants in `SponsorBlockHelper` (`https://sponsor.ajay.app/api/`, `https://feuerswut.de/~/plugins/sponsorblock/`); the slop URL is the resource `slop_api_base_url`, read only by `SlopApi`. Old preference values are ignored. | Owner requirement; one place to change per backend. |
| 2026-12-20 | Server is the HFS plugin `tubular-antislop`, canonical path `/~/plugins/tubular-antislop/` only (no alias); API `v1/rules`, `v1/ingest`. | Owner decision, same scheme as the other plugins. |
| 2026-12-20 | Slop filter and data contribution are one feature behind a one-time, versioned privacy notice; filter default off; no filter-only mode; switching off stops sending. | Owner requirement. Contribution is never covert and never starts before acceptance. |
| 2026-12-20 | Install token, delete route, per-token rate limit and token reset removed. Privacy statement says individual contributions cannot be deleted. | Anonymity by design: no identifier at all. |
| 2026-12-20 | Payload schema 2: items (coarse surface, public metadata, score, rule ids, rule-set version) plus app version and rule-set debug info; no time, URL, query, position, page events. | Owner requirement; prevents reconstructing a viewing history. |
| 2026-12-20 | Batching: once per video per day (memory only), dedupe, >= 50 items, shuffle, max 500, random 30 s - 10 min delay; server enforces >= `minItems` and no duplicates. | Owner requirement (N = 50). Seen-cache in memory to avoid storing a local list of seen videos. |
| 2026-12-20 | `NOT_LABELED` sent as `UNKNOWN`. | It is only known for opened videos. |
| 2026-12-20 | Rule-set errors sent only as fixed codes. | Raw messages could contain paths or URLs. |
| 2026-12-20 | The Return YouTube Dislike API URL setting is kept for now. | Not in the owner's list; to be confirmed. |
