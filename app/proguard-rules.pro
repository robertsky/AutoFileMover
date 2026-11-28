# Keep default ProGuard rules for personal sideloaded app
# Strip verbose/debug/info Android Log calls from libraries in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
