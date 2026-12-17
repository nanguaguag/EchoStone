# Preserve JNI entrypoints invoked from native-audio-engine
-keepclasseswithmembers class com.melonhu.echovault.audio.nativeengine.NativeAudioEngine {
    native <methods>;
}
-keep class com.melonhu.echovault.audio.nativeengine.NativeCompletedSegment {
    <init>(java.lang.String, java.lang.String, long, long, long, int, int, int);
}
-keep class com.melonhu.echovault.ipc.** { *; }
# LSPosed API 102 supplies the compile-only libxposed API in hooked processes.
-dontwarn io.github.libxposed.api.**
-keep class io.github.libxposed.service.** { *; }
-keep class com.k2fsa.sherpa.onnx.** { *; }
# Keep the recovery API available in shrunk builds before the settings UI is connected.
-keep class com.melonhu.echovault.crypto.ColdKeyCustody { *; }
-keep class com.melonhu.echovault.crypto.ColdArchiveFormat { *; }
-keep class com.melonhu.echovault.storage.ColdArchiveStager { *; }
-keep class com.melonhu.echovault.crypto.EvidenceAnchorManager { *; }
-keep class com.melonhu.echovault.core.ai.SearchNative { *; }
-keep class com.melonhu.echovault.core.ai.LocalLlmEngine { *; }
-keep class com.melonhu.echovault.core.ai.LocalLlmEngine$StreamListener { *; }
