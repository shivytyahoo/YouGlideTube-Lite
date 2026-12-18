package io.github.shivytyahoo.youglidetube.lite.core;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MimeTypes;
import androidx.media3.exoplayer.dash.manifest.AdaptationSet;
import androidx.media3.exoplayer.dash.manifest.BaseUrl;
import androidx.media3.exoplayer.dash.manifest.DashManifest;
import androidx.media3.exoplayer.dash.manifest.Period;
import androidx.media3.exoplayer.dash.manifest.RangedUri;
import androidx.media3.exoplayer.dash.manifest.Representation;
import androidx.media3.exoplayer.dash.manifest.SegmentBase;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.shivytyahoo.youglidetube.lite.core.Models.PlayerResult;
import io.github.shivytyahoo.youglidetube.lite.core.Models.StreamFormat;

/**
 * Builds one adaptive DASH ladder straight into Media3's manifest model:
 * every rung is its direct stream URL plus the init and index byte ranges
 * the player response already carries, so quality switches chunk by chunk
 * with no manifest download.
 *
 * One variant per rung: the lightest stream at that height, family
 * preference AV1, then VP9, then AVC (the 0.4.9 smooth-playback
 * ladder). The 0.5.0 audit kept every codec family per rung in
 * separate adaptation sets and preferred 60 fps variants; on device
 * that brought buffering back (heavier rungs, several adaptive
 * selections competing for the link), so the single-variant ladder
 * is restored. Rungs are keyed by the smaller picture dimension, so
 * a portrait 1080x1920 stream is the 1080p rung, not a 1920p one.
 * AAC audio stays preferred per language track.
 */
public final class DashBuilder {

    private DashBuilder() {
    }

    /** The rung a format belongs to: its smaller picture dimension. */
    public static int rungHeight(StreamFormat f) {
        if (f == null) {
            return 0;
        }
        if (f.width > 0 && f.height > 0) {
            return Math.min(f.width, f.height);
        }
        return f.height;
    }

    /** Video rungs that will go into the ladder, highest first. */
    public static List<StreamFormat> videoLadder(PlayerResult result) {
        return videoLadder(result, true);
    }

    /**
     * As {@link #videoLadder(PlayerResult)}, but when the display has
     * no HDR, HDR variants are dropped wherever an SDR variant of the
     * same family and rung exists (an HDR stream tone-mapped by a
     * software path looks washed out and costs decode). A rung that
     * only exists in HDR is kept, so no height disappears.
     */
    public static List<StreamFormat> videoLadder(PlayerResult result,
                                                 boolean hdrDisplay) {
        List<StreamFormat> usable = new ArrayList<StreamFormat>();
        for (StreamFormat f : result.adaptive) {
            if (f.hasVideo && !f.hasAudio && rungHeight(f) > 0
                    && f.canDash()) {
                usable.add(f);
            }
        }
        if (!hdrDisplay) {
            List<StreamFormat> filtered = new ArrayList<StreamFormat>();
            for (StreamFormat f : usable) {
                if (PlayerExtras.isHdr(f)
                        && hasSdrSibling(usable, f)) {
                    continue;
                }
                filtered.add(f);
            }
            usable = filtered;
        }
        // One variant per rung (0.4.9 ladder): family preference
        // AV1 > VP9 > AVC, then the lightest stream in that family.
        // No fps priority: a 60 fps twin carries far more bits than
        // its 30 fps sibling at the same height and was a buffering
        // regression in the audit build.
        Map<Integer, StreamFormat> byVariant =
                new LinkedHashMap<Integer, StreamFormat>();
        for (StreamFormat f : usable) {
            int key = rungHeight(f);
            StreamFormat current = byVariant.get(key);
            if (current == null || betterVariant(f, current)) {
                byVariant.put(key, f);
            }
        }
        List<StreamFormat> ladder =
                new ArrayList<StreamFormat>(byVariant.values());
        Collections.sort(ladder, new Comparator<StreamFormat>() {
            @Override
            public int compare(StreamFormat a, StreamFormat b) {
                int byRung = Integer.compare(rungHeight(b),
                        rungHeight(a));
                if (byRung != 0) {
                    return byRung;
                }
                int byFamily = Integer.compare(codecRank(a),
                        codecRank(b));
                if (byFamily != 0) {
                    return byFamily;
                }
                return Long.compare(a.bitrate, b.bitrate);
            }
        });
        return ladder;
    }

    private static boolean hasSdrSibling(List<StreamFormat> usable,
                                         StreamFormat hdr) {
        for (StreamFormat f : usable) {
            if (f != hdr && !PlayerExtras.isHdr(f)
                    && rungHeight(f) == rungHeight(hdr)
                    && codecFamily(f).equals(codecFamily(hdr))) {
                return true;
            }
        }
        return false;
    }

    /** Codec family key: avc / vp9 / av1 / other (HDR split separately). */
    private static String codecFamily(StreamFormat f) {
        if (f.codec == null) {
            return "other";
        }
        if (f.codec.startsWith("avc1")) {
            return "avc";
        }
        if (f.codec.startsWith("vp09") || f.codec.startsWith("vp9")) {
            return "vp9";
        }
        if (f.codec.startsWith("av01")) {
            return "av1";
        }
        return "other";
    }

    /**
     * Between two variants at one rung the preferred codec family
     * wins (AV1, then VP9, then AVC), then the lightest stream: at
     * the same height, more bits only cost network and decode.
     */
    private static boolean betterVariant(StreamFormat candidate,
                                         StreamFormat current) {
        int candidateRank = codecRank(candidate);
        int currentRank = codecRank(current);
        if (candidateRank != currentRank) {
            return candidateRank < currentRank;
        }
        return candidate.bitrate > 0 && (current.bitrate <= 0
                || candidate.bitrate < current.bitrate);
    }

    private static int codecRank(StreamFormat f) {
        if (f.codec == null) {
            return 3;
        }
        if (f.codec.startsWith("av01")) {
            return 0;
        }
        if (f.codec.startsWith("vp09") || f.codec.startsWith("vp9")) {
            return 1;
        }
        if (f.codec.startsWith("avc1")) {
            return 2;
        }
        return 3;
    }

    /**
     * Audio rungs grouped by language track: every dubbed/original track
     * the source offers stays in the ladder so the Audio menu can switch
     * language without restarting the video. Per track, AAC first (Opus
     * only when that track has no AAC), capped at the top two bitrates.
     * Formats with no track identity form one unnamed track.
     */
    public static Map<String, List<StreamFormat>> audioTracks(PlayerResult result) {
        Map<String, List<StreamFormat>> byTrack =
                new LinkedHashMap<String, List<StreamFormat>>();
        for (StreamFormat f : result.adaptive) {
            if (f.hasAudio && !f.hasVideo && f.canDash()) {
                String key = f.audioTrackId == null ? "" : f.audioTrackId;
                List<StreamFormat> list = byTrack.get(key);
                if (list == null) {
                    list = new ArrayList<StreamFormat>();
                    byTrack.put(key, list);
                }
                list.add(f);
            }
        }
        Map<String, List<StreamFormat>> tracks =
                new LinkedHashMap<String, List<StreamFormat>>();
        for (Map.Entry<String, List<StreamFormat>> entry : byTrack.entrySet()) {
            List<StreamFormat> aac = new ArrayList<StreamFormat>();
            for (StreamFormat f : entry.getValue()) {
                if (f.codec != null && f.codec.startsWith("mp4a")) {
                    aac.add(f);
                }
            }
            List<StreamFormat> ladder = aac.isEmpty() ? entry.getValue() : aac;
            Collections.sort(ladder, new Comparator<StreamFormat>() {
                @Override
                public int compare(StreamFormat a, StreamFormat b) {
                    return Long.compare(b.bitrate, a.bitrate);
                }
            });
            while (ladder.size() > 2) {
                ladder.remove(ladder.size() - 1);
            }
            if (!ladder.isEmpty()) {
                tracks.put(entry.getKey(), ladder);
            }
        }
        return tracks;
    }

    /** Null when the response cannot form an adaptive ladder. */
    public static DashManifest build(PlayerResult result) {
        return build(result, true);
    }

    /** As {@link #build(PlayerResult)} with the display's HDR support. */
    public static DashManifest build(PlayerResult result,
                                     boolean hdrDisplay) {
        List<StreamFormat> video = videoLadder(result, hdrDisplay);
        Map<String, List<StreamFormat>> audio = audioTracks(result);
        if (video.isEmpty() || audio.isEmpty() || result.durationMs <= 0) {
            return null;
        }
        List<AdaptationSet> sets = new ArrayList<AdaptationSet>();
        // One video adaptation set (0.4.9 shape): exactly one
        // adaptive video selection downloads at a time. The audit
        // build split rungs into one set per container, which let
        // several video selections compete for the link.
        List<Representation> videoRepresentations =
                new ArrayList<Representation>();
        for (StreamFormat f : video) {
            videoRepresentations.add(representation(f, true));
        }
        long setId = 0;
        sets.add(new AdaptationSet(setId++, C.TRACK_TYPE_VIDEO,
                videoRepresentations,
                Collections.<androidx.media3.exoplayer.dash.manifest.Descriptor>emptyList(),
                Collections.<androidx.media3.exoplayer.dash.manifest.Descriptor>emptyList(),
                Collections.<androidx.media3.exoplayer.dash.manifest.Descriptor>emptyList()));
        // One adaptation set per audio language: the track selector can
        // then switch language (original/dubbed) in place.
        for (List<StreamFormat> track : audio.values()) {
            List<Representation> representations = new ArrayList<Representation>();
            for (StreamFormat f : track) {
                representations.add(representation(f, false));
            }
            sets.add(new AdaptationSet(setId++, C.TRACK_TYPE_AUDIO, representations,
                    Collections.<androidx.media3.exoplayer.dash.manifest.Descriptor>emptyList(),
                    Collections.<androidx.media3.exoplayer.dash.manifest.Descriptor>emptyList(),
                    Collections.<androidx.media3.exoplayer.dash.manifest.Descriptor>emptyList()));
        }
        List<Period> periods = new ArrayList<Period>();
        periods.add(new Period(null, 0, sets));
        return new DashManifest(
                C.TIME_UNSET,
                result.durationMs,
                1500L,
                false,
                C.TIME_UNSET,
                C.TIME_UNSET,
                C.TIME_UNSET,
                C.TIME_UNSET,
                null,
                null,
                null,
                null,
                periods);
    }

    private static Representation representation(StreamFormat f, boolean video) {
        Format.Builder builder = new Format.Builder()
                .setId(f.itag + (f.audioTrackId == null ? "" : "_" + f.audioTrackId))
                .setContainerMimeType(f.containerMime)
                .setSampleMimeType(video
                        ? MimeTypes.getVideoMediaMimeType(f.codec)
                        : MimeTypes.getAudioMediaMimeType(f.codec))
                .setCodecs(f.codec)
                .setPeakBitrate((int) Math.min(f.bitrate, Integer.MAX_VALUE));
        if (video) {
            if (f.width > 0) {
                builder.setWidth(f.width);
            }
            if (f.height > 0) {
                builder.setHeight(f.height);
            }
            if (f.fps > 0) {
                builder.setFrameRate(f.fps);
            }
            // The label names the rung by its smaller dimension with
            // the real frame rate and HDR flag, so any track listing
            // (quality menu, HLS-style group dump) reads truthfully.
            builder.setLabel(PlayerExtras.qualityBadge(f));
        } else {
            if (f.audioSampleRate > 0) {
                builder.setSampleRate(f.audioSampleRate);
            }
            if (f.audioChannels > 0) {
                builder.setChannelCount(f.audioChannels);
            }
            if (f.audioLanguage() != null) {
                builder.setLanguage(f.audioLanguage());
            }
            if (f.audioLabel != null && !f.audioLabel.isEmpty()) {
                builder.setLabel(f.audioLabel);
            }
            if (f.audioIsDefault) {
                builder.setSelectionFlags(C.SELECTION_FLAG_DEFAULT);
            }
        }
        SegmentBase segmentBase = new SegmentBase.SingleSegmentBase(
                new RangedUri(null, f.initStart, f.initEnd - f.initStart + 1),
                1,
                0,
                f.indexStart,
                f.indexEnd - f.indexStart + 1);
        List<BaseUrl> baseUrls = new ArrayList<BaseUrl>();
        baseUrls.add(new BaseUrl(f.url));
        return Representation.newInstance(0, builder.build(), baseUrls, segmentBase);
    }
}
