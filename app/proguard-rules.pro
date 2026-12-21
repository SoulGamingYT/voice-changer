# VoxMod R8 optimization rules
-repackageclasses 'vx'
-allowaccessmodification

# Keep Room database classes and constructors
-keep class * extends androidx.room.RoomDatabase {
    <init>();
}
-keep @androidx.room.Entity class * {
    <fields>;
    <init>(...);
}

# Keep foreground overlay service
-keep class com.example.live.VoiceOverlayService {
    *;
}

# Strip verbose debug logs in release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
