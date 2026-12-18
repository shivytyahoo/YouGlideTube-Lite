#!/usr/bin/env python3
"""Honest probe for the extras area (AccountExtras / SystemExtras).

What CAN be proven from this server without an account:
  * GitHub releases endpoint for the updater answers and carries the
    fields SystemExtras.parseRelease reads (tag_name, body, html_url,
    assets[] with name/browser_download_url/size), and whether a Lite
    APK asset exists today (installable or news-only).
  * ListenBrainz validate-token answers its documented shape for a
    bogus token (valid=false), proving the endpoint + field names.
  * Guest comment-write endpoints exist as routes: POSTing a bogus
    createCommentParams as a guest must NOT 404 the route itself
    (comment/create_comment is registered; comment/create was the
    main app's historic bare-404 route). Any auth/params refusal
    (400/401/403) proves the route; success is impossible as guest
    and is never claimed.
  * FEnotifications browse as guest: shape of the refusal (the inbox
    needs sign-in; the parser is defensive for that reason).

What CANNOT be proven here and is NOT claimed: posting/replying/
liking/deleting a real comment, the signed-in notifications payload
shape, history ping recording, account switching, widget rendering,
installer flow. Those need the user's signed-in device.
"""
import json
import urllib.error
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
WEB_VERSION = "2.20251203.01.00"


def request(url, body=None, headers=None):
    data = json.dumps(body).encode() if body is not None else None
    req = urllib.request.Request(url, data=data, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=30) as resp:
            return resp.status, resp.read().decode("utf-8", "replace")
    except urllib.error.HTTPError as e:
        return e.code, e.read().decode("utf-8", "replace")


def ctx():
    return {"context": {"client": {
        "clientName": "WEB", "clientVersion": WEB_VERSION,
        "hl": "en", "gl": "IN", "utcOffsetMinutes": 330}}}


def yt_headers():
    return {"Content-Type": "application/json", "User-Agent": WEB_UA,
            "X-YouTube-Client-Name": "1",
            "X-YouTube-Client-Version": WEB_VERSION,
            "Origin": "https://www.youtube.com"}


def main():
    failures = []

    # --- updater endpoint -------------------------------------------
    status, text = request(
        "https://api.github.com/repos/shivytyahoo/YouGlideTube/releases/latest",
        headers={"Accept": "application/vnd.github+json",
                 "User-Agent": "YouGlideTube-Lite"})
    print(f"updater: HTTP {status}")
    if status != 200:
        failures.append("github releases endpoint")
    else:
        root = json.loads(text)
        for field in ("tag_name", "name", "body", "html_url", "assets"):
            print(f"  {field}: {'present' if field in root else 'MISSING'}")
            if field not in root:
                failures.append(f"release field {field}")
        assets = root.get("assets") or []
        lite = [a["name"] for a in assets
                if a.get("name", "").lower().endswith(".apk")
                and "lite" in a.get("name", "").lower()]
        print(f"  tag={root.get('tag_name')} assets="
              f"{[a.get('name') for a in assets]}")
        print(f"  lite APK asset: {lite or 'none (updater is news-only)'}")

    # --- ListenBrainz token validation shape -------------------------
    status, text = request(
        "https://api.listenbrainz.org/1/validate-token",
        headers={"Authorization": "Token bogus-probe-token",
                 "User-Agent": "YouGlideTube-Lite"})
    print(f"listenbrainz validate-token: HTTP {status} body={text[:160]}")
    try:
        root = json.loads(text)
        if "valid" not in root:
            failures.append("listenbrainz valid field")
        elif root["valid"]:
            failures.append("bogus token unexpectedly valid")
    except ValueError:
        failures.append("listenbrainz JSON shape")

    # --- comment write routes exist (guest refusal, not route 404) ---
    for path, field in (
            ("comment/create_comment", "createCommentParams"),
            ("comment/create_comment_reply", "createReplyParams"),
            ("comment/update_comment", "updateCommentParams"),
            ("comment/perform_comment_action", None)):
        body = ctx()
        if field:
            body[field] = "bogus-probe-params"
            body["commentText"] = "probe"
        else:
            body["actions"] = ["bogus-probe-action"]
        status, text = request(
            f"https://www.youtube.com/youtubei/v1/{path}?prettyPrint=false",
            body=body, headers=yt_headers())
        print(f"{path}: guest HTTP {status} (route exists if not 404)")
        if status == 404:
            failures.append(f"{path} route 404")

    # --- notifications browse as guest -------------------------------
    body = ctx()
    body["browseId"] = "FEnotifications"
    status, text = request(
        "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false",
        body=body, headers=yt_headers())
    has_notif = "notificationRenderer" in text or "notificationViewModel" in text
    print(f"FEnotifications guest: HTTP {status} "
          f"notification renderers present={has_notif} "
          f"(signed-in shape unproven from here)")

    # --- history browse id as guest ----------------------------------
    body = ctx()
    body["browseId"] = "FEhistory"
    status, text = request(
        "https://www.youtube.com/youtubei/v1/browse?prettyPrint=false",
        body=body, headers=yt_headers())
    print(f"FEhistory guest: HTTP {status} bytes={len(text)}")

    print()
    if failures:
        print("PROBE FAILURES:", ", ".join(failures))
        raise SystemExit(1)
    print("PROBE OK: updater + ListenBrainz shapes proven; comment "
          "write routes registered (guest-refused); signed-in "
          "behaviour remains device-unverified.")


if __name__ == "__main__":
    main()
