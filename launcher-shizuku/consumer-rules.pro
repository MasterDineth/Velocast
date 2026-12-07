# Shizuku UserService instantiated via reflection by the Shizuku server process
-keep class com.mastersoft.velocast.launcher.shizuku.ServerUserService {
    public <init>();
    public <init>(android.content.Context);
    *;
}
-keep class com.mastersoft.velocast.launcher.shizuku.IServerUserService { *; }
-keep class com.mastersoft.velocast.launcher.shizuku.IServerUserService$* { *; }

# Shizuku API, Provider, AIDL, and BinderContainer classes
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class rikka.sui.** { *; }
