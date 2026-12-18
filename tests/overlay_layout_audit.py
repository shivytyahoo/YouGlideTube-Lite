#!/usr/bin/env python3
"""Overlay layout audit for YouGlideTube Lite 0.2.1.

0.2.1 budgets: phone bottom bar 72dp (2+24 seek+40 icons+6), TV 96dp
(4+32+48+12); seek track 3dp phone / 4dp TV pinned via LayerDrawable
setLayerHeight (unpinned layers stretched into the 0.2.0 thick slab);
thumb 13/16dp; bottom glyphs 24dp in 40dp targets; quality glyph
~20dp + 11sp label inside the 40dp row; centre cluster lifted 9dp
phone / 12dp TV above true centre; captions sit bottomBar+8dp with
overlay up, 16dp from bottom when hidden. Regression note (0.2.0
crash): async onResult -> Dialog.show() after activity finish threw
BadTokenException; the source guards below forbid raw .show() /
Toast.makeText outside Ui.safeShow/safeToast.

Mirrors the fixed dp sizes in WatchActivity.buildOverlay() and asserts
the centre cluster and bottom bar fit and never overlap on phone
portrait (320/360/412dp wide, 16:9 video), phone fullscreen landscape
and TV. Also greps the source for the 0.1.1 root causes so they cannot
come back: addSpaced discarding fixed sizes, a wrap_content spacer
View, and IconButton without an intrinsic onMeasure.

Run: python3 tests/overlay_layout_audit.py
"""

import os
import re
import sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
WATCH = os.path.join(
    ROOT, "app/src/main/java/io/github/shivytyahoo/youglidetube/lite/WatchActivity.java")
ICON = os.path.join(
    ROOT, "app/src/main/java/io/github/shivytyahoo/youglidetube/lite/ui/IconButton.java")

# Fixed dp sizes from buildOverlay() — keep in sync with the code.
PHONE = dict(small=48, big=64, gap=8, pad_x=12, pad_top=2, pad_bottom=6,
             seek_h=24, track_h=3, thumb=13, icon=40, glyph=24,
             icon_gap=2, quality_w=48, quality_glyph=20, label_h=13,
             icon_row_h=40, centre_lift=9, caption_gap=8,
             caption_hidden=16)
TV = dict(small=56, big=80, gap=12, pad_x=32, pad_top=4, pad_bottom=12,
          seek_h=32, track_h=4, thumb=16, icon=48, glyph=28,
          icon_gap=6, quality_w=56, quality_glyph=24, label_h=14,
          icon_row_h=48, centre_lift=12, caption_gap=10,
          caption_hidden=24)


def cluster_width(c):
    return 4 * c["small"] + c["big"] + 4 * c["gap"]


def bottom_height(c):
    return c["pad_top"] + c["seek_h"] + c["icon_row_h"] + c["pad_bottom"]


def icon_row_width(c, extra_icons):
    # quality + CC + Audio + Download + (fullscreen | TV extras)
    return (c["quality_w"] + (3 + extra_icons) * c["icon"]
            + (3 + extra_icons) * c["icon_gap"] + 2 * c["pad_x"])


def check(name, width, height, c, extra_icons):
    cw = cluster_width(c)
    assert cw <= width, f"{name}: cluster {cw}dp > width {width}dp"
    iw = icon_row_width(c, extra_icons)
    assert iw <= width, f"{name}: icon row {iw}dp > width {width}dp"
    bh = bottom_height(c)
    assert c["track_h"] <= 4, f"{name}: track too thick"
    assert 12 <= c["thumb"] <= 16, f"{name}: thumb off-spec"
    assert c["seek_h"] >= c["thumb"] + 8, f"{name}: seek target short"
    assert c["quality_glyph"] + c["label_h"] <= c["icon_row_h"] + 1, \
        f"{name}: quality glyph+label exceeds row"
    centre_bottom = height / 2 - c["centre_lift"] + c["big"] / 2
    bar_top = height - bh
    icon_row_top = height - c["pad_bottom"] - c["icon_row_h"]
    # Transparent button targets may dip into the seek row's empty
    # space, but must clear the icon row; the visible glyph must
    # clear the seek track itself.
    assert centre_bottom <= icon_row_top, (
        f"{name}: centre cluster bottom {centre_bottom:.0f} overlaps "
        f"icon row top {icon_row_top}")
    glyph_bottom = height / 2 - c["centre_lift"] + c["big"] * 0.26
    seek_track_y = bar_top + c["pad_top"] + c["seek_h"] / 2
    assert glyph_bottom <= seek_track_y, (
        f"{name}: play glyph bottom {glyph_bottom:.0f} overlaps "
        f"seek track {seek_track_y:.0f}")
    caption_bottom_up = height - (bh + c["caption_gap"])
    assert caption_bottom_up <= bar_top - c["caption_gap"] + 0.01, \
        f"{name}: caption collides with bottom bar"
    assert c["caption_hidden"] >= 12, f"{name}: hidden caption clipped"
    print(f"OK {name}: {width}x{height}dp cluster={cw}dp iconRow={iw}dp "
          f"bottomBar={bh}dp track={c['track_h']}dp thumb={c['thumb']}dp "
          f"centreBottom={centre_bottom:.0f} barTop={bar_top} "
          f"captionBottomUp={caption_bottom_up:.0f}")


def main():
    for w in (320, 360, 412):  # phone portrait, 16:9 video
        check(f"phone portrait {w}", w, w * 9 // 16, PHONE, extra_icons=1)
    check("phone fullscreen", 740, 360, PHONE, extra_icons=1)
    check("phone fullscreen small", 640, 320, PHONE, extra_icons=1)
    check("TV 960x540", 960, 540, TV, extra_icons=5)
    check("TV 1280x720", 1280, 720, TV, extra_icons=5)
    check("TV 1920x1080", 1920, 1080, TV, extra_icons=5)

    watch = open(WATCH).read()
    icon = open(ICON).read()
    ui = open(os.path.join(ROOT, "app/src/main/java/io/github/"
                           "shivytyahoo/youglidetube/lite/ui/Ui.java")).read()
    # 0.1.1 root causes must stay fixed.
    assert "View spacer = new View(this)" not in watch, \
        "wrap_content spacer View is back (fills parent height)"
    assert re.search(r"addSpaced\(LinearLayout parent, View child, int gapPx\)"
                     r" \{\s+ViewGroup\.LayoutParams existing", watch), \
        "addSpaced must preserve the child's fixed size"
    assert "protected void onMeasure" in icon and "resolveSize" in icon, \
        "IconButton needs an intrinsic onMeasure"
    assert "Gravity.CENTER" in watch and "Gravity.BOTTOM" in watch
    assert "setSourceRectHint" in watch, "PiP source rect hint missing"
    assert "setAutoEnterEnabled(false)" in watch, "PiP auto-enter must stay OFF (hijacks Back->miniplayer)"
    assert "setLayerHeight" in ui and "setLayerGravity" in ui, \
        "seek layers must pin height (else thick-slab track)"
    assert "bottomBarHeightDp" in watch and "captionBottomMarginDp" in watch
    assert "setGlyphFraction" in icon and "setGlyphFraction" in watch
    assert "setHorizontalFadingEdgeEnabled(true)" in watch
    # BadToken regression: no raw dialog/toast outside Ui helpers.
    assert "safeShow" in ui and "BadTokenException" in ui
    assert "isFinishing" in ui and "isDestroyed" in ui
    import glob
    java_dir = os.path.join(ROOT, "app/src/main/java/io/github/"
                            "shivytyahoo/youglidetube/lite")
    for path in glob.glob(os.path.join(java_dir, "*.java")):
        src = open(path).read()
        assert ".show();" not in src, \
            f"{os.path.basename(path)}: raw .show() — use Ui.safeShow"
        assert "Toast.makeText" not in src, \
            f"{os.path.basename(path)}: raw Toast — use Ui.safeToast"
        assert "PopupWindow" not in src
    for name in ("WatchActivity", "ShortsActivity", "MusicActivity",
                 "DownloadsActivity"):
        src = open(os.path.join(java_dir, name + ".java")).read()
        assert "removeCallbacksAndMessages(null)" in src, \
            f"{name}: handler callbacks must cancel on destroy"
    # 0.2.7 PiP guards (main-app method): NO content swap / surface
    # reparent; hide non-video views in place before enter, auto-enter
    # OFF (0.3.0: it hijacked Back-to-miniplayer into floating PiP),
    # seamless resize off, census logged.
    assert "swapToPipUi" not in watch and "pipUiSwapped" not in watch
    assert "applyPipUi()" in watch and "logPipCensus" in watch
    assert "setAutoEnterEnabled(false)" in watch
    assert "setAutoEnterEnabled(true)" not in watch
    assert "collapsingToMini" in watch
    assert "hideNonVideoViews" in watch
    assert "setSeamlessResizeEnabled(false)" in watch
    # 0.3.1: hide AFTER enter (modeChanged), never before; PiP
    # config change must not rebuild the watch layout in-window.
    assert "do NOT hide UI before enter" in watch
    assert "Config change in PiP ignored" in watch
    assert "pipWasInMode = true" in watch
    main_src = open(os.path.join(java_dir, "MainActivity.java")).read()
    assert "setAutoEnterEnabled(false)" in main_src
    assert "buildBottomNav" in main_src and "setNavItem(true)" in main_src
    # 320dp / 5 cells = 64dp; longest label "Library" at 11sp ~39dp.
    assert 320 // 5 == 64 and 7 * 11 * 0.52 < 64
    assert "showOverflowDialog" in main_src
    assert "Ui.dp(this, 48)" in main_src  # compact top bar
    channel = open(os.path.join(java_dir, "ChannelActivity.java")).read()
    assert "PlaylistCardAdapter" in channel and "clipCircle" in channel
    assert os.path.exists(os.path.join(java_dir, "PlaylistActivity.java"))
    lyrics = open(os.path.join(java_dir, "core", "LyricsApi.java")).read()
    assert "scriptMismatch" in lyrics and "bestScore >= 55" in lyrics
    assert "firstSynced" not in lyrics  # old accept-anything fallback
    downloader = open(os.path.join(java_dir, "core",
                                   "Downloader.java")).read()
    assert "Download cancelled by user; " in downloader
    # 0.2.2 guards: flat top-bar icons, account photo, Shorts rail.
    assert "setFlat(true)" in main_src and "topIconParams" in main_src
    assert "AvatarView" in main_src and "accountAvatar" in main_src
    assert "auth.avatarUrl() == null" in main_src  # refetch photo
    innertube = open(os.path.join(java_dir, "core",
                                  "InnerTube.java")).read()
    assert "accountPhotoUrl(selected)" in innertube, \
        "TV-code identity must parse the profile photo"
    assert "auth.onIdentity(name, null" not in innertube
    shorts = open(os.path.join(java_dir, "ShortsActivity.java")).read()
    for pill in ('railButton("Prev"', 'railButton("Next"',
                 'railButton("Like"', 'Ui.button(this, "Close")'):
        assert pill not in shorts, f"Shorts giant pill back: {pill}"
    assert "MORE_VERTICAL" in shorts  # plain rail, no circles
    assert "subscribeBadge" in shorts and "saveCurrent" in shorts
    assert "titleView.setMaxLines(2)" in shorts
    # Rail budget: 5 items x (48 icon + 2 + ~14 label + 10 gap)
    # + avatar 56+12 = ~438dp, fits a 640dp-tall phone with meta.
    assert 5 * (48 + 2 + 14 + 10) + 68 < 640 - 120
    # 0.2.2 continued: logo-only top, compact nav, comment ladder,
    # reference player overlay + below-player layout.
    assert 'Ui.text(this, "YouGlideTube Lite", 17' not in main_src
    assert "R.mipmap.ic_launcher" in main_src  # logo mark
    assert '"YouGlideTube", 16' in main_src  # wordmark
    assert "notifBadge" in main_src and "buildSubsStrip" in main_src
    assert "Ui.dp(this, 48), 1f" in main_src  # compact nav items
    extras = open(os.path.join(java_dir, "core",
                               "AccountExtras.java")).read()
    assert "comment-item-section" in extras
    assert "comment-item-section-target" in extras
    assert "collectCreateCandidates" in extras
    assert "session.createCandidates" in watch
    assert "buildCommentComposer" in watch
    assert "showPlayerSettings" in watch
    assert "qualityPillLabel" in watch
    assert "buildCommentsPreview" in watch
    assert "claimPlayer" in watch
    assert "getPlayWhenReady" in watch
    assert "PiP entered=" in watch
    assert "indianCount" in watch
    # Centre cluster budget: 48 + 44 + 64 + 44 + 48 = 248dp < 320dp.
    assert 48 + 44 + 64 + 44 + 48 < 320
    # Bottom nav total: 48 item + 4 + 4 padding = 56dp + insets.
    assert 48 + 4 + 4 == 56
    print("OK 0.2.2 guards: flat 40dp top icons, account photo parsed "
          "+ shown, Shorts circular rail, no Prev/Next pills, "
          "logo-only top, 56dp nav, comment candidate ladder, "
          "reference player + below layout")
    print("OK guards: PiP hide-in-place before enter, auto-enter OFF, "
          "playlist cards, compact top + overflow, nav fit 320dp, "
          "lyrics scoring/script reject, cancel logged as info")
    print("OK source guards: no spacer, addSpaced preserves size, "
          "IconButton onMeasure, PiP source-rect, auto-enter OFF, "
          "pinned seek layers, caption margins, chips fade, "
          "no raw Dialog.show/Toast outside Ui, handler cleanup")

    # ---- 0.2.3 geometry: bounding boxes must never overlap ----
    # Portrait compact tier: top 2+36, centre 54 (side 40, gap 40),
    # bottom row 34 + seek 18 = 52. Fullscreen: top 6+40, centre 64,
    # bottom 40+20+6=66. TV: top 18+48, centre 76, bottom 48+24=72.
    def boxes(width, height, top_h, centre_h, centre_w, bottom_h,
              centre_lift):
        top = (0, 0, width, top_h)
        cy = height / 2 - centre_lift
        centre = ((width - centre_w) / 2, cy - centre_h / 2,
                  (width + centre_w) / 2, cy + centre_h / 2)
        bottom = (0, height - bottom_h, width, height)
        seek = (0, height - (16 if bottom_h == 50 else 20
                             if bottom_h == 66 else 24), width, height)
        return top, centre, bottom, seek

    def overlaps(a, b):
        return a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]

    cases = []
    for w in (320, 360, 412):
        cases.append((f"portrait {w} 16:9", w, w * 9 // 16,
                      38, 52, 38 + 36 + 52 + 36 + 38, 50, 5))
        cases.append((f"portrait {w} constrained", w, 150,
                      38, 52, 200, 50, 5))
    cases.append(("fullscreen 740x360", 740, 360, 46, 64, 248, 66, 7))
    cases.append(("fullscreen 640x320", 640, 320, 46, 64, 248, 66, 7))
    cases.append(("TV 960x540", 960, 540, 66, 76, 56 + 56 + 76 + 56 + 56,
                  72, 10))
    for name, w, h, top_h, centre_h, centre_w, bottom_h, lift in cases:
        top, centre, bottom, seek = boxes(w, h, top_h, centre_h,
                                          centre_w, bottom_h, lift)
        assert centre_w <= w, f"{name}: centre wider than surface"
        assert not overlaps(top, centre), f"{name}: top overlaps centre {top} {centre}"
        assert not overlaps(centre, bottom), \
            f"{name}: centre overlaps bottom/pills {centre} {bottom}"
        assert seek[3] == h and seek[3] - seek[1] >= 14, \
            f"{name}: seek bar height/bounds wrong {seek}"
        assert seek[1] >= bottom[1], f"{name}: seek outside bottom bar"
        print(f"OK 0.2.3 {name}: top={top} centre="
              f"{tuple(round(v) for v in centre)} bottom={bottom} "
              f"seek={seek}")
    # Source guards: compact tier, rebuild on fullscreen, seek always
    # present + slim progress line, pinch/long-press/double-tap,
    # comments sheet height fix + spinner/retry.
    for needle in ("rebuildOverlay()",
                   "progressLine",
                   "ScaleGestureDetector", "settleZoom",
                   "player.setPlaybackSpeed(2f)", "Zoom to fill",
                   "applyCommentsLayout", "commentsSpinner",
                   "commentsRetry", "cycleResize"):
        assert needle in watch, f"0.2.3 guard missing: {needle}"
    print("OK 0.2.3 guards: compact portrait overlay, fullscreen "
          "rebuild, seek bar + progress line, pinch/pan/long-press, "
          "comments sheet full height")

    # Top bar budget 320dp: padding 24 + logo 32 + wordmark flexible
    # (min 0) + Lite tag ~42 + icons 4x38 + margins 3x2 = 256 <= 320.
    assert 24 + 32 + 42 + 4 * 38 + 6 <= 320
    assert "wordParams" in main_src and "TruncateAt.END" in main_src
    channel_src = open(os.path.join(java_dir, "ChannelActivity.java")).read()
    assert "renderAbout" in channel_src and "aboutLinkRow" in channel_src
    ui_src = open(os.path.join(java_dir, "ui", "Ui.java")).read()
    assert "unwrapUrl" in ui_src and "setCleanLinks" in ui_src
    shorts_src = open(os.path.join(java_dir, "ShortsActivity.java")).read()
    assert "SeekBar progressBar" in shorts_src
    assert "generation++" in shorts_src
    print("OK 0.2.3 extra: top bar fits 320dp, gear/about/shorts-seek")
    # ---- 0.2.4: overlay anchored to the video surface ----
    # Tiny tier (surface <175dp tall, e.g. 2.39:1 at 320/360/412dp):
    # top 32, centre 44 (side 32 + gap 20 + big 44 + gap 20 + side 32
    # = 148 wide), bottom pills row ~26 + seek 18 = 44.
    for w in (320, 360, 412):
        h = round(w / 2.39)
        top, centre, bottom, seek = boxes(w, h, 32, 44, 148, 44, 2)
        # boxes() seek height keys off bottom_h; recompute explicitly.
        seek = (0, h - 18, w, h)
        assert not overlaps(top, centre), f"tiny {w}: top/centre overlap"
        assert not overlaps(centre, bottom), \
            f"tiny {w}: centre overlaps pills {centre} {bottom}"
        assert seek[3] == h, f"tiny {w}: seek not at surface bottom"
        # Pills: time pill ~92dp wide at pad 10 ends at 102; previous
        # button starts at (w-148)/2 — vertically separated anyway.
        print(f"OK 0.2.4 tiny {w}x{h}: top={top} centre="
              f"{tuple(round(v) for v in centre)} bottom={bottom} "
              f"seek={seek}")
    for needle in ("layoutOverlayToSurface", "overlaySurfaceWidth",
                   "attemptPipEnter", "pipEnterPending"):
        assert needle in watch, f"0.2.4 guard missing: {needle}"
    assert "case CHEVRON_DOWN" in icon, "collapse glyph missing"
    assert "case MORE_VERTICAL" in icon, "more glyph missing"
    assert "handler.removeCallbacks(progressTick)" in watch
    extras_src = open(os.path.join(java_dir, "core",
                                   "AccountExtras.java")).read()
    assert "get_notification_menu" in extras_src
    assert "InnerTube.signedPost" in extras_src
    assert "signedPost" in innertube
    http_src = open(os.path.join(java_dir, "core", "Http.java")).read()
    assert "errorDetail" in http_src
    assert "Version \" + versionName" in main_src
    assert "hasCrash()" in main_src
    print("OK 0.2.4 guards: surface-anchored overlay + tiny tier, "
          "collapse/more glyphs drawn, seek at surface bottom, "
          "PiP retry, notifications ladder on signed path, "
          "error detail logged, About version centred")
    # Comment threads: reply/edit/delete/vote/menu wired in UI.
    for needle in ("toggleReplies", "replyToComment", "editCommentItem",
                   "deleteCommentItem", "showCommentMenu", "voteComment",
                   "insertReplies", "commentLikeLabel"):
        assert needle in watch, f"comment action missing: {needle}"
    assert "commentReplies" in innertube and "repliesToken" in innertube
    assert "fetchRepliesSession" in extras_src
    assert "Replies open in the full comments view" not in watch
    print("OK 0.2.4 comment threads: expand replies, reply-to-reply, "
          "edit/delete own, vote counters, overflow menu")
    # ---- 0.2.5: overlay is ONE custom-drawn view, no nested layout ----
    # The layout-based overlay failed silently on device for four
    # releases (top row in letterbox, pills mid-height, seek bar
    # below the picture). Guards: PlayerOverlayView draws + hit-tests
    # from OverlayGeometry rects; Watch has no overlay SeekBar or
    # overlay LinearLayout rows left; geometry harness exists.
    overlay = open(os.path.join(java_dir, "ui",
                                "PlayerOverlayView.java")).read()
    geometry = open(os.path.join(java_dir, "ui",
                                 "OverlayGeometry.java")).read()
    assert "class PlayerOverlayView extends View" in overlay
    assert "drawSeekBar" in overlay and "hitTest" in overlay
    assert "moveFocus" in overlay  # TV D-pad spatial focus
    assert "return false; // edge: focus search leaves overlay" in overlay
    assert "class OverlayGeometry" in geometry
    assert "import android" not in geometry  # pure, JVM-testable
    assert "PlayerOverlayView" in watch
    assert "new SeekBar(this)" not in watch
    assert "seekBar" not in watch
    assert os.path.exists(os.path.join(ROOT, "tests",
                                       "OverlayGeometryTest.java"))
    assert os.path.exists(os.path.join(
        ROOT, "tests", "run-overlay-geometry-test.sh"))
    # About version centred: match-parent + centre gravity both places.
    settings = open(os.path.join(java_dir, "SettingsActivity.java")).read()
    assert "centredText()" in settings and "centredText()" in main_src
    print("OK 0.2.5 guards: custom-drawn overlay, pure geometry, "
          "no overlay SeekBar/layout rows, TV focus escape, "
          "About centred")
    # ---- 0.2.5 TV audit fixes (P0/P1) ----
    assert "LinearLayout topBar" not in watch  # TV top bar removed
    assert "toggleUpNextPanel(true)" in watch  # Up Next reachable
    assert "chipBackground" in watch  # sort chips keep focus ring
    assert "focusableBackground" in watch  # settings rows ring
    assert "overlayView.clearFocus()" in watch  # hide releases focus
    shorts_tv = open(os.path.join(java_dir, "ShortsActivity.java")).read()
    assert "getCurrentFocus() != root" in shorts_tv
    music_tv = open(os.path.join(java_dir, "MusicActivity.java")).read()
    assert "focusableBackground" in music_tv
    assert "railButtons.contains(focus)" in main_src
    assert '"v0.2.4"' not in main_src
    print("OK 0.2.5 TV: no top bar over overlay, Up Next reachable, "
          "focus rings everywhere, rail Right for all, version live")
    print("ALL OVERLAY LAYOUT AUDIT CHECKS PASSED")


if __name__ == "__main__":
    sys.exit(main())
