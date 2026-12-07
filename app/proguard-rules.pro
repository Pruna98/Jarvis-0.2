
# JarvisAgent ProGuard rules

# Room entities and generated database implementations
-keep class androidx.room.** { *; }
-keep @androidx.room.Entity class * { *; }

# Keep model fields used by JSON serialization/parsing.
-keepclassmembers class * {
    @com.google.gson.annotations.SerializedName <fields>;
}
