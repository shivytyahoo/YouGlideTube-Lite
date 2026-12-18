import android.content.Context;
import io.github.shivytyahoo.youglidetube.lite.core.Diagnostics;
import java.io.File;
public class Main {
    public static void main(String[] args) throws Exception {
        File dir = new File(args[0]); dir.mkdirs();
        Context ctx = new Context(dir);
        Diagnostics.install(ctx);
        String empty = Diagnostics.report(ctx);
        assertContains(empty, "App: 0.2.0 (3)");
        assertContains(empty, "No crash recorded.");
        assertContains(empty, "No sign-in steps recorded.");
        assertContains(empty, "RAM: 512 MB free of 1024 MB");
        Diagnostics.log("App started");
        Diagnostics.log("TV code issued, polling every 5s");
        Diagnostics.log("Playback fallback (client 0): HTTP 403");
        Diagnostics.log("Download failed: network lost");
        String report = Diagnostics.report(ctx);
        assertContains(report, "TV code issued");
        assertContains(report, "Playback fallback");
        assertContains(report, "Download failed");
        assertContains(report, "--- Sign-in steps ---");
        // Crash handler writes through the same file the reader reads.
        Thread t = new Thread(new Runnable() {
            public void run() { throw new RuntimeException("boom-test"); }
        });
        t.start(); t.join();
        Thread.sleep(200);
        String after = Diagnostics.report(ctx);
        assertContains(after, "CRASH on thread");
        assertContains(after, "boom-test");
        Diagnostics.clear();
        assertContains(Diagnostics.report(ctx), "No crash recorded.");
        System.out.println("ALL DIAGNOSTICS HARNESS CHECKS PASSED");
    }
    static void assertContains(String text, String needle) {
        if (!text.contains(needle)) {
            throw new AssertionError("missing: " + needle + "\n---\n" + text);
        }
    }
}
