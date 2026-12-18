package android.content.pm;
public class PackageManager {
    public PackageInfo getPackageInfo(String name, int flags) {
        PackageInfo info = new PackageInfo();
        info.versionName = "0.2.0"; info.versionCode = 3;
        return info;
    }
}
