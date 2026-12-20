#include <jni.h>
#include <android/log.h>

#include <cstdint>

#include "audio_engine.h"

namespace {
voiceshift::VoiceShiftEngine gEngine;
}

extern "C" {

JNIEXPORT void JNICALL
Java_com_voiceshift_mod_audio_NativeAudioEngine_nativeConfigure(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jint sampleRate,
    jint channels,
    jint maxFrames
) {
    gEngine.configure(sampleRate, channels, maxFrames);
}

JNIEXPORT void JNICALL
Java_com_voiceshift_mod_audio_NativeAudioEngine_nativeSetParams(
    JNIEnv* /*env*/,
    jobject /*thiz*/,
    jboolean enabled,
    jint presetId,
    jfloat pitchSemitones,
    jfloat formantShift
) {
    gEngine.setParams(enabled == JNI_TRUE, presetId, pitchSemitones, formantShift);
}

JNIEXPORT jboolean JNICALL
Java_com_voiceshift_mod_audio_NativeAudioEngine_nativeIsBypassed(
    JNIEnv* /*env*/,
    jobject /*thiz*/
) {
    return gEngine.isBypassed() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_voiceshift_mod_audio_NativeAudioEngine_nativeProcessDirectBuffer(
    JNIEnv* env,
    jobject /*thiz*/,
    jobject directBuffer,
    jint positionBytes,
    jint bytesRead
) {
    if (directBuffer == nullptr || bytesRead <= 1) {
        return bytesRead;
    }
    if (gEngine.isBypassed()) {
        return bytesRead;
    }

    auto* raw = static_cast<uint8_t*>(env->GetDirectBufferAddress(directBuffer));
    const jlong capacity = env->GetDirectBufferCapacity(directBuffer);
    if (raw == nullptr || capacity <= 0) {
        return bytesRead;
    }
    if (positionBytes < 0 || positionBytes + bytesRead > capacity) {
        return bytesRead;
    }

    auto* pcm = reinterpret_cast<int16_t*>(raw + positionBytes);
    const int numSamples = bytesRead / 2;
    gEngine.processPcm16InPlace(pcm, numSamples);
    return bytesRead;
}

JNIEXPORT jint JNICALL
Java_com_voiceshift_mod_audio_NativeAudioEngine_nativeProcessByteArray(
    JNIEnv* env,
    jobject /*thiz*/,
    jbyteArray array,
    jint offsetBytes,
    jint bytesRead
) {
    if (array == nullptr || bytesRead <= 1 || gEngine.isBypassed()) {
        return bytesRead;
    }
    const jsize len = env->GetArrayLength(array);
    if (offsetBytes < 0 || offsetBytes + bytesRead > len) {
        return bytesRead;
    }

    jbyte* elems = env->GetByteArrayElements(array, nullptr);
    if (elems == nullptr) {
        return bytesRead;
    }
    auto* pcm = reinterpret_cast<int16_t*>(elems + offsetBytes);
    const int numSamples = bytesRead / 2;
    gEngine.processPcm16InPlace(pcm, numSamples);
    env->ReleaseByteArrayElements(array, elems, 0);
    return bytesRead;
}

} // extern "C"
