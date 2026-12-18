#!/usr/bin/env python3
"""Live probes for DiscoveryApi routes (YouGlideTube Lite).

Checks the exact InnerTube shapes DiscoveryApi parses:
  * storyboard spec (playerStoryboardSpecRenderer) on WEB + a player client
  * community posts tab (backstagePostThreadRenderer / postRenderer, poll/image)
  * mix / radio (next with playlistId RD<videoId> -> playlistPanelRenderer)
  * live search + live player (isLive, hlsManifestUrl / dashManifestUrl)
  * explore destinations (FEnews_destination, Live/Gaming channel shelves)
  * music home (WEB_REMIX FEmusic_home shelves), hashtag search
Every check is tolerant: it prints what the server actually returned so a
shape change is visible instead of a bare failure. Exit 0 unless the
visitor mint itself fails.
"""
import json
import re
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
WEB_VER = "2.20251203.01.00"
API = "https://www.youtube.com/youtubei/v1/"
MUSIC_API = "https://music.youtube.com/youtubei/v1/"

VISITOR = [None]


def post(path, body, ua=WEB_UA, client_id="1", version=WEB_VER, base=API):
    headers = {"Content-Type": "application/json", "User-Agent": ua,
               "X-YouTube-Client-Name": client_id,
               "X-YouTube-Client-Version": version,
               "Origin": "https://www.youtube.com"}
    if VISITOR[0]:
        headers["X-Goog-Visitor-Id"] = VISITOR[0]
    req = urllib.request.Request(base + path,
                                 data=json.dumps(body).encode(),
                                 headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode())


def ctx(name="WEB", version=WEB_VER, **extra):
    client = {"clientName": name, "clientVersion": version,
              "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    client.update(extra)
    if VISITOR[0]:
        client["visitorData"] = VISITOR[0]
    return {"context": {"client": client}}


def walk(node, depth=0):
    if depth > 18:
        return
    if isinstance(node, dict):
        yield node
        for value in node.values():
            yield from walk(value, depth + 1)
    elif isinstance(node, list):
        for value in node:
            yield from walk(value, depth + 1)


def find_key(root, key):
    for node in walk(root):
        if key in node:
            return node[key]
    return None


def count_key(root, key):
    return sum(1 for node in walk(root) if key in node)


def harvest_videos(root):
    out = []
    for node in walk(root):
        for key in ("videoRenderer", "gridVideoRenderer",
                    "compactVideoRenderer", "playlistPanelVideoRenderer"):
            r = node.get(key)
            if isinstance(r, dict) and r.get("videoId"):
                out.append(r)
        lockup = node.get("lockupViewModel")
        if isinstance(lockup, dict) and lockup.get("contentId"):
            out.append({"videoId": lockup["contentId"], "lockup": True})
    seen, uniq = set(), []
    for r in out:
        if r["videoId"] not in seen:
            seen.add(r["videoId"])
            uniq.append(r)
    return uniq


def text_of(node):
    if not isinstance(node, dict):
        return ""
    if node.get("simpleText"):
        return node["simpleText"]
    return "".join(r.get("text", "") for r in node.get("runs", [])
                   if isinstance(r, dict))


def player(video_id, name="WEB", version=WEB_VER, ua=WEB_UA, cid="1",
           **extra):
    body = ctx(name, version, **extra)
    body.update({"videoId": video_id,
                 "playbackContext": {"contentPlaybackContext":
                                     {"html5Preference": "HTML5_PREF_WANTS"}},
                 "contentCheckOk": True, "racyCheckOk": True})
    return post("player?prettyPrint=false", body, ua, cid, version)


def probe_storyboard(video_id):
    print("\n== storyboard ==")
    for name, version, ua, cid, extra in (
            ("WEB", WEB_VER, WEB_UA, "1", {}),
            ("ANDROID_VR", "1.65.10",
             "com.google.android.apps.youtube.vr.oculus/1.65.10 "
             "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
             "28", {"deviceMake": "Oculus", "deviceModel": "Quest 3",
                    "androidSdkVersion": 32, "osName": "Android",
                    "osVersion": "12L"})):
        try:
            root = player(video_id, name, version, ua, cid, **extra)
        except Exception as e:  # noqa: BLE001 - probe reports, not hides
            print(name, "player error:", e)
            continue
        spec_holder = find_key(root, "playerStoryboardSpecRenderer")
        spec = (spec_holder or {}).get("spec", "") if isinstance(
            spec_holder, dict) else ""
        details = root.get("videoDetails", {})
        print(name, "status",
              root.get("playabilityStatus", {}).get("status"),
              "duration", details.get("lengthSeconds"),
              "storyboard spec chars", len(spec))
        if spec:
            parts = spec.split("|")
            print("  base:", parts[0][:110])
            for i, level in enumerate(parts[1:]):
                print("  level", i, level[:90])
            # Fetch one sheet to prove the URL template resolves.
            if len(parts) > 2:
                fields = parts[2].split("#")
                if len(fields) >= 8:
                    url = (parts[0].replace("$L", "1")
                           .replace("$N", fields[6].replace("$M", "0"))
                           + "&sigh=" + fields[7])
                    try:
                        req = urllib.request.Request(
                            url, headers={"User-Agent": WEB_UA})
                        with urllib.request.urlopen(req, timeout=20) as r:
                            data = r.read()
                        print("  sheet L1M0 bytes", len(data),
                              "type", r.headers.get_content_type())
                    except Exception as e:  # noqa: BLE001
                        print("  sheet fetch error:", e)


def probe_mix(video_id):
    print("\n== mix / radio ==")
    # Proven 2026-12-16: WEB next with RD<id> returns no panel; the
    # WEB_REMIX (music) next with RD<id> returns the radio panel.
    body = ctx("WEB_REMIX", "1.20251203.01.00")
    body.update({"videoId": video_id, "playlistId": "RD" + video_id})
    try:
        root = post("next?prettyPrint=false", body, WEB_UA, "67",
                    "1.20251203.01.00", base=MUSIC_API)
    except Exception as e:  # noqa: BLE001
        print("mix next error:", e)
        return
    panel = find_key(root, "playlistPanelRenderer")
    items = []
    title = ""
    if isinstance(panel, dict):
        title = text_of(panel.get("title"))
        for entry in panel.get("contents", []):
            r = entry.get("playlistPanelVideoRenderer") if isinstance(
                entry, dict) else None
            if isinstance(r, dict) and r.get("videoId"):
                items.append(r["videoId"])
    automix = find_key(root, "automixPreviewVideoRenderer")
    print("playlistPanel title:", title[:80], "items:", len(items),
          "first:", items[:3])
    print("automixPreview present:", automix is not None)
    if isinstance(automix, dict):
        print("  automix keys:", sorted(automix.keys())[:12])


def probe_community(channel_id, label):
    print("\n== community posts:", label, channel_id, "==")
    body = ctx()
    body.update({"browseId": channel_id, "params": "EgVwb3N0c_IGBAoCSgA="})
    try:
        root = post("browse?prettyPrint=false", body)
    except Exception as e:  # noqa: BLE001
        print("community browse error:", e)
        return 0
    threads = count_key(root, "backstagePostThreadRenderer")
    posts = count_key(root, "postRenderer")
    print("backstagePostThreadRenderer:", threads, "postRenderer:", posts,
          "pollRenderer:", count_key(root, "pollRenderer"),
          "backstageImageRenderer:",
          count_key(root, "backstageImageRenderer"),
          "continuation:", count_key(root, "continuationItemRenderer"))
    shown = 0
    for node in walk(root):
        thread = node.get("backstagePostThreadRenderer")
        r = None
        if isinstance(thread, dict):
            r = (thread.get("post") or {}).get("backstagePostRenderer")
        if r is None:
            r = node.get("postRenderer")
        if isinstance(r, dict) and shown < 2:
            attach = r.get("backstageAttachment") or {}
            print("  post", r.get("postId"),
                  "author", text_of(r.get("authorText"))[:40],
                  "when", text_of(r.get("publishedTimeText")),
                  "likes", text_of(r.get("voteCount")),
                  "attachment", list(attach.keys()) if isinstance(
                      attach, dict) else type(attach).__name__,
                  "text", text_of(r.get("contentText"))[:70].replace(
                      "\n", " "))
            shown += 1
    return threads + posts


def probe_explore():
    print("\n== explore destinations ==")
    for label, browse_id, params in (
            ("News", "FEnews_destination", None),
            ("Live", "UC4R8DWoMoI7CAwX8_LjQHig", None),
            ("Gaming", "UCOpNcN46UbXVtpKMrmU4Abg", "Egh0cmVuZGluZw%3D%3D"),
            ("Sports", "UCEgdi0XIXXZ-qJOFPf4JSKw", None)):
        body = ctx()
        body["browseId"] = browse_id
        if params:
            body["params"] = params
        try:
            root = post("browse?prettyPrint=false", body)
        except Exception as e:  # noqa: BLE001
            print(label, "error:", e)
            continue
        print(label, "videos", len(harvest_videos(root)),
              "shelfRenderer", count_key(root, "shelfRenderer"),
              "richShelfRenderer", count_key(root, "richShelfRenderer"),
              "reelShelfRenderer", count_key(root, "reelShelfRenderer"),
              "itemSectionRenderer", count_key(root, "itemSectionRenderer"))


def probe_live():
    print("\n== live search + player ==")
    body = ctx()
    body["query"] = "live news"
    # Search filter params: type=video + feature=live (protobuf, as SearchApi).
    try:
        root = post("search?prettyPrint=false", body)
    except Exception as e:  # noqa: BLE001
        print("live search error:", e)
        return
    candidates = []
    for r in harvest_videos(root):
        badges = json.dumps(r.get("badges", "")) + json.dumps(
            r.get("thumbnailOverlays", ""))
        watching = "watching" in json.dumps(r).lower()
        if "LIVE" in badges or watching:
            candidates.append(r["videoId"])
    print("search videos", len(harvest_videos(root)),
          "live-looking", candidates[:5])
    for video_id in candidates[:2]:
        for name, version, ua, cid, extra in (
                ("VISIONOS", "1.02",
                 "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) "
                 "AppleWebKit/605.1.15 (KHTML, like Gecko) "
                 "Version/26.0 Safari/605.1.15", "101",
                 {"deviceMake": "Apple",
                  "deviceModel": "RealityDevice17,1",
                  "osName": "visionOS", "osVersion": "26.5.23O471"}),
                ("IOS", "20.10.4",
                 "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS "
                 "18_3_2 like Mac OS X;)", "5",
                 {"deviceMake": "Apple", "deviceModel": "iPhone16,2",
                  "osName": "iPhone", "osVersion": "18.3.2.22D82"})):
            try:
                root = player(video_id, name, version, ua, cid, **extra)
            except Exception as e:  # noqa: BLE001
                print(video_id, name, "player error:", e)
                continue
            details = root.get("videoDetails", {})
            streaming = root.get("streamingData", {}) or {}
            print(video_id, name,
                  "status", root.get("playabilityStatus", {}).get("status"),
                  "isLive", details.get("isLive"),
                  "isLiveContent", details.get("isLiveContent"),
                  "hls", bool(streaming.get("hlsManifestUrl")),
                  "dashManifest", bool(streaming.get("dashManifestUrl")),
                  "adaptive", len(streaming.get("adaptiveFormats", [])),
                  "liveStreamability",
                  bool(root.get("playabilityStatus", {}).get(
                      "liveStreamability")))


def probe_music_and_hashtag():
    print("\n== music home (WEB_REMIX) + hashtag ==")
    body = ctx("WEB_REMIX", "1.20251203.01.00")
    body["browseId"] = "FEmusic_home"
    try:
        root = post("browse?prettyPrint=false", body, WEB_UA, "67",
                    "1.20251203.01.00", base=MUSIC_API)
        print("music_home carousel shelves",
              count_key(root, "musicCarouselShelfRenderer"),
              "twoRowItems", count_key(root, "musicTwoRowItemRenderer"),
              "listItems",
              count_key(root, "musicResponsiveListItemRenderer"))
        for node in walk(root):
            shelf = node.get("musicCarouselShelfRenderer")
            if isinstance(shelf, dict):
                header = find_key(shelf, "musicCarouselShelfBasicHeaderRenderer")
                title = text_of((header or {}).get("title")) if isinstance(
                    header, dict) else ""
                print("  shelf:", title[:60],
                      "contents", len(shelf.get("contents", [])))
                break
    except Exception as e:  # noqa: BLE001
        print("music_home error:", e)
    body = ctx()
    body["query"] = "#cricket"
    try:
        root = post("search?prettyPrint=false", body)
        print("hashtag search videos", len(harvest_videos(root)))
    except Exception as e:  # noqa: BLE001
        print("hashtag search error:", e)


def main():
    resp = post("visitor_id?prettyPrint=false", ctx())
    VISITOR[0] = resp.get("responseContext", {}).get("visitorData")
    print("visitor identity minted:", bool(VISITOR[0]))
    if not VISITOR[0]:
        raise SystemExit(1)
    # A long, well-known video for storyboard + mix seeds.
    seed = "aqz-KE-bpKQ"
    probe_storyboard(seed)
    probe_mix(seed)
    probe_explore()
    # Community: try the Live destination channel, then a channel found
    # by search (large channels usually carry a Posts tab).
    found = probe_community("UC4R8DWoMoI7CAwX8_LjQHig", "YouTube Live")
    if not found:
        body = ctx()
        body["query"] = "news channel"
        try:
            root = post("search?prettyPrint=false", body)
            for node in walk(root):
                r = node.get("channelRenderer")
                if isinstance(r, dict) and r.get("channelId"):
                    if probe_community(r["channelId"],
                                       text_of(r.get("title"))):
                        break
        except Exception as e:  # noqa: BLE001
            print("channel search error:", e)
    probe_live()
    probe_music_and_hashtag()
    print("\nprobe_discovery done")


if __name__ == "__main__":
    main()
