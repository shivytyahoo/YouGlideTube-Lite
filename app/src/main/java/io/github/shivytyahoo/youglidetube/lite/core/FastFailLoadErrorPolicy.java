package io.github.shivytyahoo.youglidetube.lite.core;

import androidx.media3.common.C;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy;

/**
 * A refused stream URL (403/410) never heals by retrying the same
 * URL: diagnostics showed the loader cycling the same two refused
 * ranges for over a minute while the player error - the only thing
 * that walks the client ladder to fresh URLs - never fired. Fail
 * those at once so the ladder re-extracts immediately. Transient
 * errors keep the default retry behaviour.
 */
public final class FastFailLoadErrorPolicy
        extends DefaultLoadErrorHandlingPolicy {

    @Override
    public long getRetryDelayMsFor(
            LoadErrorHandlingPolicy.LoadErrorInfo loadErrorInfo) {
        Throwable error = loadErrorInfo.exception;
        while (error != null) {
            if (error instanceof HttpDataSource
                    .InvalidResponseCodeException) {
                int code = ((HttpDataSource
                        .InvalidResponseCodeException) error)
                        .responseCode;
                if (code == 403 || code == 410) {
                    return C.TIME_UNSET;
                }
            }
            error = error.getCause();
        }
        return super.getRetryDelayMsFor(loadErrorInfo);
    }
}
