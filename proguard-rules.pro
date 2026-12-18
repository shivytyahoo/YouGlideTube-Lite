# YouGlideTube Lite keep rules. Media3 consumer rules are appended by build.sh.
# Every manifest-declared component must keep its exact class name, or
# Android cannot instantiate it by the name in the manifest (this bit
# WebLoginActivity in 0.1.0: only Main/Watch were kept, so tapping
# Web sign-in crashed with a missing-activity error).
-keep class io.github.shivytyahoo.youglidetube.lite.*Activity { *; }
-keep class io.github.shivytyahoo.youglidetube.lite.DownloadService { *; }
-keep class io.github.shivytyahoo.youglidetube.lite.PlaybackService { *; }
-keep class io.github.shivytyahoo.youglidetube.lite.LiteApp { *; }
-keepattributes Signature,Exceptions,InnerClasses,EnclosingMethod,*Annotation*
-allowaccessmodification
-dontwarn **
-dontnote **

# NotificationsCheck$Receiver (alarm, exported=false) +
# NotificationsCheck$BootReceiver (BOOT_COMPLETED, exported=true).
-keep class io.github.shivytyahoo.youglidetube.lite.core.NotificationsCheck$* { *; }

-keep class io.github.shivytyahoo.youglidetube.lite.core.AutoService { *; }

-keep class io.github.shivytyahoo.youglidetube.lite.core.SystemExtras$* { *; }

-keep class io.github.shivytyahoo.youglidetube.lite.NowPlayingWidget { *; }

-keep class io.github.shivytyahoo.youglidetube.lite.RecentWidget { *; }

# Diagnostics share provider (added 0.3.5): manifest-declared, so its exact
# class name must survive R8 or Android crashes instantiating it at startup
# before Application.onCreate (0.3.5 startup crash).
-keep class io.github.shivytyahoo.youglidetube.lite.core.DiagnosticsProvider { *; }

# Manifest audit (every declared component, verified against
# AndroidManifest.xml): LiteApp, *Activity (Main, WebLogin, Watch,
# Shorts, Music, Downloads, Library, Settings, LocalMedia, Explore,
# Extras, Playlist, Channel), DownloadService, PlaybackService,
# core.DiagnosticsProvider, core.NotificationsCheck$*,
# core.AutoService, core.SystemExtras$* (InstallResultReceiver,
# ReminderReceiver), NowPlayingWidget, RecentWidget. All kept above
# by exact name; nothing manifest-declared is left to R8 renaming.
