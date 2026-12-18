#!/usr/bin/env python3
"""Server-side proof for YouGlideTube Lite live chat (core/LiveChatApi.java).

Finds a currently-live video by search, then runs the exact routes the
app uses: next -> conversationBar.liveChatRenderer seed continuation,
then live_chat/get_live_chat polls. Prints shapes and counts only;
continuation tokens are never printed (lengths only).
"""
import json
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
WEB_VERSION = "2.20251203.01.00"
API = "https://www.youtube.com/youtubei/v1/"


def post(path, body, visitor=None):
    headers = {"Content-Type": "application/json", "User-Agent": WEB_UA,
               "X-YouTube-Client-Name": "1",
               "X-YouTube-Client-Version": WEB_VERSION,
               "Origin": "https://www.youtube.com"}
    if visitor:
        headers["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request(API + path, data=json.dumps(body).encode(),
                                 headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode())


def ctx(visitor=None):
    client = {"clientName": "WEB", "clientVersion": WEB_VERSION,
              "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    if visitor:
        client["visitorData"] = visitor
    return {"context": {"client": client}}


def harvest(node, out, depth=0):
    if depth > 16:
        return
    if isinstance(node, dict):
        for key in ("videoRenderer", "gridVideoRenderer",
                    "compactVideoRenderer"):
            r = node.get(key)
            if r and r.get("videoId"):
                badges = json.dumps(r.get("badges", []))
                out.append((r["videoId"], "LIVE" in badges))
        lockup = node.get("lockupViewModel")
        if lockup and lockup.get("contentId"):
            out.append((lockup["contentId"], False))
        for value in node.values():
            harvest(value, out, depth + 1)
    elif isinstance(node, list):
        for value in node:
            harvest(value, out, depth + 1)


def seed_continuation(root):
    bar = (root.get("contents", {}).get("twoColumnWatchNextResults", {})
           .get("conversationBar", {}))
    renderer = bar.get("liveChatRenderer") or {}
    for cont in renderer.get("continuations", []):
        for kind in ("reloadContinuationData", "timedContinuationData",
                     "invalidationContinuationData"):
            token = (cont.get(kind) or {}).get("continuation")
            if token:
                return token, renderer.get("isReplay")
    return None, renderer.get("isReplay")


def runs_text(node):
    if not node:
        return ""
    if node.get("simpleText"):
        return node["simpleText"]
    out = []
    for run in node.get("runs", []):
        if run.get("text"):
            out.append(run["text"])
        elif run.get("emoji"):
            emoji = run["emoji"]
            shortcuts = emoji.get("shortcuts") or []
            out.append(shortcuts[0] if shortcuts else emoji.get("emojiId", ""))
    return "".join(out)


def poll(visitor, token, label):
    body = ctx(visitor)
    body["continuation"] = token
    root = post("live_chat/get_live_chat?prettyPrint=false", body, visitor)
    cont = (root.get("continuationContents", {})
            .get("liveChatContinuation", {}))
    next_token, timeout = None, None
    for c in cont.get("continuations", []):
        for kind in ("timedContinuationData", "invalidationContinuationData",
                     "reloadContinuationData"):
            data = c.get(kind) or {}
            if data.get("continuation"):
                next_token = data["continuation"]
                timeout = data.get("timeoutMs")
    kinds = {}
    samples = []
    for action in cont.get("actions", []):
        item = (action.get("addChatItemAction") or {}).get("item") or {}
        for key, renderer in item.items():
            kinds[key] = kinds.get(key, 0) + 1
            if len(samples) < 3 and isinstance(renderer, dict):
                author = runs_text(renderer.get("authorName"))
                text = runs_text(renderer.get("message"))
                when = runs_text(renderer.get("timestampText"))
                if author or text:
                    samples.append((author[:24], text[:48], when))
    print(f"{label}: actions={len(cont.get('actions', []))} kinds={kinds} "
          f"next_token_len={len(next_token or '')} timeoutMs={timeout}")
    for author, text, when in samples:
        print(f"  sample author={author!r} text={text!r} time={when!r}")
    return next_token


def main():
    visitor_resp = post("visitor_id?prettyPrint=false", ctx())
    visitor = visitor_resp.get("responseContext", {}).get("visitorData")
    print("visitor identity minted:", bool(visitor))

    candidates = []
    for query in ("lofi hip hop radio live", "live news", "live stream"):
        body = ctx(visitor)
        body["query"] = query
        found = []
        harvest(post("search?prettyPrint=false", body, visitor), found)
        # Live-badged first, then the rest; de-duplicated, order kept.
        for video_id, is_live in sorted(found, key=lambda x: not x[1]):
            if video_id not in candidates:
                candidates.append(video_id)
        print(f"search {query!r}: {len(found)} videos, "
              f"{sum(1 for _, live in found if live)} live-badged")
        if len(candidates) >= 12:
            break

    for video_id in candidates[:12]:
        body = ctx(visitor)
        body["videoId"] = video_id
        root = post("next?prettyPrint=false", body, visitor)
        token, is_replay = seed_continuation(root)
        print(f"next {video_id}: liveChat seed={'yes' if token else 'no'} "
              f"isReplay={is_replay}")
        if not token:
            continue
        token = poll(visitor, token, "poll 1")
        if token:
            poll(visitor, token, "poll 2")
        print("LIVE CHAT ROUTE PROVEN on", video_id)
        return
    print("NO LIVE STREAM WITH CHAT FOUND in candidates; "
          "parser is shape-honest only")


if __name__ == "__main__":
    main()
