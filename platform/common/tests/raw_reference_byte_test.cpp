// SPDX-License-Identifier: GPL-3.0-or-later
#include "../RawReferenceByte.h"
#include <cstdio>
#include <cstring>
#include <limits>

int main(){
    const ar_reference::ByteEncoder encode;
    const auto check=[&](float x){
        const auto expected=ar_display::byte(spk::srgb_cctf_encode(x));
        if(encode(x)==expected)return true;
        std::fprintf(stderr,"mismatch at %a: %u vs %u\n",double(x),unsigned(encode(x)),unsigned(expected));
        return false;
    };
    // Below 2^-14 the linear branch never reaches half a display code.
    // Test every binary32 value from that point to 1, inclusive, including
    // the sRGB branch change and all 255 quantization boundaries.
    static_assert(std::numeric_limits<float>::is_iec559&&sizeof(float)==4);
    for(uint32_t bits=0x38800000u;bits<=0x3f800000u;++bits){
        float x;
        std::memcpy(&x,&bits,sizeof(x));
        if(!check(x))return 1;
    }
    using F=std::numeric_limits<float>;
    for(float x:{0.f,-0.f,F::denorm_min(),F::min(),std::nextafter(0x1p-14f,0.f),
                 std::nextafter(1.f,2.f),2.f,F::max(),F::infinity(),F::quiet_NaN()})
        if(!check(x))return 1;
    std::puts("PASS 117440513 contiguous FP32 values and 10 edge cases");
}
