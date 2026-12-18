#!/usr/bin/env python3
"""Server-side proof for the 0.1.1 watch-page additions.

Checks the exact shapes the app now parses:
- captionTracks in the player response + timedtext json3 cue parsing
- multi-audio (dubbed) tracks with audioTrack id/label/default, incl.
  a Hindi dub, on the first playback-ladder client
- description/views/channelId in videoDetails, likes/date/owner in next
- channelId + avatar on search items, channel Videos tab + header facts
- 4320p still present in the ladder (manual 8K must keep working)
"""
import json
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
VIS_UA = ("Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 "
          "(KHTML, like Gecko) Version/26.0 Safari/605.1.15")


def post(path, body, ua, cid, ver, visitor=None):
    h = {"Content-Type": "application/json", "User-Agent": ua,
         "X-YouTube-Client-Name": cid, "X-YouTube-Client-Version": ver,
         "Origin": "https://www.youtube.com"}
    if visitor:
        h["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request("https://www.youtube.com/youtubei/v1/" + path,
                                 data=json.dumps(body).encode(), headers=h)
    with urllib.request.urlopen(req, timeout=30) as r:
        return json.loads(r.read().decode())


def ctx(name, version, **extra):
    c = {"clientName": name, "clientVersion": version, "hl": "en", "gl": "IN",
         "utcOffsetMinutes": 330}
    c.update(extra)
    return {"context": {"client": c}}


def main():
    visitor = post("visitor_id?prettyPrint=false", ctx("WEB", "2.20251203.01.00"),
                   WEB_UA, "1", "2.20251203.01.00") \
        .get("responseContext", {}).get("visitorData")
    assert visitor, "visitor identity"
    print("visitor identity minted: True")

    def player(vid):
        body = ctx("VISIONOS", "1.02", visitorData=visitor, deviceMake="Apple",
                   deviceModel="RealityDevice17,1", osName="visionOS",
                   osVersion="26.5.23O471")
        body.update(videoId=vid, contentCheckOk=True, racyCheckOk=True,
                    playbackContext={"contentPlaybackContext":
                                     {"html5Preference": "HTML5_PREF_WANTS"}})
        return post("player?prettyPrint=false", body, VIS_UA, "101", "1.02", visitor)

    # Captions + description details
    r = player("dQw4w9WgXcQ")
    det = r["videoDetails"]
    assert det["channelId"].startswith("UC") and det["shortDescription"] \
        and int(det["viewCount"]) > 0
    print("videoDetails channelId/description/views: ok")
    caps = r["captions"]["playerCaptionsTracklistRenderer"]["captionTracks"]
    assert len(caps) >= 2 and caps[0]["baseUrl"] and caps[0]["languageCode"]
    print("caption tracks:", [(c["languageCode"], c.get("kind")) for c in caps])
    req = urllib.request.Request(caps[0]["baseUrl"] + "&fmt=json3",
                                 headers={"User-Agent": WEB_UA})
    with urllib.request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode())
    cues = []
    for e in data.get("events", []):
        text = "".join(seg.get("utf8", "") for seg in e.get("segs", [])).strip()
        if text:
            cues.append((e["tStartMs"], e.get("dDurMs", 3000), text))
    assert len(cues) > 10, cues[:3]
    print("caption json3 cues parsed:", len(cues), "first:", cues[1])

    # Multi-audio dubbed tracks
    r = player("0e3GPea1Tyg")
    tracks = {}
    for f in r["streamingData"]["adaptiveFormats"]:
        at = f.get("audioTrack")
        if at and f.get("url"):
            tracks[at["id"]] = (at["displayName"], at.get("audioIsDefault"))
    assert "hi.3" in tracks and tracks["hi.3"][0] == "Hindi", tracks
    assert any(v[1] for v in tracks.values()), "a default track exists"
    print("audio tracks:", len(tracks), "Hindi dub:", tracks["hi.3"],
          "default:", [k for k, v in tracks.items() if v[1]])

    # 8K rung still in the ladder
    r = player("1La4QzGeaaQ")
    heights = sorted({f["height"] for f in r["streamingData"]["adaptiveFormats"]
                      if f.get("height") and f.get("url")}, reverse=True)
    assert 4320 in heights, heights
    print("ladder heights incl 4320p:", heights)

    # Next: likes/date/owner
    body = ctx("WEB", "2.20251203.01.00", visitorData=visitor)
    body["videoId"] = "dQw4w9WgXcQ"
    resp = post("next?prettyPrint=false", body, WEB_UA, "1",
                "2.20251203.01.00", visitor)
    blob = json.dumps(resp)
    assert "videoPrimaryInfoRenderer" in blob
    assert "segmentedLikeDislikeButtonViewModel" in blob
    assert "videoSecondaryInfoRenderer" in blob
    assert "subscriberCountText" in blob
    print("next primary/like/secondary/subscriber shapes: ok")

    # Search item channel identity
    body = ctx("WEB", "2.20251203.01.00", visitorData=visitor)
    body["query"] = "chittiyaan kalaiyaan"
    resp = post("search?prettyPrint=false", body, WEB_UA, "1",
                "2.20251203.01.00", visitor)
    blob = json.dumps(resp)
    assert '"browseId": "UC' in blob
    print("search items carry channel browseId: ok")

    # Channel videos tab + header
    body = ctx("WEB", "2.20251203.01.00", visitorData=visitor)
    body["browseId"] = "UCq-Fj5jknLsUf-MWSy4_brA"
    body["params"] = "EgZ2aWRlb3PyBgQKAjoA"
    resp = post("browse?prettyPrint=false", body, WEB_UA, "1",
                "2.20251203.01.00", visitor)
    meta = resp["metadata"]["channelMetadataRenderer"]
    assert meta["title"] and meta["avatar"]["thumbnails"][0]["url"]
    vids = []

    def hv(node, depth=0):
        if depth > 16:
            return
        if isinstance(node, dict):
            for k in ("videoRenderer", "gridVideoRenderer", "compactVideoRenderer"):
                if k in node and node[k].get("videoId"):
                    vids.append(node[k]["videoId"])
            lk = node.get("lockupViewModel")
            if lk and lk.get("contentId"):
                vids.append(lk["contentId"])
            for v in node.values():
                hv(v, depth + 1)
        elif isinstance(node, list):
            for v in node:
                hv(v, depth + 1)

    hv(resp)
    assert len(set(vids)) >= 10, len(set(vids))
    assert "subscribers" in json.dumps(resp.get("header", {})).lower()
    print("channel header:", meta["title"], "| videos:", len(set(vids)),
          "| subscriber text present")
    print("ALL 0.1.1 PROBES PASSED")


if __name__ == "__main__":
    main()
