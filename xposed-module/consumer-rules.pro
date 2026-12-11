# Keep Xposed entry point and AIDL binder contracts unobfuscated
-keep class com.echovault.xposed.HookEntry { *; }
-keep class com.echovault.ipc.** { *; }
