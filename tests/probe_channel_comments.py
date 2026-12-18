#!/usr/bin/env python3
"""Server proof for 0.1.2 channel header + comments parsing.

Mirrors InnerTube.parseChannelHeader / parseComments against live
responses for 3 channels (incl. big verified ones) and a known video's
comments, asserting the exact fields the UI shows — and that no field
is a raw-JSON dump (the 0.1.1 channel bug).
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
    req = urllib.request.Request("https://www.youtube.com/youtubei/v1/" + path,
                                 data=json.dumps(body).encode(), headers=h)
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode())


def ctx(visitor=None):
    c = {"clientName": "WEB", "clientVersion": "2.20251203.01.00",
         "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    if visitor:
        c["visitorData"] = visitor
    return {"context": {"client": c}}


def clean(value):
    if not isinstance(value, str):
        return ""
    t = value.strip()
    if t.startswith(("{", "[")) or "ViewModel" in t or "attachmentRuns" in t:
        return ""
    return value


def find_all(node, key, depth=0, out=None):
    if out is None:
        out = []
    if depth > 18:
        return out
    if isinstance(node, dict):
        if key in node:
            out.append(node[key])
        for v in node.values():
            find_all(v, key, depth + 1, out)
    elif isinstance(node, list):
        for v in node:
            find_all(v, key, depth + 1, out)
    return out


def parse_channel(resp):
    info = {"name": "", "handle": "", "subs": "", "videos": "",
            "avatar": "", "description": ""}
    meta = resp.get("metadata", {}).get("channelMetadataRenderer", {})
    info["name"] = clean(meta.get("title"))
    vanity = meta.get("vanityChannelUrl", "")
    if "@" in vanity:
        info["handle"] = clean(vanity[vanity.rindex("@"):])
    vm = (resp.get("header", {}).get("pageHeaderRenderer", {})
          .get("content", {}).get("pageHeaderViewModel", {}))
    title = (vm.get("title", {}).get("dynamicTextViewModel", {})
             .get("text", {}).get("content"))
    if clean(title):
        info["name"] = clean(title)
    rows = (vm.get("metadata", {}).get("contentMetadataViewModel", {})
            .get("metadataRows", []))
    for row in rows:
        for part in row.get("metadataParts", []):
            value = clean(part.get("text", {}).get("content"))
            if value.startswith("@") and not info["handle"]:
                info["handle"] = value
            elif "subscriber" in value.lower():
                info["subs"] = value
            elif "video" in value.lower():
                info["videos"] = value
    sources = (vm.get("image", {}).get("decoratedAvatarViewModel", {})
               .get("avatar", {}).get("avatarViewModel", {})
               .get("image", {}).get("sources", []))
    if sources:
        info["avatar"] = sources[0].get("url", "")
    desc = (vm.get("description", {}).get("descriptionPreviewViewModel", {})
            .get("description", {}).get("content"))
    info["description"] = clean(desc)
    return info


def main():
    visitor = post("visitor_id?prettyPrint=false", ctx()) \
        .get("responseContext", {}).get("visitorData")
    assert visitor
    print("visitor identity minted: True")

    for cid, expect in [("UCq-Fj5jknLsUf-MWSy4_brA", "T-Series"),
                        ("UCX6OQ3DkcsbYNE6H8uQQuVA", "MrBeast"),
                        ("UCuAXFkgsw1L7xaCfnd5JJOw", "Rick Astley")]:
        body = ctx(visitor)
        body["browseId"] = cid
        body["params"] = "EgZ2aWRlb3PyBgQKAjoA"
        info = parse_channel(post("browse?prettyPrint=false", body, visitor))
        assert info["name"] == expect, info
        assert info["handle"].startswith("@"), info
        assert "subscriber" in info["subs"], info
        assert "video" in info["videos"], info
        assert info["avatar"].startswith("http"), info
        for value in info.values():
            assert "{" not in value and "ViewModel" not in value, info
        print("channel ok:", info["name"], info["handle"], info["subs"],
              info["videos"])

    # Comments: token from next, then entity payloads in thread order.
    body = ctx(visitor)
    body["videoId"] = "dQw4w9WgXcQ"
    resp = post("next?prettyPrint=false", body, visitor)
    token = None
    for sec in find_all(resp, "itemSectionRenderer"):
        if isinstance(sec, dict) and sec.get("targetId") == "comments-section":
            cmds = find_all(sec, "continuationCommand")
            if cmds:
                token = cmds[0]["token"]
    assert token, "comments continuation token"
    body = ctx(visitor)
    body["continuation"] = token
    resp = post("next?prettyPrint=false", body, visitor)
    entities = {}
    for e in find_all(resp, "commentEntityPayload"):
        entities[e["key"]] = e
    threads, count_text, next_token = [], "", None
    for cmd in find_all(resp, "reloadContinuationItemsCommand") + \
            find_all(resp, "appendContinuationItemsCommand"):
        for item in cmd.get("continuationItems", []):
            if "commentsHeaderRenderer" in item:
                runs = item["commentsHeaderRenderer"]["countText"]["runs"]
                count_text = "".join(r.get("text", "") for r in runs)
            if "commentThreadRenderer" in item:
                threads.append(item["commentThreadRenderer"])
            if "continuationItemRenderer" in item:
                cmds = find_all(item, "continuationCommand")
                if cmds:
                    next_token = cmds[0]["token"]
    comments = []
    for thread in threads:
        vm = thread["commentViewModel"]["commentViewModel"]
        e = entities[vm["commentKey"]]
        props, author, toolbar = e["properties"], e["author"], e["toolbar"]
        comments.append({
            "author": clean(author["displayName"]),
            "avatar": author["avatarThumbnailUrl"],
            "time": clean(props["publishedTime"]),
            "text": clean(props["content"]["content"]),
            "likes": clean(toolbar["likeCountNotliked"]),
            "replies": clean(toolbar["replyCount"]),
        })
    assert len(comments) >= 15, len(comments)
    assert all(c["author"] and c["text"] and c["avatar"].startswith("http")
               for c in comments), comments[:2]
    assert "Comments" in count_text, count_text
    assert next_token, "next comments page token"
    print("comments ok:", len(comments), "count:", count_text,
          "first:", comments[0]["author"], comments[0]["likes"], "likes")
    print("ALL CHANNEL + COMMENTS PROBE CHECKS PASSED")


if __name__ == "__main__":
    main()
