package android.media;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * JVM stub of android.media.MediaExtractor for the Mp4Muxer test harness.
 * Parses a plain (non-fragmented) MP4/M4A file and serves its samples in
 * decode order with presentation timestamps in microseconds, the way the
 * Android extractor does (edit-list media_time applied).
 *
 * System properties for fault injection:
 *   lite.test.reorderVideoPts=true  relabel video PTS in a B-frame
 *       pattern (decode order 0,3,1,2,4,7,5,6,...) so the muxer's
 *       DTS/CTTS reconstruction is exercised even though AV1 visible
 *       frames normally arrive in presentation order.
 *   lite.test.audioPtsOffsetUs=N    shift every audio PTS by N us.
 *   lite.test.videoPtsOffsetUs=N    shift every video PTS by N us.
 */
public final class MediaExtractor {
    public static final int SAMPLE_FLAG_SYNC = 1;

    private static final class Sample {
        long ptsUs;
        int offset;
        int size;
        boolean sync;
    }

    private static final class Track {
        MediaFormat format = new MediaFormat();
        List<Sample> samples = new ArrayList<Sample>();
        boolean isVideo;
    }

    private byte[] data;
    private final List<Track> tracks = new ArrayList<Track>();
    private Track selected;
    private int index;

    public void setDataSource(String path) throws IOException {
        data = Files.readAllBytes(new File(path).toPath());
        tracks.clear();
        selected = null;
        index = 0;
        int[] moov = findBox(0, data.length, "moov");
        if (moov == null) {
            throw new IOException("no moov in " + path);
        }
        for (int[] trak : childBoxes(moov[0], moov[1], "trak")) {
            tracks.add(parseTrak(trak[0], trak[1]));
        }
        if (tracks.isEmpty()) {
            throw new IOException("no tracks in " + path);
        }
    }

    public int getTrackCount() {
        return tracks.size();
    }

    public MediaFormat getTrackFormat(int i) {
        return tracks.get(i).format;
    }

    public void selectTrack(int i) {
        selected = tracks.get(i);
        index = 0;
    }

    public long getSampleTime() {
        if (selected == null || index >= selected.samples.size()) {
            return -1;
        }
        return selected.samples.get(index).ptsUs;
    }

    public long getSampleSize() {
        if (selected == null || index >= selected.samples.size()) {
            return -1;
        }
        return selected.samples.get(index).size;
    }

    public int getSampleFlags() {
        if (selected == null || index >= selected.samples.size()) {
            return 0;
        }
        return selected.samples.get(index).sync ? SAMPLE_FLAG_SYNC : 0;
    }

    public int readSampleData(ByteBuffer buffer, int offset) {
        if (selected == null || index >= selected.samples.size()) {
            return -1;
        }
        Sample s = selected.samples.get(index);
        if (buffer.remaining() - offset < s.size) {
            throw new IllegalArgumentException("buffer too small for sample");
        }
        buffer.position(offset);
        buffer.put(data, s.offset, s.size);
        return s.size;
    }

    public boolean advance() {
        index++;
        return selected != null && index < selected.samples.size();
    }

    public void release() {
    }

    // ---- minimal MP4 parsing ----

    private Track parseTrak(int start, int end) throws IOException {
        Track track = new Track();
        long elstMediaTime = 0;
        int[] edts = findBox(start, end, "edts");
        if (edts != null) {
            int[] elst = findBox(edts[0], edts[1], "elst");
            if (elst != null) {
                int p = elst[0];
                int version = data[p] & 0xFF;
                int count = u32(p + 4);
                if (count > 0) {
                    elstMediaTime = version == 1 ? i64(p + 16) : i32(p + 12);
                    if (elstMediaTime < 0) {
                        elstMediaTime = 0;
                    }
                }
            }
        }
        int[] mdia = findBox(start, end, "mdia");
        if (mdia == null) {
            throw new IOException("trak without mdia");
        }
        int[] mdhd = findBox(mdia[0], mdia[1], "mdhd");
        long timescale = u32(mdhd[0] + 12);
        int[] hdlr = findBox(mdia[0], mdia[1], "hdlr");
        String handler = typeAt(hdlr[0] + 8);
        track.isVideo = "vide".equals(handler);
        int[] minf = findBox(mdia[0], mdia[1], "minf");
        int[] stbl = findBox(minf[0], minf[1], "stbl");
        int s = stbl[0];
        int e = stbl[1];

        int[] stsd = findBox(s, e, "stsd");
        int entryStart = stsd[0] + 8;
        String entryType = typeAt(entryStart + 4);
        int entrySize = u32(entryStart);
        parseEntry(track, entryType, entryStart, entryStart + entrySize);

        List<Long> durations = expandRuns(findBox(s, e, "stts"));
        List<Long> ctts = expandRuns(findBox(s, e, "ctts"));
        int[] stsz = findBox(s, e, "stsz");
        int sampleSize = u32(stsz[0] + 4);
        int count = u32(stsz[0] + 8);
        List<Integer> sizes = new ArrayList<Integer>();
        for (int i = 0; i < count; i++) {
            sizes.add(sampleSize != 0 ? sampleSize : u32(stsz[0] + 12 + i * 4));
        }
        Set<Integer> sync = new HashSet<Integer>();
        int[] stss = findBox(s, e, "stss");
        if (stss != null) {
            int n = u32(stss[0] + 4);
            for (int i = 0; i < n; i++) {
                sync.add(u32(stss[0] + 8 + i * 4));
            }
        }
        List<Long> chunkOffsets = new ArrayList<Long>();
        int[] co64 = findBox(s, e, "co64");
        int[] stco = findBox(s, e, "stco");
        if (co64 != null) {
            int n = u32(co64[0] + 4);
            for (int i = 0; i < n; i++) {
                chunkOffsets.add(i64(co64[0] + 8 + i * 8));
            }
        } else if (stco != null) {
            int n = u32(stco[0] + 4);
            for (int i = 0; i < n; i++) {
                chunkOffsets.add((long) u32(stco[0] + 8 + i * 4));
            }
        }
        int[] stsc = findBox(s, e, "stsc");
        int stscCount = u32(stsc[0] + 4);
        List<int[]> stscEntries = new ArrayList<int[]>();
        for (int i = 0; i < stscCount; i++) {
            int p = stsc[0] + 8 + i * 12;
            stscEntries.add(new int[]{u32(p), u32(p + 4), u32(p + 8)});
        }

        int sampleIndex = 0;
        long dts = 0;
        for (int chunk = 1; chunk <= chunkOffsets.size()
                && sampleIndex < count; chunk++) {
            int perChunk = 1;
            for (int[] entry : stscEntries) {
                if (entry[0] <= chunk) {
                    perChunk = entry[1];
                }
            }
            long offset = chunkOffsets.get(chunk - 1);
            for (int i = 0; i < perChunk && sampleIndex < count; i++) {
                Sample sample = new Sample();
                sample.size = sizes.get(sampleIndex);
                sample.offset = (int) offset;
                offset += sample.size;
                long cts = dts + (sampleIndex < ctts.size()
                        ? ctts.get(sampleIndex) : 0);
                sample.ptsUs = Math.round(
                        (cts - elstMediaTime) * 1000000.0 / timescale);
                sample.sync = stss == null || sync.contains(sampleIndex + 1);
                track.samples.add(sample);
                dts += sampleIndex < durations.size()
                        ? durations.get(sampleIndex) : 0;
                sampleIndex++;
            }
        }
        applyFaultInjection(track);
        return track;
    }

    private void applyFaultInjection(Track track) {
        long offsetUs = Long.getLong(track.isVideo
                ? "lite.test.videoPtsOffsetUs"
                : "lite.test.audioPtsOffsetUs", 0L);
        if (offsetUs != 0) {
            for (Sample s : track.samples) {
                s.ptsUs += offsetUs;
            }
        }
        if (track.isVideo
                && Boolean.getBoolean("lite.test.reorderVideoPts")) {
            // Relabel PTS as if frames were decoded in B-frame order:
            // presentation indices 0,3,1,2, 4,7,5,6, ... The sample bytes
            // stay in place; only the timestamps move.
            List<Long> sorted = new ArrayList<Long>();
            for (Sample s : track.samples) {
                sorted.add(s.ptsUs);
            }
            java.util.Collections.sort(sorted);
            int n = track.samples.size();
            for (int i = 0; i < n; i++) {
                int group = i / 4;
                int pos = i % 4;
                int presIndex = group * 4 + (pos == 0 ? 0 : pos == 1 ? 3
                        : pos == 2 ? 1 : 2);
                if (presIndex >= n) {
                    presIndex = i;
                }
                track.samples.get(i).ptsUs = sorted.get(presIndex);
            }
        }
    }

    private void parseEntry(Track track, String type, int start, int end) {
        int body = start + 8;
        if ("av01".equals(type) || "vp09".equals(type) || "avc1".equals(type)
                || "hvc1".equals(type)) {
            String mime = "av01".equals(type) ? "video/av01"
                    : "vp09".equals(type) ? "video/x-vnd.on2.vp9"
                    : "avc1".equals(type) ? "video/avc" : "video/hevc";
            track.format.setString(MediaFormat.KEY_MIME, mime);
            track.format.setInteger(MediaFormat.KEY_WIDTH, u16(body + 24));
            track.format.setInteger(MediaFormat.KEY_HEIGHT, u16(body + 26));
            String config = "av01".equals(type) ? "av1C"
                    : "vp09".equals(type) ? "vpcC"
                    : "hvc1".equals(type) ? "hvcC" : null;
            if (config != null) {
                int[] box = findBox(body + 78, end, config);
                if (box != null) {
                    track.format.setByteBuffer("csd-0",
                            ByteBuffer.wrap(data, box[0], box[1] - box[0]));
                }
            }
            if ("avc1".equals(type)) {
                // Android hands out SPS as csd-0 and PPS as csd-1.
                int[] box = findBox(body + 78, end, "avcC");
                if (box != null && box[1] - box[0] > 8) {
                    int p = box[0] + 5;
                    int spsCount = data[p++] & 0x1F;
                    for (int i = 0; i < spsCount && p + 2 <= box[1]; i++) {
                        int len = u16(p);
                        p += 2;
                        if (i == 0) {
                            track.format.setByteBuffer("csd-0",
                                    ByteBuffer.wrap(data, p, len));
                        }
                        p += len;
                    }
                    int ppsCount = p < box[1] ? data[p++] & 0xFF : 0;
                    for (int i = 0; i < ppsCount && p + 2 <= box[1]; i++) {
                        int len = u16(p);
                        p += 2;
                        if (i == 0) {
                            track.format.setByteBuffer("csd-1",
                                    ByteBuffer.wrap(data, p, len));
                        }
                        p += len;
                    }
                }
            }
        } else if ("mp4a".equals(type)) {
            track.format.setString(MediaFormat.KEY_MIME, "audio/mp4a-latm");
            track.format.setInteger(MediaFormat.KEY_CHANNEL_COUNT,
                    u16(body + 16));
            track.format.setInteger(MediaFormat.KEY_SAMPLE_RATE,
                    u32(body + 24) >>> 16);
            int[] esds = findBox(body + 28, end, "esds");
            if (esds != null) {
                byte[] asc = decoderSpecificInfo(esds[0], esds[1]);
                if (asc != null) {
                    track.format.setByteBuffer("csd-0", ByteBuffer.wrap(asc));
                }
            }
        } else {
            track.format.setString(MediaFormat.KEY_MIME,
                    track.isVideo ? "video/unknown" : "audio/unknown");
        }
    }

    /** Finds the DecoderSpecificInfo (tag 0x05) payload inside an esds body. */
    private byte[] decoderSpecificInfo(int start, int end) {
        return findDescriptor(start + 4, end, 0x05);
    }

    private byte[] findDescriptor(int start, int end, int wantedTag) {
        int i = start;
        while (i + 2 <= end) {
            int tag = data[i++] & 0xFF;
            int length = 0;
            int lengthBytes = 0;
            while (i < end && lengthBytes < 4) {
                int b = data[i++] & 0xFF;
                lengthBytes++;
                length = (length << 7) | (b & 0x7F);
                if ((b & 0x80) == 0) {
                    break;
                }
            }
            if (i + length > end) {
                return null;
            }
            if (tag == wantedTag) {
                byte[] payload = new byte[length];
                System.arraycopy(data, i, payload, 0, length);
                return payload;
            }
            if (tag == 0x03 || tag == 0x04) {
                // ES_Descriptor / DecoderConfigDescriptor wrap nested tags
                // after a fixed-size header (3 / 13 bytes).
                int skip = tag == 0x03 ? 3 : 13;
                if (length > skip) {
                    byte[] found = findDescriptor(i + skip, i + length,
                            wantedTag);
                    if (found != null) {
                        return found;
                    }
                }
            }
            i += length;
        }
        return null;
    }

    private List<Long> expandRuns(int[] box) {
        List<Long> out = new ArrayList<Long>();
        if (box == null) {
            return out;
        }
        int count = u32(box[0] + 4);
        for (int i = 0; i < count; i++) {
            int run = u32(box[0] + 8 + i * 8);
            long value = u32(box[0] + 12 + i * 8);
            for (int j = 0; j < run; j++) {
                out.add(value);
            }
        }
        return out;
    }

    /** Returns {bodyStart, boxEnd} of the first child box of the given type. */
    private int[] findBox(int start, int end, String type) {
        for (int[] box : childBoxes(start, end, null)) {
            if (type.equals(typeAt(box[0] - 4))) {
                return box;
            }
        }
        return null;
    }

    /** Returns {bodyStart, boxEnd} for each child box (filtered by type). */
    private List<int[]> childBoxes(int start, int end, String type) {
        List<int[]> out = new ArrayList<int[]>();
        int i = start;
        while (i + 8 <= end && i + 8 <= data.length) {
            long size = u32(i) & 0xFFFFFFFFL;
            int header = 8;
            if (size == 1) {
                size = i64(i + 8);
                header = 16;
            } else if (size == 0) {
                size = end - i;
            }
            if (size < header || i + size > data.length) {
                break;
            }
            if (type == null || type.equals(typeAt(i + 4))) {
                out.add(new int[]{i + header, (int) (i + size)});
            }
            i += size;
        }
        return out;
    }

    private String typeAt(int offset) {
        return new String(data, offset, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
    }

    private int u32(int offset) {
        return ((data[offset] & 0xFF) << 24) | ((data[offset + 1] & 0xFF) << 16)
                | ((data[offset + 2] & 0xFF) << 8) | (data[offset + 3] & 0xFF);
    }

    private int i32(int offset) {
        return u32(offset);
    }

    private long i64(int offset) {
        return ((long) u32(offset) << 32) | (u32(offset + 4) & 0xFFFFFFFFL);
    }

    private int u16(int offset) {
        return ((data[offset] & 0xFF) << 8) | (data[offset + 1] & 0xFF);
    }
}
