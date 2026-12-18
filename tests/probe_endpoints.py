#!/usr/bin/env python3
"""Server-side proof for YouGlideTube Lite's network routes.

Runs the same InnerTube requests the app makes and checks the answers
carry what the app needs: feed/search/next videos, direct adaptive
formats with valid DASH byte ranges, 8K for download, playable stream
URLs (ranged GET), and the TV device-code sign-in shape.
"""
import json
import urllib.parse
import urllib.request
import uuid

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")


def post(path, body, ua, client_id, version, visitor=None):
    headers = {"Content-Type": "application/json", "User-Agent": ua,
               "X-YouTube-Client-Name": client_id,
               "X-YouTube-Client-Version": version,
               "Origin": "https://www.youtube.com"}
    if visitor:
        headers["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request(
        "https://www.youtube.com/youtubei/v1/" + path,
        data=json.dumps(body).encode(), headers=headers)
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode())


def ctx(name, version, **extra):
    client = {"clientName": name, "clientVersion": version,
              "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}
    client.update(extra)
    return {"context": {"client": client}}


def harvest_videos(node, out, depth=0):
    if depth > 16:
        return
    if isinstance(node, dict):
        for key in ("videoRenderer", "gridVideoRenderer", "compactVideoRenderer"):
            if key in node and node[key].get("videoId"):
                out.append(node[key]["videoId"])
        lockup = node.get("lockupViewModel")
        if lockup and lockup.get("contentId"):
            out.append(lockup["contentId"])
        for value in node.values():
            harvest_videos(value, out, depth + 1)
    elif isinstance(node, list):
        for value in node:
            harvest_videos(value, out, depth + 1)


def main():
    visitor_resp = post("visitor_id?prettyPrint=false",
                        ctx("WEB", "2.20251203.01.00"),
                        WEB_UA, "1", "2.20251203.01.00")
    visitor = visitor_resp.get("responseContext", {}).get("visitorData")
    print("visitor identity minted:", bool(visitor))

    body = ctx("WEB", "2.20251203.01.00", visitorData=visitor)
    body["query"] = "lofi beats"
    videos = []
    harvest_videos(post("search?prettyPrint=false", body, WEB_UA, "1",
                        "2.20251203.01.00", visitor), videos)
    print("search videos:", len(set(videos)))

    body = ctx("WEB", "2.20251203.01.00", visitorData=visitor)
    body["videoId"] = "aqz-KE-bpKQ"
    videos = []
    harvest_videos(post("next?prettyPrint=false", body, WEB_UA, "1",
                        "2.20251203.01.00", visitor), videos)
    print("up-next videos:", len(set(videos)))

    body = ctx("WEB", "2.20251203.01.00", visitorData=visitor)
    body["browseId"] = "FEwhat_to_watch"
    videos = []
    harvest_videos(post("browse?prettyPrint=false", body, WEB_UA, "1",
                        "2.20251203.01.00", visitor), videos)
    print("guest home browse videos from this server:", len(set(videos)),
          "(empty here is why the app falls back to seed searches)")

    clients = [
        ("VISIONOS", "1.02", "101",
         "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 "
         "(KHTML, like Gecko) Version/26.0 Safari/605.1.15",
         dict(deviceMake="Apple", deviceModel="RealityDevice17,1",
              osName="visionOS", osVersion="26.5.23O471")),
        ("IOS_PRODUCER", "0.147.945", "92",
         "com.google.ios.youtubeproducer/0.147.945 "
         "(iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
         dict(deviceMake="Apple", deviceModel="iPhone16,2",
              osName="iPhone", osVersion="18.3.2.22D82")),
        ("ANDROID_VR", "1.65.10", "28",
         "com.google.android.apps.youtube.vr.oculus/1.65.10 "
         "(Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
         dict(deviceMake="Oculus", deviceModel="Quest 3",
              androidSdkVersion=32, osName="Android", osVersion="12L")),
    ]
    for video_id, label in [("aqz-KE-bpKQ", "4K video"), ("1La4QzGeaaQ", "8K video")]:
        for name, version, client_id, ua, extra in clients:
            body = ctx(name, version, visitorData=visitor, **extra)
            body["videoId"] = video_id
            body["contentCheckOk"] = True
            body["racyCheckOk"] = True
            path = "player?prettyPrint=false"
            if name == "VISIONOS":
                path += "&t=" + uuid.uuid4().hex[:16]
            resp = post(path, body, ua, client_id, version, visitor)
            formats = [f for f in resp.get("streamingData", {})
                       .get("adaptiveFormats", []) if f.get("url")]
            heights = sorted({f["height"] for f in formats if f.get("height")},
                             reverse=True)
            bad_ranges = 0
            for f in formats:
                length = int(f.get("contentLength") or 0)
                for key in ("initRange", "indexRange"):
                    rng = f.get(key)
                    if rng and length:
                        if not (0 <= int(rng["start"]) <= int(rng["end"]) < length):
                            bad_ranges += 1
            print(f"player {label} via {name}: status="
                  f"{resp.get('playabilityStatus', {}).get('status')} "
                  f"direct adaptive={len(formats)} heights={heights[:5]} "
                  f"bad DASH ranges={bad_ranges}")
            if name == "VISIONOS":
                video = [f for f in formats if f.get("height") == 1080][0]
                audio = [f for f in formats
                         if f["mimeType"].startswith("audio/mp4")][0]
                for kind, fmt in [("video1080", video), ("aac audio", audio)]:
                    req = urllib.request.Request(
                        fmt["url"], headers={"User-Agent": ua,
                                             "Range": "bytes=0-65535"})
                    with urllib.request.urlopen(req, timeout=20) as r:
                        data = r.read()
                        print(f"  ranged GET {kind}: HTTP {r.status} "
                              f"{len(data)} bytes")

    form = urllib.parse.urlencode({
        "client_id": "861556708454-d6dlm3lh05idd8npek18k6be8ba3oc68"
                     ".apps.googleusercontent.com",
        "scope": "https://www.googleapis.com/auth/youtube"}).encode()
    req = urllib.request.Request("https://oauth2.googleapis.com/device/code",
                                 data=form)
    with urllib.request.urlopen(req, timeout=25) as resp:
        code = json.loads(resp.read().decode())
    print("device-code sign-in: user_code shape ok:",
          bool(code.get("user_code")), "verification_url:",
          code.get("verification_url"), "interval:", code.get("interval"))


if __name__ == "__main__":
    main()
