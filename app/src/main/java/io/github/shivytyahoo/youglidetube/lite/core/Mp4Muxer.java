package io.github.shivytyahoo.youglidetube.lite.core;

import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * MP4 muxer for downloaded video + audio. H.264/HEVC + AAC goes
 * through Android's MediaMuxer - the same method LinkGrab proved on
 * device for MX Player hardware decoding, which is far stricter
 * than software decoders about MP4 structure (grouped ADTS audio
 * samples alone made HW mode silent/black while SW played).
 * AV1/VP9 (4K/8K), which MediaMuxer refuses in MP4, uses the
 * hand-written muxer below with HW-strict structure: stco chunk
 * offsets when they fit, iso2 brands, ~0.5 s interleaving, and
 * grouped ADTS frames split one frame per sample. Two passes:
 * collect sample metadata, then write ftyp + moov + mdat with
 * interleaved chunks. Samples are copied as-is (no re-encoding).
 *
 * Timing model: MediaExtractor only reports presentation timestamps
 * (PTS) in decode order, so decode timestamps are reconstructed.
 * Each sample's decode duration (stts) is its presentation duration
 * (the gap to the next presented sample; a constant for the constant
 * frame rate / AAC frame size YouTube uses), DTS is the cumulative
 * sum of decode durations, and the composition offset (ctts) is
 * CTS - DTS where CTS is the sample's PTS on a timeline whose origin
 * is the earliest PTS of either track. A per-track shift keeps every
 * ctts offset non-negative (version 0), and the edit list maps that
 * shift back so presentation starts at the origin. This keeps A/V
 * sync and the exact presented timestamps, including B-frame reorder
 * and negative first PTS (AAC priming).
 */
public final class Mp4Muxer {

    private static final int SAMPLES_PER_CHUNK = 30;
    private static final int MOVIE_TIMESCALE = 1000;

    private static final class Sample {
        long ptsUs;
        int size;
        boolean key;
        long fileOffset;
        int sourceIndex;      // extractor sample this came from
        int offsetInSample;   // byte offset inside that sample
    }

    private static final class Track {
        MediaExtractor extractor;
        MediaFormat format;
        String mime;
        File sourceFile;
        List<Sample> samples = new ArrayList<Sample>();
        int sourceCount;
        int timescale = 90000;
        // Filled by prepareTiming():
        long[] decodeDurations;   // stts values, timescale units
        long[] compositionOffsets; // ctts values, or null when all zero
        long editMediaTime;       // elst media_time (the ctts shift)
        long mediaDuration;       // mdhd duration, timescale units
        long segmentDurationMs;   // tkhd/elst duration, movie timescale
        String language = "";   // ISO 639 code for mdhd, "" = und
        String label = "";      // handler name, e.g. "Hindi"
        boolean alternate;      // one of several audio tracks
        boolean primary = true; // first audio track starts enabled
        // Filled by interleave():
        List<Integer> chunkStarts = new ArrayList<Integer>();
        List<Integer> chunkSizes = new ArrayList<Integer>();
    }

    public static volatile int progressPercent;
    public static String lastError = "";

    /** Polled during collect/write; true aborts the mux promptly. */
    public interface CancelCheck {
        boolean isCancelled();
    }

    private static volatile CancelCheck activeCancel;

    private static void checkCancelled() {
        CancelCheck check = activeCancel;
        if (check != null && check.isCancelled()) {
            throw new IllegalStateException("Cancelled");
        }
    }

    private Mp4Muxer() {
    }

    public static boolean mux(File videoFile, File audioFile, File output) {
        return mux(videoFile, audioFile, output, null);
    }

    public static boolean mux(File videoFile, File audioFile, File output,
                              CancelCheck cancelCheck) {
        List<File> audios = new ArrayList<File>();
        audios.add(audioFile);
        return mux(videoFile, audios, null, null, output, cancelCheck);
    }

    /**
     * Multi-audio mux (parity #59): one video track plus every audio
     * file as its own track in one MP4, alternate-grouped with mdhd
     * languages so players offer Hindi/English/... in their audio
     * menu. The first audio is the enabled primary; the rest start
     * disabled-in-movie so naive players never mix two languages.
     * languages/labels may be null or shorter than audioFiles.
     * Single-audio calls keep the exact old path, platform muxer
     * included.
     */
    public static boolean mux(File videoFile, List<File> audioFiles,
                              List<String> languages, List<String> labels,
                              File output, CancelCheck cancelCheck) {
        activeCancel = cancelCheck;
        progressPercent = 0;
        lastError = "";
        Track video = new Track();
        List<Track> audios = new ArrayList<Track>();
        video.extractor = new MediaExtractor();
        try {
            if (audioFiles == null || audioFiles.isEmpty()) {
                lastError = "no audio track in downloaded files";
                return false;
            }
            video.sourceFile = videoFile;
            video.extractor.setDataSource(videoFile.getAbsolutePath());
            int vIndex = select(video.extractor, "video/");
            if (vIndex < 0) {
                lastError = "no video track in downloaded files";
                return false;
            }
            video.format = video.extractor.getTrackFormat(vIndex);
            video.mime = video.format.getString(MediaFormat.KEY_MIME);
            if (videoEntryType(video) == null) {
                // Never mislabel an unknown codec: a wrong sample entry
                // makes players show black video with only audio.
                lastError = "unsupported video codec " + video.mime;
                return false;
            }
            for (int i = 0; i < audioFiles.size(); i++) {
                Track audio = new Track();
                audio.extractor = new MediaExtractor();
                audio.sourceFile = audioFiles.get(i);
                audio.alternate = audioFiles.size() > 1;
                audio.primary = i == 0;
                if (languages != null && i < languages.size()
                        && languages.get(i) != null) {
                    audio.language = languages.get(i);
                }
                if (labels != null && i < labels.size()
                        && labels.get(i) != null) {
                    audio.label = labels.get(i);
                }
                audios.add(audio);
                audio.extractor.setDataSource(
                        audio.sourceFile.getAbsolutePath());
                int aIndex = select(audio.extractor, "audio/");
                if (aIndex < 0) {
                    lastError = "no audio track in downloaded file "
                            + (i + 1);
                    return false;
                }
                audio.format = audio.extractor.getTrackFormat(aIndex);
                audio.mime = audio.format.getString(MediaFormat.KEY_MIME);
                if (!isAac(audio) && !isOpus(audio)) {
                    lastError = "unsupported audio codec " + audio.mime;
                    return false;
                }
                audio.extractor.selectTrack(aIndex);
            }
            Track audio = audios.get(0);
            String entry = videoEntryType(video);
            if (audios.size() == 1
                    && ("avc1".equals(entry) || "hvc1".equals(entry))
                    && isAac(audio)) {
                // LinkGrab's device-proven HW path. The extractors
                // opened above are released in finally; the platform
                // muxer opens its own.
                if (platformMux(videoFile, audioFiles.get(0), output)) {
                    progressPercent = 100;
                    return output.length() > 0;
                }
                checkCancelled();
                // Fall through to the hand-written muxer.
            }
            video.extractor.selectTrack(vIndex);
            collect(video);
            if (video.samples.isEmpty()) {
                lastError = "no samples in downloaded video file";
                return false;
            }
            for (Track track : audios) {
                collect(track);
                if (track.samples.isEmpty()) {
                    lastError = "no samples in downloaded audio file";
                    return false;
                }
                track.timescale = intOr(track.format,
                        MediaFormat.KEY_SAMPLE_RATE, 48000);
                if (track.timescale <= 0) {
                    track.timescale = 48000;
                }
            }
            prepareTiming(video, audios);

            // Interleave samples by timestamp into chunks.
            List<Track> allTracks = new ArrayList<Track>();
            allTracks.add(video);
            allTracks.addAll(audios);
            List<Object[]> order = interleave(allTracks);
            byte[] ftyp = ftyp(video);
            // moov size depends on chunk offsets; compute with placeholder
            // offsets first (co64 entries have a fixed size, so the moov
            // length is identical), then rebuild with real offsets.
            long mdatHeader = 16;
            // Iterate to a fixed point: placeholder offsets fit stco,
            // but real offsets past 4 GB switch a track to co64, which
            // grows moov by 4 bytes per chunk and shifts every chunk
            // offset. Rebuild until moov length stops changing, so the
            // offsets written are the offsets the data actually gets.
            byte[] moov = moov(video, audios);
            for (int pass = 0; pass < 6; pass++) {
                long dataStart = ftyp.length + moov.length + mdatHeader;
                assignOffsets(order, dataStart);
                byte[] rebuilt = moov(video, audios);
                if (rebuilt.length == moov.length) {
                    moov = rebuilt;
                    break;
                }
                moov = rebuilt;
                if (pass == 5) {
                    throw new IllegalStateException(
                            "chunk offsets did not stabilise");
                }
            }

            OutputStream out = new BufferedOutputStream(
                    new FileOutputStream(output), 1 << 20);
            try {
                out.write(ftyp);
                out.write(moov);
                long mdatSize = mdatHeader;
                for (Object[] item : order) {
                    mdatSize += ((Sample) item[1]).size;
                }
                DataOutputStream data = new DataOutputStream(out);
                data.writeInt(1);
                data.writeBytes("mdat");
                data.writeLong(mdatSize);
                data.flush();
                writeSamples(out, order);
            } finally {
                out.close();
            }
            progressPercent = 100;
            return output.length() > 0;
        } catch (Throwable e) {
            lastError = e.toString();
            // Never leave a truncated MP4 behind to be mistaken for a
            // finished merge on the next attempt.
            if (output.exists()) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
            return false;
        } finally {
            activeCancel = null;
            video.extractor.release();
            for (Track track : audios) {
                if (track.extractor != null) {
                    track.extractor.release();
                }
            }
        }
    }

    private static void collect(Track track) {
        // Do not stop on a negative PTS: AAC priming (and some video
        // edit lists) make the first sample's PTS negative, and that
        // sample is real data. End of stream is "no sample size".
        ByteBuffer buffer = null;
        while (true) {
            checkCancelled();
            int size = (int) track.extractor.getSampleSize();
            if (size <= 0) {
                if (buffer == null) {
                    buffer = ByteBuffer.allocate(1 << 20);
                }
                buffer.clear();
                try {
                    size = track.extractor.readSampleData(buffer, 0);
                } catch (IllegalArgumentException tooSmall) {
                    buffer = ByteBuffer.allocate(buffer.capacity() * 4);
                    continue;
                }
                if (size <= 0) {
                    break;
                }
            }
            long ptsUs = track.extractor.getSampleTime();
            boolean key = (track.extractor.getSampleFlags()
                    & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
            int sourceIndex = track.sourceCount++;
            if (isAac(track) && size > 7) {
                // Hardware decoders reject grouped ADTS frames (the
                // LinkGrab HW-silence bug): split into one raw AAC
                // frame per MP4 sample, headers stripped.
                if (buffer == null || buffer.capacity() < size) {
                    buffer = ByteBuffer.allocate(Math.max(size, 1 << 20));
                }
                buffer.clear();
                int read = track.extractor.readSampleData(buffer, 0);
                if (read == size && isAdts(buffer, 0)) {
                    int sampleRate = intOr(track.format,
                            MediaFormat.KEY_SAMPLE_RATE, 48000);
                    int pos = 0;
                    int frame = 0;
                    while (pos + 7 <= size && isAdts(buffer, pos)) {
                        int frameLength = adtsFrameLength(buffer, pos);
                        // protection_absent=0 means a 2-byte CRC follows
                        // the 7-byte header; stripping only 7 would leave
                        // CRC bytes at the head of every AAC frame.
                        int header = adtsHeaderLength(buffer, pos);
                        if (frameLength <= header
                                || pos + frameLength > size) {
                            break;
                        }
                        Sample sub = new Sample();
                        sub.ptsUs = ptsUs + frame * 1024L * 1000000L
                                / Math.max(1, sampleRate);
                        sub.size = frameLength - header;
                        sub.key = true;
                        sub.sourceIndex = sourceIndex;
                        sub.offsetInSample = pos + header;
                        track.samples.add(sub);
                        pos += frameLength;
                        frame++;
                    }
                    if (frame > 0) {
                        if (pos != size) {
                            // Grouped sample with a torn tail: dropping
                            // the leftover would silently lose audio and
                            // desync everything after it. Fail instead.
                            throw new IllegalStateException(
                                    "grouped ADTS sample has "
                                            + (size - pos)
                                            + " leftover bytes");
                        }
                        if (!track.extractor.advance()) {
                            break;
                        }
                        continue;
                    }
                    // frame == 0: not really ADTS (a raw AAC frame can
                    // start with sync-like bytes); fall through and keep
                    // the sample as-is below.
                }
            }
            Sample sample = new Sample();
            sample.ptsUs = ptsUs;
            sample.size = size;
            sample.key = key;
            sample.sourceIndex = sourceIndex;
            track.samples.add(sample);
            if (!track.extractor.advance()) {
                break;
            }
        }
    }

    private static void prepareTiming(Track video, List<Track> audios) {
        long originUs = minPtsUs(video);
        for (Track audio : audios) {
            originUs = Math.min(originUs, minPtsUs(audio));
        }
        prepareTrackTiming(video, originUs);
        for (Track audio : audios) {
            prepareTrackTiming(audio, originUs);
        }
    }

    private static long minPtsUs(Track track) {
        long min = Long.MAX_VALUE;
        for (Sample sample : track.samples) {
            min = Math.min(min, sample.ptsUs);
        }
        return min;
    }

    private static void prepareTrackTiming(Track track, long originUs) {
        int count = track.samples.size();
        // Presentation durations: sort sample indices by PTS; a sample
        // is shown until the next presented sample. The last presented
        // sample gets the median duration, so the track duration
        // includes it instead of ending at its start.
        Integer[] byPts = new Integer[count];
        for (int i = 0; i < count; i++) {
            byPts[i] = i;
        }
        Arrays.sort(byPts, new java.util.Comparator<Integer>() {
            @Override
            public int compare(Integer a, Integer b) {
                return Long.compare(track.samples.get(a).ptsUs,
                        track.samples.get(b).ptsUs);
            }
        });
        long[] durationsUs = new long[count];
        long[] diffs = new long[Math.max(0, count - 1)];
        for (int i = 0; i + 1 < count; i++) {
            long diff = track.samples.get(byPts[i + 1]).ptsUs
                    - track.samples.get(byPts[i]).ptsUs;
            diffs[i] = Math.max(0, diff);
            durationsUs[byPts[i]] = diffs[i];
        }
        long medianUs = median(diffs);
        if (medianUs <= 0) {
            medianUs = 1000000L * 1024 / Math.max(1, track.timescale);
            if (medianUs <= 0) {
                medianUs = 33333;
            }
        }
        durationsUs[byPts[count - 1]] = medianUs;

        // Constant-rate tracks (YouTube video, AAC) get one exact decode
        // duration instead of microsecond-rounding jitter such as
        // 1023/1024/1025 at a 48 kHz timescale.
        boolean constantRate = true;
        long toleranceUs = Math.max(2000, medianUs / 10);
        for (long diff : diffs) {
            if (Math.abs(diff - medianUs) > toleranceUs) {
                constantRate = false;
                break;
            }
        }
        long constantUnits = Math.max(1,
                Math.round(medianUs * (double) track.timescale / 1000000.0));

        track.decodeDurations = new long[count];
        long[] cts = new long[count];
        for (int i = 0; i < count; i++) {
            track.decodeDurations[i] = constantRate ? constantUnits
                    : Math.max(1, Math.round(durationsUs[i]
                            * (double) track.timescale / 1000000.0));
            cts[i] = Math.round((track.samples.get(i).ptsUs - originUs)
                    * (double) track.timescale / 1000000.0);
        }

        // DTS is the cumulative decode duration in decode order. Shift
        // CTS up by the smallest amount that keeps ctts = CTS - DTS
        // non-negative; the edit list subtracts the shift again.
        long[] dts = new long[count];
        long shift = 0;
        long acc = 0;
        for (int i = 0; i < count; i++) {
            dts[i] = acc;
            acc += track.decodeDurations[i];
            shift = Math.max(shift, dts[i] - cts[i]);
        }
        long[] offsets = new long[count];
        boolean anyOffset = false;
        long mediaDuration = acc;
        long presentedEndUs = 0;
        for (int i = 0; i < count; i++) {
            offsets[i] = cts[i] + shift - dts[i];
            if (offsets[i] != 0) {
                anyOffset = true;
            }
            mediaDuration = Math.max(mediaDuration,
                    cts[i] + shift + track.decodeDurations[i]);
            presentedEndUs = Math.max(presentedEndUs,
                    track.samples.get(i).ptsUs - originUs + durationsUs[i]);
        }
        track.compositionOffsets = anyOffset ? offsets : null;
        track.editMediaTime = shift;
        track.mediaDuration = mediaDuration;
        // Round up so the segment never cuts off the last sample.
        track.segmentDurationMs = (presentedEndUs + 999) / 1000;
    }

    private static long median(long[] values) {
        if (values.length == 0) {
            return 0;
        }
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[sorted.length / 2];
    }

    private static void writeSamples(OutputStream out,
                                     List<Object[]> order)
            throws Exception {
        // Each track's samples are requested in decode order, which is
        // the order the interleaved sequence visits them, so a forward
        // extractor per track is enough.
        int maxSample = 1 << 20;
        for (Object[] item : order) {
            Sample it = (Sample) item[1];
            maxSample = Math.max(maxSample, it.offsetInSample + it.size);
        }
        java.util.Map<Track, MediaExtractor> extractors =
                new java.util.IdentityHashMap<Track, MediaExtractor>();
        java.util.Map<Track, Integer> loaded =
                new java.util.IdentityHashMap<Track, Integer>();
        java.util.Map<Track, ByteBuffer> buffers =
                new java.util.IdentityHashMap<Track, ByteBuffer>();
        try {
            int done = 0;
            for (Object[] item : order) {
                checkCancelled();
                progressPercent = (int) (done * 100L / order.size());
                done++;
                Track track = (Track) item[0];
                Sample sample = (Sample) item[1];
                MediaExtractor ex = extractors.get(track);
                if (ex == null) {
                    ex = new MediaExtractor();
                    ex.setDataSource(track.sourceFile.getAbsolutePath());
                    ex.selectTrack(select(ex,
                            track.mime != null
                                    && track.mime.startsWith("video/")
                                    ? "video/" : "audio/"));
                    extractors.put(track, ex);
                    loaded.put(track, -1);
                    buffers.put(track, ByteBuffer.allocate(maxSample));
                }
                ByteBuffer buf = buffers.get(track);
                if (loaded.get(track) != sample.sourceIndex) {
                    buf.clear();
                    int size = ex.readSampleData(buf, 0);
                    if (size < sample.offsetInSample + sample.size) {
                        throw new IllegalStateException(
                                "sample size mismatch: " + size
                                        + " < " + (sample.offsetInSample
                                        + sample.size));
                    }
                    loaded.put(track, sample.sourceIndex);
                    ex.advance();
                }
                out.write(buf.array(), sample.offsetInSample, sample.size);
            }
        } finally {
            for (MediaExtractor ex : extractors.values()) {
                ex.release();
            }
        }
    }

    private static List<Object[]> interleave(List<Track> tracks) {
        // Chunk blocks: up to SAMPLES_PER_CHUNK samples of one track stay
        // contiguous in the file (MP4 chunk requirement), blocks
        // alternate by timestamp. The real chunk sizes are recorded:
        // the final chunk of a track is usually smaller, and stsc must
        // say so or strict parsers report a wrong sample count.
        List<Object[]> order = new ArrayList<Object[]>();
        int[] next = new int[tracks.size()];
        while (true) {
            Track track = null;
            int trackIndex = -1;
            long bestPts = Long.MAX_VALUE;
            for (int i = 0; i < tracks.size(); i++) {
                Track candidate = tracks.get(i);
                if (next[i] < candidate.samples.size()) {
                    long pts = candidate.samples.get(next[i]).ptsUs;
                    if (pts < bestPts) {
                        bestPts = pts;
                        track = candidate;
                        trackIndex = i;
                    }
                }
            }
            if (track == null) {
                break;
            }
            int start = next[trackIndex];
            // ~0.5 s chunks: fine interleaving like MediaMuxer output,
            // so HW demuxers never wait on a 1 s chunk of one track.
            long startPts = track.samples.get(start).ptsUs;
            int take = 0;
            while (start + take < track.samples.size()
                    && take < SAMPLES_PER_CHUNK
                    && (take == 0 || track.samples.get(start + take).ptsUs
                            - startPts < 500000)) {
                take++;
            }
            track.chunkStarts.add(start);
            track.chunkSizes.add(take);
            for (int i = 0; i < take; i++) {
                order.add(new Object[]{track, track.samples.get(start + i)});
            }
            next[trackIndex] += take;
        }
        return order;
    }

    private static void assignOffsets(List<Object[]> order, long start) {
        long offset = start;
        for (Object[] item : order) {
            Sample sample = (Sample) item[1];
            sample.fileOffset = offset;
            offset += sample.size;
        }
    }

    private static int select(MediaExtractor ex, String prefix) {
        for (int i = 0; i < ex.getTrackCount(); i++) {
            String mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME);
            if (mime != null && mime.startsWith(prefix)) {
                return i;
            }
        }
        return -1;
    }

    // ---- box writing ----

    private static byte[] ftyp(Track video) throws Exception {
        String brand = videoEntryType(video);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write("isom".getBytes("UTF-8"));
        writeInt(body, 0x200);
        body.write(("isomiso2" + brand + "mp41").getBytes("UTF-8"));
        return box("ftyp", body.toByteArray());
    }

    /**
     * Sample entry type for the actual video codec, or null when the
     * codec cannot go into MP4 here. The download ladder prefers
     * H.264 (plays everywhere), so avc1 is the common case; writing
     * it under an av01 entry (the old behaviour) produced files whose
     * picture no player could decode - audio only.
     */
    private static String videoEntryType(Track track) {
        if (track.mime == null) {
            return null;
        }
        if (track.mime.contains("vp9")) {
            return "vp09";
        }
        if (track.mime.contains("avc")) {
            return "avc1";
        }
        if (track.mime.contains("hevc") || track.mime.contains("h265")) {
            return "hvc1";
        }
        if (track.mime.contains("av01")) {
            return "av01";
        }
        return null;
    }

    private static boolean isAac(Track track) {
        return track.mime != null && track.mime.contains("mp4a");
    }

    private static boolean isOpus(Track track) {
        return track.mime != null && track.mime.contains("opus");
    }

    private static byte[] moov(Track video, List<Track> audios)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        long durationMs = video.segmentDurationMs;
        for (Track audio : audios) {
            durationMs = Math.max(durationMs, audio.segmentDurationMs);
        }
        body.write(mvhd(durationMs, audios.size() + 2));
        body.write(trak(video, 1, true));
        for (int i = 0; i < audios.size(); i++) {
            body.write(trak(audios.get(i), i + 2, false));
        }
        return box("moov", body.toByteArray());
    }

    private static byte[] mvhd(long durationMs, int nextTrackId)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);              // version/flags
        writeInt(body, 0);              // creation
        writeInt(body, 0);              // modification
        writeInt(body, MOVIE_TIMESCALE);
        writeInt(body, clampU32(durationMs));
        writeInt(body, 0x00010000);     // rate
        writeShort(body, 0x0100);       // volume
        writeShort(body, 0);
        writeInt(body, 0);
        writeInt(body, 0);
        int[] matrix = {0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000};
        for (int value : matrix) {
            writeInt(body, value);
        }
        for (int i = 0; i < 6; i++) {
            writeInt(body, 0);
        }
        writeInt(body, nextTrackId);    // next track id
        return box("mvhd", body.toByteArray());
    }

    private static byte[] trak(Track track, int id, boolean isVideo)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(tkhd(track, id, isVideo));
        body.write(edts(track));
        ByteArrayOutputStream mdia = new ByteArrayOutputStream();
        mdia.write(mdhd(track));
        mdia.write(hdlr(track, isVideo));
        mdia.write(minf(track, isVideo));
        body.write(box("mdia", mdia.toByteArray()));
        return box("trak", body.toByteArray());
    }

    private static byte[] tkhd(Track track, int id, boolean isVideo)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        // Alternate audio tracks ride in-movie but not enabled, so
        // only the primary language sounds until the user picks
        // another from the player's audio menu.
        writeInt(body, track.alternate && !track.primary
                ? 0x00000002 : 0x00000003);
        writeInt(body, 0);
        writeInt(body, 0);
        writeInt(body, id);
        writeInt(body, 0);
        writeInt(body, clampU32(track.segmentDurationMs));
        writeInt(body, 0);
        writeInt(body, 0);
        writeShort(body, 0);            // layer
        writeShort(body, track.alternate ? 1 : 0); // alternate group
        writeShort(body, isVideo ? 0 : 0x0100);
        writeShort(body, 0);
        int[] matrix = {0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000};
        for (int value : matrix) {
            writeInt(body, value);
        }
        int width = isVideo ? intOr(track.format, MediaFormat.KEY_WIDTH, 0) : 0;
        int height = isVideo ? intOr(track.format, MediaFormat.KEY_HEIGHT, 0) : 0;
        writeInt(body, width << 16);
        writeInt(body, height << 16);
        return box("tkhd", body.toByteArray());
    }

    private static byte[] edts(Track track) throws Exception {
        // One segment covering the whole presented track. media_time is
        // the composition shift, so the first presented sample lands at
        // its PTS relative to the shared origin.
        ByteArrayOutputStream elst = new ByteArrayOutputStream();
        writeInt(elst, 0);              // version 0
        writeInt(elst, 1);              // entry count
        writeInt(elst, clampU32(track.segmentDurationMs));
        writeInt(elst, clampU32(track.editMediaTime));
        writeShort(elst, 1);            // rate integer
        writeShort(elst, 0);            // rate fraction
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(box("elst", elst.toByteArray()));
        return box("edts", body.toByteArray());
    }

    private static byte[] mdhd(Track track) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, 0);
        writeInt(body, 0);
        writeInt(body, track.timescale);
        writeInt(body, clampU32(track.mediaDuration));
        writeShort(body, packedLanguage(track.language));
        writeShort(body, 0);
        return box("mdhd", body.toByteArray());
    }

    private static byte[] hdlr(Track track, boolean isVideo)
            throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, 0);
        body.write((isVideo ? "vide" : "soun").getBytes("UTF-8"));
        writeInt(body, 0);
        writeInt(body, 0);
        writeInt(body, 0);
        String name = isVideo ? "VideoHandler"
                : track.label == null || track.label.isEmpty()
                        ? "SoundHandler" : track.label;
        body.write((name + "\0").getBytes("UTF-8"));
        return box("hdlr", body.toByteArray());
    }

    /** mdhd language: ISO 639-2/T packed 5 bits per letter, und default. */
    private static int packedLanguage(String language) {
        String code = iso639(language);
        int packed = 0;
        for (int i = 0; i < 3; i++) {
            packed = (packed << 5) | (code.charAt(i) - 0x60);
        }
        return packed;
    }

    private static String iso639(String language) {
        if (language == null) {
            return "und";
        }
        String code = language.trim().toLowerCase(java.util.Locale.US);
        int dash = code.indexOf('-');
        if (dash > 0) {
            code = code.substring(0, dash);
        }
        if (code.length() == 3) {
            return code;
        }
        String[][] map = {
                {"hi", "hin"}, {"en", "eng"}, {"es", "spa"},
                {"fr", "fra"}, {"de", "deu"}, {"pt", "por"},
                {"ru", "rus"}, {"ja", "jpn"}, {"ko", "kor"},
                {"ar", "ara"}, {"bn", "ben"}, {"ta", "tam"},
                {"te", "tel"}, {"mr", "mar"}, {"gu", "guj"},
                {"kn", "kan"}, {"ml", "mal"}, {"pa", "pan"},
                {"ur", "urd"}, {"id", "ind"}, {"it", "ita"},
                {"nl", "nld"}, {"pl", "pol"}, {"tr", "tur"},
                {"vi", "vie"}, {"th", "tha"}, {"zh", "zho"},
        };
        for (String[] pair : map) {
            if (pair[0].equals(code)) {
                return pair[1];
            }
        }
        return "und";
    }

    private static byte[] minf(Track track, boolean isVideo) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (isVideo) {
            ByteArrayOutputStream vmhd = new ByteArrayOutputStream();
            writeInt(vmhd, 1);          // version 0, flags 1
            writeShort(vmhd, 0);
            writeShort(vmhd, 0);
            writeShort(vmhd, 0);
            writeShort(vmhd, 0);
            body.write(box("vmhd", vmhd.toByteArray()));
        } else {
            ByteArrayOutputStream smhd = new ByteArrayOutputStream();
            writeInt(smhd, 0);
            writeShort(smhd, 0);
            writeShort(smhd, 0);
            body.write(box("smhd", smhd.toByteArray()));
        }
        ByteArrayOutputStream dinf = new ByteArrayOutputStream();
        ByteArrayOutputStream dref = new ByteArrayOutputStream();
        writeInt(dref, 0);
        writeInt(dref, 1);
        ByteArrayOutputStream url = new ByteArrayOutputStream();
        writeInt(url, 1);               // self-contained
        dref.write(box("url ", url.toByteArray()));
        dinf.write(box("dref", dref.toByteArray()));
        body.write(box("dinf", dinf.toByteArray()));
        body.write(stbl(track, isVideo));
        return box("minf", body.toByteArray());
    }

    private static byte[] stbl(Track track, boolean isVideo) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(stsd(track, isVideo));
        body.write(stts(track));
        if (track.compositionOffsets != null) {
            body.write(ctts(track));
        }
        byte[] stss = stss(track);
        if (stss != null) {
            body.write(stss);
        }
        body.write(stsc(track));
        body.write(stsz(track));
        body.write(chunkOffsets(track));
        return box("stbl", body.toByteArray());
    }

    private static byte[] stsd(Track track, boolean isVideo) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, 1);
        body.write(isVideo ? videoEntry(track) : audioEntry(track));
        return box("stsd", body.toByteArray());
    }

    private static byte[] videoEntry(Track track) throws Exception {
        String type = videoEntryType(track);
        byte[] original = findSampleEntry(track.sourceFile, type);
        if (original != null) {
            return original;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(new byte[6]);
        writeShort(body, 1);            // data reference index
        writeShort(body, 0);
        writeShort(body, 0);
        writeInt(body, 0);
        writeInt(body, 0);
        writeInt(body, 0);
        writeShort(body, intOr(track.format, MediaFormat.KEY_WIDTH, 0));
        writeShort(body, intOr(track.format, MediaFormat.KEY_HEIGHT, 0));
        writeInt(body, 0x00480000);     // horiz resolution 72dpi
        writeInt(body, 0x00480000);
        writeInt(body, 0);
        writeShort(body, 1);            // frame count
        body.write(new byte[32]);       // compressor name
        writeShort(body, 0x0018);       // depth
        writeShort(body, -1);
        byte[] config = videoConfig(track, type);
        if (config != null) {
            String configType = "av01".equals(type) ? "av1C"
                    : "vp09".equals(type) ? "vpcC"
                    : "avc1".equals(type) ? "avcC" : "hvcC";
            body.write(box(configType, config));
        }
        // Carry the source colour description (HDR primaries/transfer)
        // when the entry itself could not be copied whole; without it
        // HDR downloads tone-map as SDR in strict players.
        byte[] colr = findColrBox(track.sourceFile);
        if (colr != null) {
            body.write(colr);
        }
        return box(type, body.toByteArray());
    }

    /**
     * Codec configuration record for the fallback sample entry (used
     * only when the source entry could not be copied). AV1/VP9/HEVC
     * csd-0 already is the record; for H.264 the extractor hands out
     * SPS (csd-0) and PPS (csd-1), so the avcC record is assembled
     * from them.
     */
    private static byte[] videoConfig(Track track, String type)
            throws Exception {
        byte[] csd = codecPrivate(track.format);
        if (!"avc1".equals(type)) {
            return csd;
        }
        byte[] sps = stripStartCode(csd);
        byte[] pps = stripStartCode(codecPrivate(track.format, "csd-1"));
        if (sps == null || sps.length < 4 || pps == null) {
            // csd-0 may already be a whole avcC record.
            return csd != null && csd.length > 7 && csd[0] == 1 ? csd : null;
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(1);                 // configurationVersion
        out.write(sps[1]);            // AVCProfileIndication
        out.write(sps[2]);            // profile_compatibility
        out.write(sps[3]);            // AVCLevelIndication
        out.write(0xFF);              // 4-byte NAL lengths
        out.write(0xE1);              // one SPS
        writeShort(out, sps.length);
        out.write(sps);
        out.write(1);                 // one PPS
        writeShort(out, pps.length);
        out.write(pps);
        return out.toByteArray();
    }

    private static byte[] stripStartCode(byte[] nal) {
        if (nal == null) {
            return null;
        }
        if (nal.length > 4 && nal[0] == 0 && nal[1] == 0
                && nal[2] == 0 && nal[3] == 1) {
            return Arrays.copyOfRange(nal, 4, nal.length);
        }
        if (nal.length > 3 && nal[0] == 0 && nal[1] == 0 && nal[2] == 1) {
            return Arrays.copyOfRange(nal, 3, nal.length);
        }
        return nal;
    }

    private static byte[] audioEntry(Track track) throws Exception {
        boolean opus = isOpus(track);
        byte[] original = findSampleEntry(track.sourceFile,
                opus ? "Opus" : "mp4a");
        if (original != null) {
            return original;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        body.write(new byte[6]);
        writeShort(body, 1);
        writeInt(body, 0);
        writeInt(body, 0);
        writeShort(body, intOr(track.format,
                MediaFormat.KEY_CHANNEL_COUNT, 2));
        writeShort(body, 16);
        writeShort(body, 0);
        writeShort(body, 0);
        writeInt(body, intOr(track.format,
                MediaFormat.KEY_SAMPLE_RATE, 48000) << 16);
        if (opus) {
            // Opus in MP4 needs an Opus entry + dOps, never mp4a/esds.
            body.write(box("dOps", opusConfig(track)));
            return box("Opus", body.toByteArray());
        }
        body.write(esds(track));
        return box("mp4a", body.toByteArray());
    }

    /** dOps record built from the OpusHead in csd-0. */
    private static byte[] opusConfig(Track track) throws Exception {
        byte[] head = codecPrivate(track.format);
        int channels = intOr(track.format, MediaFormat.KEY_CHANNEL_COUNT, 2);
        int preSkip = 0;
        int sampleRate = intOr(track.format, MediaFormat.KEY_SAMPLE_RATE, 48000);
        int gain = 0;
        int mappingFamily = 0;
        byte[] mapping = null;
        if (head != null && head.length >= 19
                && head[0] == 'O' && head[1] == 'p') {
            channels = head[9] & 0xFF;
            preSkip = (head[10] & 0xFF) | ((head[11] & 0xFF) << 8);
            sampleRate = (head[12] & 0xFF) | ((head[13] & 0xFF) << 8)
                    | ((head[14] & 0xFF) << 16) | ((head[15] & 0xFF) << 24);
            gain = (short) ((head[16] & 0xFF) | ((head[17] & 0xFF) << 8));
            mappingFamily = head[18] & 0xFF;
            if (mappingFamily != 0 && head.length >= 21 + channels) {
                mapping = Arrays.copyOfRange(head, 19, 21 + channels);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(0);                 // version
        out.write(channels);
        writeShort(out, preSkip);
        writeInt(out, sampleRate);
        writeShort(out, gain);
        out.write(mappingFamily);
        if (mapping != null) {
            out.write(mapping);
        }
        return out.toByteArray();
    }

    /**
     * Copies the sample entry (av01/vp09/mp4a, including its av1C/vpcC/
     * esds config) from the source file by walking the box tree:
     * moov &gt; trak &gt; mdia &gt; minf &gt; stbl &gt; stsd. The old
     * substring scan for "av01" could match the ftyp brand or random
     * bytes inside a large mdat (the moov of a 605 MB 8K download sits
     * far beyond any fixed scan window), producing a garbage entry
     * that players reject. Box walking seeks over mdat instead.
     */
    private static byte[] findSampleEntry(File file, String wantedType) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long[] moov = findChildBox(raf, 0, raf.length(), "moov");
            if (moov == null) {
                return null;
            }
            long pos = moov[0];
            while (pos + 8 <= moov[1]) {
                long[] box = readBoxHeader(raf, pos, moov[1]);
                if (box == null) {
                    break;
                }
                if ("trak".equals(boxType(raf, pos))) {
                    byte[] entry = sampleEntryInTrak(raf, box[0], box[1],
                            wantedType);
                    if (entry != null) {
                        return entry;
                    }
                }
                pos = box[1];
            }
        } catch (Exception ignored) {
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private static byte[] sampleEntryInTrak(RandomAccessFile raf, long start,
                                            long end, String wantedType)
            throws Exception {
        long[] mdia = findChildBox(raf, start, end, "mdia");
        if (mdia == null) {
            return null;
        }
        long[] minf = findChildBox(raf, mdia[0], mdia[1], "minf");
        if (minf == null) {
            return null;
        }
        long[] stbl = findChildBox(raf, minf[0], minf[1], "stbl");
        if (stbl == null) {
            return null;
        }
        long[] stsd = findChildBox(raf, stbl[0], stbl[1], "stsd");
        if (stsd == null || stsd[1] - stsd[0] < 16) {
            return null;
        }
        // stsd body: version/flags, entry count, then the entry box.
        long entryPos = stsd[0] + 8;
        long[] entry = readBoxHeader(raf, entryPos, stsd[1]);
        if (entry == null || !wantedType.equals(boxType(raf, entryPos))) {
            return null;
        }
        long entrySize = entry[1] - entryPos;
        if (entrySize < 8 || entrySize > 1024 * 1024) {
            return null;
        }
        byte[] bytes = new byte[(int) entrySize];
        raf.seek(entryPos);
        raf.readFully(bytes);
        return bytes;
    }

    /** Returns {bodyStart, boxEnd} of the first child box of the type. */
    private static long[] findChildBox(RandomAccessFile raf, long start,
                                       long end, String wantedType)
            throws Exception {
        long pos = start;
        while (pos + 8 <= end) {
            long[] box = readBoxHeader(raf, pos, end);
            if (box == null) {
                return null;
            }
            if (wantedType.equals(boxType(raf, pos))) {
                return box;
            }
            pos = box[1];
        }
        return null;
    }

    /** Returns {bodyStart, boxEnd}, or null when the header is invalid. */
    private static long[] readBoxHeader(RandomAccessFile raf, long pos,
                                        long limit) throws Exception {
        if (pos + 8 > limit || pos + 8 > raf.length()) {
            return null;
        }
        raf.seek(pos);
        long size = raf.readInt() & 0xFFFFFFFFL;
        raf.skipBytes(4);               // type
        long header = 8;
        if (size == 1) {
            size = raf.readLong();
            header = 16;
        } else if (size == 0) {
            size = limit - pos;
        }
        if (size < header || pos + size > limit) {
            return null;
        }
        return new long[]{pos + header, pos + size};
    }

    private static String boxType(RandomAccessFile raf, long pos)
            throws Exception {
        byte[] type = new byte[4];
        raf.seek(pos + 4);
        raf.readFully(type);
        return new String(type, "ISO-8859-1");
    }

    private static byte[] esds(Track track) throws Exception {
        byte[] csd = codecPrivate(track.format);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);              // version/flags
        // ES_Descriptor
        ByteArrayOutputStream es = new ByteArrayOutputStream();
        writeShort(es, 2);              // ES_ID
        es.write(0);                    // flags
        // DecoderConfigDescriptor
        ByteArrayOutputStream dcd = new ByteArrayOutputStream();
        dcd.write(0x40);                // AAC
        dcd.write(0x15);                // audio stream
        dcd.write(new byte[3]);         // buffer size
        writeInt(dcd, 0);               // max bitrate
        writeInt(dcd, 0);               // avg bitrate
        if (csd != null) {
            dcd.write(0x05);            // DecoderSpecificInfo
            writeDescriptorLength(dcd, csd.length);
            dcd.write(csd);
        }
        es.write(0x04);
        writeDescriptorLength(es, dcd.size());
        es.write(dcd.toByteArray());
        // SLConfigDescriptor
        es.write(0x06);
        writeDescriptorLength(es, 1);
        es.write(0x02);
        body.write(0x03);
        writeDescriptorLength(body, es.size());
        body.write(es.toByteArray());
        return box("esds", body.toByteArray());
    }

    private static void writeDescriptorLength(ByteArrayOutputStream out,
                                              int length) {
        if (length < 0x80) {
            out.write(length);
        } else {
            out.write(0x80 | ((length >> 7) & 0x7F));
            out.write(length & 0x7F);
        }
    }

    private static byte[] stts(Track track) throws Exception {
        return runLengthBox("stts", track.decodeDurations);
    }

    private static byte[] ctts(Track track) throws Exception {
        // Version 0: offsets are unsigned; prepareTiming shifted CTS
        // so every offset is >= 0.
        return runLengthBox("ctts", track.compositionOffsets);
    }

    private static byte[] runLengthBox(String type, long[] values)
            throws Exception {
        List<long[]> runs = new ArrayList<long[]>();
        for (long value : values) {
            if (!runs.isEmpty() && runs.get(runs.size() - 1)[1] == value) {
                runs.get(runs.size() - 1)[0]++;
            } else {
                runs.add(new long[]{1, value});
            }
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, runs.size());
        for (long[] run : runs) {
            writeInt(body, clampU32(run[0]));
            writeInt(body, clampU32(run[1]));
        }
        return box(type, body.toByteArray());
    }

    private static byte[] stss(Track track) throws Exception {
        List<Integer> keys = new ArrayList<Integer>();
        for (int i = 0; i < track.samples.size(); i++) {
            if (track.samples.get(i).key) {
                keys.add(i + 1);
            }
        }
        // No stss box means every sample is a sync sample. Writing an
        // empty or all-samples stss only confuses strict parsers, and
        // an extractor that flags nothing must not produce "no sync
        // samples at all".
        if (keys.isEmpty() || keys.size() == track.samples.size()) {
            return null;
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, keys.size());
        for (int key : keys) {
            writeInt(body, key);
        }
        return box("stss", body.toByteArray());
    }

    private static byte[] stsc(Track track) throws Exception {
        // One entry per run of equal chunk sizes, including the final
        // partial chunk, so the entries account for every sample.
        List<int[]> entries = new ArrayList<int[]>();
        for (int i = 0; i < track.chunkSizes.size(); i++) {
            int size = track.chunkSizes.get(i);
            if (entries.isEmpty()
                    || entries.get(entries.size() - 1)[1] != size) {
                entries.add(new int[]{i + 1, size});
            }
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, entries.size());
        for (int[] entry : entries) {
            writeInt(body, entry[0]);   // first chunk
            writeInt(body, entry[1]);   // samples per chunk
            writeInt(body, 1);          // sample description index
        }
        return box("stsc", body.toByteArray());
    }

    private static byte[] stsz(Track track) throws Exception {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, 0);              // sample size (variable)
        writeInt(body, track.samples.size());
        for (Sample sample : track.samples) {
            writeInt(body, sample.size);
        }
        return box("stsz", body.toByteArray());
    }

    private static byte[] chunkOffsets(Track track) throws Exception {
        // stco (32-bit) whenever offsets fit - the form MediaMuxer and
        // ffmpeg write and every HW demuxer accepts; co64 only past
        // 4 GB (long 8K downloads).
        boolean fits32 = true;
        for (int start : track.chunkStarts) {
            if (track.samples.get(start).fileOffset > 0xFFFFFFFFL) {
                fits32 = false;
                break;
            }
        }
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        writeInt(body, 0);
        writeInt(body, track.chunkStarts.size());
        for (int start : track.chunkStarts) {
            long offset = track.samples.get(start).fileOffset;
            if (fits32) {
                writeInt(body, (int) offset);
            } else {
                writeLong(body, offset);
            }
        }
        return box(fits32 ? "stco" : "co64", body.toByteArray());
    }

    private static boolean isAdts(ByteBuffer buffer, int pos) {
        return (buffer.get(pos) & 0xFF) == 0xFF
                && (buffer.get(pos + 1) & 0xF0) == 0xF0;
    }

    private static int adtsFrameLength(ByteBuffer buffer, int pos) {
        return ((buffer.get(pos + 3) & 0x03) << 11)
                | ((buffer.get(pos + 4) & 0xFF) << 3)
                | ((buffer.get(pos + 5) & 0xFF) >> 5);
    }

    /** 7 bytes, or 9 when protection_absent=0 (CRC16 present). */
    private static int adtsHeaderLength(ByteBuffer buffer, int pos) {
        return (buffer.get(pos + 1) & 0x01) == 0 ? 9 : 7;
    }

    /**
     * The colr box inside the source file's video sample entry, or
     * null. Walks moov>trak>mdia>minf>stbl>stsd like findSampleEntry,
     * then the entry's child boxes (after the 78-byte visual header).
     */
    private static byte[] findColrBox(File file) {
        RandomAccessFile raf = null;
        try {
            raf = new RandomAccessFile(file, "r");
            long[] moov = findChildBox(raf, 0, raf.length(), "moov");
            if (moov == null) {
                return null;
            }
            long pos = moov[0];
            while (pos + 8 <= moov[1]) {
                long[] box = readBoxHeader(raf, pos, moov[1]);
                if (box == null) {
                    break;
                }
                if ("trak".equals(boxType(raf, pos))) {
                    byte[] colr = colrInTrak(raf, box[0], box[1]);
                    if (colr != null) {
                        return colr;
                    }
                }
                pos = box[1];
            }
        } catch (Exception ignored) {
        } finally {
            if (raf != null) {
                try {
                    raf.close();
                } catch (Exception ignored) {
                }
            }
        }
        return null;
    }

    private static byte[] colrInTrak(RandomAccessFile raf, long start,
                                     long end) throws Exception {
        long[] mdia = findChildBox(raf, start, end, "mdia");
        if (mdia == null) {
            return null;
        }
        long[] minf = findChildBox(raf, mdia[0], mdia[1], "minf");
        if (minf == null) {
            return null;
        }
        long[] stbl = findChildBox(raf, minf[0], minf[1], "stbl");
        if (stbl == null) {
            return null;
        }
        long[] stsd = findChildBox(raf, stbl[0], stbl[1], "stsd");
        if (stsd == null || stsd[1] - stsd[0] < 16) {
            return null;
        }
        long entryPos = stsd[0] + 8;
        long[] entry = readBoxHeader(raf, entryPos, stsd[1]);
        if (entry == null) {
            return null;
        }
        // Visual sample entry fixed fields are 78 bytes past the box
        // header; child boxes (config, colr, pasp) follow.
        long child = entry[0] + 78;
        while (child + 8 <= entry[1]) {
            long[] box = readBoxHeader(raf, child, entry[1]);
            if (box == null) {
                return null;
            }
            if ("colr".equals(boxType(raf, child))) {
                long size = box[1] - child;
                if (size < 8 || size > 4096) {
                    return null;
                }
                byte[] bytes = new byte[(int) size];
                raf.seek(child);
                raf.readFully(bytes);
                return bytes;
            }
            child = box[1];
        }
        return null;
    }

    /**
     * H.264/HEVC + AAC through Android's MediaMuxer, LinkGrab's
     * device-proven method for MX Player HW decoding: platform-written
     * MP4 structure, samples interleaved by timestamp, grouped ADTS
     * audio split one frame per sample. Returns false on any failure
     * so the caller can fall back to the hand-written muxer.
     */
    private static boolean platformMux(File videoFile, File audioFile,
                                       File output) {
        MediaExtractor vEx = new MediaExtractor();
        MediaExtractor aEx = new MediaExtractor();
        MediaMuxer muxer = null;
        boolean started = false;
        try {
            vEx.setDataSource(videoFile.getAbsolutePath());
            aEx.setDataSource(audioFile.getAbsolutePath());
            int vIndex = select(vEx, "video/");
            int aIndex = select(aEx, "audio/");
            if (vIndex < 0 || aIndex < 0) {
                return false;
            }
            MediaFormat vFormat = vEx.getTrackFormat(vIndex);
            MediaFormat aFormat = aEx.getTrackFormat(aIndex);
            vEx.selectTrack(vIndex);
            aEx.selectTrack(aIndex);
            if (output.exists()) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
            muxer = new MediaMuxer(output.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int outVideo = muxer.addTrack(vFormat);
            int outAudio = muxer.addTrack(aFormat);
            muxer.start();
            started = true;

            // One shared origin so A/V sync survives AAC priming
            // (negative first PTS) and B-frame reorder.
            long origin = Math.min(vEx.getSampleTime(),
                    aEx.getSampleTime());
            long totalBytes = Math.max(1,
                    videoFile.length() + audioFile.length());
            long doneBytes = 0;
            ByteBuffer buffer = ByteBuffer.allocate(2 << 20);
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            boolean vDone = false;
            boolean aDone = false;
            while (!vDone || !aDone) {
                checkCancelled();
                long vPts = vDone ? Long.MAX_VALUE : vEx.getSampleTime();
                long aPts = aDone ? Long.MAX_VALUE : aEx.getSampleTime();
                if (!vDone && vEx.getSampleSize() <= 0) {
                    vDone = true;
                    continue;
                }
                if (!aDone && aEx.getSampleSize() <= 0) {
                    aDone = true;
                    continue;
                }
                boolean isVideo = vPts <= aPts;
                MediaExtractor ex = isVideo ? vEx : aEx;
                int outTrack = isVideo ? outVideo : outAudio;
                int size;
                while (true) {
                    buffer.clear();
                    try {
                        size = ex.readSampleData(buffer, 0);
                        break;
                    } catch (IllegalArgumentException tooSmall) {
                        buffer = ByteBuffer.allocate(buffer.capacity() * 2);
                    }
                }
                if (size <= 0) {
                    if (isVideo) {
                        vDone = true;
                    } else {
                        aDone = true;
                    }
                    continue;
                }
                long pts = Math.max(0, ex.getSampleTime() - origin);
                boolean key = (ex.getSampleFlags()
                        & MediaExtractor.SAMPLE_FLAG_SYNC) != 0;
                if (!isVideo && size > 7 && isAdts(buffer, 0)) {
                    int sampleRate = intOr(aFormat,
                            MediaFormat.KEY_SAMPLE_RATE, 48000);
                    int pos = 0;
                    int frame = 0;
                    while (pos + 7 <= size && isAdts(buffer, pos)) {
                        int frameLength = adtsFrameLength(buffer, pos);
                        int header = adtsHeaderLength(buffer, pos);
                        if (frameLength <= header
                                || pos + frameLength > size) {
                            break;
                        }
                        info.offset = pos + header;
                        info.size = frameLength - header;
                        info.presentationTimeUs = pts
                                + frame * 1024L * 1000000L
                                / Math.max(1, sampleRate);
                        info.flags = MediaCodec.BUFFER_FLAG_KEY_FRAME;
                        muxer.writeSampleData(outTrack, buffer, info);
                        pos += frameLength;
                        frame++;
                    }
                    if (frame > 0 && pos != size) {
                        // Torn grouped ADTS tail: fail rather than drop
                        // audio silently or write grouped frames.
                        throw new IllegalStateException(
                                "grouped ADTS sample has leftover bytes");
                    }
                    if (frame == 0) {
                        info.offset = 0;
                        info.size = size;
                        info.presentationTimeUs = pts;
                        info.flags = MediaCodec.BUFFER_FLAG_KEY_FRAME;
                        muxer.writeSampleData(outTrack, buffer, info);
                    }
                } else {
                    info.offset = 0;
                    info.size = size;
                    info.presentationTimeUs = pts;
                    info.flags = key
                            ? MediaCodec.BUFFER_FLAG_KEY_FRAME : 0;
                    muxer.writeSampleData(outTrack, buffer, info);
                }
                doneBytes += size;
                progressPercent = (int) Math.min(99,
                        doneBytes * 100 / totalBytes);
                if (!ex.advance()) {
                    if (isVideo) {
                        vDone = true;
                    } else {
                        aDone = true;
                    }
                }
            }
            muxer.stop();
            started = false;
            return output.length() > 0;
        } catch (Throwable e) {
            lastError = "platform mux: " + e;
            if (output.exists()) {
                //noinspection ResultOfMethodCallIgnored
                output.delete();
            }
            return false;
        } finally {
            if (muxer != null) {
                try {
                    if (started) {
                        muxer.stop();
                    }
                } catch (Throwable ignored) {
                }
                try {
                    muxer.release();
                } catch (Throwable ignored) {
                }
            }
            vEx.release();
            aEx.release();
        }
    }

    private static byte[] codecPrivate(MediaFormat format) {
        return codecPrivate(format, "csd-0");
    }

    private static byte[] codecPrivate(MediaFormat format, String key) {
        ByteBuffer csd = format.getByteBuffer(key);
        if (csd == null) {
            return null;
        }
        ByteBuffer copy = csd.duplicate();
        byte[] data = new byte[copy.remaining()];
        copy.get(data);
        return data;
    }

    private static int intOr(MediaFormat format, String key, int fallback) {
        return format.containsKey(key) ? format.getInteger(key) : fallback;
    }

    private static int clampU32(long value) {
        if (value < 0) {
            return 0;
        }
        if (value > 0xFFFFFFFFL) {
            return 0xFFFFFFFF;
        }
        return (int) value;
    }

    private static byte[] box(String type, byte[] body) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        writeInt(out, body.length + 8);
        out.write(type.getBytes("UTF-8"));
        out.write(body);
        return out.toByteArray();
    }

    private static void writeInt(ByteArrayOutputStream out, int value) {
        out.write((value >> 24) & 0xFF);
        out.write((value >> 16) & 0xFF);
        out.write((value >> 8) & 0xFF);
        out.write(value & 0xFF);
    }

    private static void writeLong(ByteArrayOutputStream out, long value) {
        for (int shift = 56; shift >= 0; shift -= 8) {
            out.write((int) (value >> shift) & 0xFF);
        }
    }

    private static void writeShort(ByteArrayOutputStream out, int value) {
        out.write((value >> 8) & 0xFF);
        out.write(value & 0xFF);
    }
}
