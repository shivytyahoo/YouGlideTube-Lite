package android.media;

import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * JVM stub: the platform muxer cannot run off-device, so construction
 * fails and Mp4Muxer falls back to the hand-written muxer, which is
 * what the structural validator then checks.
 */
public final class MediaMuxer {
    public static final class OutputFormat {
        public static final int MUXER_OUTPUT_MPEG_4 = 0;
    }

    public MediaMuxer(String path, int format) throws IOException {
        throw new IOException("stub: no platform muxer on JVM");
    }

    public int addTrack(MediaFormat format) {
        return 0;
    }

    public void start() {
    }

    public void writeSampleData(int track, ByteBuffer buffer,
                                MediaCodec.BufferInfo info) {
    }

    public void stop() {
    }

    public void release() {
    }
}
