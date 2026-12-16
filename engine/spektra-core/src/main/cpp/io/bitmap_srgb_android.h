/*
 * Argentroom for Android — NDK bridge for private, opaque profiled RGB8 bitmap inputs. GPLv3.
 */
#pragma once

#include <android/bitmap.h>
#include <jni.h>
#include <cstdint>
#include <limits>
#include "jni_safety.h"
#include "kernels/unpack_srgb.h"

namespace spk::jni {

// API 30+ only: AndroidBitmapInfo.flags did not describe alpha or hardware on older
// platforms. The Kotlin caller additionally checks the color profile and HDR metadata.
// A band ends before the next Kotlin cancellation poll, so no JNI callback, allocation
// or throwable code runs while the source bitmap is locked.
inline jboolean unpack_opaque_srgb_band(
        JNIEnv* env, jobject bitmap, jobject output, jint width, jint height,
        jint first_row, jint rows, jfloatArray terms) noexcept {
    std::uint64_t bytes = 0;
    if (!bitmap || !output || !terms || !checked_rgb_f32_bytes(width, height, &bytes) ||
        bytes > static_cast<std::uint64_t>(INT32_MAX) || first_row < 0 || rows <= 0 ||
        first_row >= height || rows > height - first_row ||
        env->GetArrayLength(terms) != static_cast<jsize>(kSrgbTerms)) return JNI_FALSE;

    void* dst = env->GetDirectBufferAddress(output);
    const jlong capacity = env->GetDirectBufferCapacity(output);
    if (!dst || capacity < static_cast<jlong>(bytes) ||
        reinterpret_cast<std::uintptr_t>(dst) % alignof(float) != 0) return JNI_FALSE;

    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
        info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        (info.flags & ANDROID_BITMAP_FLAGS_IS_HARDWARE) != 0 ||
        (info.flags & ANDROID_BITMAP_FLAGS_ALPHA_MASK) != ANDROID_BITMAP_FLAGS_ALPHA_OPAQUE ||
        info.width != static_cast<std::uint32_t>(width) ||
        info.height != static_cast<std::uint32_t>(height) ||
        info.stride / 4 < info.width ||
        info.height > std::numeric_limits<std::size_t>::max() / info.stride) return JNI_FALSE;

    float table[kSrgbTerms];
    env->GetFloatArrayRegion(terms, 0, static_cast<jsize>(kSrgbTerms), table);
    if (env->ExceptionCheck()) return JNI_FALSE;
    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    const bool converted = unpack_srgb_band(
        static_cast<const std::uint8_t*>(pixels), info.stride, width, height, first_row, rows,
        table, static_cast<float*>(dst), static_cast<std::size_t>(bytes / sizeof(float)));
    // Balance *every* successful lock, even for a null address or a rejected pixel.
    const int status = AndroidBitmap_unlockPixels(env, bitmap);
    return converted && status == ANDROID_BITMAP_RESULT_SUCCESS ? JNI_TRUE : JNI_FALSE;
}

}  // namespace spk::jni
