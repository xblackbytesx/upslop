# kotlinx.serialization classes (settings, navigation keys, stored files) keep
# their generated serializers through the library's own consumer rules.

# commonmark looks up nothing reflectively; its optional extensions are
# referenced directly. Nothing to keep.

# Release builds log nothing: no message, URL or key can reach logcat.
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
    public static int println(...);
    public static java.lang.String getStackTraceString(java.lang.Throwable);
    # Libraries (OkHttp, Media3) ask first; answering false drops their logging code too.
    public static boolean isLoggable(java.lang.String, int) return false;
}
