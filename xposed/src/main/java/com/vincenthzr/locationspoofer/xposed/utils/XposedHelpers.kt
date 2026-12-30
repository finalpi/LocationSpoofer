@file:Suppress(
    "UNUSED_PARAMETER",
    "UNUSED_VARIABLE",
    "UNNECESSARY_NOT_NULL_ASSERTION",
    "DEPRECATION",
    "NAME_SHADOWING",
    "FunctionName",
    "PrivatePropertyName",
    "SpellCheckingInspection",
    "RedundantUnitReturnType",
    "RemoveRedundantQualifierName",
    "OPT_IN_USAGE",
    "unused",
    "UnusedImport"
)

package com.vincenthzr.locationspoofer.xposed.utils

import com.vincenthzr.locationspoofer.xposed.LocationHooker
import com.vincenthzr.locationspoofer.xposed.utils.*
import com.vincenthzr.locationspoofer.xposed.hooks.*
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.lang.reflect.*
import kotlin.math.*
import io.github.libxposed.api.*

/**
 * Xposed 反射辅助工具类 (Xposed Helpers)
 * 
 * 上下文:
 * LSPosed 等 Xposed 框架提供了底层的 Hook 能力，但在实际开发中，直接操作 Java 反射 (Reflection) 
 * 查找类、方法、修改私有字段的过程极其繁琐，且容易抛出异常。
 * 
 * 作用:
 * 提供一层封装，简化对类、方法、字段的查找和修改操作。
 * 关键部分解释:
 * 1. findAndHookMethod / hookAllMethods: 最核心的 Hook 方法，通过它我们可以拦截目标 App 甚至 Android 系统的任意函数调用。
 * 2. getObjectField / setObjectField: 绕过 Java 的 private 权限控制，强行读取或修改任意对象的私有变量。
 *    这在清除系统原生的 `mIsFromMockProvider` 标志位时起到了决定性作用。
 */


object XposedHelpers {
    lateinit var module: XposedModule

    fun isModuleInitialized(): Boolean = ::module.isInitialized

    private val fieldCache = ConcurrentHashMap<String, Field?>()
    private val methodCache = ConcurrentHashMap<String, Method?>()

    fun findClass(className: String, classLoader: ClassLoader?): Class<*> {
        return Class.forName(className, false, classLoader ?: ClassLoader.getSystemClassLoader())
    }

    fun findClassIfExists(className: String, classLoader: ClassLoader?): Class<*>? {
        return try {
            findClass(className, classLoader)
        } catch (e: Throwable) {
            null
        }
    }

    private fun findFieldInternal(clazz: Class<*>, fieldName: String): Field? {
        val key = "${clazz.name}#$fieldName"
        if (fieldCache.containsKey(key)) {
            return fieldCache[key]
        }
        var c: Class<*>? = clazz
        while (c != null) {
            try {
                val f = c.getDeclaredField(fieldName)
                f.isAccessible = true
                fieldCache[key] = f
                return f
            } catch (e: NoSuchFieldException) {
                c = c.superclass
            }
        }
        fieldCache[key] = null
        return null
    }

    fun getObjectField(obj: Any, fieldName: String): Any? {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        return field.get(obj)
    }

    fun getIntField(obj: Any, fieldName: String): Int {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        return field.getInt(obj)
    }

    fun getStaticObjectField(clazz: Class<*>, fieldName: String): Any? {
        val field = findFieldInternal(clazz, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        return field.get(null)
    }

    fun setObjectField(obj: Any, fieldName: String, value: Any?) {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        field.set(obj, value)
    }

    fun setIntField(obj: Any, fieldName: String, value: Int) {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        field.setInt(obj, value)
    }

    fun setDoubleField(obj: Any, fieldName: String, value: Double) {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        field.setDouble(obj, value)
    }

    fun setBooleanField(obj: Any, fieldName: String, value: Boolean) {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        field.setBoolean(obj, value)
    }

    fun setLongField(obj: Any, fieldName: String, value: Long) {
        val field = findFieldInternal(obj.javaClass, fieldName)
            ?: throw NoSuchFieldException(fieldName)
        field.setLong(obj, value)
    }

    private fun argTypesKey(args: Array<out Any?>): String {
        if (args.isEmpty()) return ""
        return args.joinToString(",") { it?.javaClass?.name ?: "null" }
    }

    private fun primitiveToWrapper(clazz: Class<*>): Class<*> = when (clazz) {
        Boolean::class.javaPrimitiveType -> java.lang.Boolean::class.java
        Byte::class.javaPrimitiveType -> java.lang.Byte::class.java
        Char::class.javaPrimitiveType -> java.lang.Character::class.java
        Short::class.javaPrimitiveType -> java.lang.Short::class.java
        Int::class.javaPrimitiveType -> java.lang.Integer::class.java
        Long::class.javaPrimitiveType -> java.lang.Long::class.java
        Float::class.javaPrimitiveType -> java.lang.Float::class.java
        Double::class.javaPrimitiveType -> java.lang.Double::class.java
        else -> clazz
    }

    private fun matchScore(paramTypes: Array<Class<*>>, args: Array<out Any?>): Int {
        if (paramTypes.size != args.size) return -1
        var score = 0
        for (i in paramTypes.indices) {
            val paramType = paramTypes[i]
            val arg = args[i]
            if (arg == null) {
                if (paramType.isPrimitive) return -1
                score += 1
            } else {
                val argClass = arg.javaClass
                val expected = if (paramType.isPrimitive) primitiveToWrapper(paramType) else paramType
                score += when {
                    expected == argClass -> 3
                    expected.isAssignableFrom(argClass) -> 2
                    else -> return -1
                }
            }
        }
        return score
    }

    private fun findBestMethod(
        startClass: Class<*>,
        methodName: String,
        args: Array<out Any?>,
        requireStatic: Boolean
    ): Method? {
        var best: Method? = null
        var bestScore = -1
        var fallbackByCount: Method? = null
        var clazz: Class<*>? = startClass
        while (clazz != null) {
            for (m in clazz.declaredMethods) {
                if (m.name != methodName || m.parameterCount != args.size) continue
                if (requireStatic && !Modifier.isStatic(m.modifiers)) continue
                if (fallbackByCount == null) fallbackByCount = m
                val score = matchScore(m.parameterTypes, args)
                if (score > bestScore) {
                    bestScore = score
                    best = m
                }
            }
            clazz = clazz.superclass
        }
        return best ?: fallbackByCount
    }

    fun callMethod(obj: Any, methodName: String, vararg args: Any?): Any? {
        val key = "${obj.javaClass.name}#$methodName#${args.size}#${argTypesKey(args)}"
        val cachedMethod = methodCache[key]
        if (cachedMethod != null) {
            return cachedMethod.invoke(obj, *args)
        }
        val best = findBestMethod(obj.javaClass, methodName, args, requireStatic = false)
            ?: throw NoSuchMethodException(methodName)
        best.isAccessible = true
        methodCache[key] = best
        return best.invoke(obj, *args)
    }

    fun callStaticMethod(clazz: Class<*>, methodName: String, vararg args: Any?): Any? {
        val key = "${clazz.name}#$methodName#${args.size}#static#${argTypesKey(args)}"
        val cachedMethod = methodCache[key]
        if (cachedMethod != null) {
            return cachedMethod.invoke(null, *args)
        }
        val best = findBestMethod(clazz, methodName, args, requireStatic = true)
            ?: throw NoSuchMethodException(methodName)
        best.isAccessible = true
        methodCache[key] = best
        return best.invoke(null, *args)
    }

    fun findMethodExact(
        clazz: Class<*>,
        methodName: String,
        vararg parameterTypes: Class<*>
    ): Method {
        var c: Class<*>? = clazz
        while (c != null) {
            try {
                val m = c.getDeclaredMethod(methodName, *parameterTypes)
                m.isAccessible = true
                return m
            } catch (e: NoSuchMethodException) {
                c = c.superclass
            }
        }
        throw NoSuchMethodException(methodName)
    }

    fun newInstance(clazz: Class<*>, vararg args: Any?): Any {
        var best: Constructor<*>? = null
        var bestScore = -1
        var fallbackByCount: Constructor<*>? = null
        for (c in clazz.declaredConstructors) {
            if (c.parameterCount != args.size) continue
            if (fallbackByCount == null) fallbackByCount = c
            val score = matchScore(c.parameterTypes, args)
            if (score > bestScore) {
                bestScore = score
                best = c
            }
        }
        val ctor = best ?: fallbackByCount
            ?: throw NoSuchMethodException("Constructor for " + clazz.name + " not found")
        ctor.isAccessible = true
        return ctor.newInstance(*args)
    }


    /**
     * 现代 Kotlin DSL 语法的 Hook 封装
     */
    inline fun hookMethod(
        className: String,
        classLoader: ClassLoader?,
        methodName: String,
        vararg paramTypes: Any,
        crossinline interceptor: (io.github.libxposed.api.XposedInterface.Chain, Executable) -> Any?
    ) {
        try {
            val clazz = findClass(className, classLoader)
            val paramTypesClass = paramTypes.map {
                when (it) {
                    is Class<*> -> it
                    is String -> findClass(it, clazz.classLoader)
                    else -> throw IllegalArgumentException("Invalid argument type")
                }
            }.toTypedArray()

            val method = findMethodExact(clazz, methodName, *paramTypesClass)
            module.hook(method).intercept(object : io.github.libxposed.api.XposedInterface.Hooker {
                override fun intercept(chain: io.github.libxposed.api.XposedInterface.Chain): Any? {
                    return interceptor(chain, method)
                }
            })
        } catch (e: Throwable) {
            // 忽略
        }
    }

    /**
     * 现代 Kotlin DSL 语法的 hookAllMethods 封装
     */
    inline fun hookAllMethods(
        clazz: Class<*>,
        methodName: String,
        crossinline interceptor: (io.github.libxposed.api.XposedInterface.Chain, Executable) -> Any?
    ): List<io.github.libxposed.api.XposedInterface.HookHandle> {
        val handles = mutableListOf<io.github.libxposed.api.XposedInterface.HookHandle>()
        var hooked = 0
        for (method in clazz.declaredMethods) {
            if (method.name == methodName && !Modifier.isAbstract(method.modifiers)) {
                try {
                    val handle = module.hook(method)
                        .intercept(object : io.github.libxposed.api.XposedInterface.Hooker {
                            override fun intercept(chain: io.github.libxposed.api.XposedInterface.Chain): Any? {
                                return interceptor(chain, method)
                            }
                        })
                    handles.add(handle)
                    hooked++
                } catch (e: Throwable) {
                    com.vincenthzr.locationspoofer.xposed.diagnostics.HookStatus.error("${clazz.name}#$methodName", e)
                }
            }
        }
        // 记进 Hook 状态报告：0 表示这个系统版本上该类没有这个方法（方法被改名或挪走了）
        com.vincenthzr.locationspoofer.xposed.diagnostics.HookStatus.methodHooked(clazz.name, methodName, hooked)
        return handles
    }

    inline fun hookAllConstructors(
        clazz: Class<*>,
        crossinline interceptor: (io.github.libxposed.api.XposedInterface.Chain, Executable) -> Any?
    ) {
        for (constructor in clazz.declaredConstructors) {
            try {
                module.hook(constructor)
                    .intercept(object : io.github.libxposed.api.XposedInterface.Hooker {
                        override fun intercept(chain: io.github.libxposed.api.XposedInterface.Chain): Any? {
                            return interceptor(chain, constructor)
                        }
                    })
            } catch (e: Throwable) {
                // 忽略
            }
        }
    }
}

object XposedBridge {
    private val openCellLogLastTimes = ConcurrentHashMap<String, Long>()

    fun log(msg: String) {
        try {
            android.util.Log.i("LocationSpoofer", msg)
        } catch (_: Throwable) {}
        try {
            if (XposedHelpers.isModuleInitialized()) {
                XposedHelpers.module.log(android.util.Log.INFO, "LocationSpoofer", msg)
            }
        } catch (_: Throwable) {}
    }
    fun logOpenCellId(msg: String) {
        log(msg)
    }
    fun logOpenCellId(msg: String, t: Throwable) {
        try {
            android.util.Log.e("LocationSpoofer", msg, t)
        } catch (_: Throwable) {}
    }
    fun logOpenCellIdEvery(key: String, msg: String, intervalMs: Long = 5_000L) {
        val now = System.currentTimeMillis()
        val last = openCellLogLastTimes[key] ?: 0L
        if (now - last > intervalMs) {
            openCellLogLastTimes[key] = now
            try {
                android.util.Log.i("LocationSpoofer", "[$key] $msg")
            } catch (_: Throwable) {}
        }
    }
    fun log(t: Throwable) {
        try {
            android.util.Log.e("LocationSpoofer", "Exception", t)
        } catch (_: Throwable) {}
        try {
            if (XposedHelpers.isModuleInitialized()) {
                XposedHelpers.module.log(android.util.Log.ERROR, "LocationSpoofer", t.message ?: "Exception", t)
            }
        } catch (_: Throwable) {}
    }
}

