package io.github.shivytyahoo.youglidetube.lite.core;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.MulticastSocket;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * DLNA / UPnP casting, hand-written with platform APIs only — no Cast
 * SDK, which would blow the size ceiling on its own (parity #96).
 *
 * Flow: SSDP M-SEARCH multicast for AVTransport services, fetch each
 * device description to learn its friendly name and AVTransport
 * control URL, then SOAP SetAVTransportURI + Play / Pause / Stop /
 * Seek. The stream URL handed to the TV must be directly fetchable by
 * the TV: a progressive (muxed) googlevideo URL or a local file served
 * over HTTP — adaptive DASH/HLS manifests are not DLNA-playable on
 * most renderers, so the caller picks the best progressive format.
 *
 * Needs ACCESS_WIFI_STATE + CHANGE_WIFI_MULTICAST_STATE in the
 * manifest for the multicast lock (see HOOKS-discovery.md); without
 * the lock many phones silently drop SSDP replies.
 */
public final class CastDlna {

    public interface Callback<T> {
        void onResult(T result);

        void onError(String message);
    }

    /** One discovered renderer. */
    public static final class Device {
        public String name = "";
        /** Device description URL (SSDP LOCATION). */
        public String location = "";
        /** Absolute AVTransport control URL for SOAP posts. */
        public String controlUrl = "";
        /** Absolute RenderingControl URL (volume), or "". */
        public String volumeControlUrl = "";
        public String udn = "";

        @Override
        public String toString() {
            return name.isEmpty() ? location : name;
        }
    }

    private static final String SSDP_ADDR = "239.255.255.250";
    private static final int SSDP_PORT = 1900;
    private static final String AV_TRANSPORT =
            "urn:schemas-upnp-org:service:AVTransport:1";
    private static final String RENDERING_CONTROL =
            "urn:schemas-upnp-org:service:RenderingControl:1";

    /** Live cast state, for the watch screen's cast controls. */
    public static final class CastState {
        public Device device;
        public String title = "";
        public String streamUrl = "";
        public long durationMs;
        public boolean playing;
    }

    private static volatile CastState currentState;

    public static CastState currentState() {
        return currentState;
    }

    /** Position + duration from the renderer. */
    public static final class PositionInfo {
        public long positionMs = -1;
        public long durationMs = -1;
    }
    private static final ExecutorService POOL =
            Executors.newFixedThreadPool(2);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private CastDlna() {
    }

    // ------------------------------------------------------------ discovery

    /**
     * Search the LAN for DLNA renderers. Collects replies for
     * timeoutMs (3 s is a good default), resolves each description,
     * and delivers the de-duplicated list — empty when nothing on the
     * network speaks AVTransport, which is a result, not an error.
     */
    public static void discover(final Context context, final int timeoutMs,
                                final Callback<List<Device>> cb) {
        final Context app = context.getApplicationContext();
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                WifiManager.MulticastLock lock = null;
                try {
                    try {
                        WifiManager wifi = (WifiManager) app
                                .getSystemService(Context.WIFI_SERVICE);
                        if (wifi != null) {
                            lock = wifi.createMulticastLock("lite-dlna");
                            lock.setReferenceCounted(false);
                            lock.acquire();
                        }
                    } catch (Exception ignored) {
                        // No lock permission: try anyway, some devices
                        // still deliver replies.
                    }
                    List<String> locations = ssdpSearch(timeoutMs);
                    Map<String, Device> byUdn =
                            new LinkedHashMap<String, Device>();
                    for (String location : locations) {
                        if (!isPrivateHttpUrl(location)) {
                            // A LAN reply must never send us fetching
                            // public or metadata addresses (SSRF).
                            Diagnostics.log("DLNA location refused: "
                                    + location);
                            continue;
                        }
                        try {
                            Device device = describe(location);
                            if (device != null
                                    && !device.controlUrl.isEmpty()) {
                                String key = device.udn.isEmpty()
                                        ? device.location : device.udn;
                                byUdn.put(key, device);
                            }
                        } catch (Exception ignored) {
                        }
                    }
                    deliver(cb, new ArrayList<Device>(byUdn.values()));
                } catch (Exception e) {
                    deliverError(cb, e);
                } finally {
                    if (lock != null && lock.isHeld()) {
                        try {
                            lock.release();
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
        });
    }

    private static List<String> ssdpSearch(int timeoutMs) throws IOException {
        List<String> locations = new ArrayList<String>();
        // Two search targets: the service itself, and the renderer
        // device type for TVs that only answer the device ST.
        String[] targets = {AV_TRANSPORT,
                "urn:schemas-upnp-org:device:MediaRenderer:1"};
        MulticastSocket socket = new MulticastSocket();
        try {
            socket.setSoTimeout(400);
            InetAddress group = InetAddress.getByName(SSDP_ADDR);
            for (String target : targets) {
                String request = "M-SEARCH * HTTP/1.1\r\n"
                        + "HOST: " + SSDP_ADDR + ":" + SSDP_PORT + "\r\n"
                        + "MAN: \"ssdp:discover\"\r\n"
                        + "MX: 2\r\n"
                        + "ST: " + target + "\r\n\r\n";
                byte[] bytes = request.getBytes(StandardCharsets.UTF_8);
                // Send twice: UDP on home Wi-Fi drops packets.
                for (int i = 0; i < 2; i++) {
                    socket.send(new DatagramPacket(bytes, bytes.length,
                            group, SSDP_PORT));
                }
            }
            long deadline = System.currentTimeMillis()
                    + Math.max(1000, timeoutMs);
            byte[] buffer = new byte[4096];
            while (System.currentTimeMillis() < deadline) {
                DatagramPacket packet =
                        new DatagramPacket(buffer, buffer.length);
                try {
                    socket.receive(packet);
                } catch (IOException timeout) {
                    continue;
                }
                String reply = new String(packet.getData(), 0,
                        packet.getLength(), StandardCharsets.UTF_8);
                String location = header(reply, "LOCATION");
                if (location != null && !locations.contains(location)) {
                    locations.add(location);
                }
            }
        } finally {
            socket.close();
        }
        return locations;
    }

    private static String header(String reply, String name) {
        for (String line : reply.split("\r\n")) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim()
                    .equalsIgnoreCase(name)) {
                return line.substring(colon + 1).trim();
            }
        }
        return null;
    }

    /** Fetch + parse a device description XML. */
    static Device describe(String location) throws IOException {
        if (!isPrivateHttpUrl(location)) {
            throw new IOException("Refusing non-LAN device description");
        }
        HttpURLConnection conn = (HttpURLConnection)
                new URL(location).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(10000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("User-Agent", "YouGlideTubeLite");
        try {
            int code = conn.getResponseCode();
            if (code >= 300 && code < 400) {
                String next = conn.getHeaderField("Location");
                if (next == null || !isPrivateHttpUrl(
                        new URL(new URL(location), next).toString())) {
                    throw new IOException(
                            "Device description redirects off the LAN");
                }
                return describe(new URL(new URL(location), next).toString());
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            String xml = new String(readAllCapped(conn.getInputStream(),
                    512 * 1024), StandardCharsets.UTF_8);
            Device device = parseDescription(location, xml);
            if (!device.controlUrl.isEmpty()
                    && !isPrivateHttpUrl(device.controlUrl)) {
                device.controlUrl = "";
            }
            if (!device.volumeControlUrl.isEmpty()
                    && !isPrivateHttpUrl(device.volumeControlUrl)) {
                device.volumeControlUrl = "";
            }
            return device;
        } finally {
            conn.disconnect();
        }
    }

    private static byte[] readAllCapped(InputStream in, int cap)
            throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > cap) {
                throw new IOException("Response too large");
            }
        }
        in.close();
        return out.toByteArray();
    }

    /**
     * True only for http URLs on private/loopback addresses or .local
     * names. Public IPs, public hostnames and link-local metadata
     * addresses are refused: SSDP answers are unauthenticated, so a
     * hostile LAN device must not turn discovery into SSRF.
     */
    static boolean isPrivateHttpUrl(String url) {
        try {
            URL parsed = new URL(url);
            if (!"http".equalsIgnoreCase(parsed.getProtocol())) {
                return false;
            }
            String host = parsed.getHost();
            if (host == null || host.isEmpty()) {
                return false;
            }
            String lower = host.toLowerCase(Locale.US);
            if (lower.equals("localhost") || lower.endsWith(".local")) {
                return true;
            }
            int[] octets = parseIpv4(host);
            if (octets != null) {
                return isPrivateIpv4(octets);
            }
            if (host.contains(":")) {
                // IPv6 literal: loopback / unique-local only.
                String h = lower.replace("[", "").replace("]", "");
                return h.equals("::1") || h.startsWith("fc")
                        || h.startsWith("fd") || h.startsWith("fe80:");
            }
            // Plain hostname: resolve and require every address private.
            InetAddress[] addresses = InetAddress.getAllByName(host);
            if (addresses.length == 0) {
                return false;
            }
            for (InetAddress address : addresses) {
                if (!address.isSiteLocalAddress()
                        && !address.isLoopbackAddress()) {
                    return false;
                }
                if (address.isLinkLocalAddress()) {
                    return false;
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private static int[] parseIpv4(String host) {
        String[] parts = host.split("\\.");
        if (parts.length != 4) {
            return null;
        }
        int[] octets = new int[4];
        for (int i = 0; i < 4; i++) {
            try {
                if (parts[i].isEmpty() || parts[i].length() > 3) {
                    return null;
                }
                octets[i] = Integer.parseInt(parts[i]);
                if (octets[i] < 0 || octets[i] > 255) {
                    return null;
                }
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return octets;
    }

    private static boolean isPrivateIpv4(int[] o) {
        if (o[0] == 10 || o[0] == 127) {
            return true;
        }
        if (o[0] == 172 && o[1] >= 16 && o[1] <= 31) {
            return true;
        }
        if (o[0] == 192 && o[1] == 168) {
            return true;
        }
        // 169.254 link-local (cloud metadata) is deliberately excluded.
        return false;
    }

    static Device parseDescription(String location, String xml) {
        Device device = new Device();
        device.location = location;
        device.name = xmlText(xml, "friendlyName");
        device.udn = xmlText(xml, "UDN");
        String base = xmlText(xml, "URLBase");
        if (base.isEmpty()) {
            base = location;
        }
        // Find the AVTransport service block, then its controlURL.
        Matcher services = Pattern.compile(
                "<service>(.*?)</service>",
                Pattern.DOTALL | Pattern.CASE_INSENSITIVE).matcher(xml);
        while (services.find()) {
            String block = services.group(1);
            String lower = block.toLowerCase(Locale.US);
            String control = xmlText(block, "controlURL");
            if (control.isEmpty()) {
                continue;
            }
            if (lower.contains("avtransport")
                    && device.controlUrl.isEmpty()) {
                device.controlUrl = resolve(base, control);
            } else if (lower.contains("renderingcontrol")
                    && device.volumeControlUrl.isEmpty()) {
                device.volumeControlUrl = resolve(base, control);
            }
        }
        if (device.name.isEmpty()) {
            try {
                device.name = new URL(location).getHost();
            } catch (Exception ignored) {
                device.name = "DLNA device";
            }
        }
        return device;
    }

    private static String resolve(String base, String path) {
        try {
            return new URL(new URL(base), path).toString();
        } catch (Exception e) {
            return path;
        }
    }

    private static String xmlText(String xml, String tag) {
        Matcher matcher = Pattern.compile(
                "<" + tag + "(?:\\s[^>]*)?>([^<]*)</" + tag + ">",
                Pattern.CASE_INSENSITIVE).matcher(xml == null ? "" : xml);
        return matcher.find() ? unescape(matcher.group(1).trim()) : "";
    }

    // -------------------------------------------------------------- control

    /**
     * Send a stream to the renderer and start playing. mimeType is
     * e.g. "video/mp4"; title shows on the TV's OSD where supported.
     */
    public static void play(Device device, String streamUrl,
                            String title, String mimeType,
                            Callback<Boolean> cb) {
        play(device, streamUrl, title, mimeType, 0, 0, cb);
    }

    /**
     * As play, with the video duration for the DIDL metadata and a
     * start position: playback begins, then seeks to where the phone
     * was, so casting mid-video does not restart it.
     */
    public static void play(final Device device, final String streamUrl,
                            final String title, final String mimeType,
                            final long durationMs, final long positionMs,
                            final Callback<Boolean> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    if (streamUrl == null
                            || !(streamUrl.startsWith("https://")
                                    || streamUrl.startsWith("http://"))) {
                        throw new IOException("No castable stream URL");
                    }
                    String metadata = didl(streamUrl, title, mimeType,
                            durationMs);
                    soap(device, "SetAVTransportURI",
                            "<InstanceID>0</InstanceID>"
                                    + "<CurrentURI>" + escape(streamUrl)
                                    + "</CurrentURI>"
                                    + "<CurrentURIMetaData>"
                                    + escape(metadata)
                                    + "</CurrentURIMetaData>");
                    soap(device, "Play",
                            "<InstanceID>0</InstanceID><Speed>1</Speed>");
                    CastState state = new CastState();
                    state.device = device;
                    state.title = title == null ? "" : title;
                    state.streamUrl = streamUrl;
                    state.durationMs = durationMs;
                    state.playing = true;
                    currentState = state;
                    if (positionMs > 3000) {
                        Thread.sleep(800);
                        try {
                            soap(device, "Seek",
                                    "<InstanceID>0</InstanceID>"
                                            + "<Unit>REL_TIME</Unit><Target>"
                                            + hms(positionMs)
                                            + "</Target>");
                        } catch (Exception ignored) {
                            // Renderer without seek: plays from start.
                        }
                    }
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /**
     * Best single-file stream for a renderer: MP4 progressive, H.264
     * preferred, highest height up to 1080p (renderers rarely take
     * more over DLNA), else the best progressive there is.
     */
    public static Models.StreamFormat bestProgressive(
            Models.PlayerResult result) {
        Models.StreamFormat best = null;
        for (Models.StreamFormat f : result.progressive) {
            if (f.url == null || f.url.isEmpty()) {
                continue;
            }
            if (best == null || progressiveScore(f)
                    > progressiveScore(best)) {
                best = f;
            }
        }
        return best;
    }

    private static long progressiveScore(Models.StreamFormat f) {
        long score = Math.min(f.height, 1080) * 1000L
                + Math.min(999, f.bitrate / 100000);
        if (f.containerMime != null
                && f.containerMime.contains("mp4")) {
            score += 10000000L;
        }
        if (f.mimeType != null && f.mimeType.contains("avc1")) {
            score += 5000000L;
        }
        if (f.height > 1080) {
            score -= (f.height - 1080) * 10L;
        }
        return score;
    }

    /** Casts the best progressive stream at the phone's position. */
    public static void playProgressive(
            Device device, Models.PlayerResult result, String title,
            long positionMs, Callback<Boolean> cb) {
        Models.StreamFormat format = bestProgressive(result);
        if (format == null) {
            deliverError(cb, new IOException(
                    "This video has no single-file stream to cast."));
            return;
        }
        play(device, format.url, title,
                format.containerMime == null || format.containerMime.isEmpty()
                        ? "video/mp4" : format.containerMime,
                result.durationMs > 0 ? result.durationMs
                        : format.approxDurationMs,
                positionMs, cb);
    }

    public static void pause(final Device device,
                             final Callback<Boolean> cb) {
        if (currentState != null) {
            currentState.playing = false;
        }
        simple(device, "Pause", "<InstanceID>0</InstanceID>", cb);
    }

    public static void resume(final Device device,
                              final Callback<Boolean> cb) {
        if (currentState != null) {
            currentState.playing = true;
        }
        simple(device, "Play",
                "<InstanceID>0</InstanceID><Speed>1</Speed>", cb);
    }

    public static void stop(final Device device,
                            final Callback<Boolean> cb) {
        currentState = null;
        simple(device, "Stop", "<InstanceID>0</InstanceID>", cb);
    }

    /** Renderer volume 0-100 via RenderingControl. */
    public static void setVolume(final Device device, final int volume,
                                 final Callback<Boolean> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    soap(device, RENDERING_CONTROL,
                            device.volumeControlUrl, "SetVolume",
                            "<InstanceID>0</InstanceID>"
                                    + "<Channel>Master</Channel>"
                                    + "<DesiredVolume>"
                                    + Math.max(0, Math.min(100, volume))
                                    + "</DesiredVolume>");
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    public static void getVolume(final Device device,
                                 final Callback<Integer> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String reply = soap(device, RENDERING_CONTROL,
                            device.volumeControlUrl, "GetVolume",
                            "<InstanceID>0</InstanceID>"
                                    + "<Channel>Master</Channel>");
                    String value = xmlText(reply, "CurrentVolume");
                    deliver(cb, value.isEmpty() ? -1
                            : Integer.parseInt(value));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    public static void setMute(final Device device, final boolean mute,
                               final Callback<Boolean> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    soap(device, RENDERING_CONTROL,
                            device.volumeControlUrl, "SetMute",
                            "<InstanceID>0</InstanceID>"
                                    + "<Channel>Master</Channel>"
                                    + "<DesiredMute>" + (mute ? 1 : 0)
                                    + "</DesiredMute>");
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Transport state text: PLAYING / PAUSED_PLAYBACK / STOPPED... */
    public static void transportState(final Device device,
                                      final Callback<String> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String reply = soap(device, "GetTransportInfo",
                            "<InstanceID>0</InstanceID>");
                    String state = xmlText(reply, "CurrentTransportState");
                    if (currentState != null && !state.isEmpty()) {
                        currentState.playing = "PLAYING".equals(state);
                    }
                    deliver(cb, state);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Position and duration together, -1 where unknown. */
    public static void positionInfo(final Device device,
                                    final Callback<PositionInfo> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String reply = soap(device, "GetPositionInfo",
                            "<InstanceID>0</InstanceID>");
                    PositionInfo info = new PositionInfo();
                    info.positionMs = parseHms(xmlText(reply, "RelTime"));
                    info.durationMs =
                            parseHms(xmlText(reply, "TrackDuration"));
                    deliver(cb, info);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Absolute seek (REL_TIME). Renderers without seek fault here. */
    public static void seek(final Device device, final long positionMs,
                            final Callback<Boolean> cb) {
        simple(device, "Seek",
                "<InstanceID>0</InstanceID><Unit>REL_TIME</Unit><Target>"
                        + hms(positionMs) + "</Target>", cb);
    }

    /** Current position in ms, or -1 when the renderer will not say. */
    public static void position(final Device device,
                                final Callback<Long> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String reply = soap(device, "GetPositionInfo",
                            "<InstanceID>0</InstanceID>");
                    deliver(cb, parseHms(xmlText(reply, "RelTime")));
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    /** Everything the remote UI shows, in one round trip set. */
    public static final class Status {
        public String transportState = "";
        public long positionMs = -1;
        public long durationMs = -1;
        public int volume = -1;
        public boolean playing;
    }

    /**
     * Combined status for the cast remote: transport state, position
     * and volume. Each leg is best-effort — a renderer that refuses
     * volume still reports position — and the callback always fires.
     */
    public static void status(final Device device,
                              final Callback<Status> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Status status = new Status();
                try {
                    String reply = soap(device, "GetTransportInfo",
                            "<InstanceID>0</InstanceID>");
                    status.transportState =
                            xmlText(reply, "CurrentTransportState");
                    status.playing = "PLAYING".equals(
                            status.transportState);
                    if (currentState != null
                            && !status.transportState.isEmpty()) {
                        currentState.playing = status.playing;
                    }
                } catch (Exception ignored) {
                }
                try {
                    String reply = soap(device, "GetPositionInfo",
                            "<InstanceID>0</InstanceID>");
                    status.positionMs = parseHms(xmlText(reply, "RelTime"));
                    status.durationMs =
                            parseHms(xmlText(reply, "TrackDuration"));
                    if (status.durationMs <= 0 && currentState != null) {
                        status.durationMs = currentState.durationMs;
                    }
                } catch (Exception ignored) {
                }
                if (device.volumeControlUrl != null
                        && !device.volumeControlUrl.isEmpty()) {
                    try {
                        String reply = soap(device, RENDERING_CONTROL,
                                device.volumeControlUrl, "GetVolume",
                                "<InstanceID>0</InstanceID>"
                                        + "<Channel>Master</Channel>");
                        String value = xmlText(reply, "CurrentVolume");
                        status.volume = value.isEmpty() ? -1
                                : Integer.parseInt(value);
                    } catch (Exception ignored) {
                    }
                }
                deliver(cb, status);
            }
        });
    }

    /** Relative seek for the remote's -10s/+10s keys. */
    public static void seekRelative(final Device device,
                                    final long deltaMs,
                                    final Callback<Boolean> cb) {
        positionInfo(device, new Callback<PositionInfo>() {
            @Override
            public void onResult(PositionInfo info) {
                long target = Math.max(0,
                        (info.positionMs < 0 ? 0 : info.positionMs)
                                + deltaMs);
                if (info.durationMs > 0) {
                    target = Math.min(target, info.durationMs);
                }
                seek(device, target, cb);
            }

            @Override
            public void onError(String message) {
                cb.onError(message);
            }
        });
    }

    /**
     * Chromecast, honestly: the Cast protocol (CASTV2 over TLS with
     * protobuf framing plus a registered receiver app id) has no
     * hand-written equivalent that fits Lite's size ceiling, and the
     * Cast SDK is exactly the heavy library this app refuses. DLNA
     * renderers — most smart TVs — are the supported cast target;
     * a Chromecast-only TV will not appear in discovery. The UI
     * shows this note instead of a dead Chromecast button.
     */
    public static final String CHROMECAST_NOTE =
            "Chromecast is not supported in Lite (it needs Google's "
                    + "Cast SDK, which is too heavy for this app). "
                    + "DLNA TVs on the same Wi-Fi work from here.";

    public static boolean chromecastSupported() {
        return false;
    }

    private static void simple(final Device device, final String action,
                               final String args,
                               final Callback<Boolean> cb) {
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    soap(device, action, args);
                    deliver(cb, Boolean.TRUE);
                } catch (Exception e) {
                    deliverError(cb, e);
                }
            }
        });
    }

    private static String soap(Device device, String action, String args)
            throws IOException {
        return soap(device, AV_TRANSPORT, device.controlUrl, action, args);
    }

    private static String soap(Device device, String service, String url,
                               String action, String args)
            throws IOException {
        if (url == null || url.isEmpty() || !isPrivateHttpUrl(url)) {
            throw new IOException("Renderer control URL is not on the LAN");
        }
        String envelope = "<?xml version=\"1.0\" encoding=\"utf-8\"?>"
                + "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/"
                + "envelope/\" s:encodingStyle=\"http://schemas.xmlsoap.org/"
                + "soap/encoding/\">"
                + "<s:Body><u:" + action + " xmlns:u=\"" + service
                + "\">" + args + "</u:" + action + "></s:Body></s:Envelope>";
        HttpURLConnection conn = (HttpURLConnection)
                new URL(url).openConnection();
        conn.setConnectTimeout(8000);
        conn.setReadTimeout(15000);
        conn.setRequestMethod("POST");
        conn.setDoOutput(true);
        conn.setRequestProperty("Content-Type",
                "text/xml; charset=\"utf-8\"");
        conn.setRequestProperty("SOAPAction",
                "\"" + service + "#" + action + "\"");
        byte[] payload = envelope.getBytes(StandardCharsets.UTF_8);
        conn.setFixedLengthStreamingMode(payload.length);
        OutputStream out = conn.getOutputStream();
        out.write(payload);
        out.close();
        try {
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream()
                    : conn.getInputStream();
            String reply = in == null ? ""
                    : new String(readAll(in), StandardCharsets.UTF_8);
            if (code >= 400) {
                String fault = xmlText(reply, "errorDescription");
                throw new IOException(fault.isEmpty()
                        ? "TV refused " + action + " (HTTP " + code + ")"
                        : fault);
            }
            return reply;
        } finally {
            conn.disconnect();
        }
    }

    /** DIDL-Lite metadata so the TV shows a title, not a bare URL. */
    static String didl(String url, String title, String mimeType) {
        return didl(url, title, mimeType, 0);
    }

    static String didl(String url, String title, String mimeType,
                       long durationMs) {
        String mime = mimeType == null || mimeType.isEmpty()
                ? "video/mp4" : mimeType;
        // DLNA.ORG_OP=01 advertises byte-range seek support, which is
        // what lets the TV scrub; FLAGS marks streaming transfer.
        String protocolInfo = "http-get:*:" + mime
                + ":DLNA.ORG_OP=01;DLNA.ORG_CI=0;"
                + "DLNA.ORG_FLAGS=01700000000000000000000000000000";
        String duration = durationMs > 0
                ? " duration=\"" + hms(durationMs) + ".000\"" : "";
        return "<DIDL-Lite xmlns=\"urn:schemas-upnp-org:metadata-1-0/"
                + "DIDL-Lite/\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\""
                + " xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\">"
                + "<item id=\"0\" parentID=\"-1\" restricted=\"1\">"
                + "<dc:title>" + escape(title == null ? "Video" : title)
                + "</dc:title>"
                + "<upnp:class>object.item.videoItem</upnp:class>"
                + "<res protocolInfo=\"" + escape(protocolInfo) + "\""
                + duration + ">"
                + escape(url) + "</res></item></DIDL-Lite>";
    }

    static String hms(long ms) {
        long total = Math.max(0, ms) / 1000;
        return String.format(Locale.US, "%d:%02d:%02d",
                total / 3600, (total / 60) % 60, total % 60);
    }

    static long parseHms(String value) {
        if (value == null || value.isEmpty()
                || "NOT_IMPLEMENTED".equals(value)) {
            return -1;
        }
        String[] parts = value.split(":");
        try {
            if (parts.length == 3) {
                return (Long.parseLong(parts[0]) * 3600
                        + Long.parseLong(parts[1]) * 60
                        + (long) Double.parseDouble(parts[2])) * 1000;
            }
        } catch (NumberFormatException ignored) {
        }
        return -1;
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;")
                .replace(">", "&gt;").replace("\"", "&quot;")
                .replace("'", "&apos;");
    }

    private static String unescape(String value) {
        return value.replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }

    private static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) {
            out.write(buf, 0, n);
            if (out.size() > 1024 * 1024) {
                break;
            }
        }
        in.close();
        return out.toByteArray();
    }

    private static <T> void deliver(final Callback<T> cb, final T result) {
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onResult(result);
            }
        });
    }

    private static void deliverError(final Callback<?> cb, Exception e) {
        final String message = e.getMessage() == null ? "Cast error"
                : e.getMessage();
        MAIN.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(message);
            }
        });
    }
}
