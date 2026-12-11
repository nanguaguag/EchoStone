# Preserve JNI entrypoints invoked from native-audio-engine
-keepclasseswithmembers class com.melonhu.echovault.audio.nativeengine.NativeAudioEngine {
    native <methods>;
}
-keep class com.melonhu.echovault.audio.nativeengine.NativeCompletedSegment {
    <init>(java.lang.String, java.lang.String, long, long, long, int, int, int);
}
-keep class com.melonhu.echovault.ipc.** { *; }
