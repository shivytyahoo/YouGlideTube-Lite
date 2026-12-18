import io.github.shivytyahoo.youglidetube.lite.core.Mp4Muxer;

import java.io.File;

/**
 * Runs the real Mp4Muxer on the JVM against the android.media stubs in
 * tests/stubs. Usage: TestMp4Muxer <video.mp4> <audio.m4a> <output.mp4>
 */
public class TestMp4Muxer {
    public static void main(String[] args) throws Exception {
        File video = new File(args[0]);
        File audio = new File(args[1]);
        File output = new File(args[2]);
        boolean ok = Mp4Muxer.mux(video, audio, output);
        System.out.println("mux ok=" + ok + " output=" + output.getPath()
                + " bytes=" + output.length()
                + " progress=" + Mp4Muxer.progressPercent
                + (Mp4Muxer.lastError.length() > 0
                        ? " lastError=" + Mp4Muxer.lastError : ""));
        if (!ok || output.length() == 0) {
            throw new AssertionError("Mp4Muxer.mux failed");
        }
    }
}
