## Tubular Revived 0.29.4

Based on NewPipe 0.29.4 (extractor 202612a).

- Fix: importing or exporting subscriptions no longer crashes (foreground notification used a channel that does not exist) (#23).
- Fix: issue template links point to the right places (#24).
- Fix: save playback progress every second, return to portrait after fullscreen video ends, chapter timestamps no longer clipped, no duplicate "auto-generated" subtitle label, backup export opens the database before checkpointing, panic intent no longer brings the app to the foreground.
- Extractor fixes: Bandcamp featured cart cookie, YouTube Shorts view count in channels, PeerTube rejects OneDrive share URLs.

## Tubular Revived 0.29.3

Based on NewPipe 0.29.3 (extractor 202612, NewPipe Extractor 0.27.1).

- New: sort local playlists by title or duration, or reverse the playlist order (menu > Sort). Sorting only changes the display and play order, the stored playlist order is not modified.
- Fix: Bandcamp search works under a non-English content language.
- New: SoundCloud aac_96k audio streams.
- New: sort the playlists in the library by title or reversed order (menu > Sort). Drag-reordering stays available in the default order.
