/*
 * Argentroom for Android — opaque profiled RGB8 bitmap ingress. GPLv3.
 */
#pragma once

#include <cstddef>
#include <cstdint>

namespace spk {

// Kotlin supplies its own exact, already-rounded matrix * inverse-CCTF terms.
// Layout: [input channel][8-bit sample][output channel].
constexpr std::size_t kSrgbTerms = 3 * 256 * 3;

// Convert rows of an RGBA_8888 bitmap into an unpublished interleaved RGB32F
// destination. The caller must discard or fully overwrite the destination on
// false: a non-opaque sample can be discovered after earlier rows were written.
bool unpack_srgb_band(const std::uint8_t* rgba, std::size_t stride,
                      int width, int height, int first_row, int rows,
                      const float* terms, float* dst, std::size_t dst_floats) noexcept;

}  // namespace spk
