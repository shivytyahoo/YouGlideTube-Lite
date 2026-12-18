package android.media;

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;

/** JVM stub of android.media.MediaFormat for the Mp4Muxer test harness. */
public final class MediaFormat {
    public static final String KEY_MIME = "mime";
    public static final String KEY_WIDTH = "width";
    public static final String KEY_HEIGHT = "height";
    public static final String KEY_SAMPLE_RATE = "sample-rate";
    public static final String KEY_CHANNEL_COUNT = "channel-count";

    private final Map<String, Object> values = new HashMap<String, Object>();

    public void setString(String key, String value) {
        values.put(key, value);
    }

    public void setInteger(String key, int value) {
        values.put(key, Integer.valueOf(value));
    }

    public void setByteBuffer(String key, ByteBuffer value) {
        values.put(key, value);
    }

    public String getString(String key) {
        Object v = values.get(key);
        return v instanceof String ? (String) v : null;
    }

    public boolean containsKey(String key) {
        return values.containsKey(key);
    }

    public int getInteger(String key) {
        return ((Integer) values.get(key)).intValue();
    }

    public ByteBuffer getByteBuffer(String key) {
        Object v = values.get(key);
        if (!(v instanceof ByteBuffer)) {
            return null;
        }
        return ((ByteBuffer) v).duplicate();
    }
}
