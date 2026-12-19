#!/usr/bin/env python3
"""Live proof for channel Posts comments (2026-12-19).

FEpost_detail carries no comments, only a comments-section placeholder
token; following it on the browse route returns the comment page.
Mirrors DiscoveryApi.postCommentsSync guest-side and asserts real
people's comments parse with author/text/likes.
"""
import json
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")


def post(path, body, visitor=None):
    h = {"Content-Type": "application/json", "User-Agent": WEB_UA,
         "X-YouTube-Client-Name": "1",
         "X-YouTube-Client-Version": "2.20251203.01.00",
         "Origin": "https://www.youtube.com"}
    if visitor:
        h["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request(
        "https://www.youtube.com/youtubei/v1/" + path,
        data=json.dumps(body).encode(), headers=h)
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode())


def ctx(visitor=None):
    c = {"clientName": "WEB", "clientVersion": "2.20251203.01.00",
         "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    if visitor:
        c["visitorData"] = visitor
    return {"context": {"client": c}}


def find_all(node, key, depth=0, out=None):
    if out is None:
        out = []
    if depth > 20:
        return out
    if isinstance(node, dict):
        if key in node:
            out.append(node[key])
        for value in node.values():
            find_all(value, key, depth + 1, out)
    elif isinstance(node, list):
        for value in node:
            find_all(value, key, depth + 1, out)
    return out


def text(t):
    if not isinstance(t, dict):
        return ""
    if "simpleText" in t:
        return t["simpleText"]
    return "".join(r.get("text", "") for r in t.get("runs", []))


def main():
    visitor = post("visitor_id?prettyPrint=false", ctx()) \
        .get("responseContext", {}).get("visitorData")
    assert visitor
    body = ctx(visitor)
    body["browseId"] = "UCq-Fj5jknLsUf-MWSy4_brA"  # T-Series
    body["params"] = "EgVwb3N0c_IGBAoCSgA="
    resp = post("browse?prettyPrint=false", body, visitor)
    posts = [p for p in find_all(resp, "backstagePostRenderer")
             if isinstance(p, dict) and p.get("postId")]

    def label(p):
        ab = p.get("actionButtons", {}) \
            .get("commentActionButtonsRenderer", {})
        return text(ab.get("replyButton", {})
                    .get("buttonRenderer", {}).get("text", {}))

    posts.sort(key=lambda p: int(label(p) or 0)
               if (label(p) or "0").isdigit() else 0, reverse=True)
    assert posts and int(label(posts[0]) or 0) > 0, "post with comments"
    chosen = posts[0]
    print("post", chosen["postId"], "comment label", label(chosen))
    ab = chosen["actionButtons"]["commentActionButtonsRenderer"]
    nav = ab["replyButton"]["buttonRenderer"]["navigationEndpoint"]
    browse = nav.get("browseEndpoint") or nav["signInEndpoint"] \
        ["nextEndpoint"]["browseEndpoint"]
    body = ctx(visitor)
    body["browseId"] = "FEpost_detail"
    body["params"] = browse["params"]
    detail = post("browse?prettyPrint=false", body, visitor)
    assert not find_all(detail, "commentEntityPayload"), \
        "detail unexpectedly carries comments"
    token = None
    for sec in find_all(detail, "itemSectionRenderer"):
        if isinstance(sec, dict) and (
                sec.get("targetId") == "comments-section"
                or sec.get("sectionIdentifier")
                == "comment-item-section"):
            cmds = find_all(sec, "continuationCommand")
            if cmds:
                token = cmds[0]["token"]
    assert token, "comments-section placeholder token"
    body = ctx(visitor)
    body["continuation"] = token
    page = post("browse?prettyPrint=false", body, visitor)
    entities = find_all(page, "commentEntityPayload")
    assert len(entities) >= 10, len(entities)
    comments = []
    for e in entities:
        comments.append((
            e.get("author", {}).get("displayName", ""),
            e.get("properties", {}).get("content", {})
            .get("content", ""),
            e.get("toolbar", {}).get("likeCountNotliked", "")))
    assert all(a and t for a, t, _ in comments), comments[:2]
    print("post comments ok:", len(comments),
          "first:", comments[0][0], comments[0][2], "likes")
    print("ALL POST COMMENTS PROBE CHECKS PASSED")


if __name__ == "__main__":
    main()
