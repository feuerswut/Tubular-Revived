# hfs-slop: private slop API plugin for HFS

This is a private plugin for [HFS](https://github.com/rejetto/hfs) (rejetto HTTP File Server, v0.50 or later, plugin API 9
or later). It backs the optional slop filter in Tubular-Revived. Design: `docs/slop-design.md`. Privacy statement:
`docs/privacy.html`.

| Route (default prefix `/slop/v1`) | Purpose |
|---|---|
| `GET /slop/v1/rules` | Serves `<storage>/rules.signed.json`, the Ed25519-signed rule set. |
| `POST /slop/v1/ingest` | Receives an opt-in batch. The body must follow `schema/ingest.schema.json` and is validated strictly: unknown fields are rejected. |
| `POST /slop/v1/delete` | Takes `{"installToken":"<uuid>"}` and deletes every stored record of that token. |

What it stores:

- `<storage>/ingest/YYYY-MM-DD.jsonl`, one line per batch: `{ "receivedAtHour": "...", "batch": { ... } }`.
- No IP address, headers or exact receive time.
- Files older than `retentionDays` (default 90) are deleted every 6 hours.
- Request logging for these routes is off (`ctx.state.dontLog`), unless you switch on `logRequests`.
- A reverse proxy in front of HFS has its own logs. Disable or limit them for this path, or update the privacy
  statement.

`<storage>` is the plugin's storage dir, `api.storageDir`. Usually that is `<hfs config dir>/storage/hfs-slop/`.

## Install

1. Copy this folder (`plugin.js`, `lib/`, `tools/`, `schema/`) into HFS's `plugins/` directory as `plugins/hfs-slop/`.
2. Enable it in the HFS admin panel, under Plugins. Then set the config:
   - `prefix`: URL path. The app's "Server URL" is `https://<host><prefix>`, e.g. `https://example.org/slop/v1`.
   - `accessKey`: optional. If set, the app must enter the same key ("Access key"). It is shared by all users.
   - `retentionDays`: must match the retention written in `docs/privacy.html`.
3. Serve HFS over HTTPS. The app refuses `http://` unless the user enables "Allow unencrypted http".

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
cat ingest/*.jsonl | jq -r '.batch.events[] | select(.type=="page" and .video.aiLabel=="ALTERED_OR_SYNTHETIC") | .video.channelUrl' | sort | uniq -c | sort -rn
```

## Security notes

- Ingestion is unauthenticated apart from the optional shared key. Treat the data as untrusted. It only
  informs rule sets that you review and sign by hand.
- Limits:
  - Request body at most `maxBodyKb`.
  - At most 200 events per batch and 200 items per event.
  - At most `perTokenPerHour` requests per token. This is counted in memory and is easy to get around by
    rotating tokens.
- `delete` only needs the token. Anyone who knows a token can delete that token's data. That is intended: the
  token is the only identity.
