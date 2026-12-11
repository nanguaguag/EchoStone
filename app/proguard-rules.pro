# Preserve JNI entrypoints invoked from native-audio-engine
-keepclasseswithmembers class com.melonhu.echovault.audio.nativeengine.NativeAudioEngine {
    native <methods>;
}
-keep class com.melonhu.echovault.ipc.** { *; }
