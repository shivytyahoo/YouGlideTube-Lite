#!/usr/bin/env python3
"""Server-side proof for Lite Shorts + engagement routes.

Shorts: runs the same requests ShortsApi makes — IOS reel_watch_sequence
seedless first page, its continuation page, and the WEB reel_item_watch
overlay — and asserts the answers carry ids, posters, a continuation,
and title/channel/counts the parser reads. Ads in the sequence are
counted and must be filterable (videoType / adClientParams.isAd).

Engagement: no account is available here, so this proves only request
construction and guest handling, honestly: like/dislike/removelike and
unsubscribe must answer 401 (endpoint exists, sign-in required), and
guest subscribe behaviour is reported as observed. A signed-in 200 can
only be proven on a device with a real account — the main app's like
route (WEB_REMIX on the music host) is device-proven there; Lite
replicates that shape and adds a 400-only retry on www as WEB.
"""
import json
import urllib.error
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
WEB_VERSION = "2.20251203.01.00"
API = "https://www.youtube.com/youtubei/v1/"


def post(url, body, ua, client_id, version, visitor=None, origin=None):
    headers = {"Content-Type": "application/json", "User-Agent": ua,
               "X-YouTube-Client-Name": client_id,
               "X-YouTube-Client-Version": version,
               "Origin": origin or "https://www.youtube.com",
               "Referer": (origin or "https://www.youtube.com") + "/",
               "Cookie": "SOCS=CAE="}
    if visitor:
        headers["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request(url, data=json.dumps(body).encode(),
                                 headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, json.loads(resp.read().decode() or "{}")
    except urllib.error.HTTPError as e:
        raw = e.read().decode(errors="replace")
        try:
            return e.code, json.loads(raw)
        except ValueError:
            return e.code, {"raw": raw[:200]}


def ctx(name, version, visitor=None, **extra):
    client = {"clientName": name, "clientVersion": version,
              "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    if visitor:
        client["visitorData"] = visitor
    client.update(extra)
    return {"context": {"client": client}}


def parse_sequence(root):
    """Mirror of ShortsApi.parseSequence: ids, posters, ads, continuation."""
    shorts, ads = [], 0
    for entry in root.get("entries") or []:
        endpoint = ((entry.get("command") or {})
                    .get("reelWatchEndpoint") or {})
        if (endpoint.get("videoType") == "REEL_VIDEO_TYPE_AD"
                or (endpoint.get("adClientParams") or {}).get("isAd")):
            ads += 1
            continue
        video_id = endpoint.get("videoId") or ""
        if len(video_id) != 11:
            continue
        thumbs = (endpoint.get("thumbnail") or {}).get("thumbnails") or []
        poster = max(thumbs, key=lambda t: t.get("width", 0)
                     * t.get("height", 0), default={}).get("url", "")
        shorts.append((video_id, poster))
    continuation = root.get("continuation") or ""
    if not continuation:
        endpoint = root.get("continuationEndpoint") or {}
        continuation = ((endpoint.get("continuationCommand") or {})
                        .get("token")
                        or (endpoint.get("reelWatchSequenceEndpoint") or {})
                        .get("sequenceParams") or "")
    return shorts, ads, continuation


def find_browse_id(node, depth=0):
    if depth > 10:
        return None
    if isinstance(node, dict):
        browse = node.get("browseEndpoint") or {}
        browse_id = browse.get("browseId") or ""
        if browse_id.startswith("UC") and len(browse_id) == 24:
            return browse_id
        for value in node.values():
            found = find_browse_id(value, depth + 1)
            if found:
                return found
    elif isinstance(node, list):
        for value in node:
            found = find_browse_id(value, depth + 1)
            if found:
                return found
    return None


def parse_overlay(root):
    """Mirror of ShortsApi's WEB view-model overlay parse."""
    overlay = ((root.get("overlay") or {})
               .get("reelPlayerOverlayRenderer") or {})
    vm = ((overlay.get("playerOverlay") or {})
          .get("reelPlayerOverlayViewModel") or {})
    items = (((vm.get("metapanel") or {}).get("reelMetapanelViewModel")
              or {}).get("metadataItems") or [])
    title = channel = channel_id = ""
    for item in items:
        title_vm = item.get("shortsVideoTitleViewModel")
        if title_vm:
            title = (title_vm.get("text") or {}).get("content") or title
        bar = item.get("reelChannelBarViewModel")
        if bar:
            channel = (bar.get("channelName") or {}).get("content") or channel
            channel_id = find_browse_id(bar) or channel_id
    buttons = (((vm.get("actionBar") or {}).get("reelActionBarViewModel")
                or {}).get("buttonViewModels") or [])
    like_text = comment_text = ""
    for button in buttons:
        like_vm = button.get("likeButtonViewModel")
        if like_vm:
            toggle = ((like_vm.get("toggleButtonViewModel") or {})
                      .get("toggleButtonViewModel") or {})
            default = ((toggle.get("defaultButtonViewModel") or {})
                       .get("buttonViewModel") or {})
            like_text = default.get("title") or like_text
        plain = button.get("buttonViewModel") or {}
        if plain.get("iconName") == "SHORTS_COMMENT":
            comment_text = plain.get("title") or comment_text
    return title, channel, channel_id, like_text, comment_text


def main():
    status, resp = post(API + "visitor_id?prettyPrint=false",
                        ctx("WEB", WEB_VERSION), WEB_UA, "1", WEB_VERSION)
    visitor = resp.get("responseContext", {}).get("visitorData")
    print("visitor identity minted:", status, bool(visitor))
    assert status == 200 and visitor

    ios = dict(deviceMake="Apple", deviceModel="iPhone16,2",
               osName="iPhone", osVersion="18.2.22C152")
    ios_ua = ("com.google.ios.youtube/21.03.1 "
              "(iPhone16,2; U; CPU iOS 18_2 like Mac OS X;)")

    def sequence(params):
        body = ctx("IOS", "21.03.1", visitor, **ios)
        body["sequenceParams"] = params
        return post(API + "reel/reel_watch_sequence?prettyPrint=false",
                    body, ios_ua, "5", "21.03.1", visitor)

    status, page1 = sequence("CA8%3D")
    shorts1, ads1, cont1 = parse_sequence(page1)
    print(f"shorts page1 (IOS seedless): HTTP {status} "
          f"shorts={len(shorts1)} ads={ads1} continuation={bool(cont1)}")
    assert status == 200 and shorts1 and cont1

    status, page2 = sequence(cont1)
    shorts2, ads2, cont2 = parse_sequence(page2)
    print(f"shorts page2 (continuation): HTTP {status} "
          f"shorts={len(shorts2)} ads={ads2} continuation={bool(cont2)} "
          f"posters={sum(1 for _, p in shorts2 if p)}/{len(shorts2)}")
    assert status == 200 and len(shorts2) >= 5 and cont2
    ids = [s[0] for s in shorts1 + shorts2]
    assert len(ids) == len(set(ids)), "duplicate ids across pages"

    # Overlay for the first Short, exactly as ShortsApi.overlay asks.
    video_id = shorts1[0][0]
    body = ctx("WEB", WEB_VERSION, visitor)
    body["playerRequest"] = {"videoId": video_id, "contentCheckOk": True,
                             "racyCheckOk": True}
    body["disablePlayerResponse"] = True
    status, overlay = post(API + "reel/reel_item_watch?prettyPrint=false",
                           body, WEB_UA, "1", WEB_VERSION, visitor)
    title, channel, channel_id, like_text, comment_text = \
        parse_overlay(overlay)
    print(f"overlay {video_id}: HTTP {status} title={title[:40]!r} "
          f"channel={channel!r} channelId={channel_id!r} "
          f"likes={like_text!r} comments={comment_text!r}")
    assert status == 200 and title and channel and channel_id

    # Engagement guest shape: endpoints exist and demand sign-in.
    # (Signed-in success is device-only proof; see module docstring.)
    remix = ("https://music.youtube.com", "WEB_REMIX",
             "1.20260213.01.00", "67")
    cases = [
        ("like/like", {"target": {"videoId": video_id}}, 401),
        ("like/dislike", {"target": {"videoId": video_id}}, 401),
        ("like/removelike", {"target": {"videoId": video_id}}, 401),
        ("subscription/unsubscribe", {"channelIds": [channel_id]}, 401),
    ]
    for path, extra, expected in cases:
        body = ctx(remix[1], remix[2], visitor)
        body.update(extra)
        status, resp = post(
            remix[0] + "/youtubei/v1/" + path + "?prettyPrint=false",
            body, WEB_UA, remix[3], remix[2], visitor, origin=remix[0])
        message = (resp.get("error") or {}).get("message", "")
        print(f"guest {path} (music WEB_REMIX): HTTP {status} {message[:60]}")
        assert status == expected, f"{path}: expected {expected}, got {status}"

    # Guest subscribe is the odd one: 400 on the music host, a 200 no-op
    # (yt_li=0) on www. Report both; EngagementApi retries a cookie
    # write once on www only after a 400, which means "not applied".
    for origin, name, version, client_id in [
            remix, ("https://www.youtube.com", "WEB", WEB_VERSION, "1")]:
        body = ctx(name, version, visitor)
        body["channelIds"] = [channel_id]
        status, resp = post(
            origin + "/youtubei/v1/subscription/subscribe?prettyPrint=false",
            body, WEB_UA, client_id, version, visitor, origin=origin)
        print(f"guest subscription/subscribe ({name}): HTTP {status} "
              f"(no account, nothing subscribed)")
        assert status in (200, 400, 401)

    print("OK: shorts feed + overlay parse; engagement guest shape proven, "
          "signed-in writes need a device account test.")


if __name__ == "__main__":
    main()
