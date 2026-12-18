package io.github.shivytyahoo.youglidetube.lite.core;

import android.os.Handler;
import android.os.Looper;

import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.upstream.BandwidthMeter;
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;

/**
 * Bandwidth meter that never reports more than the link has
 * sustained (main-app method, hand-written).
 *
 * The raw delegate estimate is burst-inflated: the first chunk of
 * a segment fetch arrives in a burst, so one sample can claim
 * 100-270 Mbps on a link that sustains a tenth of that. Auto
 * then climbs to a rung the link cannot hold and stalls its way
 * back down — the stutter the user reported on 0.4.7, whose
 * diagnostics showed estimates of 56-271 Mbps.
 *
 * Fix: cap the reported estimate at 1.5x the median throughput
 * of the last few completed transfers (one burst sample cannot
 * move a median), with a hard ceiling no Auto rung needs. Tiny
 * or instant transfers (cached headers, thumbnails) are ignored
 * as samples — they measure cache speed, not the link.
 */
public final class CappedBandwidthMeter implements BandwidthMeter {

    private static final int WINDOW_SAMPLES = 5;
    private static final long MIN_SAMPLE_BYTES = 128 * 1024L;
    private static final long MIN_SAMPLE_MS = 30L;
    private static final long FLOOR_BPS = 500_000L;
    private static final long CEILING_BPS = 60_000_000L;

    private final DefaultBandwidthMeter delegate;
    private final int minSamples;
    private final ArrayDeque<Long> samples = new ArrayDeque<Long>();

    public CappedBandwidthMeter(DefaultBandwidthMeter delegate,
                                boolean television) {
        this.delegate = delegate;
        // TV top-rung climbs need more evidence than phone climbs.
        this.minSamples = television ? 5 : 3;
        delegate.addEventListener(new Handler(Looper.getMainLooper()),
                new BandwidthMeter.EventListener() {
                    @Override
                    public void onBandwidthSample(int elapsedMs,
                                                  long bytesTransferred,
                                                  long bitrateEstimate) {
                        recordSample(bytesTransferred, elapsedMs);
                    }
                });
    }

    private synchronized void recordSample(long bytes, long elapsedMs) {
        if (bytes < MIN_SAMPLE_BYTES || elapsedMs < MIN_SAMPLE_MS) {
            return;
        }
        long bps = bytes * 8L * 1000L / elapsedMs;
        samples.addLast(bps);
        while (samples.size() > WINDOW_SAMPLES) {
            samples.removeFirst();
        }
    }

    /** Median sustained throughput, or 0 until enough samples. */
    public synchronized long sustainedBps() {
        if (samples.size() < minSamples) {
            return 0L;
        }
        ArrayList<Long> sorted = new ArrayList<Long>(samples);
        Collections.sort(sorted);
        return sorted.get(sorted.size() / 2);
    }

    /** Raw delegate estimate, for diagnostics only. */
    public long rawEstimateBps() {
        return delegate.getBitrateEstimate();
    }

    @Override
    public long getBitrateEstimate() {
        long raw = delegate.getBitrateEstimate();
        long sustained = sustainedBps();
        long estimate = raw;
        if (sustained > 0) {
            long cap = Math.max(FLOOR_BPS, sustained * 3L / 2L);
            estimate = Math.min(raw, cap);
        }
        return Math.min(estimate, CEILING_BPS);
    }

    @Override
    public long getTimeToFirstByteEstimateUs() {
        return delegate.getTimeToFirstByteEstimateUs();
    }

    @Override
    public TransferListener getTransferListener() {
        return delegate.getTransferListener();
    }

    @Override
    public void addEventListener(Handler handler,
                                 BandwidthMeter.EventListener listener) {
        delegate.addEventListener(handler, listener);
    }

    @Override
    public void removeEventListener(BandwidthMeter.EventListener listener) {
        delegate.removeEventListener(listener);
    }
}
