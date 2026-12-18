package android.app;
public class ActivityManager {
    public static class MemoryInfo { public long availMem; public long totalMem; }
    public void getMemoryInfo(MemoryInfo info) {
        info.availMem = 512L * 1024 * 1024; info.totalMem = 1024L * 1024 * 1024;
    }
}
