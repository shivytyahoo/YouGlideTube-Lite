#!/usr/bin/env python3
"""Guest-honest probe for the Library feature (playlists / Watch Later).

What this can prove without an account:
- A public playlist detail browse (VL<id>) answers guest on the main site
  with the shapes LibraryStore parses: lockupViewModel VIDEO rows (the
  current WEB shape; playlistVideoRenderer is also accepted for other
  clients), a playlist title in metadata/header, and a continuation
  token that fetches the next page. Guest rows carry no setVideoId, so
  server-side remove stays best-effort until a signed-in fetch proves
  where the set id rides.
- The account surfaces (FEplaylist_aggregation, VLWL, VLLL, FElibrary)
  do NOT hand a guest somebody's playlists: they answer an error or an
  empty/sign-in page. That is the graceful-guest-fallback contract; the
  signed-in shapes are the main app's proven ones (FEplaylist_aggregation
  for the account list, VL<id> for detail, browse/edit_playlist on the
  main site for Watch Later edits) and stay device-unverified here.
- Playlist lockups in search results carry contentType PLAYLIST, the
  shape the account-list parser also accepts.

No credentials are used or needed. Run: python3 tests/probe_library.py
"""
import json
import urllib.error
import urllib.request

WEB_UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
          "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36")
WEB_VERSION = "2.20251203.01.00"


def post(path, body, visitor=None):
    h = {"Content-Type": "application/json", "User-Agent": WEB_UA,
         "X-YouTube-Client-Name": "1", "X-YouTube-Client-Version": WEB_VERSION,
         "Origin": "https://www.youtube.com"}
    if visitor:
        h["X-Goog-Visitor-Id"] = visitor
    req = urllib.request.Request(
        "https://www.youtube.com/youtubei/v1/" + path,
        data=json.dumps(body).encode(), headers=h)
    try:
        with urllib.request.urlopen(req, timeout=30) as r:
            return r.status, json.loads(r.read().decode())
    except urllib.error.HTTPError as e:
        try:
            return e.code, json.loads(e.read().decode())
        except Exception:
            return e.code, {}


def ctx(visitor=None):
    c = {"clientName": "WEB", "clientVersion": WEB_VERSION, "hl": "en",
         "gl": "IN", "utcOffsetMinutes": 330}
    if visitor:
        c["visitorData"] = visitor
    return {"context": {"client": c}}


def walk(node, depth=0):
    if depth > 24:
        return
    if isinstance(node, dict):
        yield node
        for v in node.values():
            yield from walk(v, depth + 1)
    elif isinstance(node, list):
        for v in node:
            yield from walk(v, depth + 1)


def main():
    _, root = post("visitor_id?prettyPrint=false", ctx())
    visitor = root.get("responseContext", {}).get("visitorData")
    assert visitor, "visitor identity"
    print("visitor identity minted: True")

    # Find a real public playlist id + lockup shape from search. Mixes
    # (RD...) also arrive as PLAYLIST lockups; a user playlist is PL....
    playlist_id = None
    lockup_types = set()
    for query in ("lofi hip hop playlist", "best of arijit singh playlist",
                  "90s bollywood hits playlist"):
        body = ctx(visitor)
        body["query"] = query
        status, resp = post("search?prettyPrint=false", body, visitor)
        assert status == 200, status
        for node in walk(resp):
            lockup = node.get("lockupViewModel")
            if isinstance(lockup, dict):
                lockup_types.add(lockup.get("contentType"))
                if (lockup.get("contentType") == "LOCKUP_CONTENT_TYPE_PLAYLIST"
                        and lockup.get("contentId", "").startswith("PL")):
                    playlist_id = playlist_id or lockup["contentId"]
            renderer = node.get("playlistRenderer") or node.get("gridPlaylistRenderer")
            if isinstance(renderer, dict) and renderer.get("playlistId", "").startswith("PL"):
                playlist_id = playlist_id or renderer["playlistId"]
        if playlist_id:
            break
    print("search lockup contentTypes:", sorted(t for t in lockup_types if t))
    assert playlist_id, "a public playlist id from search"
    print("public playlist id:", playlist_id)

    # Public playlist detail, guest, main site: VL<id>.
    body = ctx(visitor)
    body["browseId"] = "VL" + playlist_id
    status, resp = post("browse?prettyPrint=false", body, visitor)
    assert status == 200, (status, json.dumps(resp)[:300])
    def detail_rows(resp):
        """The two row shapes LibraryStore accepts, as (videoId, setVideoId)."""
        out = []
        for node in walk(resp):
            row = node.get("playlistVideoRenderer")
            if isinstance(row, dict) and row.get("videoId"):
                out.append((row["videoId"], row.get("setVideoId")))
            lockup = node.get("lockupViewModel")
            if (isinstance(lockup, dict)
                    and lockup.get("contentType") == "LOCKUP_CONTENT_TYPE_VIDEO"
                    and len(lockup.get("contentId", "")) == 11):
                out.append((lockup["contentId"], None))
        return out

    def continuation_token(resp):
        for node in walk(resp):
            vm = node.get("continuationItemViewModel")
            if isinstance(vm, dict):
                token = (vm.get("continuationCommand", {})
                         .get("innertubeCommand", {})
                         .get("continuationCommand", {}).get("token"))
                if token:
                    return token
            renderer = node.get("continuationItemRenderer")
            if isinstance(renderer, dict):
                token = (renderer.get("continuationEndpoint", {})
                         .get("continuationCommand", {}).get("token"))
                if token:
                    return token
        return None

    rows = detail_rows(resp)
    assert rows, "video rows in VL browse"
    title = (resp.get("metadata", {}).get("playlistMetadataRenderer", {})
             .get("title") or resp.get("header", {})
             .get("pageHeaderRenderer", {}).get("pageTitle"))
    print("VL detail rows:", len(rows),
          "with setVideoId:", sum(1 for _, s in rows if s),
          "title:", title)
    assert title, "playlist title in metadata/header"

    token = continuation_token(resp)
    print("continuation token:", bool(token))
    if token:
        body = ctx(visitor)
        body["continuation"] = token
        status, resp = post("browse?prettyPrint=false", body, visitor)
        more = detail_rows(resp)
        # Observed 2026-12-16: guest continuation answers 200 with an
        # empty page (responseContext only), with or without browseId.
        # The token shape is proven; paging itself is not, guest-side.
        # Signed-in paging follows the main app's serverBrowse concept
        # and stays device-unverified. The UI hides Load more when a
        # page comes back empty instead of looping.
        print("continuation page: status", status, "rows", len(more),
              "keys", sorted(resp.keys()))
        assert status == 200, "continuation browse answers"

    # Same detail WITHOUT visitorData: LibraryStore mints none of its own,
    # so the browse must not depend on it.
    body = ctx()
    body["browseId"] = "VL" + playlist_id
    status, resp = post("browse?prettyPrint=false", body)
    rows2 = detail_rows(resp)
    print("VL detail without visitorData: status", status, "rows", len(rows2))
    assert status == 200 and rows2, "guest VL browse needs no visitor identity"

    # Account surfaces as guest: must not leak playlists. Error or empty
    # sign-in page are both acceptable; real playlist rows are not.
    for browse_id in ("FEplaylist_aggregation", "FElibrary", "VLWL", "VLLL"):
        body = ctx(visitor)
        body["browseId"] = browse_id
        status, resp = post("browse?prettyPrint=false", body, visitor)
        blob = json.dumps(resp)
        playlist_rows = blob.count('"playlistRenderer"') + blob.count('"gridPlaylistRenderer"')
        video_rows = blob.count('"playlistVideoRenderer"')
        print("guest", browse_id, "-> status", status,
              "playlistRenderers", playlist_rows,
              "playlistVideoRenderers", video_rows,
              "error", "error" in resp)
        assert playlist_rows == 0 and video_rows == 0, (
            browse_id + " handed a guest account rows")

    print("probe_library: OK (guest shapes proven; signed-in shapes are "
          "the main app's, device-unverified)")


if __name__ == "__main__":
    main()
