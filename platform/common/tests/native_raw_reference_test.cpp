// SPDX-License-Identifier: GPL-3.0-or-later
// Host A/B for the actual Apple/Harmony RAW display path. Supply a pinned
// camera file; an optional sink preserves every test frame for external cmp.
#include "ARBridge.h"
#include <algorithm>
#include <array>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <unistd.h>

namespace {
using Clock=std::chrono::steady_clock;
double elapsed(Clock::time_point start){
    return std::chrono::duration<double,std::milli>(Clock::now()-start).count();
}
void check(bool ok,const char* label){
    if(!ok){std::fprintf(stderr,"%s: %s\n",label,ar_last_error());std::exit(1);}
}
struct FD {int fd; ~FD(){if(fd>=0)close(fd);}};
struct Image {ARImage v{}; ~Image(){ar_image_free(&v);}};
void match(const ARImage& a,const ARImage& b){
    check(a.width==b.width&&a.height==b.height&&a.byte_count==b.byte_count&&
          a.byte_count&&std::memcmp(a.rgba,b.rgba,a.byte_count)==0,"reference byte mismatch");
}
void emit(FILE* out,const ARImage& a){
    check(a.rgba&&a.width>0&&a.height>0&&a.byte_count==size_t(a.width)*a.height*4,"empty frame");
    if(!out)return;
    const int32_t shape[]={a.width,a.height};
    check(std::fwrite(shape,sizeof(shape),1,out)==1&&
          std::fwrite(a.rgba,1,a.byte_count,out)==a.byte_count,"write frames");
}
}

int main(int argc,char** argv){
    if(argc!=3&&argc!=4)return 2;
    // Never truncate an input file, even when passed again as the sink.
    FILE* sink=argc==4?std::fopen(argv[3],"wbx"):nullptr;
    check(argc==3||sink,"provide an unused output path");
    std::unique_ptr<ARContext,decltype(&ar_destroy)> engine(ar_create(argv[1]),ar_destroy);
    check(bool(engine),"engine");
    FD source{open(argv[2],O_RDONLY)};
    char tmp[]="/tmp/ar-reference-XXXXXX";FD scratch{mkstemp(tmp)};
    check(source.fd>=0&&scratch.fd>=0&&unlink(tmp)==0,"source and private scratch");
    ARRawOptions input{};ar_default_raw_options(&input);
    input.preview=1;input.edge_ceiling=1700;input.pixel_ceiling=2'000'000;
    input.admitted_bytes=1400ull*1024*1024;
    ARRawInfo info{};ARLinearRaw* decoded=nullptr;
    const auto start=Clock::now();
    check(ar_decode_raw_fd(source.fd,scratch.fd,&input,nullptr,&info,&decoded)==0,"decode");
    std::unique_ptr<ARLinearRaw,decltype(&ar_linear_raw_destroy)> raw(decoded,ar_linear_raw_destroy);
    check(info.processed_bits==16&&info.half_size_requested&&ar_linear_raw_pixel_count(decoded)>=250'000,
          "requires substantial, real 16-bit RAW proxy");
    const double decode=elapsed(start);
    AROptions recipe{};ar_default_options(&recipe);
    Image upright;
    check(ar_linear_raw_reference_crop(decoded,&recipe,nullptr,&upright.v)==0,"first reference");
    const double first=elapsed(start);
    Image developed;
    check(ar_render_linear_raw(engine.get(),decoded,&recipe,nullptr,&developed.v)==0,"Velvia development");
    std::printf("source_bits=%d processed_bits=%d proxy=%dx%d decode_ms=%.2f decode_reference_ms=%.2f "
                "decode_reference_develop_ms=%.2f\n",info.effective_bits,info.processed_bits,
                upright.v.width,upright.v.height,decode,first,elapsed(start));
    emit(sink,upright.v);emit(sink,developed.v);

    auto cancel=std::unique_ptr<ARCancel,decltype(&ar_cancel_destroy)>(ar_cancel_create(),ar_cancel_destroy);
    check(bool(cancel),"cancel token");
    ar_cancel_request(cancel.get());
    Image none;
    check(ar_linear_raw_reference_crop(decoded,&recipe,cancel.get(),&none.v)==7&&
          !none.v.rgba&&!none.v.byte_count,"no publication on cancel");

    for(int turn:{0,90,180,270}){
        recipe.manual_rotation=turn;
        recipe.crop_active=turn!=0;
        recipe.crop_center_x=.41f;recipe.crop_center_y=.57f;
        recipe.crop_size_x=turn==180?.14f:.62f;recipe.crop_size_y=.51f;
        Image expected;
        check(ar_reference_rgba(upright.v.rgba,upright.v.byte_count,upright.v.width,upright.v.height,
                                &recipe,nullptr,&expected.v)==0,"independent RGBA geometry");
        // Interleave serial and automatic samples. Time only the public call,
        // never file I/O, comparison, the first invocation or source decode.
        std::array<double,11> times[2]{};
        for(int i=-1;i<int(times[0].size());++i)for(int order=0;order<2;++order){
            const int mode=(i+1+order)%2;
            recipe.grade_worker_limit=mode?0:1;
            Image reference;
            const auto at=Clock::now();
            check(ar_linear_raw_reference_crop(decoded,&recipe,nullptr,&reference.v)==0,"reference");
            const double ms=elapsed(at);
            match(expected.v,reference.v);
            if(i>=0)times[mode][i]=ms;
            else if(mode)emit(sink,reference.v);
        }
        for(auto& series:times)std::sort(series.begin(),series.end());
        std::printf("turn=%d shape=%dx%d matched=24 serial_median_ms=%.2f auto_median_ms=%.2f\n",
                    turn,expected.v.width,expected.v.height,times[0][5],times[1][5]);
    }
    if(sink)check(std::fclose(sink)==0,"close frames");
}
