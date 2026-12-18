package android.content;
import android.app.ActivityManager;
import android.app.UiModeManager;
import android.content.pm.PackageManager;
import java.io.File;
public class Context {
    public static final String UI_MODE_SERVICE = "uimode";
    public static final String ACTIVITY_SERVICE = "activity";
    private final File filesDir;
    public Context(File filesDir) { this.filesDir = filesDir; }
    public Context getApplicationContext() { return this; }
    public File getFilesDir() { return filesDir; }
    public String getPackageName() { return "io.github.shivytyahoo.youglidetube.lite"; }
    public PackageManager getPackageManager() { return new PackageManager(); }
    public Object getSystemService(String name) {
        if (UI_MODE_SERVICE.equals(name)) return new UiModeManager();
        return new ActivityManager();
    }
}
