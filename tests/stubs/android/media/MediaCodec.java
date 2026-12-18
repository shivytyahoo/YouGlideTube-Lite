package android.media;

/** JVM stub for the Mp4Muxer test harness. */
public final class MediaCodec {
    public static final int BUFFER_FLAG_KEY_FRAME = 1;

    public static final class BufferInfo {
        public int offset;
        public int size;
        public long presentationTimeUs;
        public int flags;
    }
}
