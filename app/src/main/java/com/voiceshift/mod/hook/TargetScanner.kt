package com.voiceshift.mod.hook

import android.content.Context
import android.media.AudioRecord
import android.os.Build
import android.util.Log
import dalvik.system.BaseDexClassLoader
import dalvik.system.DexFile
import java.nio.ByteBuffer

data class DiscoveredTarget(
    val className: String,
    val methodName: String,
    val versionCode: Long,
    val fromCache: Boolean
)

/**
 * Runtime scanner that locates the class holding both an AudioRecord field and a
 * ByteBuffer field without hardcoding any obfuscated class or method names.
 * Results are cached per Discord versionCode.
 */
object TargetScanner {
    private const val TAG = "VoiceShift"
    private const val CACHE_PREFS = "voiceshift_hook_cache"
    private const val KEY_VERSION = "version_code"
    private const val KEY_CLASS = "target_class"
    private const val KEY_METHOD = "target_method"

    private val SKIP_PREFIXES = arrayOf(
        "java.",
        "javax.",
        "kotlin.",
        "kotlinx.",
        "android.",
        "androidx.",
        "sun.",
        "dalvik.",
        "com.voiceshift.",
        "de.robv.android."
    )

    fun getVersionCode(context: Context): Long {
        return try {
            val pi = context.packageManager.getPackageInfo(context.packageName, 0)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pi.longVersionCode
            } else {
                @Suppress("DEPRECATION")
                pi.versionCode.toLong()
            }
        } catch (_: Throwable) {
            -1L
        }
    }

    fun loadCached(context: Context, versionCode: Long): DiscoveredTarget? {
        return try {
            val prefs = context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
            if (prefs.getLong(KEY_VERSION, -2L) != versionCode) return null
            val cls = prefs.getString(KEY_CLASS, null) ?: return null
            val method = prefs.getString(KEY_METHOD, "read") ?: "read"
            DiscoveredTarget(cls, method, versionCode, fromCache = true)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveCache(context: Context, versionCode: Long, className: String, methodName: String) {
        try {
            context.getSharedPreferences(CACHE_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putLong(KEY_VERSION, versionCode)
                .putString(KEY_CLASS, className)
                .putString(KEY_METHOD, methodName)
                .apply()
        } catch (_: Throwable) {
            // Non-fatal
        }
    }

    fun scan(classLoader: ClassLoader, context: Context, versionCode: Long): DiscoveredTarget? {
        loadCached(context, versionCode)?.let {
            Log.i(TAG, "Loaded cached target for v$versionCode: ${it.className}#${it.methodName}")
            return it
        }

        val startMs = System.currentTimeMillis()
        val candidates = ArrayList<String>()
        var preferred: DiscoveredTarget? = null
        var firstMatch: DiscoveredTarget? = null

        try {
            val dexFiles = extractDexFiles(classLoader)
            for (dex in dexFiles) {
                val entries = try {
                    dex.entries()
                } catch (_: Throwable) {
                    continue
                }
                while (entries.hasMoreElements()) {
                    val name = entries.nextElement() ?: continue
                    if (shouldSkip(name)) continue
                    if (!mightBeAudioClass(name)) {
                        candidates.add(name)
                        continue
                    }
                    val match = inspectClass(classLoader, name, versionCode)
                    if (match != null) {
                        preferred = match
                        break
                    }
                }
                if (preferred != null) break
            }

            if (preferred == null) {
                for (name in candidates) {
                    inspectClass(classLoader, name, versionCode)?.let { match ->
                        if (firstMatch == null) {
                            firstMatch = match
                        }
                        if (name.contains("webrtc", ignoreCase = true) ||
                            name.contains("audio", ignoreCase = true)
                        ) {
                            preferred = match
                            return@let
                        }
                    }
                    if (preferred != null) break
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Target scan failed safely: ${t.message}")
        }

        val result = preferred ?: firstMatch
        val elapsed = System.currentTimeMillis() - startMs
        if (result != null) {
            saveCache(context, versionCode, result.className, result.methodName)
            Log.i(
                TAG,
                "Discovered target in ${elapsed}ms: ${result.className}#${result.methodName} (v$versionCode)"
            )
        } else {
            Log.w(
                TAG,
                "No AudioRecord+ByteBuffer class matched after ${elapsed}ms; relying on direct AudioRecord.read hook"
            )
        }
        return result
    }

    private fun shouldSkip(className: String): Boolean {
        for (prefix in SKIP_PREFIXES) {
            if (className.startsWith(prefix)) return true
        }
        return false
    }

    private fun mightBeAudioClass(className: String): Boolean {
        return className.contains("WebRtcAudioRecord", ignoreCase = true) ||
            className.contains("AudioRecord", ignoreCase = true)
    }

    private fun inspectClass(
        classLoader: ClassLoader,
        className: String,
        versionCode: Long
    ): DiscoveredTarget? {
        return try {
            val clazz = Class.forName(className, false, classLoader)
            var hasAudioRecord = false
            var hasByteBuffer = false

            for (field in clazz.declaredFields) {
                val type = field.type
                if (AudioRecord::class.java.isAssignableFrom(type)) {
                    hasAudioRecord = true
                } else if (ByteBuffer::class.java.isAssignableFrom(type)) {
                    hasByteBuffer = true
                }
                if (hasAudioRecord && hasByteBuffer) break
            }

            if (!hasAudioRecord || !hasByteBuffer) return null

            val methodName = clazz.declaredMethods
                .firstOrNull { m ->
                    m.returnType == Void.TYPE && m.parameterCount == 0
                }?.name ?: "run"

            DiscoveredTarget(className, methodName, versionCode, fromCache = false)
        } catch (_: Throwable) {
            null
        }
    }

    @Suppress("DEPRECATION")
    private fun extractDexFiles(classLoader: ClassLoader): List<DexFile> {
        val result = ArrayList<DexFile>()
        if (classLoader !is BaseDexClassLoader) return result
        try {
            val pathListField = BaseDexClassLoader::class.java.getDeclaredField("pathList")
            pathListField.isAccessible = true
            val pathList = pathListField.get(classLoader) ?: return result

            val dexElementsField = pathList.javaClass.getDeclaredField("dexElements")
            dexElementsField.isAccessible = true
            val elements = dexElementsField.get(pathList) as? Array<*> ?: return result

            for (elem in elements) {
                if (elem == null) continue
                val dexField = elem.javaClass.getDeclaredField("dexFile")
                dexField.isAccessible = true
                val dex = dexField.get(elem) as? DexFile
                if (dex != null) result.add(dex)
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Unable to enumerate DEX files: ${t.message}")
        }
        return result
    }
}
