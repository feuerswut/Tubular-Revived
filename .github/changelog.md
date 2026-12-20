## Tubular Revived 0.29.4

Based on NewPipe 0.29.4 (extractor 202612b, NewPipe Extractor 0.27.2).

- New: slop filter. Hides or marks AI-made and automated videos using a signed, regularly updated rule set. Off by default; using it includes a data contribution described in its privacy statement.
- New: SponsorBlock chapters, "Exclusive Access" notice, and custom segments and the whitelist are stored locally.
- New: sort comments by top or newest.
- New: SponsorBlock and Return YouTube Dislike requests go through the Tubular proxies on feuerswut.de.
- New: backups from newer PipePipe versions can be imported after a warning.
- Fix: importing or exporting subscriptions no longer crashes (foreground notification used a channel that does not exist) (#23).
- Fix: issue template links point to the right places (#24).
- Fix: save playback progress every second, return to portrait after fullscreen video ends, chapter timestamps no longer clipped, no duplicate "auto-generated" subtitle label, backup export opens the database before checkpointing, panic intent no longer brings the app to the foreground.
- Extractor fixes: Bandcamp featured cart cookie, YouTube Shorts view count in channels, PeerTube rejects OneDrive share URLs.
- Upstream: all of NewPipe 0.29.4 (new settings screens in the shared module, translations, Gradle 9.9.4, AGP update) and NewPipe Extractor 0.27.2.

## Tubular Revived 0.29.3

Based on NewPipe 0.29.3 (extractor 202612, NewPipe Extractor 0.27.1).

- New: sort local playlists by title or duration, or reverse the playlist order (menu > Sort). Sorting only changes the display and play order, the stored playlist order is not modified.
- Fix: Bandcamp search works under a non-English content language.
- New: SoundCloud aac_96k audio streams.
- New: sort the playlists in the library by title or reversed order (menu > Sort). Drag-reordering stays available in the default order.
