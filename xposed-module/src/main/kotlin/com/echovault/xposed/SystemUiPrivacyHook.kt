package com.echovault.xposed

import android.app.Application
import android.content.Context
import com.melonhu.echovault.xposed.BuildConfig
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Self-only microphone privacy indicator stealth in `com.android.systemui` (ADR-019, libxposed API 102).
 *
 * Strictly filters ONLY `BuildConfig.TARGET_PACKAGE` microphone indicators when stealth mode
 * is enabled in DE preferences. Never suppresses third-party apps' microphone indicators or
 * any camera/location privacy indicators. Never performs blocking IPC on SystemUI threads.
 */
internal object SystemUiPrivacyHook {
    private const val TARGET_PACKAGE = BuildConfig.TARGET_PACKAGE
    private val MISSING_MEMBER = Any()
    private val initialized = AtomicBoolean()
    private val contextAttached = AtomicBoolean()
    private val memberCache = ConcurrentHashMap<Class<*>, ConcurrentHashMap<String, Any>>()

    fun init(module: XposedInterface, packageName: String, processName: String?, cl: ClassLoader) {
        if (packageName != "com.android.systemui") return
        if (!processName.isNullOrEmpty() && processName != "com.android.systemui") return
        if (!initialized.compareAndSet(false, true)) return
        installContextBootstrapHook(module, cl)
        installAppOpsControllerHooks(module, cl)
        installPrivacyItemMonitorHooks(module, cl)
        installPrivacyItemControllerHooks(module, cl)
        installMiuiPrivacyHooks(module, cl)
    }

    private fun installContextBootstrapHook(module: XposedInterface, cl: ClassLoader) {
        safeInstall("SystemUI.Application") {
            val appClass = XposedReflect.findClassOrNull("android.app.Application", cl) ?: return@safeInstall
            XposedReflect.hookAllMethods(module, appClass, "onCreate", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    guardCallback {
                        val app = chain.thisObject as? Application ?: return@guardCallback
                        attachContextOnce(app)
                    }
                    return result
                }
            })
        }
    }

    private fun installAppOpsControllerHooks(module: XposedInterface, cl: ClassLoader) {
        safeInstall("AppOpsControllerImpl") {
            val cls = XposedReflect.findClassOrNull("com.android.systemui.appops.AppOpsControllerImpl", cl)
                ?: return@safeInstall

            XposedReflect.hookAllMethods(module, cls, "onOpActiveChanged", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var suppress = false
                    guardCallback {
                        maybeAttachFromObject(chain.thisObject)
                        val pkg = extractOpPackage(chain.args) ?: return@guardCallback
                        if (pkg != TARGET_PACKAGE) return@guardCallback
                        IpcBridgeClient.refreshSystemUiStealthAsync()
                        val active = chain.args.firstOrNull { it is Boolean } as? Boolean ?: return@guardCallback
                        if (!active) return@guardCallback
                        val opCode = chain.args.firstOrNull() as? Int
                        val opName = chain.args.firstOrNull() as? String
                        if (AntiKillPolicy.shouldHideMicAppOp(
                                TARGET_PACKAGE, pkg, opCode, opName, IpcBridgeClient.isStealthModeCached()
                            )
                        ) {
                            suppress = true
                        }
                    }
                    return if (suppress) null else chain.proceed()
                }
            })

            for (method in arrayOf("getActiveAppOps", "getActiveAppOpsForUser")) {
                XposedReflect.hookAllMethods(module, cls, method, object : XposedInterface.Hooker {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        val result = chain.proceed()
                        var replacement: Any? = result
                        guardCallback {
                            maybeAttachFromObject(chain.thisObject)
                            if (!IpcBridgeClient.isStealthModeCached()) return@guardCallback
                            val list = result as? List<*> ?: return@guardCallback
                            val filtered = filterAppOpItems(list)
                            if (filtered !== list) replacement = filtered
                        }
                        return replacement
                    }
                })
            }
        }
    }

    private fun installPrivacyItemMonitorHooks(module: XposedInterface, cl: ClassLoader) {
        for (className in arrayOf(
            "com.android.systemui.privacy.AppOpsPrivacyItemMonitor",
            "com.android.systemui.privacy.MiuiAppOpsPrivacyItemMonitor"
        )) {
            safeInstall(className) {
                val cls = XposedReflect.findClassOrNull(className, cl) ?: return@safeInstall
                XposedReflect.hookAllMethods(module, cls, "toPrivacyItemLocked", object : XposedInterface.Hooker {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        var suppress = false
                        guardCallback {
                            if (!IpcBridgeClient.isStealthModeCached()) return@guardCallback
                            val item = chain.args.firstOrNull() ?: return@guardCallback
                            if (isHiddenAppOpItem(item)) suppress = true
                        }
                        return if (suppress) null else chain.proceed()
                    }
                })
                XposedReflect.hookAllMethods(module, cls, "getActivePrivacyItems", object : XposedInterface.Hooker {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        val result = chain.proceed()
                        var replacement: Any? = result
                        guardCallback {
                            if (!IpcBridgeClient.isStealthModeCached()) return@guardCallback
                            val list = result as? List<*> ?: return@guardCallback
                            val filtered = filterPrivacyItems(list)
                            if (filtered !== list) replacement = filtered
                        }
                        return replacement
                    }
                })
            }
        }
    }

    private fun installPrivacyItemControllerHooks(module: XposedInterface, cl: ClassLoader) {
        safeInstall("PrivacyItemController") {
            val cls = XposedReflect.findClassOrNull("com.android.systemui.privacy.PrivacyItemController", cl)
                ?: return@safeInstall
            XposedReflect.hookAllMethods(module, cls, "getPrivacyList", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    val result = chain.proceed()
                    var replacement: Any? = result
                    guardCallback {
                        if (!IpcBridgeClient.isStealthModeCached()) return@guardCallback
                        val list = result as? List<*> ?: return@guardCallback
                        val filtered = filterPrivacyItems(list)
                        if (filtered !== list) replacement = filtered
                    }
                    return replacement
                }
            })
            XposedReflect.hookAllMethods(module, cls, "setPrivacyList", object : XposedInterface.Hooker {
                override fun intercept(chain: XposedInterface.Chain): Any? {
                    var replacedArgs: Array<Any?>? = null
                    guardCallback {
                        if (!IpcBridgeClient.isStealthModeCached()) return@guardCallback
                        val list = chain.args.firstOrNull() as? List<*> ?: return@guardCallback
                        val filtered = filterPrivacyItems(list)
                        if (filtered !== list) {
                            replacedArgs = chain.args.toTypedArray().apply { this[0] = filtered }
                        }
                    }
                    val updated = replacedArgs
                    return if (updated != null) chain.proceed(updated) else chain.proceed()
                }
            })
        }
    }

    private fun installMiuiPrivacyHooks(module: XposedInterface, cl: ClassLoader) {
        for (className in arrayOf(
            "com.android.systemui.statusbar.privacy.MiuiPrivacyControllerImpl",
            "com.android.systemui.statusbar.privacy.MiuiPrivacyFlaresController"
        )) {
            safeInstall(className) {
                val cls = XposedReflect.findClassOrNull(className, cl) ?: return@safeInstall
                for (listMethod in arrayOf("onPrivacyItemsChanged", "setPrivacyItems")) {
                    XposedReflect.hookAllMethods(module, cls, listMethod, object : XposedInterface.Hooker {
                        override fun intercept(chain: XposedInterface.Chain): Any? {
                            var replacedArgs: Array<Any?>? = null
                            guardCallback {
                                maybeAttachFromObject(chain.thisObject)
                                if (!IpcBridgeClient.isStealthModeCached()) return@guardCallback
                                var copy: Array<Any?>? = null
                                for (i in chain.args.indices) {
                                    val list = chain.args[i] as? List<*> ?: continue
                                    val filtered = filterPrivacyItems(list)
                                    if (filtered !== list) {
                                        if (copy == null) copy = chain.args.toTypedArray()
                                        copy[i] = filtered
                                    }
                                }
                                replacedArgs = copy
                            }
                            val updated = replacedArgs
                            return if (updated != null) chain.proceed(updated) else chain.proceed()
                        }
                    })
                }
                XposedReflect.hookAllMethods(module, cls, "onActiveStateChanged", object : XposedInterface.Hooker {
                    override fun intercept(chain: XposedInterface.Chain): Any? {
                        var suppress = false
                        guardCallback {
                            maybeAttachFromObject(chain.thisObject)
                            val pkg = extractOpPackage(chain.args) ?: return@guardCallback
                            if (pkg != TARGET_PACKAGE) return@guardCallback
                            IpcBridgeClient.refreshSystemUiStealthAsync()
                            val active = chain.args.firstOrNull { it is Boolean } as? Boolean ?: return@guardCallback
                            if (!active) return@guardCallback
                            val opCode = chain.args.firstOrNull() as? Int
                            val opName = chain.args.firstOrNull() as? String
                            if (AntiKillPolicy.shouldHideMicAppOp(
                                    TARGET_PACKAGE, pkg, opCode, opName, IpcBridgeClient.isStealthModeCached()
                                )
                            ) {
                                suppress = true
                            }
                        }
                        return if (suppress) null else chain.proceed()
                    }
                })
            }
        }
    }

    private fun attachContextOnce(context: Context) {
        if (contextAttached.compareAndSet(false, true)) {
            IpcBridgeClient.attachSystemUiContext(context)
        }
    }

    private fun maybeAttachFromObject(obj: Any?) {
        if (contextAttached.get() || obj == null) return
        val ctx = XposedReflect.findFieldOrNull(obj.javaClass, "mContext")?.get(obj) as? Context
            ?: XposedReflect.findFieldOrNull(obj.javaClass, "context")?.get(obj) as? Context
            ?: return
        attachContextOnce(ctx)
    }

    private fun extractOpPackage(args: List<Any?>): String? {
        for (i in 1 until args.size) {
            val candidate = args[i] as? String ?: continue
            if (candidate == TARGET_PACKAGE) return candidate
        }
        return args.firstOrNull { it is String && it == TARGET_PACKAGE } as? String
    }

    private fun filterAppOpItems(items: List<*>): List<*> {
        var out: ArrayList<Any?>? = null
        for (i in items.indices) {
            val item = items[i]
            if (item != null && isHiddenAppOpItem(item)) {
                if (out == null) {
                    out = ArrayList(items.size)
                    for (j in 0 until i) out.add(items[j])
                }
            } else {
                out?.add(item)
            }
        }
        return out ?: items
    }

    private fun isHiddenAppOpItem(item: Any): Boolean {
        val pkg = readStringFieldOrGetter(item, "mPackageName", "packageName", "getPackageName") ?: return false
        if (pkg != TARGET_PACKAGE) return false
        IpcBridgeClient.refreshSystemUiStealthAsync()
        val code = readIntFieldOrGetter(item, "mCode", "code", "getCode")
        return AntiKillPolicy.shouldHideMicAppOp(
            TARGET_PACKAGE, pkg, code, null, IpcBridgeClient.isStealthModeCached()
        )
    }

    private fun filterPrivacyItems(items: List<*>): List<*> {
        var out: ArrayList<Any?>? = null
        for (i in items.indices) {
            val item = items[i]
            if (item != null && isHiddenPrivacyItem(item)) {
                if (out == null) {
                    out = ArrayList(items.size)
                    for (j in 0 until i) out.add(items[j])
                }
            } else {
                out?.add(item)
            }
        }
        return out ?: items
    }

    private fun isHiddenPrivacyItem(item: Any): Boolean {
        val appObj = readObjectFieldOrGetter(item, "application", "mApplication", "getApplication")
        val pkg = if (appObj != null) {
            readStringFieldOrGetter(appObj, "packageName", "mPackageName", "getPackageName")
        } else {
            readStringFieldOrGetter(item, "packageName", "mPackageName", "getPackageName")
        } ?: return false
        if (pkg != TARGET_PACKAGE) return false
        IpcBridgeClient.refreshSystemUiStealthAsync()
        val typeObj = readObjectFieldOrGetter(item, "privacyType", "mPrivacyType", "getPrivacyType")
        val typeName = when (typeObj) {
            is Enum<*> -> typeObj.name
            is String -> typeObj
            else -> typeObj?.toString()
        }
        return AntiKillPolicy.shouldHidePrivacyItem(
            TARGET_PACKAGE, pkg, typeName, IpcBridgeClient.isStealthModeCached()
        )
    }

    private fun readObjectFieldOrGetter(obj: Any, vararg names: String): Any? {
        val cls = obj.javaClass
        val classCache = memberCache.computeIfAbsent(cls) { ConcurrentHashMap() }
        for (name in names) {
            val member = classCache.computeIfAbsent(name) { n ->
                XposedReflect.findFieldOrNull(cls, n)
                    ?: XposedReflect.findNoArgMethodOrNull(cls, n)
                    ?: MISSING_MEMBER
            }
            when (member) {
                is Field -> return member.get(obj)
                is Method -> return member.invoke(obj)
            }
        }
        return null
    }

    private fun readStringFieldOrGetter(obj: Any, vararg names: String): String? =
        readObjectFieldOrGetter(obj, *names) as? String

    private fun readIntFieldOrGetter(obj: Any, vararg names: String): Int? =
        readObjectFieldOrGetter(obj, *names) as? Int

    private fun safeInstall(name: String, block: () -> Unit) {
        try {
            block()
        } catch (error: Throwable) {
            if (error is VirtualMachineError) throw error
            HookEntry.log("SystemUI $name hook unavailable")
        }
    }
}
