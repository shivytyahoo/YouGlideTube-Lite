# YouGlideTube Lite

The lightest YouTube app we can make: plain Java and Android Views,
hand-written from scratch, one APK for Android TV and phone, built to
stay butter-smooth on devices with under 1 GB of RAM.

Everything is hand-written — UI, feed, search, network, thumbnails,
InnerTube client, DASH ladder, downloader, MP4 muxer, sign-in — with
exactly one library family: Media3 ExoPlayer core + DASH + HLS as
the playback engine (adaptive 1080p/4K with a locking quality menu
and live streams need it).
No Compose, Hilt, Room, Coil, Ktor, OkHttp, Paging, WorkManager or
AppCompat. Networking is HttpURLConnection, JSON is org.json, both
built into Android. The APK is about 1 MB.

Current version: **0.0.2 Stable** (versionCode 38), package
`io.github.shivytyahoo.youglidetube.lite`, minSdk 26. The sections
below are the per-release history, newest first.

## 0.0.2 Stable — full audit: TV, comments, posts, parity

- TV focus is visible and contained: icon/avatar focus rings now
  redraw the moment focus moves, comment and player panels keep the
  D-pad inside them, scroll containers no longer swallow focus
  invisibly, diagnostics fits short TVs, and the Shorts rail fits
  360dp-high screens. TV boxes that report normal UI mode are now
  recognised as TVs.
- Comments and posts: a just-posted comment now appears at once
  instead of hiding behind a stale cache, own-comment rows bind to
  the real server row so edit/delete/like/reply work, post and poll
  votes ignore double-taps, dismissed notifications stay dismissed,
  and comment/post notifications open the right place.
- Playback is exactly the proven 0.0.1 method, untouched by the
  audit and parity work.
- Parity wiring: guest Continue watching / Because you watched
  shelves now show on Home, ListenBrainz scrobbling actually fires
  from Music, and home-screen widgets refresh on play/pause and
  history changes. README feature list corrected to match the app.
- Parity completion (same-version update): optional muted feed
  previews; song recognition, lock-screen
  player, Last.fm, lyrics romanisation/share cards, animated
  artwork, real YouTube Music shelves and artist pages; custom
  theme editor, fonts, navigation order, global theme background,
  proxy settings for app requests/downloads and speed presets; subscriptions manage/sort; account playlist
  create/privacy/reorder; multi-audio and subtitle-file downloads
  and per-channel auto-download; DLNA cast remote controls;
  SponsorBlock categories and segment submit. Comment fixes:
  nested-reply
  binding, stale write-token refresh, working Oldest sort,
  post-comment sort chips and TV reply actions, vote guards, and
  the AI filter on Home/Search/Channel. Chromecast remains DLNA
  only because the Cast SDK does not fit the size budget.

## 0.0.1 Stable — full TV audit (same-version update)

Tapping a different video inside a channel while a video was already
playing did nothing: the current video just kept playing, however
many times the other video was tapped. The watch page now keeps the
video you tapped instead of snapping back to the one already playing
while the new stream loads. Up Next taps were never affected.

On TV the remote could go dead during playback: Down sometimes did
not open Up Next, and Left/Right often did nothing with no selection
anywhere, then keys worked again after a while. The player now owns
the remote keys itself instead of depending on which view happens to
hold focus — Down always opens Up Next, Left/Right always seek or
move the visible selection, and focus can no longer escape to an
invisible trap.

Every TV screen was then audited by remote and fixed: comment
actions reachable by OK in Watch, Shorts and channel Posts; controls
return after dialogs; holding OK no longer repeats; Up Next autoplay
and endless lists no longer stall; reopening a video keeps comments
and suggestions loading; Shorts rail fits small TVs, Auto quality
reaches 720p/1080p on TV, a frozen loop frame recovers itself, and
Shorts gained a speed option. Home, Explore, Channel (new Home tab
and Videos sort), Music, Library, Downloads, local media, Settings
and Extras all got the same treatment: focus always visible and
reachable, no dead buttons, async loads no longer steal the remote,
empty screens offer a way forward, diagnostics and backup save
straight to Downloads on TV, and the Mono theme no longer hides the
focused label.

## What is in 0.2.2 (top bar, account photo, Shorts, player, comments)

Top-bar actions are flat 40dp icon targets with 22dp glyphs and even
4dp spacing — no oversized tonal circles — and the search pill and its
search/filter buttons share one aligned height. After sign-in (TV code
or web) the top bar shows the real account profile photo in a 32dp
circle (initial-letter disc as fallback); tapping it opens the account
menu with photo, name, handle, switch account and sign out. The
TV-code identity now parses the profile photo from the account item
(it previously fetched the name only, so the generic person icon
stayed forever).

Shorts matches the official/main app layout: a right rail of small
circular icon buttons (48dp, translucent dark circle, white glyph,
11sp count label under) for Like, Dislike, Comments, Share and Save,
channel avatar with a subscribe + badge at the rail foot, no Prev/Next
pills (swipe on phone, D-pad up/down on TV, right focuses the rail),
a small X close icon top-left, handle + Subscribe as one compact row
bottom-left above a 2-line title, and a thin progress bar at the very
bottom.

- Bottom navigation is compact (56dp + insets, 22dp glyphs, subtle
  selected pill); the top bar shows only the YouGlideTube logo mark,
  no written title.
- Comment writing fixed: the comments section identifies itself by
  sectionIdentifier "comment-item-section" (and TV targetId
  "comment-item-section-target"), which the old finder missed, so
  every video looked like comments were off. The create token now
  uses the main-app ladder: every createCommentParams candidate from
  the signed watch response and the comments section is tried in
  order. Inline composer (avatar + field + Post) in the comments
  panel; "turned off" only when truly off; exact server errors go
  to Diagnostics.
- Player interface in the reference layout (hand-written): collapse
  chevron top-left; PiP/Cast/Sleep/Settings small plain glyphs
  top-right in fullscreen/TV; centre Previous | Play in a
  translucent circle | Next; time pill bottom-left; quality pill
  (FHD/4K/8K) + fullscreen circle bottom-right; thin seek line at
  the bottom edge. Portrait keeps only collapse + Settings on the
  video; Quality/CC/Audio/Fullscreen and all actions sit below.
- Below the player: title + views/date, channel row (circular
  avatar, bold name, subscriber count, Subscribe pill), action
  chips (Like/Dislike with counts, Save, Download, Share, Clip...),
  and a comments preview card that opens full comments.

- Reference-matching screens (hand-written, zero new assets):
  top bar logo + wordmark + Lite tag with Search / bell badge /
  Settings / avatar; floating pill bottom nav (icon-only, selected
  filled circle); comments bottom sheet with Top/Newest/Oldest/
  Timed sorts that actually work; Shorts plain-icon rail with
  channel/title/views/audio meta; Music shelves (Charts, Top
  artists with blob avatars, New releases, Forgotten favorites,
  Listen together) + mic FAB; Subscriptions quick-access row,
  refresh status and Shorts shelf above the feed.

## What is in 0.2.1 (player fit, icons, playlists, PiP, music)

Player overlay refitted to official proportions: thin 3dp seek track
(4dp TV) with 13dp thumb inside a 24dp touch target, compact 72dp
bottom bar (96dp TV), 24dp glyphs in 40dp targets, quality label
inside the bar, captions clear of the controls and dropping down
when they hide, gradient top scrim with back button in fullscreen.
Also fixes a BadTokenException crash: every dialog/toast now goes
through an activity-alive safe-show helper, so async results landing
after leaving a screen can no longer crash the app.

Playlists are proper cards everywhere (channel tab, search, Library)
with thumbnail, count badge and a Playlist screen (Play all, Shuffle,
tap plays with the rest queued); public playlists open as guest.
Channel avatar is circular and the description expands on tap.

A full hand-drawn icon set (metaphors studied from the main
YouGlideTube Material symbols, redrawn in canvas code, zero assets):
bottom navigation is icon + label with a selected pill and never
truncates, the phone top bar is a compact 48dp logo + icon actions
with an overflow menu (the duplicated pill row is gone, feed starts
near the top), and watch chips, channel tabs, settings rows, Shorts
rail and dialogs are icon-first.

Picture-in-picture now swaps to a bare surface-only container before
entering PiP, so the window shows video only. Music gained a full
options row (like/dislike, download, share, save, queue, shuffle,
repeat off/all/one, sleep timer, equalizer, audio quality, artist,
lyrics on/off), tap-a-lyric-line to seek, and lyrics matching now
verifies title + artist + duration + script before accepting, so a
Hindi song no longer gets Japanese lyrics; no confident match shows
"Lyrics not found". A user-cancelled download is logged as info, not
a failure.

## What is in 0.2.0 (full-parity round)

Everything from the main YouGlideTube feature list, concepts taken
from the main app and hand-written here in plain Java: Shorts,
like/dislike/subscribe, comments (read + write), live chat, live
streams (HLS), playlists + Library, Settings, SponsorBlock, DeArrow,
Return YouTube Dislike, Music mode with synced lyrics, downloads
manager + clip download, local media, notifications check + inbox,
search filters/suggestions/history, channel tabs, queue, sleep
timer, chapters, transcript, equalizer, resize modes, HDR badges,
Android Auto, DLNA cast, multi-account, history sync, backup/restore,
profiles + PIN, wellbeing, themes, widgets, updater, onboarding and
crash recovery. The look is a hand-written Material 3-style design
system (tonal surfaces, pill navigation, 14-22dp radii, code-drawn
icons/gradients/ripples) with zero image or font assets. Feature-by-
feature status against the 100-item inventory is in PARITY.md.

Earlier prototype features (still present):

- Home guest feed (server feed when it answers, starter-topic searches
  plus related-to-last-watched otherwise), Search with pagination,
  local watch History
- Watch page with adaptive DASH playback, transparent icon overlay on
  the video (Previous, -10s, big Play/Pause, +10s, Next in the centre;
  seek bar plus Quality/CC/Audio/Download/Fullscreen icons along the
  bottom), quality menu (Auto + every real height including 4320p; a
  manual choice locks at that height and never steps down, Auto is
  capped at the display height), subtitles with remembered language,
  audio-language choice incl. dubbed tracks, description with
  views/date/likes, tappable channel row, Up Next, playback speed,
  PiP and Share on phone, swipe right side for volume / left side for
  brightness, double-tap sides to seek, immersive landscape fullscreen
- Channel screen (avatar, name, subscriber count, uploads with
  pagination) from any channel name/avatar tap, or long-press OK on a
  focused TV card
- About section (rail on TV, top bar on phone): icon, version,
  "Developed by shivytyahoo", GitHub links. The launcher icon and TV
  banner use the main YouGlideTube icon
- System-bar insets respected on every screen (nothing under the
  status/navigation bars); fullscreen hides the bars immersively
- Downloader up to 8K/4320p when the source has it: quality picker
  with real heights and sizes, audio-only option, video+AAC audio
  merged into a single MP4 by our hand-written muxer (never separate
  files, never MKV, audio never re-encoded), chunked ranged download
  with same-itag alternate sources and one re-extract on HTTP 403,
  numeric progress %, pause/resume from the same byte, immediate
  cancel, foreground-service notification with Pause/Resume/Cancel,
  user-choosable folder (SAF) with Downloads/YouGlideTubeLite fallback
- Google sign-in both ways: TV device-code login (big code on screen,
  approve at google.com/device) and WebView web login (session cookies
  + SAPISIDHASH). Guest mode keeps working fully without login;
  signed in, Home and Subscriptions come from the server feed only.
  Account name shows in the rail/top bar; sign-out included. Tokens
  and cookies are stored only in app-private storage, encrypted with
  an AndroidKeyStore AES-GCM key, and never logged
- TV layout with left rail (Home, Search, Subscriptions, History,
  Sign in; middle section scrolls on short viewports, logo and version
  pinned in the overscan-safe area), fullscreen player with overlay
  controls and an Up Next panel, and a thick white focus ring on every
  card, row, button and dialog option; dialogs open focused on the
  current selection
- Phone layout with top bar, inline search, tabs, and a watch page
  with Up Next below (or beside, in landscape)
- Small capped thumbnail cache (20 MB memory, 24 MB disk, downsampled
  to card size), no feed-preview autoplay, capped pagination, player
  buffer caps (64 MB byte cap) so RAM stays controlled

(Historical note for 0.1.0: comments, SponsorBlock, lyrics,
notifications, Shorts and like/subscribe arrived in later rounds.)

## Playback and download route

A minted visitor identity plus a short ladder of first-party clients
(VISIONOS, IOS_PRODUCER, ANDROID_VR) whose player answers carry direct
stream URLs — the same method LinkGrab uses. Playback builds one
adaptive DASH ladder straight into Media3's manifest model from each
format's init/index byte ranges; H.264 + AAC are preferred at every
height they cover for weak hardware decoders, VP9/AV1 rungs are kept
above the highest H.264 height. If a client's streams are refused,
the next client is tried silently at the same position; only total
failure shows a plain retry error. Downloads merge the same formats
with the hand-written MP4 muxer proven in LinkGrab (8K AV1 + AAC).

Honest limit: 4K/8K playback needs the device's hardware decoder;
a light app cannot make a weak chip decode 4K. Downloading 8K works
regardless of the decoder.

## Build

No Gradle. `build.sh` downloads only the needed Media3 AARs (core,
container, datasource, decoder, extractor, database, exoplayer,
exoplayer-dash, exoplayer-hls) and their small transitive jars into `libs/`, then
builds with aapt2 + javac + R8 (shrink/obfuscate, Media3 consumer
rules included) + zipalign + apksigner, using the SDK in
`~/workspace/.cache/android-sdk`.

```sh
./build.sh
```

Output: `YouGlideTubeLite.apk`, package
`io.github.shivytyahoo.youglidetube.lite`, version 0.5.2
(versionCode 35), minSdk 26.
It installs beside the main YouGlideTube app. The signing keystore is
`keystore/lite.keystore` — keep it; updates need the same key.

## Tests / proof

- `tests/probe_endpoints.py` — runs the app's InnerTube requests from
  a server: visitor identity, search, up-next, player formats per
  client (heights, DASH byte-range validity), ranged GETs on stream
  URLs, 8K formats, device-code sign-in shape
- `tests/run-mp4-muxer-test.sh` — JVM harness for the MP4 muxer
  (plain, B-frame reorder, moov beyond 16 MB), validates box
  structure and fully decodes the output

Builds are compiled on a server and never device-tested by the
builder; the user is the tester.
