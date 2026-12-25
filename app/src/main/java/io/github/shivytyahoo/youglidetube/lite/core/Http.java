package io.github.shivytyahoo.youglidetube.lite.core;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Minimal HTTP on HttpURLConnection; no networking library is bundled.
 * Every connection goes through the user's proxy when one is enabled
 * and fully addressed in Settings (HTTP or SOCKS); otherwise direct.
 * Code elsewhere that opens its own HttpURLConnection is not covered
 * by this class and must pass Settings.proxy() itself.
 */
public final class Http {

    private static final int MAX_BODY = 24 * 1024 * 1024;

    private Http() {
    }

    /** Open through the Settings proxy when configured, else direct. */
    private static HttpURLConnection open(String url) throws IOException {
        Proxy proxy = Settings.proxy();
        URL target = new URL(url);
        return (HttpURLConnection) (proxy == Proxy.NO_PROXY
                ? target.openConnection() : target.openConnection(proxy));
    }

    public static String postJson(String url, String body, Map<String, String> headers)
            throws IOException {
        HttpURLConnection conn = open(url);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        for (Map.Entry<String, String> e : headers.entrySet()) {
            conn.setRequestProperty(e.getKey(), e.getValue());
        }
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(payload.length);
        java.io.OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) {
                throw new IOException("HTTP " + code);
            }
            String text = new String(readAll(in), StandardCharsets.UTF_8);
            if (code >= 400) {
                throw new IOException("HTTP " + code + errorDetail(text));
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    public static String postForm(String url, Map<String, String> form) throws IOException {
        return postFormInternal(url, form, false);
    }

    /** Like postForm but returns the body on HTTP errors too (OAuth polling). */
    public static String postFormAllowError(String url, Map<String, String> form)
            throws IOException {
        return postFormInternal(url, form, true);
    }

    /**
     * The server's own error status/message from a JSON error body
     * (e.g. " INVALID_ARGUMENT: ..."), truncated; empty when the body
     * carries none. Diagnostics needs the exact refusal reason, not
     * just "HTTP 400".
     */
    private static String errorDetail(String text) {
        if (text == null) {
            return "";
        }
        String status = jsonString(text, "\"status\"");
        String message = jsonString(text, "\"message\"");
        StringBuilder detail = new StringBuilder();
        if (!status.isEmpty()) {
            detail.append(' ').append(status);
        }
        if (!message.isEmpty()) {
            detail.append(": ").append(message);
        }
        String out = detail.toString().replaceAll("[\\r\\n]+", " ");
        return out.length() > 220 ? out.substring(0, 220) : out;
    }

    private static String jsonString(String text, String key) {
        int at = text.indexOf(key);
        if (at < 0) {
            return "";
        }
        int colon = text.indexOf(':', at + key.length());
        if (colon < 0) {
            return "";
        }
        int open = text.indexOf('"', colon);
        if (open < 0) {
            return "";
        }
        int close = text.indexOf('"', open + 1);
        return close < 0 ? "" : text.substring(open + 1, close);
    }

    private static String postFormInternal(String url, Map<String, String> form,
                                           boolean allowError) throws IOException {
        HttpURLConnection conn = open(url);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        byte[] payload;
        try {
            payload = Auth.formEncode(form).getBytes(StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IOException(e.getMessage());
        }
        conn.setFixedLengthStreamingMode(payload.length);
        java.io.OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (in == null) {
                throw new IOException("HTTP " + code);
            }
            String text = new String(readAll(in), StandardCharsets.UTF_8);
            if (code >= 400 && !allowError) {
                throw new IOException("HTTP " + code);
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    public static byte[] getBytes(String url, String userAgent) throws IOException {
        HttpURLConnection conn = open(url);
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setInstanceFollowRedirects(true);
        if (userAgent != null) {
            conn.setRequestProperty("User-Agent", userAgent);
        }
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            return readAll(conn.getInputStream());
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > MAX_BODY) {
                throw new IOException("Response too large");
            }
        }
        in.close();
        return out.toByteArray();
    }
}
