# Headless app_process entry points (launched via velocast-server.jar or :app-host APK classpath)
-keep class com.mastersoft.velocast.server.Main {
    public static void main(java.lang.String[]);
}
-keep class com.mastersoft.velocast.server.CapabilityProbeMain {
    public static void main(java.lang.String[]);
}
-keep class com.mastersoft.velocast.server.CleanUp {
    public static void main(java.lang.String[]);
}

# Reflection-invoked hidden-API shim methods on VeloCast classes
-keep class com.mastersoft.velocast.server.platform.FakeContext {
    public <init>(...);
    public int getUserId();
}
-keep interface com.mastersoft.velocast.server.platform.PlatformContext { *; }

# Preserve platform shim class names and reflection helper entry points
-keepnames class com.mastersoft.velocast.server.platform.**
-keep class com.mastersoft.velocast.server.platform.WifiLowLatencyShim { *; }
-keep class com.mastersoft.velocast.server.platform.ShellAudioCaptureFactory { *; }
-keepclassmembers class com.mastersoft.velocast.server.platform.VirtualDisplayBridge {
    public static void bypassHiddenApis(...);
}

# Binder callback shims
-keepclassmembers class * extends android.os.Binder {
    protected boolean onTransact(int, android.os.Parcel, android.os.Parcel, int);
}

-keepattributes InnerClasses,EnclosingMethod,Signature,SourceFile,LineNumberTable

# Framework hidden classes accessed dynamically via Class.forName / HiddenApiBypass
-dontwarn com.android.internal.os.ClassLoaderFactory
-dontwarn com.android.server.display.DisplayControl
-dontwarn android.hardware.display.DisplayManagerGlobal
-dontwarn android.hardware.display.VirtualDisplayConfig
-dontwarn android.hardware.display.VirtualDisplayConfig$Builder
-dontwarn android.view.SurfaceControl
-dontwarn android.view.IWindowManager
-dontwarn android.view.IWindowManager$Stub
-dontwarn android.view.IRotationWatcher
-dontwarn android.content.IClipboard
-dontwarn android.content.IClipboard$Stub
-dontwarn android.content.IOnPrimaryClipChangedListener
-dontwarn android.os.ServiceManager
-dontwarn android.os.IPowerManager
-dontwarn android.os.IPowerManager$Stub
-dontwarn android.net.wifi.IWifiManager
-dontwarn android.net.wifi.IWifiManager$Stub
-dontwarn android.hardware.input.InputManagerGlobal
-dontwarn com.android.internal.statusbar.IStatusBarService
-dontwarn com.android.internal.statusbar.IStatusBarService$Stub
-dontwarn dalvik.system.VMRuntime
-dontwarn androidx.annotation.**
