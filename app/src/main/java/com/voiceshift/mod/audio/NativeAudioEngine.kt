package com.voiceshift.mod.audio

import java.nio.ByteBuffer

object NativeAudioEngine {
    @Volatile
    private var loaded: Boolean = false

    fun ensureLoaded(): Boolean {
        if (loaded) return true
        return synchronized(this) {
            if (loaded) return@synchronized true
            try {
                System.loadLibrary("voiceshift")
                loaded = true
                true
            } catch (_: Throwable) {
                false
            }
        }
    }

    fun isLoaded(): Boolean = loaded

    fun configure(sampleRate: Int, channels: Int, maxFrames: Int) {
        if (!ensureLoaded()) return
        nativeConfigure(sampleRate, channels, maxFrames)
    }

    fun setParams(enabled: Boolean, presetId: Int, pitchSemitones: Float, formantShift: Float) {
        if (!ensureLoaded()) return
        nativeSetParams(enabled, presetId, pitchSemitones, formantShift)
    }

    fun isBypassed(): Boolean {
        if (!loaded) return true
        return nativeIsBypassed()
    }

    fun processDirectBuffer(buffer: ByteBuffer, positionBytes: Int, bytesRead: Int): Int {
        if (!loaded || bytesRead <= 1) return bytesRead
        return nativeProcessDirectBuffer(buffer, positionBytes, bytesRead)
    }

    fun processByteArray(array: ByteArray, offsetBytes: Int, bytesRead: Int): Int {
        if (!loaded || bytesRead <= 1) return bytesRead
        return nativeProcessByteArray(array, offsetBytes, bytesRead)
    }

    private external fun nativeConfigure(sampleRate: Int, channels: Int, maxFrames: Int)
    private external fun nativeSetParams(enabled: Boolean, presetId: Int, pitchSemitones: Float, formantShift: Float)
    private external fun nativeIsBypassed(): Boolean
    private external fun nativeProcessDirectBuffer(directBuffer: ByteBuffer, positionBytes: Int, bytesRead: Int): Int
    private external fun nativeProcessByteArray(array: ByteArray, offsetBytes: Int, bytesRead: Int): Int
}
