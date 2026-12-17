package com.echovault.xposed

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.lang.reflect.Modifier

/**
 * Pure JDK reflection + libxposed API 102 hooking helpers.
 * Zero legacy XposedBridge/XposedHelpers dependencies; strictly kotlin-stdlib + annotations.
 */
internal object XposedReflect {
    fun findClassOrNull(name: String, classLoader: ClassLoader?): Class<*>? = try {
        Class.forName(name, false, classLoader)
    } catch (error: Throwable) {
        if (error is VirtualMachineError) throw error
        null
    }

    fun findFieldOrNull(cls: Class<*>, name: String): Field? {
        var current: Class<*>? = cls
        while (current != null && current != Any::class.java) {
            try {
                return current.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
                current = current.superclass
            } catch (error: Throwable) {
                if (error is VirtualMachineError) throw error
                return null
            }
        }
        return null
    }

    fun findNoArgMethodOrNull(cls: Class<*>, name: String): Method? {
        var current: Class<*>? = cls
        while (current != null && current != Any::class.java) {
            try {
                return current.getDeclaredMethod(name).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
                current = current.superclass
            } catch (error: Throwable) {
                if (error is VirtualMachineError) throw error
                return null
            }
        }
        return null
    }

    fun callNoArgMethodOrNull(target: Any, name: String): Any? = try {
        findNoArgMethodOrNull(target.javaClass, name)?.invoke(target)
    } catch (error: Throwable) {
        if (error is VirtualMachineError) throw error
        val cause = error.cause
        if (cause is VirtualMachineError) throw cause
        null
    }

    fun hookAllMethods(
        module: XposedInterface,
        cls: Class<*>,
        methodName: String,
        hooker: XposedInterface.Hooker
    ): Int {
        var count = 0
        for (method in cls.declaredMethods) {
            if (method.name != methodName) continue
            if (Modifier.isAbstract(method.modifiers)) continue
            try {
                module.hook(method)
                    .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                    .intercept(hooker)
                count++
            } catch (error: Throwable) {
                if (error is VirtualMachineError) throw error
            }
        }
        return count
    }

    fun hookMethod(
        module: XposedInterface,
        cls: Class<*>,
        methodName: String,
        vararg parameterTypes: Class<*>,
        hooker: XposedInterface.Hooker
    ): Boolean {
        return try {
            val method = cls.getDeclaredMethod(methodName, *parameterTypes)
            if (Modifier.isAbstract(method.modifiers)) return false
            module.hook(method)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
            true
        } catch (error: Throwable) {
            if (error is VirtualMachineError) throw error
            false
        }
    }
}
