#!/usr/bin/env python3
"""Structural validation of an Mp4Muxer output file.

Checks the box-level invariants a strict player (Android MediaExtractor /
MediaCodec) relies on: chunk table consistency (stsc/co64/stsz), sample
bytes lying inside mdat, monotonic DTS, presentation timestamps matching
the expected set, edit-list/media durations covering the last sample, and
a real av01/mp4a sample entry with its config box.

Usage: validate_mp4.py <file.mp4> [--expect-video-pts-us 0,33333,...]
Exit code 0 = valid, 1 = problems found (printed).
"""
import struct
import sys

data = open(sys.argv[1], "rb").read()
problems = []


def boxes(start, end):
    i = start
    while i + 8 <= end:
        size, typ = struct.unpack(">I4s", data[i:i + 8])
        typ = typ.decode("latin1")
        hdr = 8
        if size == 1:
            size = struct.unpack(">Q", data[i + 8:i + 16])[0]
            hdr = 16
        elif size == 0:
            size = end - i
        if size < hdr or i + size > len(data):
            problems.append(f"box {typ} at {i} has bad size {size}")
            return
        yield typ, i, i + hdr, i + size
        i += size


def find(start, end, typ):
    for t, i, body, box_end in boxes(start, end):
        if t == typ:
            return i, body, box_end
    return None


def u32(off):
    return struct.unpack(">I", data[off:off + 4])[0]


def runs(body):
    n = u32(body + 4)
    out = []
    for j in range(n):
        count, value = struct.unpack(">II", data[body + 8 + j * 8:body + 16 + j * 8])
        out.extend([value] * count)
    return out


top = list(boxes(0, len(data)))
types = [t for t, *_ in top]
print("top-level boxes:", types)
if types[:1] != ["ftyp"]:
    problems.append("first box is not ftyp")
mdat = find(0, len(data), "mdat")
moov = find(0, len(data), "moov")
if not mdat or not moov:
    problems.append("missing mdat or moov")
    print("PROBLEMS:", problems)
    sys.exit(1)
mdat_body, mdat_end = mdat[1], mdat[2]
ftyp_body = top[0][2]
print("ftyp brands:", data[ftyp_body:ftyp_body + 24])
brands = data[ftyp_body:ftyp_body + 24]
if b"iso2" not in brands:
    problems.append("ftyp missing iso2 compatible brand (HW-strict)")

mvhd = find(moov[1], moov[2], "mvhd")
movie_timescale = u32(mvhd[1] + 12)
movie_duration = u32(mvhd[1] + 16)
print(f"mvhd timescale={movie_timescale} duration={movie_duration}")

expect_pts = None
if "--expect-video-pts-us" in sys.argv:
    arg = sys.argv[sys.argv.index("--expect-video-pts-us") + 1]
    expect_pts = [int(x) for x in arg.split(",") if x]

for trak_i, (t, trak_start, trak_body, trak_end) in enumerate(
        [b for b in boxes(moov[1], moov[2]) if b[0] == "trak"]):
    tkhd = find(trak_body, trak_end, "tkhd")
    tkhd_duration = u32(tkhd[1] + 20)
    edts = find(trak_body, trak_end, "edts")
    elst = find(edts[1], edts[2], "elst") if edts else None
    elst_entries = []
    if elst:
        n = u32(elst[1] + 4)
        for j in range(n):
            dur, media_time = struct.unpack(
                ">Ii", data[elst[1] + 8 + j * 8:elst[1] + 16 + j * 8])
            elst_entries.append((dur, media_time))
    mdia = find(trak_body, trak_end, "mdia")
    mdhd = find(mdia[1], mdia[2], "mdhd")
    timescale = u32(mdhd[1] + 12)
    mdhd_duration = u32(mdhd[1] + 16)
    hdlr = find(mdia[1], mdia[2], "hdlr")
    handler = data[hdlr[1] + 8:hdlr[1] + 12].decode("latin1")
    minf = find(mdia[1], mdia[2], "minf")
    stbl = find(minf[1], minf[2], "stbl")
    stsd = find(stbl[1], stbl[2], "stsd")
    entry_start = stsd[1] + 8
    entry_size = u32(entry_start)
    entry_type = data[entry_start + 4:entry_start + 8].decode("latin1")
    entry_end = entry_start + entry_size
    config = None
    if entry_type in ("av01", "vp09", "avc1", "hvc1"):
        for ct in ("av1C", "vpcC", "avcC", "hvcC"):
            c = find(entry_start + 8 + 78, entry_end, ct)
            if c:
                config = (ct, data[c[1]:c[2]].hex())
    if entry_type in ("mp4a", "Opus"):
        for ct in ("esds", "dOps"):
            c = find(entry_start + 8 + 28, entry_end, ct)
            if c:
                config = (ct, data[c[1]:c[2]].hex())
    stts = runs(find(stbl[1], stbl[2], "stts")[1])
    ctts_box = find(stbl[1], stbl[2], "ctts")
    ctts = runs(ctts_box[1]) if ctts_box else [0] * len(stts)
    stss_box = find(stbl[1], stbl[2], "stss")
    stss = []
    if stss_box:
        n = u32(stss_box[1] + 4)
        stss = [u32(stss_box[1] + 8 + j * 4) for j in range(n)]
    stsz = find(stbl[1], stbl[2], "stsz")
    sample_size = u32(stsz[1] + 4)
    count = u32(stsz[1] + 8)
    sizes = [sample_size or u32(stsz[1] + 12 + j * 4) for j in range(count)]
    stsc = find(stbl[1], stbl[2], "stsc")
    stsc_entries = []
    n = u32(stsc[1] + 4)
    for j in range(n):
        stsc_entries.append(struct.unpack(
            ">III", data[stsc[1] + 8 + j * 12:stsc[1] + 20 + j * 12]))
    co64 = find(stbl[1], stbl[2], "co64")
    stco = find(stbl[1], stbl[2], "stco")
    offsets = []
    if co64:
        n = u32(co64[1] + 4)
        offsets = [struct.unpack(">Q", data[co64[1] + 8 + j * 8:
                                             co64[1] + 16 + j * 8])[0]
                   for j in range(n)]
    elif stco:
        n = u32(stco[1] + 4)
        offsets = [u32(stco[1] + 8 + j * 4) for j in range(n)]

    print(f"trak{trak_i} handler={handler} entry={entry_type} "
          f"config={config} timescale={timescale} "
          f"mdhd_duration={mdhd_duration} tkhd_duration={tkhd_duration} "
          f"elst={elst_entries} samples={count} chunks={len(offsets)} "
          f"stsc={stsc_entries} stss={stss[:8]}")
    print(f"  stts runs sample: {stts[:6]}... last={stts[-3:] if stts else []}")
    if ctts_box:
        print(f"  ctts sample: {ctts[:12]} min={min(ctts)} max={max(ctts)}")

    if len(stts) != count:
        problems.append(f"trak{trak_i}: stts covers {len(stts)} of {count} samples")
    if len(ctts) != count:
        problems.append(f"trak{trak_i}: ctts covers {len(ctts)} of {count} samples")
    if any(d <= 0 for d in stts):
        problems.append(f"trak{trak_i}: non-positive stts delta")
    want_config = {"av01": "av1C", "vp09": "vpcC", "avc1": "avcC",
                   "hvc1": "hvcC", "mp4a": "esds", "Opus": "dOps"}
    if entry_type in want_config and not (
            config and config[0] == want_config[entry_type]):
        problems.append(
            f"trak{trak_i}: {entry_type} entry without {want_config[entry_type]}")

    # Chunk walk: stsc must account for every sample exactly once, and
    # every sample's bytes must lie inside mdat.
    idx = 0
    for chunk_no, off in enumerate(offsets, start=1):
        per_chunk = None
        for first, per, _desc in stsc_entries:
            if first <= chunk_no:
                per_chunk = per
        if per_chunk is None:
            problems.append(f"trak{trak_i}: no stsc entry for chunk {chunk_no}")
            break
        # The last chunk may hold the remainder; every other chunk must
        # hold exactly the stsc count.
        take = per_chunk
        if chunk_no == len(offsets):
            take = count - idx
            if take <= 0 or take > per_chunk:
                problems.append(
                    f"trak{trak_i}: last chunk holds {take} samples but "
                    f"stsc claims {per_chunk} per chunk")
        pos = off
        for _ in range(min(take, count - idx)):
            if pos < mdat_body or pos + sizes[idx] > mdat_end:
                problems.append(
                    f"trak{trak_i}: sample {idx} at {pos}+{sizes[idx]} "
                    f"outside mdat [{mdat_body},{mdat_end})")
                break
            if entry_type == "mp4a" and sizes[idx] > 1:
                b0, b1 = data[pos], data[pos + 1]
                if b0 == 0xFF and (b1 & 0xF0) == 0xF0:
                    problems.append(
                        f"trak{trak_i}: audio sample {idx} carries ADTS "
                        "header (grouped frames break HW decoders)")
            pos += sizes[idx]
            idx += 1
    if idx != count:
        problems.append(
            f"trak{trak_i}: chunks account for {idx} of {count} samples")

    # HW-strict: stco (not co64) when offsets fit in 32 bits, the
    # form MediaMuxer/ffmpeg write and every HW demuxer accepts.
    if co64 and offsets and max(offsets) <= 0xFFFFFFFF:
        problems.append(f"trak{trak_i}: co64 used although stco fits")
    if handler == "vide" and stss and stss[0] != 1:
        problems.append(f"trak{trak_i}: first video sample not sync")
    dts = []
    acc = 0
    for d in stts:
        dts.append(acc)
        acc += d
    cts = [d + c for d, c in zip(dts, ctts)]
    if mdhd_duration < acc:
        problems.append(
            f"trak{trak_i}: mdhd duration {mdhd_duration} < sum(stts) {acc}")
    presented_end = max(c + d for c, d in zip(cts, stts)) if cts else 0
    if elst_entries:
        seg_dur, media_time = elst_entries[0]
        presented = [round((c - media_time) * 1000000 / timescale) for c in cts]
        seg_end_us = seg_dur * 1000000 // movie_timescale
        last_end_us = round((presented_end - media_time) * 1000000 / timescale)
        if seg_end_us < last_end_us - 2000:
            problems.append(
                f"trak{trak_i}: elst segment {seg_dur} (movie timescale) "
                f"ends at {seg_end_us}us but last sample ends at "
                f"{last_end_us}us")
        if min(presented) < -2000:
            problems.append(
                f"trak{trak_i}: first presented PTS {min(presented)}us < 0")
    else:
        presented = [round(c * 1000000 / timescale) for c in cts]
    print(f"  DTS[0:6]={[d for d in dts[:6]]} CTS[0:6]={cts[:6]} "
          f"presented_us[0:6]={presented[:6]} "
          f"presented_end_us={max(presented) if presented else 0}")
    if handler == "vide" and expect_pts is not None:
        got = sorted(presented)
        want = sorted(expect_pts)
        if len(got) != len(want) or any(
                abs(g - w) > 2000 for g, w in zip(got, want)):
            problems.append(
                f"video presented PTS mismatch: got {got[:8]}... "
                f"want {want[:8]}...")

if problems:
    print("INVALID:")
    for p in problems:
        print(" -", p)
    sys.exit(1)
print("VALID")
