// SPDX-License-Identifier: GPL-3.0-only
// Focused cross-product: independently versioned film-reference and spatial
// enlarger changes must coexist through actual Exact/Fast, memo and GPU routes.
// Never treats a host timing or Vulkan software renderer as mobile evidence.
#include "spektra.h"
#include "runtime/fast_print_lut.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <stdexcept>
#include <string>
#include <vector>

extern uint64_t spk_test_print_density_cache_hits(spk_engine*);
extern uint64_t spk_test_print_density_cache_misses(spk_engine*);
static void require(bool ok,const char* err){if(!ok)throw std::runtime_error(err);}
static bool exact(const std::vector<float>&a,const std::vector<float>&b){
    return a.size()==b.size()&&std::memcmp(a.data(),b.data(),a.size()*sizeof(float))==0;
}
struct Error{double maximum,rms;};
static Error difference(const std::vector<float>&a,const std::vector<float>&b){
    require(a.size()==b.size()&&!a.empty(),"different shape");
    double m=0,s=0;
    for(size_t i=0;i<a.size();++i){
        require(std::isfinite(a[i])&&std::isfinite(b[i]),"nonfinite");
        const double d=double(a[i])-b[i];m=std::max(m,std::abs(d));s+=d*d;
    }return {m,std::sqrt(s/a.size())};
}
// This stimulus is intentionally identical to the independently frozen
// pre-integration PSF old-engine proof, to reuse three recorded byte hashes.
static std::vector<float> frame(int w,int h){
    std::vector<float> a(size_t(w)*h*3);
    for(int y=0;y<h;y++)for(int x=0;x<w;x++){
        const double checker=((x/7+y/11)%2)?0.09:0.58;
        const double line=(x==w/2||y==h/3||y==h-1||x==0)?0.78:0.0;
        const double l=std::clamp(checker+0.1*std::sin(.14*x+.06*y)+line,.015,1.3);
        const size_t k=(size_t(y)*w+x)*3;
        a[k]=float(l*(x<w/2?1.1:.80));a[k+1]=float(l*(y<h/2?.75:1.12));a[k+2]=float(l*.82);
    }return a;
}
static spk_params legacy_params(){
    spk_params p;spk_default_params(&p);
    p.film_profile="kodak_portra_400";p.print_profile="kodak_portra_endura";
    p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;
    p.scan_film=0;p.auto_exposure=0;p.extended_dynamic_range=0;
    p.grain_active=p.halation_active=p.glare_active=p.print_glare_active=0;
    p.dir_couplers_active=0;p.scanner_unsharp[0]=p.scanner_unsharp[1]=0;
    p.gpu_export=SPK_GPU_EXPORT_OFF;p.allow_gpu_scan=0;
    p.disable_buffer_memos=1;p.fast_render=0;p.film_format_mm=8.0f;
    require(p.print_midgray_reference_model==0,"legacy C ABI default changed");
    return p;
}
static spk_params joined(){
    auto p=legacy_params();
    p.density_curve_gamma=.7f;p.print_density_curve_gamma=1.4f;
    p.exposure_compensation_ev=2.f;p.normalize_print_exposure=1;p.print_exposure_compensation=1;
    return p;
}
static std::vector<float> render(spk_engine* e,const std::vector<float>& src,int w,int h,
                                 spk_params p,const char* name,bool band=false,bool preview=false){
    spk_set_band_render_limits(band?1:1000000000LL,band?int64_t(w)*130:0);
    const uint64_t b0=spk_band_render_bands();
    spk_image in{const_cast<float*>(src.data()),w,h,SPK_CS_PROPHOTO},out{};
    const auto st=preview?spk_simulate_preview(e,&in,&p,&out):spk_simulate(e,&in,&p,&out);
    if(st!=SPK_OK)throw std::runtime_error(std::string(name)+": "+spk_status_str(st));
    const uint64_t bands=spk_band_render_bands()-b0;
    require((band&&bands>0)||(!band&&bands==0),"unexpected band route");
    require(out.data&&out.width==w&&out.height==h,"output geometry changed");
    std::vector<float> a(out.data,out.data+size_t(w)*h*3);spk_image_free(&out);
    for(float v:a)require(std::isfinite(v),"nonfinite output");
    std::printf("RENDER %s model=%d sigma=%.1f fast=%d bands=%llu\n",name,
        p.print_midgray_reference_model,p.enlarger_lens_blur,p.fast_render,
        static_cast<unsigned long long>(bands));
    return a;
}
static std::vector<float> density_tap(spk_engine* e,const std::vector<float>& src,int w,int h,spk_params p){
    spk_image in{const_cast<float*>(src.data()),w,h,SPK_CS_PROPHOTO},out{};
    require(spk_simulate_tap(e,&in,&p,"print_density_cmy",&out)==SPK_OK,"real print density tap");
    require(out.data&&out.width==w&&out.height==h,"print density geometry changed");
    std::vector<float> a(out.data,out.data+size_t(w)*h*3);spk_image_free(&out);
    return a;
}
static std::vector<float> wedge(int w,int h){
    const std::array<float,12> levels{.001f,.007f,.012f,.035f,.09f,.184f,.32f,.5f,.75f,1.f,2.f,5.f};
    std::vector<float> a(size_t(w)*h*3);
    for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int c=0;c<3;c++)a[(size_t(y)*w+x)*3+c]=levels[x*12/w];
    return a;
}
static double wedge_level(const std::vector<float>& a,int w,int h,int i){
    const size_t k=(size_t(h/2)*w+i*w/12+w/24)*3;
    return .2126*a[k]+.7152*a[k+1]+.0722*a[k+2];
}
static double wedge_span(const std::vector<float>& a,int w,int h){
    std::array<double,12> ys{};
    for(int i=0;i<12;i++)ys[i]=wedge_level(a,w,h,i);
    return *std::max_element(ys.begin(),ys.end())-*std::min_element(ys.begin(),ys.end());
}
static void write(const std::string& name,const std::vector<float>& a){
    std::ofstream f(name,std::ios::binary);f.write(reinterpret_cast<const char*>(a.data()),a.size()*sizeof(float));
    require(bool(f),"sentinel write failed");
}
static std::string bake(spk_engine* e,spk_params p){
    size_t n=0;require(spk_bake_cube_lut(e,&p,9,0,nullptr,0,&n)==SPK_OK,"cube size");
    std::vector<char> text(n);require(spk_bake_cube_lut(e,&p,9,0,text.data(),text.size(),&n)==SPK_OK,"cube bake");
    return std::string(text.data());
}
int main(int argc,char** argv)try{
    require(argc==3||argc==4,"usage assets output [gpu]");
    spk_engine* e=nullptr;require(spk_engine_create(argv[1],&e)==SPK_OK,"engine create");
    const std::string out=argv[2];
    if(argc==4&&std::string(argv[3])=="gpu"){
        // No duplicated CPU matrix: only the actual combined Vulkan/CPU pairs.
        const int w=257,h=513;const auto src=frame(w,h);
        auto p=joined();p.print_midgray_reference_model=1;p.enlarger_lens_blur=20;
        for(bool fast:{false,true}){
            p.fast_render=fast;p.gpu_export=SPK_GPU_EXPORT_OFF;
            const auto cpu=render(e,src,w,h,p,"combined-cpu");
            auto p0=spk_gpu_print_frames(),s0=spk_gpu_scan_frames();
            p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
            const auto gpu=render(e,src,w,h,p,"combined-vulkan");
            const auto pc=spk_gpu_print_frames()-p0,sc=spk_gpu_scan_frames()-s0;
            const auto d=difference(cpu,gpu);
            std::printf("COMBINED_VULKAN fast=%d print=%llu scan=%llu max=%.9g rms=%.9g\n",
                fast,(unsigned long long)pc,(unsigned long long)sc,d.maximum,d.rms);
            require(pc>0&&sc>0,"GPU stages didn't actually run");
            require(d.maximum<(fast?.005:.002)&&d.rms<(fast?.0006:.0003),"combined GPU parity");
        }
        p=joined();p.print_midgray_reference_model=1;p.enlarger_lens_blur=20;
        p.scanner_black_correction=p.scanner_white_correction=1;
        p.scanner_black_level=.6f;p.scanner_white_level=.98f;
        const auto cpu=render(e,src,w,h,p,"unreachable-midgray-cpu");
        const auto pc0=spk_gpu_print_frames(),sc0=spk_gpu_scan_frames();
        p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
        const auto gpu=render(e,src,w,h,p,"unreachable-midgray-vulkan");
        const auto pc=spk_gpu_print_frames()-pc0,sc=spk_gpu_scan_frames()-sc0;
        const auto d=difference(cpu,gpu);
        std::printf("COMBINED_EXTREME_VULKAN print=%llu scan=%llu max=%.9g rms=%.9g\n",
            (unsigned long long)pc,(unsigned long long)sc,d.maximum,d.rms);
        require(pc>0&&sc==0,"extreme scanner grade must use CPU correction but actual Vulkan print");
        require(d.maximum<.002&&d.rms<.0003,"combined scanner GPU/CPU parity");
        spk_engine_destroy(e);return 0;
    }
    const int w=161,h=513;const auto src=frame(w,h);
    // Three historic baseline bytes are verified in the workflow against the
    // earlier actual common-base engine. No historical engine rebuilt.
    auto p=legacy_params();
    write(out+"/exact-zero.f32",render(e,src,w,h,p,"legacy-exact"));
    p.fast_render=1;write(out+"/fast-zero.f32",render(e,src,w,h,p,"legacy-fast"));
    p=legacy_params();p.scan_film=1;
    write(out+"/direct-zero.f32",render(e,src,w,h,p,"legacy-direct"));

    std::array<std::array<std::vector<float>,2>,2> ref,fast;
    p=joined();
    for(int model=0;model<=1;model++){
        p.print_midgray_reference_model=model;
        for(int blur=0;blur<=1;blur++){
            p.enlarger_lens_blur=blur?20.f:0.f;p.fast_render=0;
            ref[model][blur]=render(e,src,w,h,p,"cross-exact");
        }
        require(difference(ref[model][0],ref[model][1]).maximum>.005,"optical PSF became inert");
    }
    for(int b=0;b<=1;b++)
        require(difference(ref[0][b],ref[1][b]).maximum>.01,"midgray correction became inert");
    // Exact print-density memo must distinguish both independent fields.
    p=joined();p.disable_buffer_memos=0;p.preview_max_size=1000;
    std::vector<float> first;
    for(int code:{0,1,3,2,0}){
        p.print_midgray_reference_model=code/2;p.enlarger_lens_blur=(code%2)*20.f;
        const auto m0=spk_test_print_density_cache_misses(e);
        const auto a=render(e,src,w,h,p,"memo-different",false,true);
        require(spk_test_print_density_cache_misses(e)>m0,"changed optical model aliases print memo");
        const auto h0=spk_test_print_density_cache_hits(e);
        require(exact(a,render(e,src,w,h,p,"memo-repeat",false,true)),"memo repeat changed pixels");
        require(spk_test_print_density_cache_hits(e)>h0,"actual print memo repeat did not hit");
        if(code==0){
            if(first.empty())first=a;
            else require(exact(a,first),"return to old optical recipe altered pixels");
        }
        std::printf("COMBINED_EXACT_MEMO model=%d sigma=%.1f hits=%llu misses=%llu\n",
            p.print_midgray_reference_model,p.enlarger_lens_blur,
            (unsigned long long)spk_test_print_density_cache_hits(e),(unsigned long long)spk_test_print_density_cache_misses(e));
    }
    // Fast pointwise LUT is keyed by actual reference exposure. Sigma is
    // deliberately not in that pointwise transform: separate spatial pass.
    p=joined();p.fast_render=1;
    for(int model=0;model<=1;model++){
        p.print_midgray_reference_model=model;
        const auto builds=spk::fast::print_scan_lut_builds();
        p.enlarger_lens_blur=0;
        fast[model][0]=render(e,src,w,h,p,"cross-fast-zero");
        require(spk::fast::print_scan_lut_builds()>builds,"new optical reference factor reused stale Fast LUT");
        const auto b1=spk::fast::print_scan_lut_builds(),h1=spk::fast::print_scan_lut_hits();
        p.enlarger_lens_blur=20;
        fast[model][1]=render(e,src,w,h,p,"cross-fast-psf");
        require(spk::fast::print_scan_lut_builds()==b1&&spk::fast::print_scan_lut_hits()>h1,
            "spatial PSF incorrectly changed pointwise LUT identity");
        for(int b=0;b<=1;b++){
            const auto d=difference(ref[model][b],fast[model][b]);
            std::printf("COMBINED_FAST_EXACT model=%d psf=%d max=%.9g rms=%.9g\n",model,b,d.maximum,d.rms);
            require(d.maximum<.008&&d.rms<.0008,"combined Fast/Exact optical bound");
        }
    }
    p.print_midgray_reference_model=0;p.enlarger_lens_blur=20;
    const auto fastHit=spk::fast::print_scan_lut_hits();
    require(exact(fast[0][1],render(e,src,w,h,p,"fast-return-old")),"return to old Fast model changed pixels");
    require(spk::fast::print_scan_lut_hits()>fastHit,"return did not reuse correct Fast LUT");
    // Forced real bands with both active; use prior physical seam bounds.
    p=joined();p.print_midgray_reference_model=1;p.enlarger_lens_blur=20;
    for(bool useFast:{false,true}){
        p.fast_render=useFast;
        const auto band=render(e,src,w,h,p,"cross-banded",true);
        const auto d=difference(useFast?fast[1][1]:ref[1][1],band);
        std::printf("COMBINED_BAND fast=%d max=%.9g rms=%.9g\n",useFast,d.maximum,d.rms);
        require(d.maximum<.001&&d.rms<.0001,"combined optical band seam");
    }
    for(bool di:{false,true}){
        p=joined();p.scan_film=di?0:1;p.digital_intermediate=di?1:0;
        const auto zero=render(e,src,w,h,p,di?"DI-before":"direct-before");
        p.enlarger_lens_blur=20;p.print_midgray_reference_model=1;
        require(exact(zero,render(e,src,w,h,p,di?"DI-after":"direct-after")),"no-paper route changed");
    }
    // Scanner's reachable midpoint is independent of both physical models.
    // These deliberately unreachable grades must retain the same pre-scan
    // physical density, and keep the user's affine black/white levels.
    {
        const int ww=192,hh=24;const auto chart=wedge(ww,hh);
        auto q=joined();q.exposure_compensation_ev=0;
        q.print_midgray_reference_model=1;q.enlarger_lens_blur=20;
        const auto physical=density_tap(e,chart,ww,hh,q);
        const auto neutral=render(e,chart,ww,hh,q,"all-optics-neutral");
        for(const auto t:{std::array<float,2>{.60f,.98f},{0.f,.10f},{.5f,.5f}}){
            q.scanner_black_correction=q.scanner_white_correction=1;
            q.scanner_black_level=t[0];q.scanner_white_level=t[1];q.fast_render=0;
            const auto checked=render(e,chart,ww,hh,q,"all-optics-unreachable");
            require(exact(physical,density_tap(e,chart,ww,hh,q)),
                    "unreachable scanner anchor changed physical print density");
            const auto span=wedge_span(checked,ww,hh);
            std::printf("COMBINED_EXTREME black=%.2f white=%.2f span=%.9g density=word-identical\n",t[0],t[1],span);
            require(!exact(checked,neutral),"requested scanner grade was discarded");
            if(t[0]!=t[1]){
                require(span>.01,"unreachable scanner anchor destroyed chart contrast");
                q.fast_render=1;
                const auto d=difference(checked,render(e,chart,ww,hh,q,"all-optics-unreachable-fast"));
                require(d.maximum<.005,"combined extreme scanner Fast/Exact");
            }
        }
        q.fast_render=0;q.scanner_black_level=.95f;q.scanner_white_level=.05f;
        const auto reversed=render(e,chart,ww,hh,q,"all-optics-inverted");
        require(wedge_level(reversed,ww,hh,0)>wedge_level(reversed,ww,hh,11),
                "attainable inverse scanner grade was lost");
    }
    p=joined();p.print_midgray_reference_model=1;
    const std::string color=bake(e,p);p.enlarger_lens_blur=20;
    require(color==bake(e,p),"spatial blur was baked into pointwise LUT");
    std::printf("COMBINED_ALL_CHECKS_PASS\n");
    spk_engine_destroy(e);return 0;
}catch(const std::exception& ex){std::fprintf(stderr,"FAIL %s\n",ex.what());return 1;}
