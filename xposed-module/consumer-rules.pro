# Keep Xposed entrypoints, XC_MethodHook callbacks (superclass is compileOnly), and AIDL binder contracts
-keep class com.echovault.xposed.** { *; }
-keep class com.echovault.ipc.** { *; }
