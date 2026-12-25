package io.github.shivytyahoo.youglidetube.lite.core;

import android.net.Uri;

import androidx.media3.common.C;
import androidx.media3.datasource.BaseDataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.HttpDataSource;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.ByteArrayOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Hand-written segment fetcher for stream URLs (main-app method,
 * learned conceptually: pooled keep-alive connections, the byte
 * range carried in the URL itself, per-request timing proof).
 *
 * Why not the platform default source: it sends the range as an
 * HTTP header and disconnects after every segment, so each chunk
 * pays a fresh TCP+TLS handshake and the stream host throttles
 * header-range requests far below playback bitrate — the video
 * stutters even with a deep buffer configured, because the
 * buffer can never actually bank. Here the range rides in the
 * query string (the same form the downloader already proves on
 * device), connections stay in the platform keep-alive pool for
 * the next segment, and slow fetches are logged with their real
 * throughput so diagnostics show fetching, not guesses.
 */
public final class SegmentHttpDataSource extends BaseDataSource
        implements HttpDataSource {

    private static final AtomicInteger SEGMENTS = new AtomicInteger();
    private static final AtomicInteger SLOW = new AtomicInteger();
    private static final AtomicLong TOTAL_BYTES = new AtomicLong();
    private static final AtomicLong TOTAL_MS = new AtomicLong();

    // ------------------------------------------------- in-memory cache
    // Shorts only (opt-in per factory): the first seconds of the next
    // Shorts are prefetched into RAM and every segment played is kept
    // write-through, so a swipe, a swipe back and every loop restart
    // start from memory instead of paying a cold segment fetch
    // (diagnostics showed 150-1500ms first-byte waits on ~161KB
    // chunks, which is exactly the stall felt at each swipe/loop).
    // One bounded LRU pool; Watch/Music keep the plain network path.
    private static final long CACHE_CAP_BYTES = 28L * 1024 * 1024;
    private static final long CACHE_ENTRY_MAX = 7L * 1024 * 1024;
    private static final LinkedHashMap<String, byte[]> CACHE =
            new LinkedHashMap<String, byte[]>(64, 0.75f, true);
    private static long cacheBytes;
    private static final AtomicInteger CACHE_HITS = new AtomicInteger();

    /** Checked between reads so a stale prefetch stops at once. */
    public interface CancelCheck {
        boolean cancelled();
    }

    private static String cacheKey(String url, long position) {
        return url + "|" + position;
    }

    private static void cachePut(String url, long position, byte[] data) {
        if (data == null || data.length == 0
                || data.length > CACHE_ENTRY_MAX) {
            return;
        }
        synchronized (CACHE) {
            String key = cacheKey(url, position);
            byte[] old = CACHE.get(key);
            if (old != null && old.length >= data.length) {
                return; // keep the longer prefix already banked
            }
            if (old != null) {
                cacheBytes -= old.length;
            }
            CACHE.put(key, data);
            cacheBytes += data.length;
            Iterator<Map.Entry<String, byte[]>> it =
                    CACHE.entrySet().iterator();
            while (cacheBytes > CACHE_CAP_BYTES && it.hasNext()) {
                Map.Entry<String, byte[]> eldest = it.next();
                if (eldest.getKey().equals(key)) {
                    continue;
                }
                cacheBytes -= eldest.getValue().length;
                it.remove();
            }
        }
    }

    /**
     * Cached bytes covering [position, position+length), or null.
     * Serves exact segment entries and any sub-range of a prefetched
     * prefix (position 0), which is how init/index/first segments hit
     * regardless of where the segment boundaries fall.
     */
    private static byte[] cacheGet(String url, long position, long length,
                                   int[] offsetOut) {
        // Unbounded requests (progressive fallback) always go to the
        // network: a cached prefix would read as end-of-stream and
        // cut the video short. DASH segment requests are bounded.
        if (length == C.LENGTH_UNSET || length <= 0) {
            return null;
        }
        synchronized (CACHE) {
            byte[] exact = CACHE.get(cacheKey(url, position));
            if (exact != null && exact.length >= length) {
                offsetOut[0] = 0;
                return exact;
            }
            if (position > 0) {
                byte[] prefix = CACHE.get(cacheKey(url, 0));
                if (prefix != null
                        && position + length <= prefix.length) {
                    offsetOut[0] = (int) position;
                    return prefix;
                }
            }
            return null;
        }
    }

    /** Drop eldest Shorts cache entries until at most {@code capBytes}
     *  remain. Called when Watch starts so the Shorts bank never
     *  competes with the Watch buffer for heap. */
    public static void trimCache(long capBytes) {
        synchronized (CACHE) {
            Iterator<Map.Entry<String, byte[]>> it =
                    CACHE.entrySet().iterator();
            while (cacheBytes > capBytes && it.hasNext()) {
                Map.Entry<String, byte[]> eldest = it.next();
                cacheBytes -= eldest.getValue().length;
                it.remove();
            }
        }
    }

    /** True when a prefix of at least {@code bytes} is already banked. */
    public static boolean hasPrefix(String url, long bytes) {
        synchronized (CACHE) {
            byte[] prefix = CACHE.get(cacheKey(url, 0));
            return prefix != null && prefix.length >= bytes;
        }
    }

    /**
     * Fetch the first {@code bytes} of a stream into the cache on the
     * caller's (background) thread. A partial prefix is still banked
     * when cancelled or cut short: init/index plus part of the first
     * segment already removes most of the cold-start wait.
     * Returns bytes banked (0 when already cached or failed).
     */
    public static long prefetchPrefix(String url, String userAgent,
                                      long bytes, CancelCheck cancel) {
        if (url == null || bytes <= 0 || hasPrefix(url, bytes)) {
            return 0;
        }
        long started = System.currentTimeMillis();
        HttpURLConnection conn = null;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            conn = (HttpURLConnection) new URL(
                    rangedUrl(url, 0, bytes)).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(20000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("Accept-Encoding", "identity");
            conn.setRequestProperty("Connection", "keep-alive");
            if (userAgent != null && !userAgent.isEmpty()) {
                conn.setRequestProperty("User-Agent", userAgent);
            }
            if (conn.getResponseCode() < 200
                    || conn.getResponseCode() >= 300) {
                return 0;
            }
            InputStream in = conn.getInputStream();
            byte[] buf = new byte[64 * 1024];
            int read;
            while (out.size() < bytes
                    && (read = in.read(buf, 0,
                            (int) Math.min(buf.length,
                                    bytes - out.size()))) != -1) {
                out.write(buf, 0, read);
                if (cancel != null && cancel.cancelled()) {
                    break;
                }
            }
            in.close();
        } catch (IOException e) {
            // Prefetch is best-effort; playback fetches normally.
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
        }
        byte[] data = out.toByteArray();
        if (data.length < 32 * 1024) {
            return 0;
        }
        cachePut(url, 0, data);
        Diagnostics.log("Segment prefetch prefix bytes=" + data.length
                + " ms=" + (System.currentTimeMillis() - started)
                + " cacheKB=" + (cacheBytes / 1024));
        return data.length;
    }

    private final String userAgent;
    private final boolean useCache;
    private final Map<String, String> requestProperties =
            new HashMap<String, String>();

    private HttpURLConnection connection;
    private InputStream input;
    private Uri uri;
    private Map<String, List<String>> responseHeaders =
            Collections.emptyMap();
    private int responseCode = -1;
    private long remaining;
    private long bytesRead;
    private long openStartedMs;
    private long firstByteMs;
    private boolean opened;
    private DataSpec currentSpec;
    // Cache serving / write-through state for this open.
    private byte[] cacheData;
    private int cacheOffset;
    private byte[] capture;
    private int captureLength;

    private SegmentHttpDataSource(String userAgent, boolean useCache) {
        super(true);
        this.userAgent = userAgent;
        this.useCache = useCache;
    }

    public static final class Factory implements HttpDataSource.Factory {
        private final String userAgent;
        private final boolean useCache;

        public Factory(String userAgent) {
            this(userAgent, false);
        }

        /** {@code useCache}: serve/bank the Shorts segment cache. */
        public Factory(String userAgent, boolean useCache) {
            this.userAgent = userAgent;
            this.useCache = useCache;
        }

        @Override
        public HttpDataSource createDataSource() {
            return new SegmentHttpDataSource(userAgent, useCache);
        }

        @Override
        public HttpDataSource.Factory setDefaultRequestProperties(
                Map<String, String> defaultRequestProperties) {
            return this;
        }
    }

    /** Stream URL with the byte range in the query, header-free. */
    static String rangedUrl(String url, long position, long length) {
        String base = url;
        int rangeAt = base.indexOf("&range=");
        if (rangeAt < 0) {
            rangeAt = base.indexOf("?range=");
        }
        if (rangeAt >= 0) {
            int end = base.indexOf('&', rangeAt + 1);
            base = end < 0
                    ? base.substring(0, rangeAt)
                    : base.substring(0, rangeAt) + base.substring(end);
        }
        StringBuilder out = new StringBuilder(base);
        out.append(base.indexOf('?') >= 0 ? '&' : '?');
        out.append("range=").append(position).append('-');
        if (length != C.LENGTH_UNSET && length > 0) {
            out.append(position + length - 1);
        }
        return out.toString();
    }

    @Override
    public long open(DataSpec dataSpec) throws HttpDataSourceException {
        try {
            return openInternal(dataSpec);
        } catch (HttpDataSourceException e) {
            throw e;
        } catch (IOException e) {
            throw new HttpDataSourceException(e, dataSpec,
                    HttpDataSourceException.TYPE_OPEN);
        }
    }

    private long openInternal(DataSpec dataSpec) throws IOException {
        if (useCache) {
            int[] offset = new int[1];
            byte[] hit = cacheGet(dataSpec.uri.toString(),
                    dataSpec.position, dataSpec.length, offset);
            if (hit != null) {
                currentSpec = dataSpec;
                uri = dataSpec.uri;
                openStartedMs = System.currentTimeMillis();
                firstByteMs = openStartedMs;
                bytesRead = 0;
                cacheData = hit;
                cacheOffset = offset[0];
                remaining = dataSpec.length != C.LENGTH_UNSET
                        ? dataSpec.length
                        : hit.length - offset[0];
                responseCode = 200;
                opened = true;
                transferInitializing(dataSpec);
                transferStarted(dataSpec);
                int hits = CACHE_HITS.incrementAndGet();
                if (hits % 20 == 0) {
                    Diagnostics.log("Segment cache hits=" + hits
                            + " cacheKB=" + (cacheBytes / 1024));
                }
                return remaining;
            }
        }
        // A refused segment (403/410/429/5xx) used to surface as
        // source error 2004 and throw playback onto the client
        // ladder - a visible break for one refused chunk. Retry
        // the same byte range here first, alternating the range
        // form (URL range, then header range), so the buffer and
        // position never move. Only a range refused on every
        // attempt reaches the player error path.
        // 403/410 means this URL is refused/expired: retrying the
        // same URL cannot succeed (diagnostics: the same two ranges
        // refused for over a minute, video stuck). Throw at once so
        // the player error walks the client ladder to fresh URLs.
        // Only 429/5xx are transient enough for one retry.
        IOException lastError = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                return openOnce(dataSpec, attempt);
            } catch (InvalidResponseCodeException e) {
                int code = e.responseCode;
                if (code != 429 && code < 500) {
                    throw e;
                }
                lastError = e;
                Diagnostics.log("Segment refused HTTP " + code
                        + " attempt=" + (attempt + 1)
                        + " pos=" + dataSpec.position
                        + " retrying same range");
                try {
                    Thread.sleep(300L * (attempt + 1));
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
            }
        }
        throw lastError;
    }

    private long openOnce(DataSpec dataSpec, int attempt)
            throws IOException {
        currentSpec = dataSpec;
        uri = dataSpec.uri;
        openStartedMs = System.currentTimeMillis();
        firstByteMs = 0;
        bytesRead = 0;
        transferInitializing(dataSpec);
        String url = dataSpec.uri.toString();
        boolean streamHost = url.contains("googlevideo.com");
        if (streamHost && attempt == 0 && (dataSpec.position > 0
                || dataSpec.length != C.LENGTH_UNSET)) {
            url = rangedUrl(url, dataSpec.position, dataSpec.length);
        }
        connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(15000);
        connection.setReadTimeout(30000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept-Encoding", "identity");
        connection.setRequestProperty("Connection", "keep-alive");
        if (userAgent != null && !userAgent.isEmpty()) {
            connection.setRequestProperty("User-Agent", userAgent);
        }
        for (Map.Entry<String, String> e : requestProperties.entrySet()) {
            connection.setRequestProperty(e.getKey(), e.getValue());
        }
        if ((!streamHost || attempt > 0) && dataSpec.position > 0) {
            String range = "bytes=" + dataSpec.position + "-";
            if (dataSpec.length != C.LENGTH_UNSET) {
                range += dataSpec.position + dataSpec.length - 1;
            }
            connection.setRequestProperty("Range", range);
        }
        responseCode = connection.getResponseCode();
        Map<String, List<String>> headers = connection.getHeaderFields();
        responseHeaders = headers == null
                ? Collections.<String, List<String>>emptyMap() : headers;
        if (responseCode < 200 || responseCode >= 300) {
            String message = connection.getResponseMessage();
            connection.disconnect();
            connection = null;
            throw new InvalidResponseCodeException(responseCode, message,
                    null, responseHeaders, dataSpec, new byte[0]);
        }
        input = connection.getInputStream();
        if (responseCode == 200 && dataSpec.position > 0) {
            // Server ignored the range: skip to the requested byte
            // instead of feeding file-start bytes as the segment.
            long toSkip = dataSpec.position;
            byte[] skipBuffer = new byte[8192];
            while (toSkip > 0) {
                long skipped = input.skip(toSkip);
                if (skipped <= 0) {
                    int read = input.read(skipBuffer, 0,
                            (int) Math.min(skipBuffer.length, toSkip));
                    if (read < 0) {
                        break;
                    }
                    skipped = read;
                }
                toSkip -= skipped;
            }
        }
        long contentLength = connection.getContentLengthLong();
        if (dataSpec.length != C.LENGTH_UNSET) {
            remaining = dataSpec.length;
        } else if (contentLength >= 0) {
            remaining = contentLength;
        } else {
            remaining = C.LENGTH_UNSET;
        }
        opened = true;
        capture = null;
        captureLength = 0;
        if (useCache && dataSpec.length != C.LENGTH_UNSET
                && dataSpec.length > 0
                && dataSpec.length <= CACHE_ENTRY_MAX) {
            capture = new byte[(int) dataSpec.length];
        }
        transferStarted(dataSpec);
        return remaining;
    }

    @Override
    public int read(byte[] buffer, int offset, int length)
            throws HttpDataSourceException {
        try {
            return readInternal(buffer, offset, length);
        } catch (HttpDataSourceException e) {
            throw e;
        } catch (IOException e) {
            throw new HttpDataSourceException(e, currentSpec,
                    HttpDataSourceException.TYPE_READ);
        }
    }

    private int readInternal(byte[] buffer, int offset, int length)
            throws IOException {
        if (remaining == 0) {
            return C.RESULT_END_OF_INPUT;
        }
        int toRead = remaining == C.LENGTH_UNSET
                ? length : (int) Math.min(length, remaining);
        if (cacheData != null) {
            // Memory hit: no bytesTransferred, so the bandwidth
            // meter never mistakes cache speed for network speed.
            int read = Math.min(toRead,
                    cacheData.length - cacheOffset);
            if (read <= 0) {
                return C.RESULT_END_OF_INPUT;
            }
            System.arraycopy(cacheData, cacheOffset, buffer, offset,
                    read);
            cacheOffset += read;
            bytesRead += read;
            if (remaining != C.LENGTH_UNSET) {
                remaining -= read;
            }
            return read;
        }
        int read = input.read(buffer, offset, toRead);
        if (read == -1) {
            if (remaining != C.LENGTH_UNSET && remaining > 0) {
                throw new HttpDataSourceException(
                        new IOException("Segment ended early, "
                                + remaining + " bytes missing"),
                        currentSpec, HttpDataSourceException.TYPE_READ);
            }
            return C.RESULT_END_OF_INPUT;
        }
        if (firstByteMs == 0) {
            firstByteMs = System.currentTimeMillis();
        }
        bytesRead += read;
        if (remaining != C.LENGTH_UNSET) {
            remaining -= read;
        }
        if (capture != null
                && captureLength + read <= capture.length) {
            System.arraycopy(buffer, offset, capture, captureLength,
                    read);
            captureLength += read;
        }
        bytesTransferred(read);
        return read;
    }

    @Override
    public void close() {
        try {
            if (input != null) {
                try {
                // Fully-read stream returns its connection to the
                // keep-alive pool; disconnect() would throw the
                // pooled connection (and its TLS session) away.
                    input.close();
                } catch (IOException ignored) {
                }
            }
        } finally {
            input = null;
            connection = null;
            if (opened) {
                opened = false;
                transferEnded();
                if (cacheData != null) {
                    cacheData = null;
                } else {
                    // Bank the fully-read segment: the loop restart
                    // and a swipe back then play from memory.
                    if (capture != null && currentSpec != null
                            && captureLength == capture.length) {
                        cachePut(currentSpec.uri.toString(),
                                currentSpec.position, capture);
                    }
                    capture = null;
                    logFetch();
                }
            }
        }
    }

    private void logFetch() {
        if (bytesRead < 64 * 1024) {
            return;
        }
        long totalMs = Math.max(1,
                System.currentTimeMillis() - openStartedMs);
        long ttfbMs = firstByteMs == 0 ? totalMs
                : Math.max(0, firstByteMs - openStartedMs);
        long kbps = bytesRead * 8 / totalMs;
        int n = SEGMENTS.incrementAndGet();
        TOTAL_BYTES.addAndGet(bytesRead);
        TOTAL_MS.addAndGet(totalMs);
        boolean slow = kbps < 4000 || ttfbMs > 1200;
        if (slow) {
            SLOW.incrementAndGet();
        }
        if (slow || n % 20 == 0) {
            long avgKbps = TOTAL_MS.get() == 0 ? 0
                    : TOTAL_BYTES.get() * 8 / TOTAL_MS.get();
            Diagnostics.log("Segment fetch #" + n
                    + " bytes=" + bytesRead
                    + " ttfb=" + ttfbMs + "ms total=" + totalMs + "ms"
                    + " rate=" + kbps + "kbps avgRate=" + avgKbps
                    + "kbps slow=" + SLOW.get() + "/" + n);
        }
    }

    @Override
    public Uri getUri() {
        return uri;
    }

    @Override
    public int getResponseCode() {
        return responseCode;
    }

    @Override
    public Map<String, List<String>> getResponseHeaders() {
        return responseHeaders;
    }

    @Override
    public void setRequestProperty(String name, String value) {
        requestProperties.put(name, value);
    }

    @Override
    public void clearRequestProperty(String name) {
        requestProperties.remove(name);
    }

    @Override
    public void clearAllRequestProperties() {
        requestProperties.clear();
    }
}
