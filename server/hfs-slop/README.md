# tubular-antislop: slop API plugin for HFS

This is the [HFS](https://github.com/rejetto/hfs) (rejetto HTTP File Server, v0.50 or later, plugin API 9 or
later) plugin behind the slop filter in Tubular-Revived. Plugin id `tubular-antislop`, future repo
`feuerswut/hfs-tubular-antislop`. Design: `docs/slop-design.md`. Privacy statement: `docs/privacy.html`.

Only the canonical plugin path is served, there is no short alias:

| Route | Purpose |
|---|---|
| `GET /~/plugins/tubular-antislop/v1/rules` | Serves `<storage>/rules.signed.json`, the Ed25519-signed rule set. |
| `POST /~/plugins/tubular-antislop/v1/ingest` | Receives an anonymous batch. The body must follow `schema/ingest.schema.json` and is validated strictly (`lib/ingest-check.js`): unknown fields, duplicate videos and batches below `minItems` are rejected. |

There is no delete route and no per-user state: a batch carries no identifier (no install token, no timestamp),
so stored records cannot be attributed to a contributor. They expire after `retentionDays`.

What it stores:

- `<storage>/ingest/YYYY-MM-DD.jsonl`, one line per batch: `{ "receivedDay": "YYYY-MM-DD", "batch": { ... } }`.
- No IP address, headers or receive time finer than the day.
- Files older than `retentionDays` (default 90) are deleted every 6 hours.
- Request logging for these routes is off (`ctx.state.dontLog`), unless you switch on `logRequests`.
- A reverse proxy in front of HFS has its own logs. Disable or limit them for this path, or update the privacy
  statement.

`<storage>` is the plugin's storage dir, `api.storageDir`. Usually that is `<hfs config dir>/storage/tubular-antislop/`.

## Install

1. Copy this folder (`plugin.js`, `lib/`, `tools/`, `schema/`) into HFS's `plugins/` directory as
   `plugins/tubular-antislop/`. The folder name is the plugin id and therefore the URL path.
2. Enable it in the HFS admin panel, under Plugins. Config:
   - `accessKey`: optional. If set, the app must send the same key (`slop_api_access_key` in
     `app/src/main/res/values/slop.xml`). It ships inside the APK, so it only keeps casual scripts out.
   - `retentionDays`: must match the retention written in `docs/privacy.html`.
   - `minItems`: smallest accepted batch, default 50. Must not exceed the app's `SlopBatcher.MIN_BATCH`.
3. Serve HFS over HTTPS. The app only talks to an `https://` base URL.
4. Put the public base URL into `app/src/main/res/values/slop.xml`, `slop_api_base_url`, e.g.
   `https://example.org/~/plugins/tubular-antislop/`. The app appends `v1/rules` and `v1/ingest`. While the
   host ends with `.invalid` (the placeholder), the app makes no slop network access.

## Tests

```sh
node --test server/hfs-slop/test/
```

The app unit test `SlopPayloadTest` writes `app/build/slop-sample-batch.json`; the server test validates it when
present, so app and server stay in sync.

## Signing key (once, offline)

```sh
node tools/keygen.js slop-signing-key.pem
```

- Keep `slop-signing-key.pem` offline, not on the HFS host and not in git.
- Put the printed base64 public key into `app/src/main/res/values/slop.xml`, `slop_rules_public_key`, and build
  the app. While that string is empty, the app refuses all remote rule sets and uses only the bundled set.

## Publishing a rule set

1. Start from `app/src/main/assets/slop/rules-default.json`.
2. Edit the rules or the `channels` table, and **increase `version`**.
3. Sign it:

   ```sh
   node tools/sign-rules.js rules.json slop-signing-key.pem rules.signed.json
   ```

   `sign-rules.js` validates the set (`tools/rules-check.js`). It refuses to sign a version that is not greater
   than the one in an existing `rules.signed.json`. Keep the last signed file next to the key so that this
   check works.
4. Copy `rules.signed.json` to `<storage>/rules.signed.json`. No restart is needed.

How the app protects itself:

- It verifies the signature over the exact payload bytes before parsing.
- It accepts a set only if its `version` is greater than every version it accepted before. That version is kept
  separately, so replaying an old signed file does nothing.
- It re-verifies the cached copy on every start.
- Failures are reported in later batches only as fixed codes (`ruleSet.errors`), e.g. `bad_signature`,
  `http_404`, `network`, `cache_rollback`.

## Rule format

`schema/rules.schema.json`, in short:

- A rule is `{ id, category, weight, conditions: [ { field, op, value } ] }`. All conditions must match.
- Score: the sum of the weights of the matching rules. Thresholds are `thresholds.badge` and `thresholds.hide`.
- Operators: `regex`, `contains`, `eq`, `in`, `lt`, `gt`.
- Regexes are case-insensitive. Use syntax that works in both Java and JavaScript.

Fields:

| Field | Note |
|---|---|
| `title`, `text` | `text` is the title plus the description. |
| `channelName`, `channelUrl`, `description`, `url` | |
| `durationSeconds`, `viewCount`, `uploadAgeDays` | |
| `isShort`, `channelVerified` | |
| `aiLabel` | The platform label, e.g. YouTube's "altered or synthetic content". |
| `category` | |
| `channelAgeDays` | From `channels[url].createdAt`. |
| `uploadsPerWeek` | Computed locally from the feed. Falls back to `channels[url].uploadsPerWeek`. |
| `surface` | |

The `channels` table carries server-derived facts per channel URL: `createdAt`, `uploadsPerWeek`, `category`. Build
it from the ingested data, e.g. first-seen upload date and upload cadence per channel. Only that table makes
channel-age rules and per-category cadence rules work for list items.

## Working with the data

Each JSONL line is independent, for example:

```sh
# videos with the platform AI label, by channel
cat ingest/*.jsonl | jq -r '.batch.items[] | select(.video.aiLabel=="ALTERED_OR_SYNTHETIC") | .video.channelUrl' | sort | uniq -c | sort -rn
# rule-set load errors reported by clients
cat ingest/*.jsonl | jq -r '.batch.ruleSet.errors[]' | sort | uniq -c
```

## Security notes

- Ingestion is unauthenticated apart from the optional shared key. Treat the data as untrusted. It only
  informs rule sets that you review and sign by hand.
- Limits: request body at most `maxBodyKb`, `minItems`..500 items per batch, no duplicate videos per batch.
- There is no rate limit: any per-client limit would need a client identifier, which the design rules out.
  Abuse can only be limited by IP at a reverse proxy, which then has to be mentioned in the privacy statement.
