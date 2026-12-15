# Keep modern libxposed API 102 entrypoints, Hooker implementations, and AIDL binder contracts
-keep class com.echovault.xposed.** { *; }
-keep class com.echovault.ipc.** { *; }
-dontwarn io.github.libxposed.api.**
