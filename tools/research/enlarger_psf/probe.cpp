// SPDX-License-Identifier: GPL-3.0-only
// Actual C++ optical engine, independent linear-light projected-exposure oracle.
#include "spektra.h"
#ifndef LEGACY_PROBE
#include "profiles/profile.h"
#include "runtime/stages/printing.h"
#include "runtime/params.h"
#endif
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <limits>
#include <numeric>
#include <stdexcept>
#include <string>
#include <vector>

static void require(bool ok, const char* message) {
    if (!ok) throw std::runtime_error(message);
}
static double maxdiff(const std::vector<float>& a, const std::vector<float>& b) {
    require(a.size()==b.size(),"shape mismatch");double m=0.0;
    for(size_t i=0;i<a.size();++i) {
        require(std::isfinite(a[i])&&std::isfinite(b[i]),"nonfinite");
        m=std::max(m,std::abs(static_cast<double>(a[i])-b[i]));
    }return m;
}
static double rms(const std::vector<float>& a, const std::vector<float>& b) {
    require(a.size()==b.size(),"shape mismatch");double s=0.0;
    for(size_t i=0;i<a.size();++i) {
        require(std::isfinite(a[i])&&std::isfinite(b[i]),"nonfinite");
        const double d=static_cast<double>(a[i])-b[i];s+=d*d;
    }return std::sqrt(s/a.size());
}
static bool exact(const std::vector<float>& a,const std::vector<float>& b) {
    return a.size()==b.size() && std::memcmp(a.data(),b.data(),a.size()*sizeof(float))==0;
}
static std::vector<float> frame(int w,int h) {
    std::vector<float> a(size_t(w)*h*3);
    for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
        // Real film simulation of alternating bars, oblique/sharp slits, a
        // smooth graded field and edges on the odd-sized full raster.
        const double checker=((x/7+y/11)%2)?0.09:0.58;
        const double line=(x==w/2||y==h/3||y==h-1||x==0)?0.78:0.0;
        const double l=std::clamp(checker+0.1*std::sin(.14*x+.06*y)+line,.015,1.3);
        size_t k=(size_t(y)*w+x)*3;
        a[k]=float(l*(x<w/2?1.1:.80));a[k+1]=float(l*(y<h/2?.75:1.12));a[k+2]=float(l*.82);
    }return a;
}
static spk_params params() {
    spk_params p;spk_default_params(&p);
    p.film_profile="kodak_portra_400";p.print_profile="kodak_portra_endura";
    p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;
    p.scan_film=0;p.auto_exposure=0;p.extended_dynamic_range=0;
    p.grain_active=p.halation_active=p.glare_active=p.print_glare_active=0;
    p.dir_couplers_active=0;p.scanner_unsharp[0]=p.scanner_unsharp[1]=0;
    p.gpu_export=SPK_GPU_EXPORT_OFF;p.allow_gpu_scan=0;
    p.disable_buffer_memos=1;p.fast_render=0;p.film_format_mm=8.0f;
    return p;
}
static std::vector<float> render(spk_engine* e,const std::vector<float>& src,int w,int h,
                                 spk_params p,const char* name,bool band=false,bool preview=false) {
    spk_set_band_render_limits(band?1:1000000000LL, band?int64_t(w)*130:0);
    const uint64_t b0=spk_band_render_bands();
    spk_image in{const_cast<float*>(src.data()),w,h,SPK_CS_PROPHOTO},out{};
    const auto st=preview?spk_simulate_preview(e,&in,&p,&out):spk_simulate(e,&in,&p,&out);
    if(st!=SPK_OK) throw std::runtime_error(std::string("render ")+name+": "+spk_status_str(st));
    const uint64_t bands=spk_band_render_bands()-b0;
    require((band&&bands>0)||(!band&&bands==0),"wrong band route");
    std::vector<float> a(out.data,out.data+size_t(out.width)*out.height*3);
    require(out.width==w&&out.height==h,"unexpected output geometry");
    spk_image_free(&out);
    char stage[1800]{};spk_stage_timings(stage,sizeof stage);
    std::printf("RENDER %s %dx%d bands=%llu %s\n",name,w,h,
        static_cast<unsigned long long>(bands),stage);
    for(float f:a)require(std::isfinite(f),"render nonfinite");
    return a;
}
static void write(const std::string& path,const std::vector<float>& a) {
    std::ofstream o(path,std::ios::binary);o.write(reinterpret_cast<const char*>(a.data()),a.size()*sizeof(float));
    require(bool(o),"write evidence failed");
}
#ifndef LEGACY_PROBE
static int reflect(int x,int n) {
    const int period=2*n;
    x=((x%period)+period)%period;
    return x<n?x:period-1-x;
}
static std::vector<double> independent_gaussian(const std::vector<double>& a,int w,int h,double sigma) {
    // Direct independently implemented finite 2D convolution (no product
    // blur routine, no separable buffer code). This is the documented FIR
    // sigma<3, truncate 3, with reflected finite raster boundary.
    const int r=int(3.0*sigma+.5);
    std::vector<double> wt(2*r+1);
    double sum=0;for(int k=-r;k<=r;k++){wt[k+r]=std::exp(-.5*k*k/(sigma*sigma));sum+=wt[k+r];}
    for(double& k:wt)k/=sum;
    std::vector<double> b(a.size());
    for(int y=0;y<h;y++)for(int x=0;x<w;x++)for(int c=0;c<3;c++) {
        double v=0;for(int dy=-r;dy<=r;dy++)for(int dx=-r;dx<=r;dx++)
            v+=wt[dy+r]*wt[dx+r]*a[(size_t(reflect(y+dy,h))*w+reflect(x+dx,w))*3+c];
        b[(size_t(y)*w+x)*3+c]=v;
    }
    return b;
}
static void stage_proof(const char* assets) {
    const std::string path=std::string(assets)+"/profiles/";
    const auto neg=spk::load_profile_file(path+"kodak_portra_400.json");
    const auto paper=spk::load_profile_file(path+"kodak_portra_endura.json");
    const double nd[3]={0,35,43};
    auto p=spk::digest_printing_params(nd,spk::enlarger_illuminant("TH-KG3"),1.0,1.0f);
    p.print_exposure=.73;
    const int w=37,h=29;
    std::vector<float> density(size_t(w)*h*3),log0(density.size()),actual(density.size());
    for(int y=0;y<h;y++)for(int x=0;x<w;x++) {
        const size_t i=(size_t(y)*w+x)*3;
        const float a=((x+2*y)%11<5)?.22f:1.13f;
        density[i]=a+.04f*(x%4);density[i+1]=a*.77f;density[i+2]=a*.56f;
    }
    spk::print_expose(neg,paper,p,density.data(),w,h,log0.data());
    const double sigma=1.42;
    p.lens_blur_sigma_px=sigma;
    spk::print_expose(neg,paper,p,density.data(),w,h,actual.data());
    std::vector<double> raw(log0.size()),ld(log0.begin(),log0.end());
    for(size_t k=0;k<raw.size();k++)raw[k]=std::max(0.0,std::pow(10.0,double(log0[k]))-1e-10);
    const auto blurred=independent_gaussian(raw,w,h,sigma);
    const auto wrong=independent_gaussian(ld,w,h,sigma);
    std::vector<float> expected(blurred.size()),wronglog(blurred.size());
    for(size_t k=0;k<blurred.size();k++){
        expected[k]=float(std::log10(std::max(0.0,blurred[k])+1e-10));wronglog[k]=float(wrong[k]);
    }
    const double lerr=maxdiff(expected,actual),wrongerr=maxdiff(wronglog,actual);
    std::printf("STAGE FIR %dx%d sigma=%.3f log_light_max=%.9g wrong_logdomain_max=%.9g\n",w,h,sigma,lerr,wrongerr);
    require(lerr<=3e-6,"linear light oracle diverged");
    require(wrongerr>.02 && maxdiff(log0,actual)>.03,"no real optical action");
    // Constant irradiance is preserved to a conservative float32 tolerance.
    std::fill(density.begin(),density.end(),.41f);
    p.lens_blur_sigma_px=0;spk::print_expose(neg,paper,p,density.data(),w,h,log0.data());
    p.lens_blur_sigma_px=sigma;spk::print_expose(neg,paper,p,density.data(),w,h,actual.data());
    require(maxdiff(log0,actual)<=1e-6,"uniform light shifted");
    // Gaussian sampling pitch must scale in physical units. Compare exactly
    // the resolved sigma for a 35mm frame and two output sizes; no guessed
    // physical lens characteristics or output-pixel fixed radius.
    const double a=spk::print_lens_sigma_px(20.0,35000.0/2048.0);
    const double b=spk::print_lens_sigma_px(20.0,35000.0/4096.0);
    const double c=spk::print_lens_sigma_px(20.0,70000.0/4096.0);
    require(a>0&&std::abs(b-2*a)<1e-12&&std::abs(c-a)<1e-12,"physical scale wrong");
    require(spk::print_lens_sigma_px(0.0,1.0)==0.0,"zero optical model");
    require(spk::print_lens_sigma_px(std::numeric_limits<double>::infinity(),1.0)==0.0,"invalid sigma");
    require(spk::print_lens_sigma_px(20.0,0.0)==0.0,"invalid pitch");
    std::printf("PITCH 35mm@2048=%.9g 35mm@4096=%.9g 70mm@4096=%.9g\n",a,b,c);
}
#endif
int main(int argc,char**argv) {
    if(argc<3 || argc>5)return 2;
    try {
        spk_engine* e=nullptr;require(spk_engine_create(argv[1],&e)==SPK_OK,"engine creation");
        const std::string dest=argv[2];const int w=161,h=513;
        const auto f=frame(w,h);
        spk_params p=params();
        // Same zero and direct route sentinels compiled against the old and
        // new engine libraries (no source or profile substitutions).
        for(bool fast:{false,true}){
            p.fast_render=fast;
            const auto z=render(e,f,w,h,p,fast?"legacy-fast-zero":"legacy-exact-zero");
            write(dest+(fast?"/fast-zero.f32":"/exact-zero.f32"),z);
        }
        p=params();p.scan_film=1;
        const auto d0=render(e,f,w,h,p,"direct-zero");
        write(dest+"/direct-zero.f32",d0);
        p.enlarger_lens_blur=20;
        const auto d1=render(e,f,w,h,p,"direct-20");
        require(exact(d0,d1),"direct scan changed by enlarger");
#ifdef LEGACY_PROBE
        p=params();p.enlarger_lens_blur=20;
        write(dest+"/old-inert-20.f32",render(e,f,w,h,p,"old-inert-20"));
#else
        stage_proof(argv[1]);
        // Normal print with FIR and actual banded output, exact/fast.
        for(bool fast:{false,true}) {
            p=params();p.fast_render=fast;
            const auto zero=render(e,f,w,h,p,"print-zero");
            p.enlarger_lens_blur=20;
            const auto whole=render(e,f,w,h,p,"print-20");
            require(maxdiff(zero,whole)>.015,"real print slider remained inert");
            const auto bands=render(e,f,w,h,p,"print-20-banded",true);
            const double dm=maxdiff(whole,bands),dr=rms(whole,bands);
            std::printf("BAND fast=%d max=%.9g rms=%.9g effect=%.9g\n",int(fast),dm,dr,maxdiff(zero,whole));
            require(dm<.001 && dr<.0001,"enlarger FIR seam");
            write(dest+(fast?"/fast-20.f32":"/exact-20.f32"),whole);
        }
        // Existing profile families: cinema print, silver paper and
        // direct positive. No new stock curves or profile-specific tweaks.
        for(auto stocks : { std::array<const char*,2>{"cinestill_800t","kodak_2383"},
                            std::array<const char*,2>{"ilford_hp5_plus_400","ilford_multigrade_iv_rc"} }) {
            p=params();p.film_profile=stocks[0];p.print_profile=stocks[1];
            auto z=render(e,f,w,h,p,"alternate-material-zero");
            p.enlarger_lens_blur=20;
            auto a=render(e,f,w,h,p,"alternate-material-optics");
            p.fast_render=1;auto b=render(e,f,w,h,p,"alternate-material-fast-optics");
            const double dm=maxdiff(a,b),dr=rms(a,b);
            std::printf("MATERIAL %s/%s effect=%.9g fast_exact_max=%.9g rms=%.9g\n",
                stocks[0],stocks[1],maxdiff(z,a),dm,dr);
            require(maxdiff(z,a)>.005,"alternate paper did not receive light blur");
            require(dm<.008 && dr<.0008,"alternate material Fast optical divergence");
        }
        p=params();p.film_profile="fujifilm_velvia_100";p.scan_film=1;
        const auto slide=render(e,f,w,h,p,"positive-slide-zero");
        p.enlarger_lens_blur=20;
        require(exact(slide,render(e,f,w,h,p,"positive-slide-lens")),"slide should not invoke enlarger");
        // Contrast-mask prepass and the subsequent optical projection must
        // read the same full-frame context on each band.
        p=params();p.enlarger_lens_blur=20;p.contrast_mask_active=1;
        p.contrast_mask_highlights=.5f;p.contrast_mask_shadows=.25f;
        auto cm=render(e,f,w,h,p,"contrast-mask-optics-full");
        auto cb=render(e,f,w,h,p,"contrast-mask-optics-banded",true);
        std::printf("BAND contrast-mask max=%.9g rms=%.9g\n",maxdiff(cm,cb),rms(cm,cb));
        require(maxdiff(cm,cb)<.001&&rms(cm,cb)<.0001,"contrast mask optical seam");
        // IIR support and stacked scanner blur at a high sampling density;
        // odd dimensions keep the last partial band and real borders.
        const int iw=97,ih=1601;const auto hi=frame(iw,ih);
        p=params();p.film_format_mm=5.79f;p.enlarger_lens_blur=20;
        p.scanner_lens_blur=1.4f;
        const auto full=render(e,hi,iw,ih,p,"iir+scan-full");
        const auto bands=render(e,hi,iw,ih,p,"iir+scan-banded",true);
        std::printf("BAND IIR+scan max=%.9g rms=%.9g\n",maxdiff(full,bands),rms(full,bands));
        require(maxdiff(full,bands)<.001 && rms(full,bands)<.0001,"enlarger IIR seam");
        // Preview cache: editing only enlarger optics must invalidate print
        // density but returning to zero must return the historical bytes.
        p=params();p.disable_buffer_memos=0;p.preview_max_size=1000;
        const auto p0=render(e,f,w,h,p,"preview-zero",false,true);
        p.enlarger_lens_blur=20;
        const auto p1=render(e,f,w,h,p,"preview-active",false,true);
        p.enlarger_lens_blur=0;
        const auto p2=render(e,f,w,h,p,"preview-zero-again",false,true);
        require(maxdiff(p0,p1)>.015 && exact(p0,p2),"print memo identity/refusal");
        // Spatial lens blur is stripped from the pointwise .cube export.
        auto bake=[&](spk_params pp) {
            size_t needed=0;
            require(spk_bake_cube_lut(e,&pp,9,0,nullptr,0,&needed)==SPK_OK,"LUT size");
            std::vector<char> out(needed);require(spk_bake_cube_lut(e,&pp,9,0,out.data(),out.size(),&needed)==SPK_OK,"LUT bake");
            return out;
        };
        p=params();const auto lut0=bake(p);p.enlarger_lens_blur=20;
        require(lut0==bake(p),"spatial optical PSF baked into colour LUT");
        std::printf("LUT colour lattice unchanged with spatial lens control\n");
        // Real public-photo case, not required for the synthetic independent
        // optical oracle. Same frozen picture in both source libraries.
        if(argc>=4&&std::string(argv[3])!="-") {
            const int pw=384,ph=512;
            std::vector<float> photo(size_t(pw)*ph*3);
            std::ifstream input(argv[3],std::ios::binary);
            require(bool(input.read(reinterpret_cast<char*>(photo.data()),photo.size()*sizeof(float))),"short public photo");
            p=params();p.film_format_mm=8.0f;
            auto clean=render(e,photo,pw,ph,p,"public-indoor-no-optics");
            p.enlarger_lens_blur=20;
            auto soft=render(e,photo,pw,ph,p,"public-indoor-optics");
            require(maxdiff(clean,soft)>.003,"public photo is unaffected");
            std::printf("PHOTO optical max=%.9g rms=%.9g\n",maxdiff(clean,soft),rms(clean,soft));
            write(dest+"/photo-zero.f32",clean);write(dest+"/photo-optical.f32",soft);
            p.fast_render=1;
            auto fastOpt=render(e,photo,pw,ph,p,"public-indoor-fast-optics");
            p.enlarger_lens_blur=0;
            auto fastZero=render(e,photo,pw,ph,p,"public-indoor-fast-zero");
            const double m0=maxdiff(clean,fastZero),r0=rms(clean,fastZero);
            const double m1=maxdiff(soft,fastOpt),r1=rms(soft,fastOpt);
            std::printf("PHOTO FAST_EXACT zero_max=%.9g zero_rms=%.9g optic_max=%.9g optic_rms=%.9g\n",m0,r0,m1,r1);
            require(m1<std::max(.003,2*m0+1e-5)&&r1<std::max(.0003,1.5*r0+2e-5),"real picture Fast optical bound");
            write(dest+"/photo-fast-optical.f32",fastOpt);
        }
        if(argc==5&&std::string(argv[4])=="gpu") {
            // Actual Vulkan spectral integral + same CPU physical PSF; not
            // shader-only logic or an unobserved CPU fallback.
            p=params();p.enlarger_lens_blur=20;
            const int gw=257,gh=513;const auto gf=frame(gw,gh);
            const auto cpu=render(e,gf,gw,gh,p,"gpu-control-cpu");
            const uint64_t print0=spk_gpu_print_frames(),scan0=spk_gpu_scan_frames();
            p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
            const auto gpu=render(e,gf,gw,gh,p,"gpu-real-print");
            const uint64_t prints=spk_gpu_print_frames()-print0,scans=spk_gpu_scan_frames()-scan0;
            std::printf("GPU print_frames=%llu scan_frames=%llu max=%.9g rms=%.9g\n",
                (unsigned long long)prints,(unsigned long long)scans,maxdiff(cpu,gpu),rms(cpu,gpu));
            require(prints>0&&scans>0,"GPU test fell back or did not engage");
            require(maxdiff(cpu,gpu)<.002 && rms(cpu,gpu)<.0003,"GPU/CPU optical divergence");
            p.gpu_export=SPK_GPU_EXPORT_OFF;p.fast_render=1;
            const auto fastcpu=render(e,gf,gw,gh,p,"gpu-control-fast-cpu");
            const uint64_t fastPrint0=spk_gpu_print_frames(),fastScan0=spk_gpu_scan_frames();
            p.gpu_export=SPK_GPU_EXPORT_CPU_NOISE;
            const auto fastgpu=render(e,gf,gw,gh,p,"gpu-real-fast-print");
            const uint64_t fp=spk_gpu_print_frames()-fastPrint0,fs=spk_gpu_scan_frames()-fastScan0;
            std::printf("GPU FAST print_frames=%llu scan_frames=%llu max=%.9g rms=%.9g\n",
                (unsigned long long)fp,(unsigned long long)fs,maxdiff(fastcpu,fastgpu),rms(fastcpu,fastgpu));
            require(fp>0&&fs>0,"Fast GPU optical route not engaged");
            require(maxdiff(fastcpu,fastgpu)<.005&&rms(fastcpu,fastgpu)<.0006,"Fast GPU optical divergence");
        }
#endif
        spk_engine_destroy(e);
        return 0;
    }catch(const std::exception& ex){std::fprintf(stderr,"FAIL %s\n",ex.what());return 1;}
}
