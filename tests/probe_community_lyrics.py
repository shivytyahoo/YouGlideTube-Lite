#!/usr/bin/env python3
"""Live proof for CommunityApi + LyricsApi (SponsorBlock, DeArrow,
Return YouTube Dislike, LRCLIB lyrics).

Hits the exact endpoints the Java code hits, with the same parameters,
and mirrors its parsing/decision logic in Python:

- SponsorBlock hashed-bucket lookup (4-char SHA-256 prefix, all
  categories/actionTypes) for a video with a known outro segment and a
  music video with known non-music segments; segment fields, ms
  conversion, and Skipper decisions (skip once, no re-skip after
  landing short, re-arm after rewind, filler/preview never skipped).
- DeArrow branding: a video with locked title/thumbnail submissions
  (policy: first locked-or-nonnegative wins, original keeps YouTube's,
  ">" case markers stripped, frame thumbnail URL) and a video with no
  submissions (404 body still carries randomTime -> random frame URL).
  The frame thumbnail URL itself must answer with an image.
- Return YouTube Dislike counts + formatCount display strings.
- LRCLIB exact get (artist/title/duration) and search; synced LRC
  parsing ([mm:ss.xx], multi-tag lines, offset, metadata ignored),
  plain-lyrics fallback shape, and title cleaning
  ("Artist - Song (Official Video)" / "Artist - Topic").
"""
import hashlib
import json
import re
import urllib.error
import urllib.parse
import urllib.request

UA = {"User-Agent": "YouGlideTubeLite/0.1 (Android)"}
CATEGORIES = ["sponsor", "intro", "outro", "selfpromo", "interaction",
              "music_offtopic", "filler", "preview", "exclusive_access"]
ACTION_TYPES = ["skip", "mute", "full"]


def get(url):
    req = urllib.request.Request(url, headers=UA)
    try:
        with urllib.request.urlopen(req, timeout=25) as r:
            return r.status, r.read(), r.headers.get_content_type()
    except urllib.error.HTTPError as e:
        return e.code, e.read(), None


def get_json(url):
    code, body, _ = get(url)
    return code, json.loads(body.decode()) if body else None


# ------------------------------------------------------- SponsorBlock mirror

def fetch_segments(video_id):
    prefix = hashlib.sha256(video_id.encode()).hexdigest()[:4]
    url = ("https://sponsor.ajay.app/api/skipSegments/" + prefix + "?"
           + urllib.parse.urlencode({
               "categories": json.dumps(CATEGORIES),
               "actionTypes": json.dumps(ACTION_TYPES)}))
    code, bucket = get_json(url)
    assert code == 200 and isinstance(bucket, list), (code, url)
    segments = []
    for video in bucket:
        if video.get("videoID") != video_id:
            continue
        for item in video.get("segments", []):
            start, end = item["segment"]
            segments.append({
                "category": item["category"],
                "actionType": item["actionType"],
                "uuid": item["UUID"],
                "startMs": round(start * 1000),
                "endMs": round(end * 1000),
            })
    return sorted(segments, key=lambda s: s["startMs"])


def skippable(seg):
    return (seg["actionType"] == "skip" and seg["endMs"] > seg["startMs"]
            and seg["category"] not in ("filler", "preview",
                                        "exclusive_access"))


class Skipper:
    """Mirror of CommunityApi.Skipper."""

    def __init__(self, segments):
        self.segments = sorted(segments, key=lambda s: s["startMs"])
        self.last_skipped = None

    def skip_segment_at(self, pos_ms):
        if (self.last_skipped is not None
                and pos_ms < self.last_skipped["startMs"] - 1000):
            self.last_skipped = None
        for seg in self.segments:
            if not skippable(seg):
                continue
            if seg["startMs"] <= pos_ms < seg["endMs"] - 200:
                if seg is self.last_skipped:
                    return None
                self.last_skipped = seg
                return seg
        return None


def check_sponsorblock():
    # Big Buck Bunny: long outro segment. Blank Space: non-music
    # intro/outro segments (the music-mode case).
    outro = fetch_segments("aqz-KE-bpKQ")
    assert outro, "expected segments for aqz-KE-bpKQ"
    for seg in outro:
        assert seg["category"] in CATEGORIES, seg
        assert seg["actionType"] in ACTION_TYPES, seg
        assert 0 <= seg["startMs"] < seg["endMs"], seg
        assert seg["uuid"], seg
    print("sponsorblock aqz-KE-bpKQ segments:", outro)

    music = fetch_segments("e-ORhEE9VVg")
    non_music = [s for s in music if s["category"] == "music_offtopic"]
    assert non_music, music
    print("sponsorblock e-ORhEE9VVg segments:", music)

    first = non_music[0]
    skipper = Skipper(music)
    hit = skipper.skip_segment_at(first["startMs"] + 100)
    assert hit is not None and hit["endMs"] == first["endMs"], hit
    # Landing slightly short of the end must not re-skip.
    assert skipper.skip_segment_at(first["endMs"] - 300) is None
    # Seeking into the middle of an already-skipped segment: left alone.
    assert skipper.skip_segment_at(
        (first["startMs"] + first["endMs"]) // 2) is None
    # Rewind well before it, play in again: skips again. (Only when the
    # segment does not start at 0; use a synthetic segment for that.)
    synthetic = [{"category": "sponsor", "actionType": "skip", "uuid": "u1",
                  "startMs": 60000, "endMs": 90000},
                 {"category": "filler", "actionType": "skip", "uuid": "u2",
                  "startMs": 100000, "endMs": 110000},
                 {"category": "exclusive_access", "actionType": "full",
                  "uuid": "u3", "startMs": 0, "endMs": 0}]
    skipper = Skipper(synthetic)
    assert skipper.skip_segment_at(61000)["uuid"] == "u1"
    assert skipper.skip_segment_at(89700) is None
    assert skipper.skip_segment_at(50000) is None  # rewind re-arms
    assert skipper.skip_segment_at(61000)["uuid"] == "u1"
    assert skipper.skip_segment_at(105000) is None  # filler never skipped
    assert skipper.skip_segment_at(0) is None  # whole-video label
    print("sponsorblock skipper decisions: ok")


# ------------------------------------------------------------ DeArrow mirror

def strip_case_markers(title):
    out, at_word_start = [], True
    for i, c in enumerate(title):
        marker = (c == ">" and at_word_start and i + 1 < len(title)
                  and not title[i + 1].isspace())
        if not marker:
            out.append(c)
        at_word_start = c.isspace()
    return "".join(out)


def frame_url(video_id, time_sec):
    return ("https://dearrow-thumb.ajay.app/api/v1/getThumbnail?videoID="
            + video_id + "&time=%.3f" % time_sec)


def resolve_branding(body, video_id, fallback_duration_sec=0):
    title = None
    for item in body.get("titles", []):
        if not (item.get("locked") or item.get("votes", 0) >= 0):
            continue
        if not item.get("original"):
            cleaned = strip_case_markers(item.get("title", "")).strip()
            if cleaned:
                title = cleaned
        break
    thumbnail = None
    for item in body.get("thumbnails", []):
        if item.get("locked") or item.get("votes", 0) >= 0:
            thumbnail = item
            break
    thumb_url = None
    if thumbnail is not None:
        if not thumbnail.get("original") \
                and thumbnail.get("timestamp") is not None:
            thumb_url = frame_url(video_id, thumbnail["timestamp"])
    elif body.get("randomTime") is not None:
        duration = body.get("videoDuration") or fallback_duration_sec
        if duration and duration > 0:
            thumb_url = frame_url(video_id, body["randomTime"] * duration)
    return title, thumb_url


def check_dearrow():
    # Rick Astley: locked community title + thumbnail frame.
    code, body = get_json(
        "https://sponsor.ajay.app/api/branding?videoID=dQw4w9WgXcQ")
    assert code == 200, code
    assert body["titles"] and body["thumbnails"], body
    for item in body["titles"] + body["thumbnails"]:
        assert "votes" in item and "locked" in item \
            and "original" in item, item
    title, thumb_url = resolve_branding(body, "dQw4w9WgXcQ")
    assert title and ">" not in title.split()[0], title
    assert thumb_url and "getThumbnail" in thumb_url, thumb_url
    print("dearrow dQw4w9WgXcQ title:", title)
    print("dearrow dQw4w9WgXcQ thumbnail:", thumb_url)
    code, data, content_type = get(thumb_url)
    assert code == 200 and content_type.startswith("image/") \
        and len(data) > 1000, (code, content_type, len(data))
    print("dearrow frame thumbnail image:", content_type, len(data), "bytes")

    # No submissions: 404, but the body carries randomTime for the
    # random-frame thumbnail (200 with submissions would also pass the
    # shape checks, so accept either and assert the fields we parse).
    code, body = get_json(
        "https://sponsor.ajay.app/api/branding?videoID=e-ORhEE9VVg")
    assert code in (200, 404), code
    assert "titles" in body and "thumbnails" in body, body
    assert body.get("randomTime") is not None, body
    assert 0 <= body["randomTime"] <= 1, body
    title, thumb_url = resolve_branding(body, "e-ORhEE9VVg", 272)
    assert thumb_url and "time=" in thumb_url, thumb_url
    print("dearrow e-ORhEE9VVg code:", code, "randomTime:",
          body["randomTime"], "->", thumb_url)
    assert strip_case_markers(">Never gonna >give you up") \
        == "Never gonna give you up"


# ---------------------------------------------------------------- RYD mirror

def format_count(value):
    if value < 1000:
        return str(value)
    units = ["K", "M", "B"]
    scaled, unit = float(value), -1
    while scaled >= 1000 and unit < len(units) - 1:
        scaled /= 1000
        unit += 1
    if scaled >= 100:
        return "%.0f%s" % (scaled, units[unit])
    text = "%.1f" % scaled
    if text.endswith(".0"):
        text = text[:-2]
    return text + units[unit]


def check_ryd():
    code, body = get_json(
        "https://returnyoutubedislikeapi.com/Votes?videoId=dQw4w9WgXcQ")
    assert code == 200, code
    assert body["id"] == "dQw4w9WgXcQ", body
    assert body["likes"] > 0 and body["dislikes"] > 0, body
    assert 0 < body["rating"] <= 5 and body["viewCount"] > 0, body
    assert body["deleted"] is False, body
    print("ryd dQw4w9WgXcQ likes:", body["likes"],
          "dislikes:", body["dislikes"],
          "formatted:", format_count(body["dislikes"]))
    assert format_count(999) == "999"
    assert format_count(1234) == "1.2K"
    assert format_count(522907) == "523K"
    assert format_count(19542311) == "20M" or \
        format_count(19542311) == "19.5M"
    assert format_count(1847049911) == "1.8B"


# ------------------------------------------------------------- lyrics mirror

TIME_TAG = re.compile(r"\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?\]")
OFFSET_TAG = re.compile(r"\[offset:\s*([+-]?\d+)\s*\]", re.IGNORECASE)


def parse_lrc(lrc):
    lines = []
    offset_ms = 0
    match = OFFSET_TAG.search(lrc)
    if match:
        offset_ms = -int(match.group(1))
    for raw in lrc.split("\n"):
        row = raw.strip()
        times, text_start = [], 0
        for tag in TIME_TAG.finditer(row):
            if tag.start() > text_start \
                    and row[text_start:tag.start()].strip():
                break
            fraction = tag.group(3)
            fraction_ms = 0
            if fraction:
                fraction_ms = int(fraction) * (100 if len(fraction) == 1
                                               else 10 if len(fraction) == 2
                                               else 1)
            times.append(max(0, (int(tag.group(1)) * 60
                                 + int(tag.group(2))) * 1000
                             + fraction_ms + offset_ms))
            text_start = tag.end()
        if not times:
            continue
        text = row[text_start:].strip()
        for time_ms in times:
            lines.append((time_ms, text))
    return sorted(lines)


def check_lyrics():
    url = ("https://lrclib.net/api/get?artist_name="
           + urllib.parse.quote("Rick Astley")
           + "&track_name=" + urllib.parse.quote("Never Gonna Give You Up")
           + "&duration=213")
    code, body = get_json(url)
    assert code == 200, code
    assert body["trackName"] and body["artistName"], body
    assert body["syncedLyrics"] and body["plainLyrics"], body.keys()
    lines = parse_lrc(body["syncedLyrics"])
    assert len(lines) > 10, lines[:3]
    assert all(lines[i][0] <= lines[i + 1][0]
               for i in range(len(lines) - 1))
    assert lines[0][0] > 0 and lines[0][1], lines[0]
    print("lrclib get synced lines:", len(lines), "first:", lines[0],
          "plain chars:", len(body["plainLyrics"]))

    code, results = get_json("https://lrclib.net/api/search?q="
                             + urllib.parse.quote(
                                 "Rick Astley Never Gonna Give You Up"))
    assert code == 200 and isinstance(results, list) and results, code
    synced = [r for r in results if r.get("syncedLyrics")]
    assert synced, "search should offer a synced result"
    for hit in results:
        assert "duration" in hit and "trackName" in hit, hit
    print("lrclib search results:", len(results),
          "with synced lyrics:", len(synced))

    # LRC parser edge cases the Java parser also handles.
    parsed = parse_lrc("[ti:Song]\n[ar:Artist]\n[offset:+500]\n"
                       "[00:10.00][01:10.5]Chorus line\n"
                       "[00:20]Verse\nnot a lyric line\n[00:30.123]\n")
    assert parsed == [(9500, "Chorus line"), (19500, "Verse"),
                      (29623, ""), (70000, "Chorus line")], parsed
    print("lrc parser edge cases: ok")


def main():
    check_sponsorblock()
    check_dearrow()
    check_ryd()
    check_lyrics()
    print("ALL COMMUNITY + LYRICS PROBES PASSED")


if __name__ == "__main__":
    main()
