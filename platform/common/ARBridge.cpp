/* Argentroom — non-JNI bridge to the real spectral engine. GPL-3.0-or-later. */
#include "ARBridge.h"
#include "DisplayPacking.h"
#include "CreativeGradeParallel.h"
#include "CreativeWhiteBalance.h"
#include "OrthogonalRotation.h"
#include "NativeToneCurveMath.h"
#include "NativeDevelopment.h"
#include "spektra.h"
#include "profiles/profile.h"
#include "model/color_output.h"
#include "runtime/stages/crop_resize.h"
#if defined(AR_ENABLE_RAW)
#include "raw_decoder.h"
#include "RawReferenceByte.h"
#endif
#include <algorithm>
#include <atomic>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <limits>
#include <map>
#include <memory>
#include <mutex>
#include <new>
#include <stdexcept>
#include <string>
#include <vector>
#include <sys/stat.h>
#include <unistd.h>
#include <fcntl.h>

struct ARProfileMeta { bool positive,monochrome; std::string targetPrint; };
struct ARContext {
    std::string assets;
    // Only profile metadata, not another copy of the large spectral arrays.
    // Accessed exclusively while the existing context render lock is held.
    std::map<std::string,ARProfileMeta> profileMeta;
    spk_engine* engine = nullptr;
    std::mutex lock;
    ~ARContext() { if(engine) spk_engine_destroy(engine); }
};
struct ARCancel { std::atomic<bool> cancelled{false}; };
struct ARLinearRaw {
#if defined(AR_ENABLE_RAW)
    argentroom::DecodedFloatBuffer rgb;
    enum class State { Original, CreativePrepared, Consumed };
    State state=State::Original;
    float preparedTemperature=0,preparedTint=0;
    int preparedRotation=0;
    mutable std::mutex ownership;
#endif
    int width=0,height=0;
};
namespace {
thread_local std::string last_error;
constexpr uint64_t max_pixels = 24'000'000u;
int32_t fail(int32_t code,const char* error) {
    last_error=error?error:"native film engine failure";return code;
}
bool id_ok(const char* s) {
    if(!s) return false;
    size_t n=0;
    for(;n<=100 && s[n];++n) {
        const unsigned char c=s[n];
        if(!((c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='_'||c=='-'))
            return false;
    }
    return n>0&&n<=100;
}
int cancelled(void* p) {
    return p && static_cast<ARCancel*>(p)->cancelled.load(std::memory_order_relaxed);
}
struct ImageGuard {
    spk_image image{};
    ~ImageGuard(){spk_image_free(&image);}
};
}
namespace {
static_assert(AR_TONE_POINTS==SPK_TONE_MAX_PTS);
void install_curve(const ARToneCurve& raw,spk_params& p){
    p.tone_curve_active=raw.active;
    if(!raw.active)return;
    const auto master=ar_curve::compose_master(ar_curve::from_state(raw,0),raw.contrast);
    p.tone_curve_master_n=master.count;
    for(int i=0;i<master.count;++i){p.tone_curve_master_x[i]=master.points[i].x;p.tone_curve_master_y[i]=master.points[i].y;}
    for(int c=1;c<AR_TONE_CHANNELS;++c){
        p.tone_curve_rgb_n[c-1]=raw.count[c];
        for(int i=0;i<raw.count[c];++i){p.tone_curve_rgb_x[c-1][i]=raw.x[c][i];p.tone_curve_rgb_y[c-1][i]=raw.y[c][i];}
    }
}
const ARProfileMeta& profile_meta(ARContext* context,const std::string& id){
    auto found=context->profileMeta.find(id);
    if(found!=context->profileMeta.end())return found->second;
    if(context->profileMeta.size()>=256)throw std::runtime_error("too many distinct profile identifiers");
    const auto loaded=spk::load_profile_file(context->assets+"/profiles/"+id+".json");
    return context->profileMeta.emplace(id,ARProfileMeta{loaded.is_positive(),loaded.is_monochrome(),loaded.target_print}).first->second;
}
// This operation uses the actual linear input; no gamma encoding, 8-bit
// conversion, or thumbnail occurs before the spectral development.
int32_t render_rgb(ARContext* context, spk_image source, const AROptions& o,
                   bool encoded_input, ARCancel* cancel, ARImage* out) {
    if(!id_ok(o.film_id)||(o.print_id&&*o.print_id&&!id_ok(o.print_id))||
        !std::isfinite(o.film_ev)||o.film_ev<-8.f||o.film_ev>8.f||
        !std::isfinite(o.print_ev)||o.print_ev<-8.f||o.print_ev>8.f||
        !std::isfinite(o.halation_amount)||o.halation_amount<0.f||o.halation_amount>4.f||
        !std::isfinite(o.headroom_ev)||o.headroom_ev<0.f||o.headroom_ev>8.f||
        !std::isfinite(o.camera_highlights)||std::abs(o.camera_highlights)>100.f||
        !std::isfinite(o.camera_shadows)||std::abs(o.camera_shadows)>100.f||
        !std::isfinite(o.camera_whites)||std::abs(o.camera_whites)>100.f||
        !std::isfinite(o.camera_blacks)||std::abs(o.camera_blacks)>100.f||
        (o.print_extended_range!=0&&o.print_extended_range!=1)||
        o.output_route<AR_ROUTE_LEGACY_AUTO||o.output_route>AR_ROUTE_DI||
        (o.digital_blue_compensation!=0&&o.digital_blue_compensation!=1)||
        !ar_grade::valid(o.grade_saturation,o.grade_vibrance,o.grade_gamut)||o.grade_worker_limit<0||o.grade_worker_limit>3||
        !std::isfinite(o.enlarger_lens_blur_um)||o.lens_blur_model<0||o.lens_blur_model>1||
        (o.lens_blur_model==1&&(o.enlarger_lens_blur_um<0||o.enlarger_lens_blur_um>20))||
        o.print_midgray_model<0||o.print_midgray_model>1||
        !(o.film_gamma==0||(std::isfinite(o.film_gamma)&&o.film_gamma>=.05f&&o.film_gamma<=3.f))||
        !(o.print_gamma==0||(std::isfinite(o.print_gamma)&&o.print_gamma>=.05f&&o.print_gamma<=3.f))||
        !ar_wb::valid(o.creative_temperature,o.creative_tint)||!ar_turn::valid(o.manual_rotation)||!ar_curve::valid_state(o.tone_curve)||
        ar_development::stored(AR_DEVELOPMENT_FILM,o.film_development_seconds)<0||
        ar_development::stored(AR_DEVELOPMENT_PRINT,o.print_development_seconds)<0)
        return fail(SPK_ERR_BAD_ARGS,"invalid film recipe");
    std::lock_guard<std::mutex> guard(context->lock);
    if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"render cancelled");
    const auto& film=profile_meta(context,o.film_id);
    const bool direct=o.output_route==AR_ROUTE_DIRECT_SCAN||
        (o.output_route==AR_ROUTE_LEGACY_AUTO&&film.positive);
    const bool di=o.output_route==AR_ROUTE_DI;
    const bool printing=!direct&&!di;
    if(di&&film.positive)
        return fail(SPK_ERR_BAD_ARGS,"digital intermediate requires a negative film");
    const std::string paper=o.print_id&&*o.print_id?o.print_id:film.targetPrint;
    if(printing&&!id_ok(paper.c_str()))
        return fail(SPK_ERR_PROFILE_INVALID,"physical print requires a valid target paper");
    if(printing&&film.monochrome){
        const auto& target=profile_meta(context,paper);
        if(!target.monochrome)
            return fail(SPK_ERR_PROFILE_INVALID,"silver negative requires compatible monochrome printing stock");
    }
    if(di&&!id_ok((film.targetPrint.empty()?paper:film.targetPrint).c_str()))
        return fail(SPK_ERR_PROFILE_INVALID,"digital intermediate requires genuine target printing density");
    spk_params p{};
    spk_default_params(&p);
    // Same shared scan-stage tone curve as the Android native engine;
    // contrast is composed under the user's raw master points exactly.
    install_curve(o.tone_curve,p);
    // Keep canonical IDs for route/compatibility/UI and only resolve the
    // two actual timed asset families at the optical render boundary.
    std::string effectiveFilm,effectivePaper;
    if(ar_development::stored(AR_DEVELOPMENT_FILM,o.film_development_seconds)>0&&
       ar_development::supported(AR_DEVELOPMENT_FILM,o.film_id))
        effectiveFilm=ar_development::asset(AR_DEVELOPMENT_FILM,o.film_id,o.film_development_seconds);
    if(printing&&ar_development::stored(AR_DEVELOPMENT_PRINT,o.print_development_seconds)>0&&
       ar_development::supported(AR_DEVELOPMENT_PRINT,paper))
        effectivePaper=ar_development::asset(AR_DEVELOPMENT_PRINT,paper,o.print_development_seconds);
    // No additional allocation in the ordinary/default or dormant path.
    p.film_profile=effectiveFilm.empty()?o.film_id:effectiveFilm.c_str();
    p.print_profile=effectivePaper.empty()?(paper.empty()?"kodak_2383":paper.c_str()):effectivePaper.c_str();
    p.scan_film=direct?1:0;
    p.digital_intermediate=di?1:0;
    p.digital_intermediate_blue_compensation=o.digital_blue_compensation;
    p.input_cctf_decoding=encoded_input?1:0;
    p.output_color_space=SPK_CS_SRGB;
    p.output_cctf_encoding=1;
    p.exposure_compensation_ev=o.film_ev;
    p.print_exposure=std::exp2(o.print_ev);
    p.extended_dynamic_range=o.print_extended_range;
    p.density_curve_gamma=o.film_gamma==0?1:o.film_gamma;
    if(printing){
        p.print_density_curve_gamma=o.print_gamma==0?1:o.print_gamma;
        p.print_midgray_reference_model=o.print_midgray_model;
        p.enlarger_lens_blur=o.lens_blur_model==1?o.enlarger_lens_blur_um:0;
    }
    p.fast_render=o.fast?1:0;
    p.grain_active=o.grain?1:0;
    p.auto_exposure=o.auto_exposure?1:0;
    p.halation_halation_amount=o.halation_amount;
    p.halation_headroom_ev=o.headroom_ev;
    p.camera_tone_highlights=o.camera_highlights;
    p.camera_tone_shadows=o.camera_shadows;
    p.camera_tone_whites=o.camera_whites;
    p.camera_tone_blacks=o.camera_blacks;
    p.gpu_export=SPK_GPU_EXPORT_OFF;
    int32_t expected_w=source.width,expected_h=source.height;
    if(o.crop_active){
        const double center[]={o.crop_center_x,o.crop_center_y};
        const double size[]={o.crop_size_x,o.crop_size_y};
        for(int i=0;i<2;++i)if(!std::isfinite(center[i])||center[i]<0||center[i]>1||
            !std::isfinite(size[i])||size[i]<=0||size[i]>1)
            return fail(SPK_ERR_BAD_ARGS,"invalid crop geometry");
        int x=0,y=0;
        spk::crop_box(source.height,source.width,center,size,&y,&x,&expected_h,&expected_w);
        if(expected_h<1||expected_w<1)return fail(SPK_ERR_BAD_ARGS,"crop is smaller than one actual source pixel");
        // Let the shared engine meter the uncropped input first, then crop.
        // Never pre-crop and thereby change exposure metering or grain scale.
        p.crop=1;p.crop_center[0]=o.crop_center_x;p.crop_center[1]=o.crop_center_y;
        p.crop_size[0]=o.crop_size_x;p.crop_size[1]=o.crop_size_y;
    }
    if(o.frame_format&&*o.frame_format){
        if(!id_ok(o.frame_format)||!std::isfinite(o.frame_fog)||o.frame_fog<0||o.frame_fog>4||
           !std::isfinite(o.frame_leaks)||o.frame_leaks<0||o.frame_leaks>4)
            return fail(SPK_ERR_BAD_ARGS,"invalid physical film edge");
        p.overscan_active=1;
        p.overscan_format=o.frame_format;
        p.overscan_preserve_composition=1;
        p.overscan_fog=o.frame_fog;
        p.overscan_leaks=o.frame_leaks;
        // The canvas predictor accepts prepared scene dimensions only.
        // Preserve real engine crop for the render, but query the crop's size.
        spk_params canvas=p;canvas.crop=0;
        // The core routes an active negative DI through scan_film with the
        // film itself as the scanned profile. The public canvas API accepts
        // physical scan geometry, not a DI request. Mirror ONLY this routing
        // for the bounds query; the actual render retains the genuine DI.
        if(di){canvas.scan_film=1;canvas.digital_intermediate=0;}
        const int32_t scene_w=expected_w,scene_h=expected_h;
        auto rc=spk_query_film_edge_canvas(context->engine,&canvas,scene_w,scene_h,&expected_w,&expected_h);
        if(rc!=SPK_OK)return fail(rc,spk_last_error_message());
        if(expected_w<1||expected_h<1||uint64_t(expected_w)*expected_h>max_pixels)
            return fail(SPK_ERR_OOM,"physical film edge exceeds the current 24 MP canvas limit; choose a smaller source size");
    }
    ImageGuard rendered;
    auto rc=spk_simulate_cancellable(context->engine,&source,&p,&rendered.image,cancelled,cancel);
    if(rc!=SPK_OK)return fail(rc,spk_last_error_message());
    if(!rendered.image.data||rendered.image.width<1||rendered.image.height<1)
        return fail(SPK_ERR_INTERNAL,"empty film engine output");
    if(rendered.image.width!=expected_w||rendered.image.height!=expected_h)
        return fail(SPK_ERR_INTERNAL,"physical film canvas differs from the admitted geometry");
    uint64_t n=static_cast<uint64_t>(rendered.image.width)*rendered.image.height;
    if(n>max_pixels)return fail(SPK_ERR_OOM,"film output exceeds buffer limit");
    // The C ABI handed us unique malloc/free ownership of a completed
    // final frame, not cached density, an immutable RAW input or a borrowed
    // intermediate. Compact in place with precisely the existing byte rule.
    // This avoids a second whole-image RGBA allocation during conversion.
    const ar_grade::Controls grade{o.grade_saturation,o.grade_vibrance,o.grade_gamut};
    if(!ar_grade::compact_for_render(rendered.image.data,static_cast<size_t>(n),grade,cancelled,cancel,o.grade_worker_limit))
        return fail(SPK_ERR_CANCELLED,"render cancelled");
    const int32_t w=rendered.image.width,h=rendered.image.height;
    auto* packed=ar_display::shrink(rendered.image.data,static_cast<size_t>(n));
    // realloc may have moved the allocation. Detach the old descriptor
    // immediately, then use exactly the same free-compatible ARImage ABI.
    rendered.image.data=nullptr;
    std::unique_ptr<uint8_t,decltype(&std::free)> encoded(packed,&std::free);
    if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"render cancelled");
    *out=ARImage{encoded.release(),w,h,static_cast<size_t>(n)*4u};
    last_error.clear();return SPK_OK;
}
}
extern "C" {
ARContext* ar_create(const char* dir) {
    try {
        if(!dir || !*dir){fail(SPK_ERR_BAD_ARGS,"missing bundled engine assets");return nullptr;}
        auto context=std::make_unique<ARContext>();
        context->assets=dir;
        auto rc=spk_engine_create(dir,&context->engine);
        if(rc!=SPK_OK){fail(rc,spk_last_error_message());return nullptr;}
        last_error.clear();return context.release();
    } catch(const std::bad_alloc&){fail(SPK_ERR_OOM,"engine allocation failed");return nullptr;}
    catch(const std::exception& e){fail(SPK_ERR_INTERNAL,e.what());return nullptr;}
    catch(...){fail(SPK_ERR_INTERNAL,"engine initialization failed");return nullptr;}
}
void ar_destroy(ARContext* c){delete c;}
int32_t ar_display_histogram(const uint8_t* rgba,size_t byte_count,int32_t width,int32_t height,
                            uint32_t max_samples,ARDisplayHistogram* histogram){
    if(!histogram)return SPK_ERR_BAD_ARGS;
    *histogram={};
    if(!rgba||width<1||height<1||max_samples<1)return SPK_ERR_BAD_ARGS;
    const uint64_t count=uint64_t(width)*uint64_t(height);
    if(count>max_pixels||byte_count!=count*4)return SPK_ERR_BAD_ARGS;
    // Exact preview when admitted; on larger displayed canvases use a
    // deterministic evenly-spaced sample with a bounded iteration count.
    const uint64_t n=std::min<uint64_t>(count,max_samples);
    for(uint64_t k=0;k<n;++k){
        const auto* px=rgba+4*((k*count+count/2)/n);
        const uint32_t r=px[0],g=px[1],b=px[2];
        const uint32_t y=(54*r+183*g+19*b+128)>>8;
        ++histogram->red[r>>2];++histogram->green[g>>2];
        ++histogram->blue[b>>2];++histogram->luma[y>>2];
        ++histogram->samples;
        if(std::max({r,g,b})<=5)++histogram->near_black;
        if(std::min({r,g,b})>=250)++histogram->near_white;
        if(std::max({r,g,b})>=250)++histogram->any_high_channel;
    }
    return 0;
}
void ar_default_options(AROptions* o){
    if(o)*o=AROptions{"fujifilm_velvia_100",nullptr,0.f,0.f,1.f,4.f,1,0,1,0.f,0.f,0.f,0.f,nullptr,0.f,0.f};
}
int32_t ar_crop_rect(int32_t w,int32_t h,float cx,float cy,float sx,float sy,
                     int32_t* x,int32_t* y,int32_t* cw,int32_t* ch){
    if(!x||!y||!cw||!ch||w<1||h<1||w>20000||h>20000)return SPK_ERR_BAD_ARGS;
    const double center[]={cx,cy},size[]={sx,sy};
    for(int i=0;i<2;++i)if(!std::isfinite(center[i])||center[i]<0||center[i]>1||
        !std::isfinite(size[i])||size[i]<=0||size[i]>1)return SPK_ERR_BAD_ARGS;
    spk::crop_box(h,w,center,size,y,x,ch,cw);
    return (*cw>0&&*ch>0)?SPK_OK:SPK_ERR_BAD_ARGS;
}
ARCancel* ar_cancel_create(){return new(std::nothrow) ARCancel;}
void ar_cancel_request(ARCancel* c){if(c)c->cancelled.store(true,std::memory_order_relaxed);}
void ar_cancel_destroy(ARCancel* c){delete c;}
const char* ar_last_error(){return last_error.c_str();}
void ar_image_free(ARImage* image){if(image){std::free(image->rgba);*image=ARImage{};}}
// XYZ D65 -> Bradford D50 -> ROMM, composed with the linear sRGB primaries.
// Use the same matrix on extended components. Never saturate at this boundary.
static void to_romm(float r,float g,float b,float* dst){
    dst[0]=0.529280406f*r+0.330152986f*g+0.140566608f*b;
    dst[1]=0.098366222f*r+0.873463955f*g+0.028169824f*b;
    dst[2]=0.016875341f*r+0.117659414f*g+0.865465245f*b;
}
int32_t ar_pack_linear_romm(float* rgba,size_t count){
    if(!rgba||!count||count%4||count/4>max_pixels)
        return fail(SPK_ERR_BAD_ARGS,"invalid JPEG buffer");
    for(size_t i=0;i<count/4;++i){
        const auto* s=rgba+4*i;
        if(s[3]!=1.f||!std::isfinite(s[0])||!std::isfinite(s[1])||!std::isfinite(s[2]))
            return fail(SPK_ERR_BAD_ARGS,"invalid opaque JPEG sample");
        to_romm(s[0],s[1],s[2],rgba+3*i);
    }
    last_error.clear();
    return SPK_OK;
}
static int32_t validate_linear_input(ARContext* context,const float* rgb,size_t count,int32_t w,int32_t h,
                                     const AROptions* options,ARCancel* cancel){
    if(!context||!rgb||!options||w<1||h<1||count>3*max_pixels||uint64_t(w)*h*3!=count)
        return fail(SPK_ERR_BAD_ARGS,"invalid linear RGB buffer");
    if(!ar_wb::valid(options->creative_temperature,options->creative_tint)||!ar_turn::valid(options->manual_rotation))
        return fail(SPK_ERR_BAD_ARGS,"invalid creative white balance or manual rotation");
    for(size_t i=0;i<count;++i){
        if((i&0x7fffu)==0&&cancelled(cancel))return fail(SPK_ERR_CANCELLED,"render cancelled");
        if(!std::isfinite(rgb[i]))return fail(SPK_ERR_BAD_ARGS,"nonfinite linear sample");
    }
    return SPK_OK;
}
int32_t ar_render_linear_romm(ARContext* context,const float* rgb,size_t count,int32_t w,int32_t h,
                              const AROptions* options,ARCancel* cancel,ARImage* out){
    if(!out)return fail(SPK_ERR_BAD_ARGS,"missing output");
    *out=ARImage{};
    try {
        const auto rc=validate_linear_input(context,rgb,count,w,h,options,cancel);
        if(rc!=SPK_OK)return rc;
        const int turn=options->manual_rotation;
        if(turn==0&&ar_wb::neutral(options->creative_temperature,options->creative_tint)){
            // The legacy engine descriptor has a mutable pointer but reads the input only.
            return render_rgb(context,spk_image{const_cast<float*>(rgb),w,h,SPK_CS_PROPHOTO},
                              *options,false,cancel,out);
        }
        if(count/3>ar_wb::max_borrowed_pixels)
            return fail(SPK_ERR_OOM,"rotation or creative white balance requires disposable storage for a large source");
        std::unique_ptr<float,decltype(&std::free)> scratch(static_cast<float*>(std::malloc(count*sizeof(float))),&std::free);
        if(!scratch)return fail(SPK_ERR_OOM,"creative white balance proxy allocation failed");
        if(turn==0)std::memcpy(scratch.get(),rgb,count*sizeof(float));
        else if(!ar_turn::copy<float,3>(rgb,scratch.get(),w,h,count/3,turn,[&]{return cancelled(cancel);}))
            return fail(SPK_ERR_CANCELLED,"rotation cancelled");
        if(ar_turn::swaps_axes(turn))std::swap(w,h);
        if(!ar_wb::apply(scratch.get(),count/3,options->creative_temperature,options->creative_tint,cancelled,cancel))
            return fail(SPK_ERR_CANCELLED,"creative white balance cancelled");
        return render_rgb(context,spk_image{scratch.get(),w,h,SPK_CS_PROPHOTO},*options,false,cancel,out);
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"linear RGB allocation failed");}
    catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"linear RGB development failed");}
}
int32_t ar_render_linear_romm_disposable(ARContext* context,float* rgb,size_t count,int32_t w,int32_t h,
                                        const AROptions* options,ARCancel* cancel,ARImage* out){
    if(!out)return fail(SPK_ERR_BAD_ARGS,"missing output");
    *out={};
    try{
        const auto rc=validate_linear_input(context,rgb,count,w,h,options,cancel);
        if(rc!=SPK_OK)return rc;
        const int turn=options->manual_rotation;
        if(turn!=0&&!ar_turn::in_place<float,3>(rgb,w,h,count/3,turn,[&]{return cancelled(cancel);}))
            return fail(SPK_ERR_CANCELLED,"disposable rotation cancelled");
        if(ar_turn::swaps_axes(turn))std::swap(w,h);
        if(!ar_wb::apply(rgb,count/3,options->creative_temperature,options->creative_tint,cancelled,cancel))
            return fail(SPK_ERR_CANCELLED,"creative white balance cancelled");
        return render_rgb(context,spk_image{rgb,w,h,SPK_CS_PROPHOTO},*options,false,cancel,out);
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"linear RGB allocation failed");}
    catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"disposable linear RGB development failed");}
}
int32_t ar_prepare_linear_romm_creative(float* rgb,size_t count,float temperature,float tint,ARCancel* cancel){
    if(!rgb||!count||count%3||count/3>max_pixels||!ar_wb::valid(temperature,tint))
        return fail(SPK_ERR_BAD_ARGS,"invalid private linear creative white balance buffer");
    if(!ar_wb::apply(rgb,count/3,temperature,tint,cancelled,cancel))
        return fail(SPK_ERR_CANCELLED,"creative white balance cancelled");
    last_error.clear();return SPK_OK;
}
int32_t ar_prepare_linear_romm_rotation(float* rgb,size_t count,int32_t w,int32_t h,int32_t degrees,ARCancel* cancel){
    if(!rgb||w<1||h<1||uint64_t(w)*h*3!=count||count/3>max_pixels||!ar_turn::valid(degrees))
        return fail(SPK_ERR_BAD_ARGS,"invalid exclusive linear rotation");
    try{
        if(!ar_turn::in_place<float,3>(rgb,w,h,count/3,degrees,[&]{return cancelled(cancel);}))
            return fail(SPK_ERR_CANCELLED,"proof rotation cancelled");
        last_error.clear();return SPK_OK;
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"proof rotation allocation failed");}
    catch(...){return fail(SPK_ERR_INTERNAL,"proof rotation failed");}
}
// Source primaries composed into extended-linear sRGB D65, following the
// primary chromaticities and transfer functions in W3C CSS Color 4 §19.
// Negative/non-displayable coordinates are intentional; never clip here.
static void jpeg_to_romm(float r,float g,float b,int encoding,float* dst){
    if(encoding==2){
        to_romm(1.22494018f*r-0.22494018f*g,
               -0.04205695f*r+1.04205695f*g,
               -0.01963755f*r-0.07863605f*g+1.09827360f*b,dst);
    }else if(encoding==3){
        to_romm(1.39835574f*r-0.39835574f*g,g,
               -0.04292899f*g+1.04292899f*b,dst);
    }else to_romm(r,g,b,dst);
}
static int32_t render_bytes(int encoding,ARContext* context,const uint8_t* rgba,size_t bytes,int32_t w,int32_t h,
                  const AROptions* options,ARCancel* cancel,ARImage* out){
    if(!out)return fail(SPK_ERR_BAD_ARGS,"missing output");
    *out=ARImage{};
    if(!context||!rgba||!options||w<1||h<1||encoding<0||encoding>3)
        return fail(SPK_ERR_BAD_ARGS,"invalid input image or encoding");
    const bool jpeg=encoding!=0;
    if(!ar_wb::valid(options->creative_temperature,options->creative_tint)||!ar_turn::valid(options->manual_rotation))
        return fail(SPK_ERR_BAD_ARGS,"invalid creative white balance or manual rotation");
    if(!jpeg&&!ar_wb::neutral(options->creative_temperature,options->creative_tint))
        return fail(SPK_ERR_BAD_ARGS,"creative white balance requires actual color-managed linear RAW or JPEG");
    const uint64_t pixels=static_cast<uint64_t>(w)*static_cast<uint64_t>(h);
    if(pixels>max_pixels||pixels*4u!=bytes)
        return fail(SPK_ERR_BAD_ARGS,"invalid or excessive pixel count; choose a smaller output size");
    try {
        std::vector<float> rgb(static_cast<size_t>(pixels)*3u);
        float lut[256];
        if(jpeg)for(int i=0;i<256;++i){
            const double x=i/255.;
            lut[i]=static_cast<float>(encoding==3 ? std::pow(x,563.0/256.0)
                : (x<=0.04045 ? x/12.92 : std::pow((x+0.055)/1.055,2.4)));
        }
        const int turn=options->manual_rotation;
        for(size_t i=0;i<pixels;++i){
            if((i&0x7fffu)==0&&cancelled(cancel))return fail(SPK_ERR_CANCELLED,"render cancelled");
            const size_t dst=turn==0?i:ar_turn::destination(i,w,h,turn);
            if(jpeg){
                const auto* s=rgba+4*i;
                if(s[3]!=255)return fail(SPK_ERR_BAD_ARGS,"opaque JPEG required");
                jpeg_to_romm(lut[s[0]],lut[s[1]],lut[s[2]],encoding,rgb.data()+3*dst);
                continue;
            }
            rgb[3*dst]=rgba[4*i]/255.f;rgb[3*dst+1]=rgba[4*i+1]/255.f;rgb[3*dst+2]=rgba[4*i+2]/255.f;
        }
        if(ar_turn::swaps_axes(turn))std::swap(w,h);
        AROptions oriented=*options;oriented.manual_rotation=0;
        if(jpeg)return ar_render_linear_romm_disposable(context,rgb.data(),rgb.size(),w,h,&oriented,cancel,out);
        return render_rgb(context,spk_image{rgb.data(),w,h,SPK_CS_SRGB},oriented,true,cancel,out);
    } catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"insufficient memory for this photo size");}
    catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"native film render failed");}
}
int32_t ar_render(ARContext* context,const uint8_t* rgba,size_t bytes,int32_t w,int32_t h,
                  const AROptions* options,ARCancel* cancel,ARImage* out){
    return render_bytes(false,context,rgba,bytes,w,h,options,cancel,out);
}
int32_t ar_render_jpeg_srgb(ARContext* context,const uint8_t* rgba,size_t bytes,int32_t w,int32_t h,
                  const AROptions* options,ARCancel* cancel,ARImage* out){
    return render_bytes(1,context,rgba,bytes,w,h,options,cancel,out);
}
int32_t ar_render_jpeg_color(ARContext* context,const uint8_t* rgba,size_t bytes,int32_t w,int32_t h,
                    int32_t encoding,const AROptions* options,ARCancel* cancel,ARImage* out){
    if(out)*out=ARImage{};
    if(encoding<1||encoding>3)return fail(SPK_ERR_BAD_ARGS,"unsupported JPEG colour encoding");
    return render_bytes(encoding,context,rgba,bytes,w,h,options,cancel,out);
}
int32_t ar_raw_available(void) {
#if defined(AR_ENABLE_RAW)
    return 1;
#else
    return 0;
#endif
}
void ar_default_raw_options(ARRawOptions* o){
    if(o)*o=ARRawOptions{1,2'000'000,1400,0,6504.0,1.0,0};
}
int32_t ar_decode_raw_fd(int32_t source_fd,int32_t scratch_fd,
                        const ARRawOptions* raw,ARCancel* cancel,ARRawInfo* info,ARLinearRaw** out){
    if(!out)return fail(SPK_ERR_BAD_ARGS,"missing RAW output");
    *out=nullptr;if(info)*info=ARRawInfo{};
#if !defined(AR_ENABLE_RAW)
    (void)source_fd;(void)scratch_fd;(void)raw;(void)cancel;
    return fail(SPK_ERR_INTERNAL,"native RAW support is not compiled in this build");
#else
    if(source_fd<0||scratch_fd<0||source_fd==scratch_fd||!raw||
       raw->white_balance<0||raw->white_balance>4||
       !std::isfinite(raw->temperature_k)||raw->temperature_k<1000.0||raw->temperature_k>12000.0||
       !std::isfinite(raw->tint)||raw->tint<0.2||raw->tint>1.8||raw->pixel_ceiling<1||
       raw->pixel_ceiling>static_cast<int32_t>(max_pixels)||raw->edge_ceiling<1||
       raw->edge_ceiling>16000)
        return fail(SPK_ERR_BAD_ARGS,"invalid RAW request");
    try {
        if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"RAW decode cancelled");
        argentroom::DecodeOptions d;
        d.whiteBalance=static_cast<argentroom::WhiteBalanceMode>(raw->white_balance);
        d.temperatureK=raw->temperature_k;d.tint=raw->tint;
        const double extent=raw->crop_active?std::max(raw->crop_size_x,raw->crop_size_y):1.;
        if(raw->crop_active&&(!std::isfinite(raw->crop_size_x)||!std::isfinite(raw->crop_size_y)||
            raw->crop_size_x<=0||raw->crop_size_x>1||raw->crop_size_y<=0||raw->crop_size_y>1))
            return fail(SPK_ERR_BAD_ARGS,"invalid RAW crop extent");
        // A deep crop needs genuine source samples. Use a real full decode
        // for deep preview, never upscale a small half-size proxy.
        d.halfSize=raw->preview!=0&&extent>.4;
        d.maxLongEdge=d.halfSize?(raw->crop_active?static_cast<int>(std::min(4096.,std::ceil(raw->edge_ceiling/extent))):raw->edge_ceiling):0;
        d.cancelFlag=cancel?&cancel->cancelled:nullptr;
        d.inputScratchFd=scratch_fd;d.admittedBytes=raw->admitted_bytes;
        // Deep preview may exceed a particular device's qualified full
        // sensor budget. Retry only a normal memory rejection with the real
        // half-size RAW path, on a seekable regular source and a verified
        // private emptyable scratch. Never retry export with reduced RAW.
        const off_t origin=lseek(source_fd,0,SEEK_CUR);
        auto r=argentroom::decodeFromFd(source_fd,d);
        if(!r.ok&&raw->preview&&raw->crop_active&&!d.halfSize&&
            r.status==argentroom::SFRAW_ERR_NO_MEMORY&&!cancelled(cancel)&&origin>=0){
            struct stat sourceStat{},scratchStat{};
            if(fstat(source_fd,&sourceStat)==0&&fstat(scratch_fd,&scratchStat)==0&&
                S_ISREG(sourceStat.st_mode)&&S_ISREG(scratchStat.st_mode)&&scratchStat.st_nlink==0&&
                !(sourceStat.st_dev==scratchStat.st_dev&&sourceStat.st_ino==scratchStat.st_ino)&&
                (fcntl(scratch_fd,F_GETFL)&O_ACCMODE)==O_RDWR&&
                lseek(source_fd,origin,SEEK_SET)==origin&&ftruncate(scratch_fd,0)==0&&lseek(scratch_fd,0,SEEK_SET)==0){
                d.halfSize=true;d.maxLongEdge=int(std::min(4096.,std::ceil(raw->edge_ceiling/extent)));
                r=argentroom::decodeFromFd(source_fd,d);
            }
        }
        if(info) *info=ARRawInfo{r.width,r.height,r.descriptor.effectiveBitsPerSample,
          r.descriptor.processedBitsPerSample,static_cast<int>(r.descriptor.pixelLayout),
          static_cast<int>(r.descriptor.packing),r.descriptor.containerCompression,
          r.descriptor.halfSizeRequested?1:0,r.descriptor.outputSubsampleStep,r.status,r.librawCode,
          r.descriptor.declaredBitsPerSample,static_cast<int32_t>(r.descriptor.linearizedMaximum),
          static_cast<int32_t>(r.descriptor.linearizationDistinctValues)};
        if(!r.ok){
            if(r.status==argentroom::SFRAW_ERR_CANCELLED)return fail(SPK_ERR_CANCELLED,r.error.c_str());
            if(r.status==argentroom::SFRAW_ERR_NO_MEMORY)return fail(SPK_ERR_OOM,r.error.c_str());
            return fail(SPK_ERR_BAD_ARGS,r.error.c_str());
        }
        if(r.width<1||r.height<1||r.rgb.size()!=static_cast<uint64_t>(r.width)*r.height*3u)
            return fail(SPK_ERR_INTERNAL,"invalid native RAW geometry");
        int w=r.width,h=r.height;
        double factor=std::min({1.,std::sqrt(double(raw->pixel_ceiling)/(double(w)*h)),
                               double(raw->edge_ceiling)/std::max(w,h)});
        if(raw->crop_active){
            double center[]={.5,.5},size[]={raw->crop_size_x,raw->crop_size_y};
            int row,col,ch,cw;spk::crop_box(h,w,center,size,&row,&col,&ch,&cw);
            if(cw<1||ch<1)return fail(SPK_ERR_BAD_ARGS,"crop has no source pixels");
            const double budget=raw->preview?12'000'000.:double(max_pixels);
            const int edge=raw->preview?4096:16000;
            factor=std::min({1.,std::sqrt(double(raw->pixel_ceiling)/(double(cw)*ch)),
                       double(raw->edge_ceiling)/std::max(cw,ch),
                       std::sqrt(budget/(double(w)*h)),double(edge)/std::max(w,h)});
        }
        int nw=std::max(1,int(std::floor(w*factor))),nh=std::max(1,int(std::floor(h*factor)));
        if(raw->crop_active){
            const double center[]={.5,.5},size[]={raw->crop_size_x,raw->crop_size_y};
            auto retained=[&](int width,int height){
                int row,col,ch,cw;spk::crop_box(height,width,center,size,&row,&col,&ch,&cw);
                return std::pair<int,int>(cw,ch);
            };
            auto fits=[&](int width,int height) {
                const auto box=retained(width,height);
                return uint64_t(box.first)*box.second<=uint64_t(raw->pixel_ceiling)&&
                    std::max(box.first,box.second)<=raw->edge_ceiling;
            };
            if(!fits(nw,nh)){
                // Integer crop rounding can overshoot a continuous scale by
                // a pixel row/column. Find the largest actual admissible
                // source size; never advertise a ceiling that we exceed.
                double lo=0.,hi=factor;
                for(int i=0;i<36;i++){
                    double mid=(lo+hi)*.5;
                    int x=std::max(1,int(std::floor(w*mid))),y=std::max(1,int(std::floor(h*mid)));
                    if(fits(x,y))lo=mid;else hi=mid;
                }
                nw=std::max(1,int(std::floor(w*lo)));nh=std::max(1,int(std::floor(h*lo)));
            }
            const auto actual=retained(nw,nh);
            if(actual.first<1||actual.second<1||!fits(nw,nh))
                return fail(SPK_ERR_BAD_ARGS,"crop cannot fit the requested real pixel ceiling");
        }
        // Fractional-area linear resampling, no source enlargement or proxy export.
        // Integrate the source pixel square over every destination footprint.
        if(nw!=w||nh!=h){
            argentroom::DecodedFloatBuffer scaled;
            scaled.allocateUninitialized(static_cast<size_t>(nw)*nh*3u);
            for(int y=0;y<nh;++y){
                if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"RAW resize cancelled");
                const double y0=double(y)*h/nh,y1=double(y+1)*h/nh;
                for(int x=0;x<nw;++x){
                    const double x0=double(x)*w/nw,x1=double(x+1)*w/nw;
                    double sum[3]={},weight=0.;
                    for(int iy=int(y0);iy<std::min(h,int(std::ceil(y1)));++iy)
                    for(int ix=int(x0);ix<std::min(w,int(std::ceil(x1)));++ix){
                        double a=(std::min(y1,iy+1.)-std::max(y0,double(iy)))*
                                 (std::min(x1,ix+1.)-std::max(x0,double(ix)));
                        size_t i=(static_cast<size_t>(iy)*w+ix)*3;
                        for(int c=0;c<3;++c)sum[c]+=a*r.rgb[i+c];weight+=a;
                    }
                    size_t i=(static_cast<size_t>(y)*nw+x)*3;
                    for(int c=0;c<3;++c)scaled[i+c]=static_cast<float>(sum[c]/weight);
                }
            }
            r.rgb=std::move(scaled);w=nw;h=nh;
        }
        auto buffer=std::make_unique<ARLinearRaw>();
        buffer->rgb=std::move(r.rgb);buffer->width=w;buffer->height=h;
        *out=buffer.release();last_error.clear();return SPK_OK;
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"insufficient memory for native RAW decode");}
    catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"native RAW decode failed");}
#endif
}
void ar_linear_raw_destroy(ARLinearRaw* raw){delete raw;}
#if defined(AR_ENABLE_RAW)
static bool prepared_matches(const ARLinearRaw* raw,const AROptions* o)noexcept{
    return raw->preparedTemperature==o->creative_temperature&&raw->preparedTint==o->creative_tint;
}
static bool valid_raw_storage(const ARLinearRaw* raw)noexcept{
    return raw->state!=ARLinearRaw::State::Consumed&&raw->width>0&&raw->height>0&&
        raw->rgb.data()&&raw->rgb.size()==size_t(raw->width)*raw->height*3;
}
#endif
uint64_t ar_linear_raw_pixel_count(const ARLinearRaw* raw){
#if defined(AR_ENABLE_RAW)
    if(!raw)return 0u;
    try{
        const std::lock_guard<std::mutex> owner(raw->ownership);
        return valid_raw_storage(raw)?uint64_t(raw->width)*raw->height:0u;
    }catch(...){return 0u;}
#else
    (void)raw;return 0u;
#endif
}
int32_t ar_prepare_linear_raw_creative(ARLinearRaw* raw,const AROptions* options,ARCancel* cancel){
#if defined(AR_ENABLE_RAW)
    if(!raw||!options||!ar_wb::valid(options->creative_temperature,options->creative_tint))
        return fail(SPK_ERR_BAD_ARGS,"invalid creative RAW preparation");
    try{
        std::lock_guard<std::mutex> owner(raw->ownership);
        if(!valid_raw_storage(raw))return fail(SPK_ERR_BAD_ARGS,"unavailable RAW storage");
        if(raw->state==ARLinearRaw::State::CreativePrepared){
            if(!prepared_matches(raw,options))return fail(SPK_ERR_BAD_ARGS,"prepared RAW uses a different creative white balance");
            return cancelled(cancel)?fail(SPK_ERR_CANCELLED,"render cancelled"):SPK_OK;
        }
        if(ar_wb::neutral(options->creative_temperature,options->creative_tint))
            return cancelled(cancel)?fail(SPK_ERR_CANCELLED,"render cancelled"):SPK_OK;
        if(!ar_wb::apply(raw->rgb.data(),raw->rgb.size()/3,options->creative_temperature,options->creative_tint,cancelled,cancel)){
            // A partially transformed scratch buffer is never reusable.
            raw->rgb.reset();raw->state=ARLinearRaw::State::Consumed;
            return fail(SPK_ERR_CANCELLED,"creative white balance cancelled");
        }
        raw->preparedTemperature=options->creative_temperature;raw->preparedTint=options->creative_tint;
        raw->state=ARLinearRaw::State::CreativePrepared;last_error.clear();return SPK_OK;
    }catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"creative RAW preparation failed");}
#else
    (void)raw;(void)options;(void)cancel;
    return fail(SPK_ERR_INTERNAL,"native RAW support is not compiled in this build");
#endif
}
int32_t ar_prepare_linear_raw_rotation(ARLinearRaw* raw,int32_t degrees,ARCancel* cancel){
#if defined(AR_ENABLE_RAW)
    if(!raw||!ar_turn::valid(degrees))return fail(SPK_ERR_BAD_ARGS,"invalid exclusive RAW rotation");
    try{
        std::lock_guard<std::mutex> owner(raw->ownership);
        if(!valid_raw_storage(raw))return fail(SPK_ERR_BAD_ARGS,"unavailable RAW storage");
        if(raw->preparedRotation!=0){
            if(raw->preparedRotation!=degrees)return fail(SPK_ERR_BAD_ARGS,"different prepared RAW rotation");
            return cancelled(cancel)?fail(SPK_ERR_CANCELLED,"proof rotation cancelled"):SPK_OK;
        }
        if(degrees==0)return cancelled(cancel)?fail(SPK_ERR_CANCELLED,"proof rotation cancelled"):SPK_OK;
        if(!ar_turn::in_place<float,3>(raw->rgb.data(),raw->width,raw->height,raw->rgb.size()/3,degrees,[&]{return cancelled(cancel);})){
            raw->rgb.reset();raw->state=ARLinearRaw::State::Consumed;
            return fail(SPK_ERR_CANCELLED,"proof rotation cancelled");
        }
        if(ar_turn::swaps_axes(degrees))std::swap(raw->width,raw->height);
        raw->preparedRotation=degrees;last_error.clear();return SPK_OK;
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"proof rotation allocation failed");}
    catch(...){return fail(SPK_ERR_INTERNAL,"proof rotation failed");}
#else
    (void)raw;(void)degrees;(void)cancel;return fail(SPK_ERR_INTERNAL,"native RAW support is not compiled");
#endif
}
int32_t ar_render_linear_raw(ARContext* context,const ARLinearRaw* raw,const AROptions* options,
                            ARCancel* cancel,ARImage* output){
    if(!output)return fail(SPK_ERR_BAD_ARGS,"missing image output");
    *output=ARImage{};
#if defined(AR_ENABLE_RAW)
    if(!context||!raw||!options||!ar_wb::valid(options->creative_temperature,options->creative_tint)||!ar_turn::valid(options->manual_rotation))
        return fail(SPK_ERR_BAD_ARGS,"missing decoded RAW or invalid recipe");
    try{
        const std::lock_guard<std::mutex> owner(raw->ownership);
        if(!valid_raw_storage(raw))return fail(SPK_ERR_BAD_ARGS,"unavailable RAW storage");
        const bool prepared=raw->state==ARLinearRaw::State::CreativePrepared;
        if(prepared&&!prepared_matches(raw,options))return fail(SPK_ERR_BAD_ARGS,"prepared RAW uses a different creative white balance");
        const bool creative=!prepared&&!ar_wb::neutral(options->creative_temperature,options->creative_tint);
        if(raw->preparedRotation!=0&&raw->preparedRotation!=options->manual_rotation)
            return fail(SPK_ERR_BAD_ARGS,"prepared RAW uses a different rotation");
        const int turn=raw->preparedRotation==0?options->manual_rotation:0;
        if(turn==0&&!creative){
            return render_rgb(context,spk_image{const_cast<float*>(raw->rgb.data()),raw->width,raw->height,SPK_CS_PROPHOTO},
                              *options,false,cancel,output);
        }
        if(raw->rgb.size()/3>ar_wb::max_borrowed_pixels)
            return fail(SPK_ERR_OOM,"rotation or creative white balance requires disposable storage for a large RAW proxy");
        // Same immutable decoded source, bounded extra proxy only when asked.
        std::unique_ptr<float,decltype(&std::free)> scratch(static_cast<float*>(std::malloc(raw->rgb.size()*sizeof(float))),&std::free);
        if(!scratch)return fail(SPK_ERR_OOM,"creative white balance proxy allocation failed");
        if(turn==0)std::memcpy(scratch.get(),raw->rgb.data(),raw->rgb.size()*sizeof(float));
        else if(!ar_turn::copy<float,3>(raw->rgb.data(),scratch.get(),raw->width,raw->height,raw->rgb.size()/3,turn,[&]{return cancelled(cancel);}))
            return fail(SPK_ERR_CANCELLED,"RAW rotation cancelled");
        if(creative&&!ar_wb::apply(scratch.get(),raw->rgb.size()/3,options->creative_temperature,options->creative_tint,cancelled,cancel))
            return fail(SPK_ERR_CANCELLED,"creative white balance cancelled");
        const int w=ar_turn::swaps_axes(turn)?raw->height:raw->width,
                  h=ar_turn::swaps_axes(turn)?raw->width:raw->height;
        return render_rgb(context,spk_image{scratch.get(),w,h,SPK_CS_PROPHOTO},*options,false,cancel,output);
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"insufficient memory for RAW development");}
    catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"RAW development failed");}
#else
    (void)context;(void)raw;(void)options;(void)cancel;
    return fail(SPK_ERR_INTERNAL,"native RAW support is not compiled in this build");
#endif
}
int32_t ar_render_linear_raw_consuming(ARContext* context,ARLinearRaw* raw,const AROptions* options,
                                      ARCancel* cancel,ARImage* output){
    if(output)*output={};
#if defined(AR_ENABLE_RAW)
    if(!raw)return fail(SPK_ERR_BAD_ARGS,"missing disposable RAW");
    try{
        std::lock_guard<std::mutex> owner(raw->ownership);
        if(!valid_raw_storage(raw))return fail(SPK_ERR_BAD_ARGS,"unavailable disposable RAW");
        // Release the unique decoder-owned full frame on every return.
        // The opaque shell is still caller-owned, and can be destroyed once.
        struct Discard {
            ARLinearRaw* raw;
            ~Discard(){raw->rgb.reset();raw->state=ARLinearRaw::State::Consumed;}
        } discard{raw};
        if(!context||!options||!output||!ar_wb::valid(options->creative_temperature,options->creative_tint)||!ar_turn::valid(options->manual_rotation))
            return fail(SPK_ERR_BAD_ARGS,"invalid disposable RAW recipe");
        if(raw->state==ARLinearRaw::State::CreativePrepared){
            if(!prepared_matches(raw,options))return fail(SPK_ERR_BAD_ARGS,"prepared RAW uses a different creative white balance");
        }else if(!ar_wb::apply(raw->rgb.data(),raw->rgb.size()/3,options->creative_temperature,options->creative_tint,cancelled,cancel))
            return fail(SPK_ERR_CANCELLED,"creative white balance cancelled");
        if(raw->preparedRotation!=0&&raw->preparedRotation!=options->manual_rotation)
            return fail(SPK_ERR_BAD_ARGS,"prepared RAW uses a different rotation");
        const int turn=raw->preparedRotation==0?options->manual_rotation:0;
        if(turn!=0&&!ar_turn::in_place<float,3>(raw->rgb.data(),raw->width,raw->height,raw->rgb.size()/3,turn,[&]{return cancelled(cancel);}))
            return fail(SPK_ERR_CANCELLED,"disposable RAW rotation cancelled");
        const int w=ar_turn::swaps_axes(turn)?raw->height:raw->width,
                  h=ar_turn::swaps_axes(turn)?raw->width:raw->height;
        return render_rgb(context,spk_image{raw->rgb.data(),w,h,SPK_CS_PROPHOTO},*options,false,cancel,output);
    }catch(const std::bad_alloc&){return fail(SPK_ERR_OOM,"insufficient memory for disposable RAW development");}
    catch(const std::exception& e){return fail(SPK_ERR_INTERNAL,e.what());}
    catch(...){return fail(SPK_ERR_INTERNAL,"disposable RAW development failed");}
#else
    (void)context;(void)raw;(void)options;(void)cancel;
    return fail(SPK_ERR_INTERNAL,"native RAW support is not compiled in this build");
#endif
}
int32_t ar_reference_rgba(const uint8_t* rgba,size_t bytes,int32_t width,int32_t height,
                          const AROptions* geometry,ARCancel* cancel,ARImage* output){
    if(!output)return fail(SPK_ERR_BAD_ARGS,"missing reference output");
    *output={};
    const int turn=geometry?geometry->manual_rotation:0;
    if(!rgba||width<1||height<1||uint64_t(width)*height>max_pixels||
        uint64_t(width)*height*4!=bytes||!ar_turn::valid(turn))
        return fail(SPK_ERR_BAD_ARGS,"invalid reference geometry");
    int ow=ar_turn::swaps_axes(turn)?height:width,oh=ar_turn::swaps_axes(turn)?width:height;
    int x=0,y=0,w=ow,h=oh;
    if(geometry&&geometry->crop_active&&ar_crop_rect(ow,oh,geometry->crop_center_x,geometry->crop_center_y,
        geometry->crop_size_x,geometry->crop_size_y,&x,&y,&w,&h))
        return fail(SPK_ERR_BAD_ARGS,"invalid reference crop");
    const size_t n=size_t(w)*h;
    std::unique_ptr<uint8_t,decltype(&std::free)> data(static_cast<uint8_t*>(std::malloc(n*4)),&std::free);
    if(!data)return fail(SPK_ERR_OOM,"reference allocation failed");
    for(int row=0;row<h;++row){
        if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"reference cancelled");
        const size_t dst=size_t(row)*w;
        const size_t original=size_t(row+y)*ow+x;
        if(turn==0)std::memcpy(data.get()+4*dst,rgba+4*original,size_t(w)*4);
        else for(int col=0;col<w;++col)
            std::memcpy(data.get()+4*(dst+col),rgba+4*ar_turn::source(original+col,width,height,turn),4);
    }
    *output=ARImage{data.release(),w,h,n*4};last_error.clear();return SPK_OK;
}
int32_t ar_linear_raw_reference(const ARLinearRaw* raw,ARCancel* cancel,ARImage* output){
    return ar_linear_raw_reference_crop(raw,nullptr,cancel,output);
}
int32_t ar_linear_raw_reference_crop(const ARLinearRaw* raw,const AROptions* crop,ARCancel* cancel,ARImage* output){
    if(!output)return fail(SPK_ERR_BAD_ARGS,"missing reference output");
    *output=ARImage{};
#if defined(AR_ENABLE_RAW)
    if(!raw)return fail(SPK_ERR_BAD_ARGS,"missing RAW buffer");
    const std::lock_guard<std::mutex> owner(raw->ownership);
    if(!valid_raw_storage(raw)||raw->state!=ARLinearRaw::State::Original||raw->preparedRotation!=0)
        return fail(SPK_ERR_BAD_ARGS,"original reference unavailable on prepared or consumed RAW");
    const int turn=crop?crop->manual_rotation:0;
    if(!ar_turn::valid(turn))return fail(SPK_ERR_BAD_ARGS,"invalid reference rotation");
    const int ow=ar_turn::swaps_axes(turn)?raw->height:raw->width,
              oh=ar_turn::swaps_axes(turn)?raw->width:raw->height;
    int32_t ox=0,oy=0,w=ow,h=oh;
    if(crop&&crop->crop_active&&ar_crop_rect(ow,oh,crop->crop_center_x,crop->crop_center_y,
        crop->crop_size_x,crop->crop_size_y,&ox,&oy,&w,&h))
        return fail(SPK_ERR_BAD_ARGS,"invalid reference crop");
    const size_t n=static_cast<size_t>(w)*h;
    if(n>max_pixels)return fail(SPK_ERR_OOM,"reference exceeds buffer limit");
    if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"reference cancelled");
    std::unique_ptr<uint8_t,decltype(&std::free)> rgba(static_cast<uint8_t*>(std::malloc(n*4)),&std::free);
    if(!rgba)return fail(SPK_ERR_OOM,"reference allocation failed");
    // Same D50 ProPhoto primaries and viewing-white transform as the existing
    // engine digital-intermediate route; simple SDR display encoding, no film.
    constexpr double prophoto_to_xyz[9]={0x1.986c226809d49p-1,0x1.14e3bcd35a857p-3,0x1.0068db8bac70fp-5,0x1.26e978d4fdf3bp-2,0x1.6c7e28240b780p-1,0x1.a36e2eb1c4333p-14,-0x1.529d8bce9dd8dp-60,-0x1.7d26869097f3bp-61,0x1.a6594af4f0d84p-1};
    const auto& m=spk::kXYZ_to_RGB[SPK_CS_SRGB];
    static const ar_reference::ByteEncoder encode;
    for(int y=0;y<h;++y)for(int x=0;x<w;++x){
        const size_t i=static_cast<size_t>(y)*w+x;
        const size_t upright=static_cast<size_t>(y+oy)*ow+x+ox;
        const size_t src=turn==0?upright:ar_turn::source(upright,raw->width,raw->height,turn);
        if((i&0x7fffu)==0&&cancelled(cancel))return fail(SPK_ERR_CANCELLED,"reference cancelled");
        double xyz[3]={};
        for(int j=0;j<3;++j)for(int c=0;c<3;++c)xyz[j]+=prophoto_to_xyz[j*3+c]*raw->rgb[src*3+c];
        for(int j=0;j<3;++j){
            double v=0;for(int c=0;c<3;++c)v+=m[j*3+c]*xyz[c];
            rgba.get()[i*4+j]=encode(static_cast<float>(std::max(0.,v)));
        }
        rgba.get()[i*4+3]=255;
    }
    if(cancelled(cancel))return fail(SPK_ERR_CANCELLED,"reference cancelled");
    *output=ARImage{rgba.release(),w,h,n*4};last_error.clear();return SPK_OK;
#else
    (void)raw;(void)crop;(void)cancel;return fail(SPK_ERR_INTERNAL,"native RAW support is not compiled in this build");
#endif
}
int32_t ar_render_raw_fd(ARContext* context,int32_t source_fd,int32_t scratch_fd,
                        const ARRawOptions* raw,const AROptions* options,
                        ARCancel* cancel,ARRawInfo* info,ARImage* out){
    if(!out)return fail(SPK_ERR_BAD_ARGS,"missing image output");
    *out=ARImage{};
    ARLinearRaw* decoded=nullptr;
    if(!raw||options&&!ar_turn::valid(options->manual_rotation))
        return fail(SPK_ERR_BAD_ARGS,"invalid RAW rotation options");
    ARRawOptions sourceOptions=*raw;
    if(options&&ar_turn::swaps_axes(options->manual_rotation))
        std::swap(sourceOptions.crop_size_x,sourceOptions.crop_size_y);
    int32_t status=ar_decode_raw_fd(source_fd,scratch_fd,&sourceOptions,cancel,info,&decoded);
    std::unique_ptr<ARLinearRaw> guard(decoded);
    if(status!=SPK_OK)return status;
    if(options&&(options->manual_rotation!=0||!ar_wb::neutral(options->creative_temperature,options->creative_tint)))
        return ar_render_linear_raw_consuming(context,decoded,options,cancel,out);
    return ar_render_linear_raw(context,decoded,options,cancel,out);
}
}
