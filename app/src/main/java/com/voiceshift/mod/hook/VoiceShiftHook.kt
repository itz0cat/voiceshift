package com.voiceshift.mod.hook

import android.app.Application
import android.content.Context
import android.database.ContentObserver
import android.media.AudioRecord
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import com.voiceshift.mod.audio.NativeAudioEngine
import com.voiceshift.mod.config.ConfigContract
import com.voiceshift.mod.config.VoicePreset
import de.robv.android.xposed.IXposedHookLoadPackage
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class VoiceShiftHook : IXposedHookLoadPackage {

    private companion object {
        const val TAG = "VoiceShift"
        const val TARGET_PACKAGE = "com.discord"
        const val POLL_INTERVAL_MS = 500L
        const val HEARTBEAT_INTERVAL_MS = 3_000L
        const val STATS_INTERVAL_NS = 3_000_000_000L
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var discoveredTarget: DiscoveredTarget? = null

    @Volatile
    private var observedCaller: String = ""

    @Volatile
    private var configuredRate: Int = 0

    @Volatile
    private var configuredChannels: Int = 0

    @Volatile
    private var configuredMaxFrames: Int = 0

    private val hooksInstalled = AtomicBoolean(false)
    private val pollerStarted = AtomicBoolean(false)
    private val callerLogged = AtomicBoolean(false)

    // Lightweight stats aggregated on the audio thread and logged every ~3s.
    private val lastStatsLogNs = AtomicLong(0L)
    private val statsFrames = AtomicLong(0L)
    private val statsTotalNs = AtomicLong(0L)
    private val lastConfigUpdatedAt = AtomicLong(-1L)

    override fun handleLoadPackage(lpparam: XC_LoadPackage.LoadPackageParam) {
        if (lpparam.packageName != TARGET_PACKAGE) return
        Log.i(TAG, "Loaded inside $TARGET_PACKAGE (process=${lpparam.processName})")

        try {
            XposedHelpers.findAndHookMethod(
                Application::class.java,
                "onCreate",
                object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        val app = param.thisObject as? Application ?: return
                        appContext = app.applicationContext
                        startBackgroundServices(app.applicationContext, lpparam.classLoader)
                    }
                }
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to hook Application.onCreate: ${t.message}")
        }

        // Install AudioRecord.read hooks immediately so we never miss early mic init.
        installAudioRecordHooks()
    }

    private fun startBackgroundServices(context: Context, classLoader: ClassLoader) {
        if (!pollerStarted.compareAndSet(false, true)) return

        val loaded = NativeAudioEngine.ensureLoaded()
        Log.i(TAG, "Native audio engine loaded=$loaded")

        val thread = HandlerThread("VoiceShiftConfig")
        thread.start()
        val handler = Handler(thread.looper)

        // Scan loaded DEX files asynchronously for the WebRTC/AudioRecord class.
        handler.post {
            try {
                val versionCode = TargetScanner.getVersionCode(context)
                discoveredTarget = TargetScanner.scan(classLoader, context, versionCode)
                sendHeartbeat(context)
            } catch (t: Throwable) {
                Log.w(TAG, "Scanner worker failed safely: ${t.message}")
            }
        }

        // Listen for live setting changes via ContentObserver.
        try {
            val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    handler.post { refreshConfig(context) }
                }
            }
            context.contentResolver.registerContentObserver(
                ConfigContract.SETTINGS_URI,
                false,
                observer
            )
        } catch (t: Throwable) {
            Log.w(TAG, "ContentObserver unavailable (${t.message}); using polling")
        }

        // Lightweight periodic poll (~500ms) ensures updates work even if observer misses one.
        val pollRunnable = object : Runnable {
            override fun run() {
                refreshConfig(context)
                handler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
        handler.post(pollRunnable)

        // Periodic heartbeat so the module UI displays "Hook active".
        val heartbeatRunnable = object : Runnable {
            override fun run() {
                sendHeartbeat(context)
                handler.postDelayed(this, HEARTBEAT_INTERVAL_MS)
            }
        }
        handler.post(heartbeatRunnable)
    }

    private fun refreshConfig(context: Context) {
        try {
            val cursor = context.contentResolver.query(
                ConfigContract.SETTINGS_URI,
                null,
                null,
                null,
                null
            ) ?: return

            cursor.use { c ->
                if (!c.moveToFirst()) return
                val enabled = c.getInt(c.getColumnIndexOrThrow(ConfigContract.KEY_ENABLED)) == 1
                val presetId = c.getInt(c.getColumnIndexOrThrow(ConfigContract.KEY_PRESET))
                val pitch = c.getFloat(c.getColumnIndexOrThrow(ConfigContract.KEY_PITCH))
                val formant = c.getFloat(c.getColumnIndexOrThrow(ConfigContract.KEY_FORMANT))
                val updatedAt = c.getLong(c.getColumnIndexOrThrow(ConfigContract.KEY_UPDATED_AT))

                if (updatedAt != lastConfigUpdatedAt.get()) {
                    lastConfigUpdatedAt.set(updatedAt)
                    NativeAudioEngine.setParams(enabled, presetId, pitch, formant)
                    val preset = VoicePreset.fromId(presetId)
                    Log.i(
                        TAG,
                        "Config applied: enabled=$enabled preset=${preset.label} pitch=$pitch st formant=$formant"
                    )
                }
            }
        } catch (t: Throwable) {
            // Silently ignore if module UI app isn't reachable / visible.
            Log.d(TAG, "Config poll skipped: ${t.message}")
        }
    }

    private fun sendHeartbeat(context: Context) {
        try {
            val targetInfo = discoveredTarget?.let { "${it.className}#${it.methodName}" }
                ?: observedCaller.ifEmpty { "AudioRecord.read hook" }
            val detail = if (configuredRate > 0) {
                "$targetInfo (${configuredRate}Hz, ${configuredChannels}ch)"
            } else {
                targetInfo
            }
            val extras = Bundle().apply {
                putString(ConfigContract.ARG_HOOK_DETAIL, detail)
            }
            context.contentResolver.call(
                ConfigContract.SETTINGS_URI,
                ConfigContract.METHOD_HEARTBEAT,
                detail,
                extras
            )
        } catch (_: Throwable) {
            // Module UI may not be installed or visible; never interrupt Discord.
        }
    }

    private fun installAudioRecordHooks() {
        if (!hooksInstalled.compareAndSet(false, true)) return

        val hookCallback = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                try {
                    handleAudioRead(param)
                } catch (t: Throwable) {
                    // Fail-safe: leave original PCM buffer untouched and never crash Discord.
                    Log.w(TAG, "Hook pass-through after error: ${t.message}")
                }
            }
        }

        try {
            XposedHelpers.findAndHookMethod(
                AudioRecord::class.java,
                "read",
                ByteBuffer::class.java,
                Int::class.javaPrimitiveType,
                hookCallback
            )
            XposedHelpers.findAndHookMethod(
                AudioRecord::class.java,
                "read",
                ByteBuffer::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                hookCallback
            )
            Log.i(TAG, "Installed AudioRecord.read(ByteBuffer, ...) hooks")
        } catch (t: Throwable) {
            XposedBridge.log("$TAG: Failed to hook AudioRecord.read: ${t.message}")
        }
    }

    private fun handleAudioRead(param: XC_MethodHook.MethodHookParam) {
        // Near-zero cost bypass check first.
        if (NativeAudioEngine.isBypassed()) return

        val bytesRead = (param.result as? Int) ?: return
        if (bytesRead <= 1) return

        val buffer = param.args.getOrNull(0) as? ByteBuffer ?: return
        val record = param.thisObject as? AudioRecord ?: return

        val sampleRate = record.sampleRate
        val channels = record.channelCount.coerceIn(1, 2)
        val frames = bytesRead / (2 * channels)
        if (frames <= 0) return

        // Dynamically configure engine whenever sample rate, channel count, or max block changes.
        if (sampleRate != configuredRate ||
            channels != configuredChannels ||
            frames > configuredMaxFrames
        ) {
            val newMax = maxOf(frames, 1024)
            configuredRate = sampleRate
            configuredChannels = channels
            configuredMaxFrames = newMax
            NativeAudioEngine.configure(sampleRate, channels, newMax)
            Log.i(
                TAG,
                "Configured engine: sampleRate=${sampleRate}Hz channels=$channels bufferBytes=$bytesRead frames=$frames"
            )
        }

        // Capture caller class/method once on first processed buffer for diagnostics + cache.
        if (callerLogged.compareAndSet(false, true)) {
            captureCaller(appContext)
        }

        val pos = buffer.position()
        if (pos < 0 || pos + bytesRead > buffer.capacity()) return

        val t0 = System.nanoTime()
        if (buffer.isDirect) {
            NativeAudioEngine.processDirectBuffer(buffer, pos, bytesRead)
        } else if (buffer.hasArray()) {
            NativeAudioEngine.processByteArray(buffer.array(), buffer.arrayOffset() + pos, bytesRead)
        }
        val elapsedNs = System.nanoTime() - t0

        val total = statsTotalNs.addAndGet(elapsedNs)
        val count = statsFrames.incrementAndGet()
        val now = System.nanoTime()
        val prevLog = lastStatsLogNs.get()
        if (prevLog == 0L) {
            lastStatsLogNs.set(now)
        } else if (now - prevLog >= STATS_INTERVAL_NS && lastStatsLogNs.compareAndSet(prevLog, now)) {
            val avgUs = if (count > 0) (total / count) / 1000.0 else 0.0
            Log.i(
                TAG,
                String.format(
                    "Perf: avg=%.1fus/buffer buffers=%d sr=%dHz ch=%d bytes=%d target=%s",
                    avgUs,
                    count,
                    configuredRate,
                    configuredChannels,
                    bytesRead,
                    discoveredTarget?.className ?: observedCaller.ifEmpty { "unknown" }
                )
            )
            statsTotalNs.set(0L)
            statsFrames.set(0L)
        }
    }

    private fun captureCaller(context: Context?) {
        try {
            val stack = Thread.currentThread().stackTrace
            val caller = stack.firstOrNull { frame ->
                val cn = frame.className
                !cn.startsWith("java.") &&
                    !cn.startsWith("dalvik.") &&
                    !cn.startsWith("android.media.AudioRecord") &&
                    !cn.startsWith("de.robv.android.") &&
                    !cn.startsWith("com.voiceshift.") &&
                    !cn.startsWith("LSPHooker_")
            } ?: return

            observedCaller = "${caller.className}#${caller.methodName}"
            Log.i(TAG, "Active AudioRecord.read caller: $observedCaller")

            if (discoveredTarget == null && context != null) {
                val versionCode = TargetScanner.getVersionCode(context)
                TargetScanner.saveCache(context, versionCode, caller.className, caller.methodName)
                discoveredTarget = DiscoveredTarget(caller.className, caller.methodName, versionCode, false)
            }
        } catch (_: Throwable) {
            // Diagnostics only
        }
    }
}
