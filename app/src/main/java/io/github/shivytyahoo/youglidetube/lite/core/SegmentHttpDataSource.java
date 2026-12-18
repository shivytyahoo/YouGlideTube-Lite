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
import java.util.Collections;
import java.util.HashMap;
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

    private final String userAgent;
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

    private SegmentHttpDataSource(String userAgent) {
        super(true);
        this.userAgent = userAgent;
    }

    public static final class Factory implements HttpDataSource.Factory {
        private final String userAgent;

        public Factory(String userAgent) {
            this.userAgent = userAgent;
        }

        @Override
        public HttpDataSource createDataSource() {
            return new SegmentHttpDataSource(userAgent);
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
        // A refused segment (403/410/429/5xx) used to surface as
        // source error 2004 and throw playback onto the client
        // ladder - a visible break for one refused chunk. Retry
        // the same byte range here first, alternating the range
        // form (URL range, then header range), so the buffer and
        // position never move. Only a range refused on every
        // attempt reaches the player error path.
        IOException lastError = null;
        for (int attempt = 0; attempt < 3; attempt++) {
            try {
                return openOnce(dataSpec, attempt);
            } catch (InvalidResponseCodeException e) {
                int code = e.responseCode;
                if (code != 403 && code != 410 && code != 429
                        && code < 500) {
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
        long contentLength = connection.getContentLengthLong();
        if (dataSpec.length != C.LENGTH_UNSET) {
            remaining = dataSpec.length;
        } else if (contentLength >= 0) {
            remaining = contentLength;
        } else {
            remaining = C.LENGTH_UNSET;
        }
        opened = true;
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
                logFetch();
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
