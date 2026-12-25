<h1 align="center">YouGlideTube Lite</h1>

<p align="center"><b>The lightest YouGlideTube. Same soul, a fraction of the size.</b></p>

<p align="center">
  <a href="https://github.com/shivytyahoo/YouGlideTube-Lite/releases/tag/v0.0.2"><img src="https://img.shields.io/badge/version-0.0.2%20Stable-blue?style=flat-square" alt="Version 0.0.2 Stable"></a>
  <img src="https://img.shields.io/badge/APK-~1.3%20MB-brightgreen?style=flat-square" alt="APK about 1.3 MB">
  <img src="https://img.shields.io/badge/platform-Android%208.0%2B-3DDC84?style=flat-square" alt="Android 8.0+">
  <a href="LICENSE"><img src="https://img.shields.io/badge/license-GPL--3.0-blue?style=flat-square" alt="GPL-3.0"></a>
</p>

<p align="center">
  <a href="https://github.com/shivytyahoo/YouGlideTube-Lite/releases/tag/v0.0.2"><b>⬇️ Download YouGlideTube Lite 0.0.2 Stable</b></a><br>
  <sub><code>YouGlideTubeLite.apk</code> · one universal APK for Android phones and Android TV · Android 8.0 (API 26) or newer</sub>
</p>

## About

**YouGlideTube Lite** is the lightweight edition of
[YouGlideTube](https://github.com/shivytyahoo/YouGlideTube), by
[Shivyt](https://github.com/shivytyahoo). It is a fast, clean YouTube
client written entirely by hand in plain Java with Android Views — no
Compose, no Hilt, no Room, no Coil, no Ktor/OkHttp, no Paging, no
WorkManager, no AppCompat. The only library family in the app is
Media3 ExoPlayer (core + DASH + HLS) as the playback engine, because
adaptive 1080p/4K/8K playback, a locking quality menu and live
streams need a real player engine. Everything else — UI, feed,
search, networking (`HttpURLConnection`), JSON (`org.json`),
thumbnails, the InnerTube client, the DASH ladder, the downloader,
the MP4 muxer, sign-in — is hand-written from scratch.

The result is an APK of about **1.3 MB** that stays butter-smooth on
low-end phones and Android TVs, including devices with under 1 GB of
RAM and 2 GB-RAM TVs.

| | |
|---|---|
| **App** | `io.github.shivytyahoo.youglidetube.lite` |
| **Latest release** | [0.0.2 Stable](https://github.com/shivytyahoo/YouGlideTube-Lite/releases/tag/v0.0.2) |
| **Requires** | Android 8.0 (API 26) or newer |
| **TV** | Android TV layout included — same APK, big-screen interface, full D-pad support |
| **License** | GPL-3.0 |

## Why Lite exists

The main YouGlideTube is a full-featured modern app built with Kotlin
and Jetpack Compose. That stack is great on a modern phone, but it
costs size and memory. Plenty of people watch on older phones,
budget devices and 2 GB-RAM Android TVs where every megabyte and
every frame matters.

Lite answers a simple question: **how light can a complete YouTube
client be if every line is written by hand for size and speed?**

- **Tiny install** — about 1.3 MB instead of about 17 MB.
- **Light on RAM** — designed to stay smooth under 1 GB of RAM;
  capped thumbnail cache, one shared player, no framework overhead.
- **Fast on weak hardware** — code-drawn Material 3-style interface
  with zero image/font assets, direct hardware-decoder playback on
  TV, lightest stream chosen at every height.
- **One APK everywhere** — the same file installs on a phone and on
  Android TV, beside the main app if you want both.

## Lite vs YouGlideTube — what is different?

| | YouGlideTube Lite | YouGlideTube (main) |
|---|---|---|
| APK size | **~1.3 MB** | ~17 MB |
| Language / UI | Plain Java + Android Views, hand-written | Kotlin + Jetpack Compose / Material 3 |
| Libraries | Media3 ExoPlayer core + DASH + HLS only | Compose, Hilt, Room, Coil, Ktor/OkHttp, Paging, WorkManager and more |
| Networking / JSON | `HttpURLConnection` + `org.json` (built into Android) | Ktor / OkHttp + serialization |
| Interface assets | Zero image/font assets — icons and surfaces drawn in code | Bundled assets and design resources |
| Target hardware | Low-end phones, under-1 GB RAM devices, 2 GB-RAM Android TV | Modern phones, tablets and Android TV |
| Build | No Gradle — `build.sh` with aapt2 + javac + R8 | Gradle / Android Studio project |
| Package | `io.github.shivytyahoo.youglidetube.lite` | `shivyt.android.glidetube` |

Pick **Lite** if your device is old, short on storage or RAM, or you
just want the smallest possible app that still does everything.
Pick the **main app** if you want the richest interface polish and
your device has room to spare. Both install side by side.

## Qualities — why it feels fast and light

- **~1.3 MB APK** — installs in seconds, fits phones that are nearly
  full, updates download fast even on slow data.
- **Smooth under 1 GB RAM** — one shared player for Watch, miniplayer
  and PiP, capped thumbnail cache, no framework overhead, code-drawn
  interface with zero image/font assets.
- **Butter-smooth on 2 GB-RAM Android TV** — direct hardware-decoder
  surface on TV, lightest stream at every height, 1080p and 4K
  playback without buffering on a 4K TV.
- **Instant playback** — keep-alive segment fetching (one connection
  reused instead of a new handshake per chunk), buffer that banks
  far ahead, sustained-speed bandwidth estimate so Auto never climbs
  onto a quality your connection cannot hold.
- **Video always plays** — if one source is gated, the app silently
  falls back through clients until one plays; there is no
  "blocking this network" screen.
- **Manual quality stays locked** — pick 1080p, 4K or 8K (4320p) and
  it stays there and keeps trying; only Auto adapts. Auto is capped
  by your display height.
- **Clean, modern look** — hand-drawn Material 3-style interface:
  small pretty icons, floating pill bottom navigation, clean top
  bar with search, bell badge, settings and your profile photo,
  minimal player with everything inside Player Settings.
- **No clutter** — simple quality names, no stream links on screen,
  numeric progress on long operations, cancel that acts instantly.
- **Private by design** — guest mode with on-device recommendations,
  backups never contain credentials, diagnostics you can save and
  inspect yourself.
- **One APK for phone + TV** — same file, phone layout on phone,
  full D-pad TV layout on TV, installs beside the main app.

## Features — the full list

Lite aims for complete feature parity with the main YouGlideTube,
every line hand-written:

### Playback
- Adaptive DASH playback up to 4320p (8K), Auto quality + manual
  quality lock, lightest codec per height (AV1 → VP9 → H.264)
- Silent self-heal: client-ladder fallback, session refresh, never a
  blocking screen
- Background audio + media notification with title, thumbnail and
  actions; lock-screen controls
- Picture-in-picture with actions, auto-enter on Home
- In-app miniplayer: collapse the video to a dock and keep browsing,
  tap to expand at the same position
- Immersive fullscreen, rotation handling
- Resize modes: Fit / smart Zoom-to-fill (fills the screen in perfect
  aspect ratio) / Stretch / 2x, on phone and TV, animated
- Gestures: double-tap seek, volume/brightness swipes, pinch zoom
  with pan, long-press 2x speed
- Playback speed 0.25x–2x, plus your own speed presets up to 4x
- Subtitles/CC with remembered language; dubbed audio tracks with
  remembered choice
- Chapters list with seek; transcript panel, tap a line to seek
- Queue: play next, add to queue, reorder, autoplay toggle
- Loop / repeat one / repeat all / shuffle
- Sleep timer: minutes or end of video
- Equalizer: bands, bass boost, virtualizer;
  loudness normalisation
- HDR and 60 fps badges when the screen supports them
- Live streams: low-latency playback, LIVE badge, DVR seek, live
  chat read/send
- Upcoming/premiere countdown
- SponsorBlock auto-skip with category choices, segment submit and
  voting, DeArrow titles/thumbnails,
  Return YouTube Dislike counts
- Share at timestamp, tappable description timestamps and hashtags
- "Made with AI" label, AI content filter, Auto-dubbed label

### Feed and discovery
- Guest home feed: works without sign-in, endless scroll, fresh
  videos on every Home tap
- On-device guest recommender: greeting, Continue watching, Your
  interests, Discover — all local, nothing leaves the device
- Signed-in server home feed (signed-in means server feed only)
- Home topic chips: All, Music, News, Sports, Gaming and more
- Explore page with trending/news/live/gaming/sports shelves
- Subscriptions feed with channel quick-access row, manage and
  sort channels, Shorts shelf, refresh status
- Optional muted feed previews on the focused/top card
- Search with filters (type, duration, upload date, sort),
  suggestions and persistent search history
- Channel pages: Videos / Shorts / Playlists / Posts / About tabs,
  Latest/Popular sort, subscribe with bell state
- Community posts: text, image and poll posts
- Playlists and mixes/radio playback; create account playlists,
  set privacy, reorder and remove videos
- Continue-watching progress with resume position

### Shorts
- Vertical swipe player on phone, D-pad Shorts on TV
- Like/dislike, comments, share, save, subscribe from the rail
- Transparent comments sheet over the Short: like, reply, reply
  threads, edit/delete your own, post feedback with no duplicates
- Quality lock for Shorts, seek bar
- Shorts shelves in Home, Search and Channel

### Comments and community
- Transparent comments sheet on Watch, Shorts and channel Posts
- Like/dislike with counters, reply, view-replies threads,
  reply-to-reply, edit/delete your own comments
- Top / Newest / Oldest / Timed sorting, pagination, pinned comments
- Channel Posts engagement: post like/dislike, post comments, poll
  voting
- Live chat read/send

### Account and library
- Sign-in both ways: TV device-code login and WebView web login;
  guest mode always works
- Multiple accounts with switcher, account page with photo, name
  and handle
- Like/dislike videos, subscribe/unsubscribe
- Save to Watch Later and playlists; rename/delete/move
  server playlists, local playlists
- History with account sync, pause history, clear history
- Library: liked, playlists, downloads, local media, history
- Notifications inbox with unread badge; new-upload notifications
- Share video/channel/playlist; open YouTube links and share-into
  the app

### Downloads and offline
- Download up to 8K as a single merged MP4 (never separate files,
  never MKV), AAC-preferred audio, hardware-player-friendly file
  structure
- Quality choice, audio-only download
- Downloads manager: queue, numeric % progress, pause/resume from
  the same byte, instant cancel from app or notification, retry,
  delete
- Clip download (start/end segment only)
- Multi-audio downloads in one MP4, subtitle .srt file beside the
  video, and per-channel auto-download of new uploads
- Your choice of download folder, offline playback inside the app
- Local media player for videos/music already on the device

### Music
- Real YouTube Music home, Explore, Charts, New releases and Moods
  shelves, artist pages, album and playlist pages
- Music player with animated cover art, queue and audio-quality
  setting
- Song recognition from the microphone
- Lock-screen player with artwork, controls and synced lyrics
- Lyrics with matching for the right song and language,
  romanisation and share cards
- ListenBrainz and Last.fm scrobbling (Last.fm uses your own
  API key and secret from last.fm/api)

### Settings and system
- Settings: grouped cards, icons, search
- Appearance themes with a custom theme editor, system fonts,
  navigation order, global theme background, language/region,
  content settings, playback and buffer settings, speed presets,
  HTTP/SOCKS proxy for app requests and downloads (playback
  streams stay direct),
  notification settings, privacy controls
- Backup/restore of settings to one file (never credentials)
- Person profiles with PIN gate, wellbeing watch-time stats,
  battery saver
- Onboarding with interests
- In-app updater with numeric download progress
- Diagnostics with one-tap Save to a file and Share
- Home-screen widgets (now playing, recent)
- Android Auto browse and search
- Cast / DLNA to TV with remote controls (play/pause, seek,
  volume, mute, stop)
- Crash recovery and safe startup

### Android TV
- Full D-pad interface: left rail, rows scrolling right and down,
  visible focus ring on every screen and dialog
- Down while watching opens Up Next suggestions; long suggestion
  rows that keep loading
- TV player controls like the official TV app, in our own theme
- TV-code sign-in, TV keyboard, live chat, equalizer, Shorts,
  comments — everything reachable by remote
- Light enough for 2 GB-RAM TVs, 1080p/4K hardware playback

## Honest limits

- 4K/8K playback needs a hardware decoder in your device; if the
  hardware cannot decode it, no app can make it smooth.
- Some engagement actions (post like/comment tokens) need the web
  login session; with TV-code login only, the server may not offer
  them and the app says so plainly instead of faking it.
- Like/subscribe initial state is kept locally, because the server
  offers no read API for it.
- Chromecast is not included: the Cast SDK does not fit Lite's
  size budget, so casting uses DLNA, which most smart TVs support.
- Song recognition needs microphone permission and a network match;
  quiet or obscure audio may return no match.
- Last.fm needs your own API key and secret; none is bundled.

## Install

1. Download `YouGlideTubeLite.apk` from the
   [latest release](https://github.com/shivytyahoo/YouGlideTube-Lite/releases).
2. Allow installing from your browser/file manager if Android asks.
3. Install — it sits beside the main YouGlideTube, nothing is
   replaced.

## Build from source

No Gradle. You need a JDK and the Android SDK (build-tools +
platform). The script downloads the Media3 AARs it bundles, compiles
resources with aapt2, compiles Java with javac, shrinks and dexes
with R8, then zipaligns and signs:

```bash
git clone https://github.com/shivytyahoo/YouGlideTube-Lite.git
cd YouGlideTube-Lite
./build.sh
```

`ANDROID_SDK` and `JAVA_HOME` environment variables can point at your
SDK/JDK; otherwise the script looks in `~/workspace/.cache/`. On first
build it generates `keystore/lite.keystore` (never committed) — keep
that file, because updates must be signed with the same key.

## Credits and thanks

- **Shivyt** ([@shivytyahoo](https://github.com/shivytyahoo)) —
  creator of YouGlideTube and YouGlideTube Lite.
- The main [YouGlideTube](https://github.com/shivytyahoo/YouGlideTube)
  is the proven reference for behaviour and method; Lite's code is
  written fresh by hand from those concepts.
- [Media3 ExoPlayer](https://github.com/androidx/media) — the one
  library family used, as the playback engine.

## License

GNU General Public License v3.0 — see [LICENSE](LICENSE).
