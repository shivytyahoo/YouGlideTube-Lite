#!/usr/bin/env python3
"""Server-side proof for Lite search suggestions, filters, categories,
channel tabs and the About panel.

Mirrors exactly what SearchApi.java sends:
  * suggestions: GET suggestqueries-clients6.youtube.com/complete/search
    (client=youtube&ds=yt) -> JSONP-ish array, parsed defensively.
  * filtered search: POST youtubei/v1/search with a protobuf `params`
    token built by hand (sort field 1, filters message field 2; inside:
    upload-date 1, type 2, duration 3, feature booleans by field number).
    Field numbers come from the main app's decoded filter-dialog tokens.
  * categories: YouTube's own topic channels browsed directly (the main
    app's proven route; FEtrending/FEexplore/FEshorts are HTTP 400).
  * channel tabs: browseId=<channel> + the tab params token. About has
    no token: its continuation hides in the header attribution suffix,
    and following it returns aboutChannelViewModel.
"""
import base64
import json
import urllib.parse
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
WEB_VERSION = "2.20251203.01.00"

# --- search filter enums (main app YouTubeSearchParams, decoded tokens) ---
SORT_VIEW_COUNT = 3
TYPE_VIDEO, TYPE_CHANNEL, TYPE_PLAYLIST, TYPE_MOVIE, TYPE_SHORTS = 1, 2, 3, 4, 9
DUR_UNDER_3, DUR_3_TO_20, DUR_OVER_20 = 4, 5, 2
DATE_HOUR, DATE_TODAY, DATE_WEEK, DATE_MONTH, DATE_YEAR = 1, 2, 3, 4, 5
FEAT_HD, FEAT_SUBTITLES, FEAT_CC, FEAT_3D, FEAT_LIVE = 4, 5, 6, 7, 8
FEAT_4K, FEAT_360, FEAT_LOCATION, FEAT_HDR, FEAT_VR180 = 14, 15, 23, 25, 26


def varint(n):
    out = b""
    while True:
        b = n & 0x7F
        n >>= 7
        if n:
            out += bytes([b | 0x80])
        else:
            return out + bytes([b])


def field_varint(num, value):
    return varint((num << 3) | 0) + varint(value)


def field_bytes(num, payload):
    return varint((num << 3) | 2) + varint(len(payload)) + payload


def search_params(sort=0, ctype=None, duration=None, date=None, features=()):
    filters = b""
    if date is not None:
        filters += field_varint(1, date)
    if ctype is not None:
        filters += field_varint(2, ctype)
    if duration is not None:
        filters += field_varint(3, duration)
    for f in sorted(features):
        filters += field_varint(f, 1)
    request = b""
    if sort:
        request += field_varint(1, sort)
    if filters:
        request += field_bytes(2, filters)
    if not request:
        return None
    return urllib.parse.quote(base64.b64encode(request).decode(), safe="")


def post(path, body, visitor=None):
    headers = {"Content-Type": "application/json", "User-Agent": WEB_UA,
               "X-YouTube-Client-Name": "1",
               "X-YouTube-Client-Version": WEB_VERSION,
               "Origin": "https://www.youtube.com"}
    if visitor:
        headers["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request(
        "https://www.youtube.com/youtubei/v1/" + path,
        data=json.dumps(body).encode(), headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode())


def ctx(visitor=None):
    client = {"clientName": "WEB", "clientVersion": WEB_VERSION,
              "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    if visitor:
        client["visitorData"] = visitor
    return {"context": {"client": client}}


def harvest(node, videos, channels, playlists, shorts, depth=0):
    if depth > 18:
        return
    if isinstance(node, dict):
        for key in ("videoRenderer", "gridVideoRenderer",
                    "compactVideoRenderer"):
            r = node.get(key)
            if r and r.get("videoId"):
                videos.add(r["videoId"])
        lockup = node.get("lockupViewModel")
        if lockup and lockup.get("contentId"):
            kind = lockup.get("contentType", "")
            if "PLAYLIST" in kind or "ALBUM" in kind:
                playlists.add(lockup["contentId"])
            elif "VIDEO" in kind or not kind:
                videos.add(lockup["contentId"])
        if node.get("channelRenderer", {}).get("channelId"):
            channels.add(node["channelRenderer"]["channelId"])
        if node.get("playlistRenderer", {}).get("playlistId"):
            playlists.add(node["playlistRenderer"]["playlistId"])
        reel = node.get("reelItemRenderer") or node.get("shortsLockupViewModel")
        if reel:
            vid = reel.get("videoId") or (reel.get("onTap", {})
                    .get("innertubeCommand", {}).get("reelWatchEndpoint", {})
                    .get("videoId"))
            if vid:
                shorts.add(vid)
        for value in node.values():
            harvest(value, videos, channels, playlists, shorts, depth + 1)
    elif isinstance(node, list):
        for value in node:
            harvest(value, videos, channels, playlists, shorts, depth + 1)


def counts(root):
    v, c, p, s = set(), set(), set(), set()
    harvest(root, v, c, p, s)
    return len(v), len(c), len(p), len(s)


def find_key(node, key, depth=0):
    if depth > 18:
        return None
    if isinstance(node, dict):
        if key in node:
            return node[key]
        for value in node.values():
            found = find_key(value, key, depth + 1)
            if found is not None:
                return found
    elif isinstance(node, list):
        for value in node:
            found = find_key(value, key, depth + 1)
            if found is not None:
                return found
    return None


def suggestions(query):
    url = ("https://suggestqueries-clients6.youtube.com/complete/search?"
           + urllib.parse.urlencode({"client": "youtube", "ds": "yt",
                                     "hl": "en", "gl": "IN", "q": query}))
    req = urllib.request.Request(url, headers={"User-Agent": WEB_UA})
    with urllib.request.urlopen(req, timeout=20) as resp:
        text = resp.read().decode("utf-8", "replace")
    start, end = text.find("["), text.rfind("]")
    data = json.loads(text[start:end + 1])
    out = []
    for entry in data[1] if len(data) > 1 else []:
        if isinstance(entry, list) and entry and isinstance(entry[0], str):
            out.append(entry[0])
        elif isinstance(entry, str):
            out.append(entry)
    return out


def main():
    visitor = post("visitor_id?prettyPrint=false", ctx()).get(
        "responseContext", {}).get("visitorData")
    print("visitor identity minted:", bool(visitor))

    for q in ("lofi be", "cricket hig", "a"):
        try:
            print(f"suggestions {q!r}:", suggestions(q)[:5])
        except Exception as e:  # noqa: BLE001 - probe reports, never hides
            print(f"suggestions {q!r} FAILED:", e)

    cases = [
        ("plain", {}),
        ("videos only", {"ctype": TYPE_VIDEO}),
        ("shorts only", {"ctype": TYPE_SHORTS}),
        ("channels only", {"ctype": TYPE_CHANNEL}),
        ("playlists only", {"ctype": TYPE_PLAYLIST}),
        ("movies only", {"ctype": TYPE_MOVIE}),
        ("live now", {"ctype": TYPE_VIDEO, "features": (FEAT_LIVE,)}),
        ("under 3 min", {"ctype": TYPE_VIDEO, "duration": DUR_UNDER_3}),
        ("3-20 min", {"ctype": TYPE_VIDEO, "duration": DUR_3_TO_20}),
        ("over 20 min", {"ctype": TYPE_VIDEO, "duration": DUR_OVER_20}),
        ("today", {"ctype": TYPE_VIDEO, "date": DATE_TODAY}),
        ("this week", {"ctype": TYPE_VIDEO, "date": DATE_WEEK}),
        ("sort view count", {"sort": SORT_VIEW_COUNT}),
        ("4K+HDR", {"ctype": TYPE_VIDEO, "features": (FEAT_4K, FEAT_HDR)}),
        ("combo week+over20+video",
         {"ctype": TYPE_VIDEO, "date": DATE_WEEK, "duration": DUR_OVER_20}),
    ]
    for label, kw in cases:
        body = ctx(visitor)
        body["query"] = "lofi beats"
        params = search_params(**kw)
        if params:
            body["params"] = params
        try:
            root = post("search?prettyPrint=false", body, visitor)
            v, c, p, s = counts(root)
            print(f"search {label:26s} params={params} "
                  f"videos={v} channels={c} playlists={p} shorts={s}")
        except Exception as e:  # noqa: BLE001
            print(f"search {label:26s} FAILED:", e)

    categories = [
        ("Music", "UC-9-kyTW8ZkZNDHQJ6FgpwQ", None),
        ("Music videos tab", "UC-9-kyTW8ZkZNDHQJ6FgpwQ",
         "EgZ2aWRlb3PyBgQKAjoA"),
        ("News topic channel", "UCYfdidRxbB8Qhf0Nx7ioOYw", None),
        ("News destination", "FEnews_destination", None),
        ("Sports", "UCEgdi0XIXXZ-qJOFPf4JSKw", None),
        ("Gaming", "UCOpNcN46UbXVtpKMrmU4Abg", None),
        ("Gaming trending tab", "UCOpNcN46UbXVtpKMrmU4Abg",
         "Egh0cmVuZGluZw%3D%3D"),
        ("Learning", "UCtFRv9O2AHqOZjjynzrv-xg", None),
        ("Fashion & beauty", "UCrpQ4p1Ql_hG8rKXIKM1MOQ", None),
        ("Live", "UC4R8DWoMoI7CAwX8_LjQHig", None),
    ]
    for label, browse_id, params in categories:
        body = ctx(visitor)
        body["browseId"] = browse_id
        if params:
            body["params"] = params
        try:
            root = post("browse?prettyPrint=false", body, visitor)
            v, c, p, s = counts(root)
            cont = find_key(root, "continuationItemRenderer") is not None
            print(f"category {label:22s} videos={v} channels={c} "
                  f"playlists={p} shorts={s} continuation={cont}")
        except Exception as e:  # noqa: BLE001
            print(f"category {label:22s} FAILED:", e)

    # Channel tabs on a real channel (topic channels ignore tab params and
    # always return their landing shelves -- verified live). Derive one
    # from search so the probe never depends on a hardcoded channel.
    body = ctx(visitor)
    body["query"] = "lofi beats"
    root = post("search?prettyPrint=false", body, visitor)
    found = []

    def walk(node, depth=0):
        if depth > 18:
            return
        if isinstance(node, dict):
            endpoint = node.get("browseEndpoint") or {}
            browse_id = endpoint.get("browseId", "")
            if browse_id.startswith("UC") and len(browse_id) >= 20:
                found.append(browse_id)
            for value in node.values():
                walk(value, depth + 1)
        elif isinstance(node, list):
            for value in node:
                walk(value, depth + 1)

    walk(root)
    channel = max(set(found), key=found.count) if found else None
    print("channel derived from search:", channel)
    tabs = [
        ("Home", "EghmZWF0dXJlZPIGBAoCMgA="),
        ("Videos", "EgZ2aWRlb3PyBgQKAjoA"),
        ("Shorts", "EgZzaG9ydHPyBgUKA5oBAA=="),
        ("Live", "EgdzdHJlYW1z8gYECgJ6AA=="),
        ("Playlists", "EglwbGF5bGlzdHPyBgoKCEIGCgIQaCIA"),
        ("Posts", "EgVwb3N0c_IGBAoCSgA="),
        ("Search tab", "EgZzZWFyY2jyBgQKAloA"),
    ]
    landing = None
    for label, params in tabs:
        body = ctx(visitor)
        body["browseId"] = channel
        body["params"] = params
        try:
            root = post("browse?prettyPrint=false", body, visitor)
            if label == "Videos":
                landing = root
            v, c, p, s = counts(root)
            print(f"channel tab {label:12s} videos={v} playlists={p} "
                  f"shorts={s}")
        except Exception as e:  # noqa: BLE001
            print(f"channel tab {label:12s} FAILED:", e)

    # In-channel search: Search tab params + top-level query field.
    body = ctx(visitor)
    body["browseId"] = channel
    body["params"] = "EgZzZWFyY2jyBgQKAloA"
    body["query"] = "lofi"
    try:
        root = post("browse?prettyPrint=false", body, visitor)
        print("channel in-search 'lofi':", counts(root))
    except Exception as e:  # noqa: BLE001
        print("channel in-search FAILED:", e)

    # About: continuation hidden in header attribution suffix.
    token = None
    attribution = find_key(landing, "attributionViewModel") if landing else None
    if attribution:
        cmd = find_key(attribution.get("suffix"), "continuationCommand")
        token = cmd.get("token") if cmd else None
    print("about continuation found in header:", bool(token))
    if token:
        body = ctx(visitor)
        body["continuation"] = token
        try:
            root = post("browse?prettyPrint=false", body, visitor)
            about = find_key(root, "aboutChannelViewModel")
            print("aboutChannelViewModel present:", about is not None)
            if about:
                print("about keys:", sorted(about.keys()))
                desc = about.get("description")
                print("about description shape:",
                      type(desc).__name__,
                      str(desc)[:160] if desc else desc)
        except Exception as e:  # noqa: BLE001
            print("about browse FAILED:", e)


if __name__ == "__main__":
    main()
