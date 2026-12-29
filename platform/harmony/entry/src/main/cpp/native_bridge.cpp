/* Native asynchronous bridge: ArkTS and standard N-API host diagnostics.
 * The actual spectral and LibRaw code is shared; no JavaScript image filter. */
#if defined(__OHOS__)
#include <napi/native_api.h>
// Public Node-API includes the registration types; no system-only header.
#else
#include <node_api.h>
#endif
#include "ARBridge.h"
#include "raster_ingress_napi.h"
#include <algorithm>
#include <atomic>
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
#include <chrono>
#endif
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <memory>
#include <limits>
#include <mutex>
#include <new>
#include <stdexcept>
#include <string>
#include <unistd.h>
#include <vector>

namespace {
using Engine=std::shared_ptr<ARContext>;
using Cancel=std::shared_ptr<ARCancel>;
using Raw=std::shared_ptr<ARLinearRaw>;
struct RawBalance {
    int mode=0;
    double kelvin=6504.0,tint=1.0;
    bool operator==(const RawBalance& b) const noexcept {
        return mode==b.mode && kelvin==b.kelvin && tint==b.tint;
    }
};
struct Session {
    std::mutex admission,execution;
    std::string assets;
    Cancel active;
    Engine engine;
    std::string loadedAssets,cachedPath;
    int cachedCap=0;
    bool cachedCrop=false;float cachedCropX=0,cachedCropY=0;
    RawBalance cachedBalance;
    Raw preview;
    ARRawInfo previewInfo{};
    std::atomic<bool> dropPreview{false};
};
Session state;
struct Task {
    napi_deferred deferred=nullptr;
    napi_async_work work=nullptr;
    std::string assets,film,paper,frame,path,scratch;
    std::vector<uint8_t> rgba;
    int w=0,h=0,cap=0,encoding=0;
    uint64_t budget=0,retainedPixels=0;
    bool raw=false,proxy=false,includeReference=true,analyzeDisplay=false,success=false,printEDRSpecified=false,diBlueSpecified=false,gradeSpecified=false,creativeWBSpecified=false,rotationSpecified=false,toneSpecified=false,developmentSpecified=false,opticsSpecified=false;
    AROptions options{};
    RawBalance balance;
    Cancel cancel;
    ARImage output{},reference{};
    ARRawInfo info{};
    ARDisplayHistogram histogram{};
    std::string error;
    ~Task(){ar_image_free(&output);ar_image_free(&reference);}
};
#define AR_NAPI(call) do{if((call)!=napi_ok)throw std::runtime_error("N-API argument or allocation failure");}while(false)
std::string str(napi_env e,napi_value v,bool allowEmpty=false){
    size_t n=0;AR_NAPI(napi_get_value_string_utf8(e,v,nullptr,0,&n));
    if((n<1&&!allowEmpty)||n>4096)throw std::runtime_error("invalid string length");
    std::vector<char> b(n+1);size_t got=0;
    AR_NAPI(napi_get_value_string_utf8(e,v,b.data(),b.size(),&got));
    if(got!=n)throw std::runtime_error("incomplete string");
    return std::string(b.data(),got);
}
napi_value prop(napi_env e,napi_value obj,const char* key){napi_value v;AR_NAPI(napi_get_named_property(e,obj,key,&v));return v;}
double num(napi_env e,napi_value v){double d;AR_NAPI(napi_get_value_double(e,v,&d));if(!std::isfinite(d))throw std::runtime_error("invalid number");return d;}
int integer(napi_env e,napi_value v,int lo,int hi){
    double d=num(e,v);if(d<lo||d>hi||std::floor(d)!=d)throw std::runtime_error("invalid integer");return int(d);
}
bool boolean(napi_env e,napi_value v){bool b;AR_NAPI(napi_get_value_bool(e,v,&b));return b;}
ARToneCurve readTone(napi_env e,napi_value value){
    ARToneCurve tone{};
    tone.active=boolean(e,prop(e,value,"active"))?1:0;
    const double contrast=num(e,prop(e,value,"contrast"));
    if(contrast<-100||contrast>100)throw std::runtime_error("invalid tone contrast");
    tone.contrast=float(contrast);
    int ch=0;
    for(const char* key:{"master","red","green","blue"}){
        auto array=prop(e,value,key);bool isArray=false;AR_NAPI(napi_is_array(e,array,&isArray));
        uint32_t n=0;AR_NAPI(napi_get_array_length(e,array,&n));
        if(!isArray||n>AR_TONE_POINTS)throw std::runtime_error("invalid tone point list");
        float x[AR_TONE_POINTS]{},y[AR_TONE_POINTS]{};
        for(uint32_t i=0;i<n;++i){
            napi_value pair,vx,vy;AR_NAPI(napi_get_element(e,array,i,&pair));
            bool proper=false;AR_NAPI(napi_is_array(e,pair,&proper));
            uint32_t count=0;AR_NAPI(napi_get_array_length(e,pair,&count));
            if(!proper||count!=2)throw std::runtime_error("invalid tone point");
            AR_NAPI(napi_get_element(e,pair,0,&vx));AR_NAPI(napi_get_element(e,pair,1,&vy));
            const double px=num(e,vx),py=num(e,vy);
            if(px<0||px>1||py<0||py>1)throw std::runtime_error("invalid tone point value");
            x[i]=float(px);y[i]=float(py);
        }
        if(ar_tone_curve_set_channel(&tone,ch,x,y,int(n)))throw std::runtime_error("unordered or out-of-range tone points");
        ++ch;
    }
    if(ar_tone_curve_validate(&tone))throw std::runtime_error("invalid tone curve");
    return tone;
}
napi_value toneValue(napi_env e,const ARToneCurve& tone){
    if(ar_tone_curve_validate(&tone))throw std::runtime_error("invalid portable tone curve");
    napi_value result,active,contrast;AR_NAPI(napi_create_object(e,&result));
    AR_NAPI(napi_get_boolean(e,tone.active!=0,&active));AR_NAPI(napi_set_named_property(e,result,"active",active));
    AR_NAPI(napi_create_double(e,tone.contrast,&contrast));AR_NAPI(napi_set_named_property(e,result,"contrast",contrast));
    int ch=0;
    for(const char* key:{"master","red","green","blue"}){
        napi_value list;AR_NAPI(napi_create_array_with_length(e,tone.count[ch],&list));
        for(int i=0;i<tone.count[ch];++i){
            napi_value pair,x,y;AR_NAPI(napi_create_array_with_length(e,2,&pair));
            AR_NAPI(napi_create_double(e,tone.x[ch][i],&x));AR_NAPI(napi_create_double(e,tone.y[ch][i],&y));
            AR_NAPI(napi_set_element(e,pair,0,x));AR_NAPI(napi_set_element(e,pair,1,y));AR_NAPI(napi_set_element(e,list,i,pair));
        }
        AR_NAPI(napi_set_named_property(e,result,key,list));++ch;
    }
    return result;
}
void recipe(napi_env e,napi_value v,Task& t){
    ar_default_options(&t.options);
    t.film=str(e,prop(e,v,"film"));t.options.film_id=t.film.c_str();
    t.paper=str(e,prop(e,v,"paperID"),true);
    t.options.print_id=t.paper.empty()?nullptr:t.paper.c_str();
    t.options.camera_highlights=float(num(e,prop(e,v,"highlights")));
    t.options.camera_shadows=float(num(e,prop(e,v,"shadows")));
    t.options.camera_whites=float(num(e,prop(e,v,"whites")));
    t.options.camera_blacks=float(num(e,prop(e,v,"blacks")));
    t.options.film_ev=float(num(e,prop(e,v,"filmEV")));
    t.options.print_ev=float(num(e,prop(e,v,"paperEV")));
    t.options.halation_amount=float(num(e,prop(e,v,"halo")));
    t.options.headroom_ev=float(num(e,prop(e,v,"headroom")));
    t.options.fast=boolean(e,prop(e,v,"fast"));
    t.options.grain=boolean(e,prop(e,v,"grain"));
    t.options.auto_exposure=boolean(e,prop(e,v,"autoExposure"));
    bool hasEDR=false;AR_NAPI(napi_has_named_property(e,v,"printHighlightExpansion",&hasEDR));
    if(hasEDR){
        napi_value value=prop(e,v,"printHighlightExpansion");napi_valuetype type;AR_NAPI(napi_typeof(e,value,&type));
        if(type!=napi_undefined){
            t.printEDRSpecified=true;t.options.print_extended_range=boolean(e,value)?1:0;
        }
    }
    auto optional=[&](const char* key)->napi_value{
        bool has=false;AR_NAPI(napi_has_named_property(e,v,key,&has));
        if(!has)return nullptr;
        napi_value value=prop(e,v,key);napi_valuetype type;AR_NAPI(napi_typeof(e,value,&type));
        return type==napi_undefined?nullptr:value;
    };
    const auto filmTime=optional("filmDevelopmentSeconds"),paperTime=optional("printDevelopmentSeconds");
    if(filmTime||paperTime){
        if(!filmTime||!paperTime)throw std::runtime_error("incomplete development clocks");
        const int fi=ar_development_stored(AR_DEVELOPMENT_FILM,integer(e,filmTime,0,720));
        const int pi=ar_development_stored(AR_DEVELOPMENT_PRINT,integer(e,paperTime,0,540));
        if(fi<0||pi<0)throw std::runtime_error("invalid discrete development times");
        t.developmentSpecified=true;t.options.film_development_seconds=fi;t.options.print_development_seconds=pi;
    }
    const auto lens=optional("lensBlurMicrometers"),lensModel=optional("lensBlurModel"),
        mid=optional("printMidgrayModel"),fg=optional("filmGamma"),pg=optional("printGamma");
    if(lens||lensModel||mid||fg||pg){
        if(!lens||!lensModel||!mid||!fg||!pg)throw std::runtime_error("incomplete optical revisions");
        const int lm=integer(e,lensModel,0,1),mm=integer(e,mid,0,1);
        const double blur=num(e,lens),filmGamma=num(e,fg),paperGamma=num(e,pg);
        if(!std::isfinite(blur)||std::abs(blur)>std::numeric_limits<float>::max()||
           (lm==1&&(blur<0||blur>20))||filmGamma<.05||filmGamma>3||paperGamma<.05||paperGamma>3)
            throw std::runtime_error("invalid optical revisions");
        t.opticsSpecified=true;t.options.lens_blur_model=lm;t.options.print_midgray_model=mm;
        t.options.enlarger_lens_blur_um=float(blur);t.options.film_gamma=float(filmGamma);t.options.print_gamma=float(paperGamma);
    }
    if(auto value=optional("toneCurve")){
        t.options.tone_curve=readTone(e,value);t.toneSpecified=true;
    }
    if(auto value=optional("manualRotation")){
        const int rotation=integer(e,value,0,270);
        if(rotation%90)throw std::runtime_error("invalid manual rotation");
        t.rotationSpecified=true;t.options.manual_rotation=rotation;
    }
    if(auto value=optional("outputRoute"))
        t.options.output_route=integer(e,value,AR_ROUTE_PRINT,AR_ROUTE_DI);
    if(auto value=optional("digitalBlueCompensation")){
        t.diBlueSpecified=true;t.options.digital_blue_compensation=boolean(e,value)?1:0;
    }
    const napi_value sat=optional("gradeSaturation"),vib=optional("gradeVibrance"),gamut=optional("gradeGamut");
    if(sat||vib||gamut){
        if(!sat||!vib||!gamut)throw std::runtime_error("incomplete creative display grade");
        const double s=num(e,sat),vibValue=num(e,vib),g=num(e,gamut);
        if(std::abs(s)>100||std::abs(vibValue)>100||g<0||g>100)
            throw std::runtime_error("invalid creative display grade");
        t.gradeSpecified=true;t.options.grade_saturation=float(s);t.options.grade_vibrance=float(vibValue);t.options.grade_gamut=float(g);
    }
    const napi_value temperature=optional("creativeTemperature"),tint=optional("creativeTint");
    if(temperature||tint){
        if(!temperature||!tint)throw std::runtime_error("incomplete creative white balance");
        const double temp=num(e,temperature),tintValue=num(e,tint);
        if(std::abs(temp)>100||std::abs(tintValue)>100)throw std::runtime_error("invalid creative white balance");
        t.creativeWBSpecified=true;t.options.creative_temperature=float(temp);t.options.creative_tint=float(tintValue);
    }
    if(t.options.output_route==AR_ROUTE_DI&&ar_camera_project_default_route(t.film.c_str())==AR_ROUTE_DIRECT_SCAN)
        throw std::runtime_error("positive film has no DI route");
    if(t.raw){
        bool hasBalance=false;AR_NAPI(napi_has_named_property(e,v,"rawWhiteBalance",&hasBalance));
        if(hasBalance){
            t.balance.mode=integer(e,prop(e,v,"rawWhiteBalance"),0,4);
            t.balance.kelvin=num(e,prop(e,v,"rawTemperature"));
            t.balance.tint=num(e,prop(e,v,"rawTint"));
            if(t.balance.kelvin<1000.0||t.balance.kelvin>12000.0||t.balance.tint<0.2||t.balance.tint>1.8)
                throw std::runtime_error("invalid RAW white balance");
            // Inactive input sliders do not fragment the real RAW proxy.
            if(t.balance.mode!=3){t.balance.kelvin=6504.0;t.balance.tint=1.0;}
        }
    }
    bool hasCrop=false;AR_NAPI(napi_has_named_property(e,v,"cropActive",&hasCrop));
    if(hasCrop&&boolean(e,prop(e,v,"cropActive"))){
        t.options.crop_active=1;
        t.options.crop_center_x=float(num(e,prop(e,v,"cropCenterX")));
        t.options.crop_center_y=float(num(e,prop(e,v,"cropCenterY")));
        t.options.crop_size_x=float(num(e,prop(e,v,"cropSizeX")));
        t.options.crop_size_y=float(num(e,prop(e,v,"cropSizeY")));
        int x,y,w,h;
        if(ar_crop_rect(20000,20000,t.options.crop_center_x,t.options.crop_center_y,
             t.options.crop_size_x,t.options.crop_size_y,&x,&y,&w,&h))
            throw std::runtime_error("invalid crop");
    }
    bool hasFrame=false;AR_NAPI(napi_has_named_property(e,v,"frameFormat",&hasFrame));
    if(hasFrame){
        t.frame=str(e,prop(e,v,"frameFormat"),true);
        if(!t.frame.empty()){
            t.options.frame_format=t.frame.c_str();
            t.options.frame_fog=float(num(e,prop(e,v,"frameFog")));
            t.options.frame_leaks=float(num(e,prop(e,v,"frameLeaks")));
        }
    }
}
struct Fd { int fd; ~Fd(){if(fd>=0)close(fd);} };
void execute(napi_env,void* data){
    auto& t=*static_cast<Task*>(data);
    try{
        // Never overlap full native decodes even if earlier UI requests were
        // superseded. Cancellation stays live while a job waits for this lock.
        std::lock_guard<std::mutex> lock(state.execution);
        struct DropOnExit {
            ~DropOnExit(){if(state.dropPreview.exchange(false)){state.preview.reset();state.cachedPath.clear();}}
        } dropOnExit;
        if(state.dropPreview.exchange(false)){state.preview.reset();state.cachedPath.clear();}
        if(state.loadedAssets!=t.assets||!state.engine){
            state.preview.reset();state.cachedPath.clear();state.engine.reset();
            auto* p=ar_create(t.assets.c_str());
            if(!p){t.error=ar_last_error();return;}
            state.engine=Engine(p,ar_destroy);state.loadedAssets=t.assets;
        }
        t.options.film_id=t.film.c_str();t.options.print_id=t.paper.empty()?nullptr:t.paper.c_str();
        t.options.frame_format=t.frame.empty()?nullptr:t.frame.c_str();
        int rc=0;
        if(!t.raw){
            state.preview.reset();state.cachedPath.clear();
            // Only actual JPEG color-managed linear ingress supports creative
            // WB. A legacy SDR document keeps its saved control dormant.
            if(!t.encoding){t.options.creative_temperature=0;t.options.creative_tint=0;}
            rc=t.encoding ? ar_render_jpeg_color(state.engine.get(),t.rgba.data(),t.rgba.size(),t.w,t.h,t.encoding,
                    &t.options,t.cancel.get(),&t.output)
                : ar_render(state.engine.get(),t.rgba.data(),t.rgba.size(),t.w,t.h,&t.options,t.cancel.get(),&t.output);
            t.info.width=t.w;t.info.height=t.h;t.retainedPixels=uint64_t(t.w)*t.h;
            if(!rc&&t.includeReference)
                rc=ar_reference_rgba(t.rgba.data(),t.rgba.size(),t.w,t.h,&t.options,t.cancel.get(),&t.reference);
        }else{
            Raw decoded;
            const bool swapped=t.options.manual_rotation==90||t.options.manual_rotation==270;
            const float cropX=swapped?t.options.crop_size_y:t.options.crop_size_x;
            const float cropY=swapped?t.options.crop_size_x:t.options.crop_size_y;
            if(t.proxy&&state.preview&&state.cachedPath==t.path&&state.cachedCap==t.cap&&state.cachedBalance==t.balance&&
                state.cachedCrop==(t.options.crop_active!=0)&&state.cachedCropX==cropX&&state.cachedCropY==cropY){
                decoded=state.preview;t.info=state.previewInfo;
            }else{
                if(t.proxy){state.preview.reset();state.cachedPath.clear();}
                Fd source{open(t.path.c_str(),O_RDONLY)};
                std::string tmp=t.scratch+"/arraw-XXXXXX";std::vector<char> name(tmp.begin(),tmp.end());name.push_back(0);
                Fd scratch{mkstemp(name.data())};
                if(source.fd<0||scratch.fd<0){t.error="cannot open original or private RAW scratch";return;}
                if(unlink(name.data())!=0){t.error="cannot unlink private RAW scratch";return;}
                ARRawOptions options{};ar_default_raw_options(&options);
                options.preview=t.proxy;options.pixel_ceiling=t.cap;
                options.edge_ceiling=t.proxy?1700:9000;options.admitted_bytes=t.budget;
                options.white_balance=t.balance.mode;options.temperature_k=t.balance.kelvin;options.tint=t.balance.tint;
                options.crop_active=t.options.crop_active;options.crop_size_x=cropX;options.crop_size_y=cropY;
                ARLinearRaw* p=nullptr;
                rc=ar_decode_raw_fd(source.fd,scratch.fd,&options,t.cancel.get(),&t.info,&p);
                if(rc){t.error=ar_last_error();return;}
                decoded=Raw(p,ar_linear_raw_destroy);
                if(t.proxy){state.preview=decoded;state.cachedPath=t.path;state.cachedCap=t.cap;state.cachedBalance=t.balance;state.cachedCrop=t.options.crop_active!=0;
                    state.cachedCropX=cropX;state.cachedCropY=cropY;state.previewInfo=t.info;}
            }
            const bool creative=std::abs(t.options.creative_temperature)>=0.001f||
                std::abs(t.options.creative_tint)>=0.001f;
            // A large deep-crop proxy and a full export belong exclusively
            // to this render. Preserve original comparison before consuming;
            // remove the cache alias before ownership is changed.
            t.retainedPixels=ar_linear_raw_pixel_count(decoded.get());
            const bool consume=(creative||t.options.manual_rotation!=0)&&(!t.proxy||t.retainedPixels>2'000'000);
            if(consume){
                if(t.proxy&&t.includeReference)
                    rc=ar_linear_raw_reference_crop(decoded.get(),&t.options,t.cancel.get(),&t.reference);
                if(state.preview==decoded){state.preview.reset();state.cachedPath.clear();}
                if(!rc)rc=ar_render_linear_raw_consuming(state.engine.get(),decoded.get(),&t.options,t.cancel.get(),&t.output);
            }else{
                rc=ar_render_linear_raw(state.engine.get(),decoded.get(),&t.options,t.cancel.get(),&t.output);
                if(!rc&&t.proxy&&t.includeReference)
                    rc=ar_linear_raw_reference_crop(decoded.get(),&t.options,t.cancel.get(),&t.reference);
            }
        }
        if(rc){t.error=ar_last_error();return;}
        if(t.analyzeDisplay)
            (void)ar_display_histogram(t.output.rgba,t.output.byte_count,t.output.width,t.output.height,
                2'000'000,&t.histogram);
        t.success=true;
    }catch(const std::bad_alloc&){t.error="insufficient native memory";}
    catch(const std::exception& e){t.error=e.what();}
    catch(...){t.error="native render failed";}
}
void setInt(napi_env e,napi_value o,const char*k,int x){napi_value v;AR_NAPI(napi_create_int32(e,x,&v));AR_NAPI(napi_set_named_property(e,o,k,v));}
void setBool(napi_env e,napi_value o,const char*k,bool x){napi_value v;AR_NAPI(napi_get_boolean(e,x,&v));AR_NAPI(napi_set_named_property(e,o,k,v));}
void setHistogram(napi_env e,napi_value o,const ARDisplayHistogram& h){
    if(!h.samples)return;
    napi_value out;AR_NAPI(napi_create_object(e,&out));
    auto channel=[&](const char* key,const uint32_t* values){
        napi_value a;AR_NAPI(napi_create_array_with_length(e,64,&a));
        for(uint32_t j=0;j<64;j++){napi_value v;AR_NAPI(napi_create_uint32(e,values[j],&v));AR_NAPI(napi_set_element(e,a,j,v));}
        AR_NAPI(napi_set_named_property(e,out,key,a));
    };
    channel("red",h.red);channel("green",h.green);channel("blue",h.blue);channel("luma",h.luma);
    setInt(e,out,"samples",h.samples);setInt(e,out,"nearBlack",h.near_black);
    setInt(e,out,"nearWhite",h.near_white);setInt(e,out,"anyHighChannel",h.any_high_channel);
    AR_NAPI(napi_set_named_property(e,o,"histogram",out));
}
// The generated RGBA plane is already an independent malloc-owned ARImage.
// Official HarmonyOS N-API supports external ArrayBuffer ownership, while
// the subsequent createPixelMap API copies the data into its own storage.
// Do not perform a second full image memcpy on the UI/event-loop thread.
// A runtime that cannot create external buffers retains the old copy path.
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
std::atomic<uint64_t> liveExternalBytes{0},finalizedExternalBytes{0};
#endif
struct ExternalPlane{
    size_t bytes;
};
void releaseExternalPlane(napi_env,void* data,void* hint){
    auto owner=std::unique_ptr<ExternalPlane>(static_cast<ExternalPlane*>(hint));
    std::free(data);
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
    liveExternalBytes.fetch_sub(owner->bytes);
    finalizedExternalBytes.fetch_add(owner->bytes);
#endif
}
bool setBytes(napi_env e,napi_value o,const char*k,ARImage& image){
    napi_value b=nullptr;
#ifndef AR_NAPI_FORCE_COPY_OUTPUT
    if(image.byte_count && image.rgba){
        auto owner=std::make_unique<ExternalPlane>();owner->bytes=image.byte_count;
        const napi_status status=napi_create_external_arraybuffer(e,image.rgba,image.byte_count,
                                      releaseExternalPlane,owner.get(),&b);
        if(status==napi_ok){
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
            liveExternalBytes.fetch_add(owner->bytes);
#endif
            owner.release();
            // Transfer only after a real successful creation. From now on
            // Task cannot free the buffer, even if JS property publication
            // throws. The ArrayBuffer finalizer owns it exactly once.
            image.rgba=nullptr;image.byte_count=0;
            AR_NAPI(napi_set_named_property(e,o,k,b));
            return true;
        }
        bool pending=false;
        AR_NAPI(napi_is_exception_pending(e,&pending));
        if(pending)throw std::runtime_error("external ArrayBuffer allocation failed");
        // No JavaScript owner was created and no pointer was transferred.
    }
#endif
    void* dst=nullptr;AR_NAPI(napi_create_arraybuffer(e,image.byte_count,&dst,&b));
    if(image.byte_count)std::memcpy(dst,image.rgba,image.byte_count);
    AR_NAPI(napi_set_named_property(e,o,k,b));
    return false;
}
void reject(napi_env e,napi_deferred d,const char* message){
    // A failed N-API allocation may already have raised a JS exception.
    // Deliver it to the awaiting promise instead of attempting further
    // allocations with a pending exception that could leave it unresolved.
    bool pending=false;
    napi_value exception=nullptr;
    if(napi_is_exception_pending(e,&pending)==napi_ok&&pending&&
       napi_get_and_clear_last_exception(e,&exception)==napi_ok&&exception){
        (void)napi_reject_deferred(e,d,exception);return;
    }
    napi_value msg,error;
    if(napi_create_string_utf8(e,message,NAPI_AUTO_LENGTH,&msg)==napi_ok&&
       napi_create_error(e,nullptr,msg,&error)==napi_ok)(void)napi_reject_deferred(e,d,error);
}
void complete(napi_env e,napi_status status,void* data){
    std::unique_ptr<Task> t(static_cast<Task*>(data));
    {
        std::lock_guard<std::mutex> lock(state.admission);
        if(state.active==t->cancel)state.active.reset();
    }
    try{
        if(status!=napi_ok||!t->success)reject(e,t->deferred,t->error.empty()?"render cancelled or failed":t->error.c_str());
        else{
            napi_value result;AR_NAPI(napi_create_object(e,&result));
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
            const auto handoffStart=std::chrono::steady_clock::now();
#endif
            const bool outExternal=setBytes(e,result,"rgba",t->output);
            const bool refExternal=setBytes(e,result,"reference",t->reference);
            setBool(e,result,"outputExternal",outExternal);setBool(e,result,"referenceExternal",refExternal);
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
            napi_value us;
            AR_NAPI(napi_create_double(e,std::chrono::duration<double,std::micro>(
                std::chrono::steady_clock::now()-handoffStart).count(),&us));
            AR_NAPI(napi_set_named_property(e,result,"handoffMicroseconds",us));
#endif
            setInt(e,result,"width",t->output.width);setInt(e,result,"height",t->output.height);
            setInt(e,result,"refWidth",t->reference.width);setInt(e,result,"refHeight",t->reference.height);
            setInt(e,result,"referenceEncoding",t->raw?0:t->encoding);
            setInt(e,result,"sourceWidth",t->info.width);setInt(e,result,"sourceHeight",t->info.height);
            setInt(e,result,"linearBufferPixels",int(t->retainedPixels));
            setInt(e,result,"effectiveBits",t->info.effective_bits);setInt(e,result,"processedBits",t->info.processed_bits);
            setInt(e,result,"storedBits",t->info.stored_bits);setInt(e,result,"linearizationValues",t->info.linearization_distinct_values);
            setInt(e,result,"linearizedMaximum",t->info.linearized_maximum);
            setHistogram(e,result,t->histogram);
            setBool(e,result,"proxy",t->proxy);AR_NAPI(napi_resolve_deferred(e,t->deferred,result));
        }
    }catch(const std::exception& err){reject(e,t->deferred,err.what());}
    (void)napi_delete_async_work(e,t->work);
}
napi_value queue(napi_env e,std::unique_ptr<Task> t){
    napi_value promise,name;AR_NAPI(napi_create_promise(e,&t->deferred,&promise));
    auto* flag=ar_cancel_create();if(!flag)throw std::bad_alloc();
    t->cancel=Cancel(flag,ar_cancel_destroy);
    {
        std::lock_guard<std::mutex> lock(state.admission);
        if(state.assets.empty())throw std::runtime_error("bundled assets not prepared");
        t->assets=state.assets;
    }
    AR_NAPI(napi_create_string_utf8(e,"Argentroom native development",NAPI_AUTO_LENGTH,&name));
    AR_NAPI(napi_create_async_work(e,nullptr,name,execute,complete,t.get(),&t->work));
    {
        std::lock_guard<std::mutex> lock(state.admission);
        if(state.active)ar_cancel_request(state.active.get());
        state.active=t->cancel;
    }
    auto status=napi_queue_async_work(e,t->work);
    if(status!=napi_ok){
        {std::lock_guard<std::mutex> lock(state.admission);if(state.active==t->cancel)state.active.reset();}
        napi_delete_async_work(e,t->work);reject(e,t->deferred,"cannot queue native engine work");return promise;
    }
    t.release();return promise;
}
napi_value error(napi_env e,const std::exception& err){napi_throw_error(e,nullptr,err.what());return nullptr;}
napi_value configure(napi_env e,napi_callback_info info){
    try{
        size_t n=1;napi_value a[1];AR_NAPI(napi_get_cb_info(e,info,&n,a,nullptr,nullptr));
        if(n!=1)throw std::runtime_error("missing asset path");
        auto path=str(e,a[0]);std::lock_guard<std::mutex> lock(state.admission);
        if(state.active)ar_cancel_request(state.active.get());
        state.assets=std::move(path);napi_value result;AR_NAPI(napi_get_boolean(e,true,&result));return result;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value cancel(napi_env e,napi_callback_info){
    std::lock_guard<std::mutex> lock(state.admission);if(state.active)ar_cancel_request(state.active.get());
    napi_value value;napi_get_undefined(e,&value);return value;
}
// Memory/lifecycle hook must never block the UI on a native decode.
napi_value releasePreview(napi_env e,napi_callback_info){
    state.dropPreview.store(true);
    std::unique_lock<std::mutex> lock(state.execution,std::try_to_lock);
    if(lock.owns_lock()&&state.dropPreview.exchange(false)){state.preview.reset();state.cachedPath.clear();}
    napi_value result;napi_get_boolean(e,lock.owns_lock(),&result);return result;
}
napi_value rgba(napi_env e,napi_callback_info info){
    try{
        size_t n=7;napi_value a[7];AR_NAPI(napi_get_cb_info(e,info,&n,a,nullptr,nullptr));
        if(n<4||n>7)throw std::runtime_error("expected RGBA, width, height, recipe, colour encoding and optional reference flag");
        auto t=std::make_unique<Task>();t->w=integer(e,a[1],1,16000);t->h=integer(e,a[2],1,16000);
        size_t length=0;void* buffer=nullptr;AR_NAPI(napi_get_arraybuffer_info(e,a[0],&buffer,&length));
        if(uint64_t(t->w)*t->h>24'000'000||uint64_t(t->w)*t->h*4!=length)throw std::runtime_error("invalid RGBA geometry");
        const auto* p=static_cast<const uint8_t*>(buffer);t->rgba.assign(p,p+length);
        if(n>=5)t->encoding=integer(e,a[4],0,3);
        t->includeReference=n>=6?boolean(e,a[5]):false;
        if(n==7)t->analyzeDisplay=boolean(e,a[6]);
        recipe(e,a[3],*t);return queue(e,std::move(t));
    }catch(const std::exception& err){return error(e,err);}
}
napi_value raw(napi_env e,napi_callback_info info){
    try{
        size_t n=8;napi_value a[8];AR_NAPI(napi_get_cb_info(e,info,&n,a,nullptr,nullptr));
        if(n<6||n>8)throw std::runtime_error("expected RAW path, scratch directory, proxy, pixel cap, memory budget, recipe and optional reference flag");
        auto t=std::make_unique<Task>();t->raw=true;t->path=str(e,a[0]);t->scratch=str(e,a[1]);
        t->proxy=boolean(e,a[2]);t->cap=integer(e,a[3],1,24'000'000);
        double budget=num(e,a[4]);if(budget<0||budget>2ull*1024*1024*1024)throw std::runtime_error("invalid RAW admission budget");
        t->budget=uint64_t(budget);recipe(e,a[5],*t);
        if(n>=7)t->includeReference=boolean(e,a[6]);
        if(n==8)t->analyzeDisplay=boolean(e,a[7]);
        return queue(e,std::move(t));
    }catch(const std::exception& err){return error(e,err);}
}
napi_value supportsPrintHighlightExpansion(napi_env e,napi_callback_info call){
    try{
        size_t n=3;napi_value args[3];AR_NAPI(napi_get_cb_info(e,call,&n,args,nullptr,nullptr));
        if(n<2||n>3)throw std::runtime_error("expected film and print identity and optional route");
        const auto film=str(e,args[0]),paper=str(e,args[1],true);
        const int route=n==3?integer(e,args[2],0,AR_ROUTE_DI):AR_ROUTE_LEGACY_AUTO;
        const auto status=ar_camera_project_print_edr_available_for_route(film.c_str(),paper.c_str(),route);
        napi_value result;AR_NAPI(napi_get_boolean(e,status==1,&result));return result;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value inspectProject(napi_env e,napi_callback_info call){
    try{
        size_t n=1; napi_value arg[1]; AR_NAPI(napi_get_cb_info(e,call,&n,arg,nullptr,nullptr));
        if(n!=1)throw std::runtime_error("expected a bounded camera project manifest");
        void* bytes=nullptr;size_t count=0;
        AR_NAPI(napi_get_arraybuffer_info(e,arg[0],&bytes,&count));
        ARCameraProjectInfo info{};
        if(ar_camera_project_manifest(static_cast<const uint8_t*>(bytes),count,&info))
            throw std::runtime_error("invalid camera project manifest");
        napi_value result,look;
        AR_NAPI(napi_create_object(e,&result));AR_NAPI(napi_create_object(e,&look));
        auto setString=[&](napi_value obj,const char* key,const char* value){
            napi_value v;AR_NAPI(napi_create_string_utf8(e,value,NAPI_AUTO_LENGTH,&v));
            AR_NAPI(napi_set_named_property(e,obj,key,v));
        };
        auto setNumber=[&](napi_value obj,const char* key,double value){
            napi_value v;AR_NAPI(napi_create_double(e,value,&v));AR_NAPI(napi_set_named_property(e,obj,key,v));
        };
        setString(result,"sourceName",info.source_name);setString(result,"sourceSha256",info.source_sha256);
        setNumber(result,"sourceBytes",double(info.source_bytes));setBool(e,result,"raw",info.is_raw!=0);
        setInt(e,result,"recipeState",info.recipe_state);setInt(e,result,"rotation",info.rotation);
        setBool(e,result,"geometryPending",info.has_unmapped_geometry!=0);
        setBool(e,result,"masksPending",info.has_unmapped_masks!=0);
        setBool(e,result,"stampPending",info.has_unmapped_stamp!=0);
        setBool(e,result,"displayLookPending",info.has_unmapped_display_look!=0);
        setBool(e,result,"toneCurvePending",info.has_unmapped_curve!=0);
        setBool(e,result,"developmentPending",info.has_unmapped_development!=0);
        setBool(e,result,"opticsPending",info.has_unmapped_optics!=0);
        setBool(e,result,"stockBalancePending",info.has_unmapped_stock_balance!=0);
        setString(look,"film",info.film_id);setString(look,"paperID",info.print_id);
        setNumber(look,"filmEV",info.film_ev);setNumber(look,"paperEV",info.paper_ev);
        setNumber(look,"highlights",info.highlights);setNumber(look,"shadows",info.shadows);
        setNumber(look,"whites",info.whites);setNumber(look,"blacks",info.blacks);
        setNumber(look,"halo",info.halation);setNumber(look,"headroom",info.headroom);
        setBool(e,look,"autoExposure",info.auto_exposure!=0);setBool(e,look,"grain",info.grain!=0);setBool(e,look,"fast",true);
        setBool(e,look,"printHighlightExpansion",info.print_extended_range!=0);
        if(info.recipe_state==2){
            const int route=ar_camera_project_effective_route(info.film_id,info.scan_film,info.digital_intermediate);
            if(route>0)setInt(e,look,"outputRoute",route);
            setBool(e,look,"digitalBlueCompensation",info.di_blue!=0);
            setNumber(look,"gradeSaturation",info.grade_saturation);
            setNumber(look,"gradeVibrance",info.grade_vibrance);
            setNumber(look,"gradeGamut",info.grade_gamut);
            setNumber(look,"creativeTemperature",info.creative_temperature);
            setNumber(look,"creativeTint",info.creative_tint);
            setInt(e,look,"manualRotation",info.rotation);
            if(info.optics_known){
                setNumber(look,"lensBlurMicrometers",info.enlarger_lens_blur_um);
                setInt(e,look,"lensBlurModel",info.lens_blur_model);setInt(e,look,"printMidgrayModel",info.print_midgray_model);
                setNumber(look,"filmGamma",info.film_gamma);setNumber(look,"printGamma",info.print_gamma);
            }
            if(info.development_known){
                setInt(e,look,"filmDevelopmentSeconds",info.film_development_seconds);
                setInt(e,look,"printDevelopmentSeconds",info.print_development_seconds);
            }
            if(info.tone_curve_known){
                auto tone=toneValue(e,info.tone_curve);
                AR_NAPI(napi_set_named_property(e,look,"toneCurve",tone));
            }
        }else{
            // Original-only or reset container has no edited optical
            // recipe; this is a genuinely fresh native development.
            setNumber(look,"lensBlurMicrometers",0);setInt(e,look,"lensBlurModel",1);
            setInt(e,look,"printMidgrayModel",1);setNumber(look,"filmGamma",1);setNumber(look,"printGamma",1);
        }
        setInt(e,look,"rawWhiteBalance",info.raw_white_balance);setNumber(look,"rawTemperature",info.raw_temperature);
        setNumber(look,"rawTint",info.raw_tint);setString(look,"frameFormat",info.frame_format);
        setNumber(look,"frameFog",info.frame_fog);setNumber(look,"frameLeaks",info.frame_leaks);
        setBool(e,look,"cropActive",info.crop_active!=0);setNumber(look,"cropCenterX",info.crop_center_x);
        setNumber(look,"cropCenterY",info.crop_center_y);setNumber(look,"cropSizeX",info.crop_size_x);setNumber(look,"cropSizeY",info.crop_size_y);

        AR_NAPI(napi_set_named_property(e,result,"recipe",look));return result;
    }catch(const std::exception& err){return error(e,err);}
}
// Validate a persisted native recipe without decoding an image or starting
// an engine. The same options reader is used by actual spectral rendering.
napi_value validateRecipe(napi_env e,napi_callback_info call){
    try{
        size_t n=1;napi_value v;AR_NAPI(napi_get_cb_info(e,call,&n,&v,nullptr,nullptr));
        if(n!=1)throw std::runtime_error("expected native recipe");
        Task t;t.raw=true;recipe(e,v,t);
        auto id=[](const std::string& s,bool empty){
            if(s.empty())return empty;
            return s.size()<=100&&std::all_of(s.begin(),s.end(),[](unsigned char c){
                return (c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='_'||c=='-';
            });
        };
        if(!id(t.film,false)||!id(t.paper,true)||!id(t.frame,true))
            throw std::runtime_error("invalid recipe material ID");
        auto bound=[&](const char* key,double lo,double hi,bool optional=false){
            if(optional){bool has=false;AR_NAPI(napi_has_named_property(e,v,key,&has));if(!has)return;}
            double value=num(e,prop(e,v,key));
            if(value<lo||value>hi)throw std::runtime_error(std::string("invalid recipe ")+key);
        };
        for(const char* k:{"filmEV","paperEV"})bound(k,-8,8);
        for(const char* k:{"highlights","shadows","whites","blacks"})bound(k,-100,100);
        bound("halo",0,4);bound("headroom",0,8);
        bound("frameFog",0,4,true);bound("frameLeaks",0,4,true);
        bound("cropCenterX",0,1,true);bound("cropCenterY",0,1,true);
        bound("cropSizeX",0.00005,1,true);bound("cropSizeY",0.00005,1,true);
        if(!t.frame.empty()){
            static const char* frames[]={"135","135_half","120_645","120_6x6","120_6x7",
                "120_6x8","120_6x9","135_xpan","120_6x12","120_6x17"};
            if(std::none_of(std::begin(frames),std::end(frames),[&](const char* f){return t.frame==f;}))
                throw std::runtime_error("unsupported film edge");
        }
        napi_value ok;AR_NAPI(napi_get_boolean(e,true,&ok));return ok;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value deriveProjectManifest(napi_env e,napi_callback_info call){
    try{
        size_t n=4;napi_value a[4];AR_NAPI(napi_get_cb_info(e,call,&n,a,nullptr,nullptr));
        if(n!=4)throw std::runtime_error("expected original project manifest, current recipe and actual reference size");
        void* data=nullptr;size_t length=0;AR_NAPI(napi_get_arraybuffer_info(e,a[0],&data,&length));
        ARCameraProjectInfo info{};
        if(ar_camera_project_manifest(static_cast<const uint8_t*>(data),length,&info)||info.recipe_state!=2)
            throw std::runtime_error("original Android project has no compatible edited recipe");
        if(info.has_unmapped_optics)
            throw std::runtime_error("原工程含未知光学模型；可复制原件，但不能回写派生配方。");
        auto target=a[1];Task t;t.raw=info.is_raw!=0;recipe(e,target,t);
        const bool changedMaterials=t.film!=info.film_id||t.paper!=info.print_id;
        const bool changedFrame=t.frame!=info.frame_format||
           (!t.frame.empty()&&(num(e,prop(e,target,"frameFog"))!=info.frame_fog||
                                num(e,prop(e,target,"frameLeaks"))!=info.frame_leaks));
        ARProjectEdits edits{};
        edits.output_route=t.options.output_route;
        edits.material_edr_known=t.printEDRSpecified?1:0;
        edits.print_extended_range=t.options.print_extended_range;
        const int previousRoute=ar_camera_project_effective_route(info.film_id,info.scan_film,info.digital_intermediate);
        if(t.options.output_route&&t.options.output_route!=previousRoute)edits.mask|=AR_PROJECT_EDIT_ROUTE;
        const int currentRoute=t.options.output_route?t.options.output_route:ar_camera_project_default_route(t.film.c_str());
        if(currentRoute==AR_ROUTE_DI&&t.diBlueSpecified&&t.options.digital_blue_compensation!=info.di_blue){
            edits.mask|=AR_PROJECT_EDIT_DI_BLUE;edits.di_blue=t.options.digital_blue_compensation;
        }
        if(t.gradeSpecified){
            edits.grade_known=1;
            edits.grade_saturation=num(e,prop(e,target,"gradeSaturation"));
            edits.grade_vibrance=num(e,prop(e,target,"gradeVibrance"));
            edits.grade_gamut=num(e,prop(e,target,"gradeGamut"));
            if(edits.grade_saturation!=info.grade_saturation)edits.mask|=AR_PROJECT_EDIT_SATURATION;
            if(edits.grade_vibrance!=info.grade_vibrance)edits.mask|=AR_PROJECT_EDIT_VIBRANCE;
            if(edits.grade_gamut!=info.grade_gamut)edits.mask|=AR_PROJECT_EDIT_GAMUT;
        }
        if(t.creativeWBSpecified){
            edits.creative_wb_known=1;
            edits.creative_temperature=num(e,prop(e,target,"creativeTemperature"));
            edits.creative_tint=num(e,prop(e,target,"creativeTint"));
            if(edits.creative_temperature!=info.creative_temperature)edits.mask|=AR_PROJECT_EDIT_CREATIVE_TEMP;
            if(edits.creative_tint!=info.creative_tint)edits.mask|=AR_PROJECT_EDIT_CREATIVE_TINT;
        }
        if(changedMaterials){
            edits.mask|=AR_PROJECT_EDIT_MATERIALS;edits.film_id=t.film.c_str();edits.print_id=t.paper.c_str();
            edits.material_edr_known=t.printEDRSpecified?1:0;edits.print_extended_range=t.options.print_extended_range;
        }
        if(t.printEDRSpecified&&t.options.print_extended_range!=info.print_extended_range){
            edits.mask|=AR_PROJECT_EDIT_PRINT_EDR;edits.print_extended_range=t.options.print_extended_range;
        }
        if(changedFrame){
            edits.mask|=AR_PROJECT_EDIT_FRAME;edits.frame_format=t.frame.c_str();
            if(!t.frame.empty()){
                edits.frame_fog=num(e,prop(e,target,"frameFog"));edits.frame_leaks=num(e,prop(e,target,"frameLeaks"));
            }
        }
        auto change=[&](const char* key,double baseline,uint32_t mask,double& value){
            const double current=num(e,prop(e,target,key));
            if(current!=baseline){edits.mask|=mask;value=current;}
        };
        change("filmEV",info.film_ev,AR_PROJECT_EDIT_FILM_EV,edits.film_ev);
        change("paperEV",info.paper_ev,AR_PROJECT_EDIT_PAPER_EV,edits.paper_ev);
        change("highlights",info.highlights,AR_PROJECT_EDIT_HIGHLIGHTS,edits.highlights);
        change("shadows",info.shadows,AR_PROJECT_EDIT_SHADOWS,edits.shadows);
        change("whites",info.whites,AR_PROJECT_EDIT_WHITES,edits.whites);
        change("blacks",info.blacks,AR_PROJECT_EDIT_BLACKS,edits.blacks);
        change("halo",info.halation,AR_PROJECT_EDIT_HALATION,edits.halation);
        change("headroom",info.headroom,AR_PROJECT_EDIT_HEADROOM,edits.headroom);
        if(t.options.grain!=info.grain){edits.mask|=AR_PROJECT_EDIT_GRAIN;edits.grain=t.options.grain;}
        if(t.options.auto_exposure!=info.auto_exposure){edits.mask|=AR_PROJECT_EDIT_AUTO_EXPOSURE;edits.auto_exposure=t.options.auto_exposure;}
        if(t.raw){
            const int mode=integer(e,prop(e,target,"rawWhiteBalance"),0,4);
            const double temp=num(e,prop(e,target,"rawTemperature")),tint=num(e,prop(e,target,"rawTint"));
            if(mode!=info.raw_white_balance||(mode==3&&(temp!=info.raw_temperature||tint!=info.raw_tint))){
                if(mode!=3)throw std::runtime_error("only explicit custom RAW white balance changes can return to Android");
                edits.mask|=AR_PROJECT_EDIT_RAW_WB;edits.raw_temperature=temp;edits.raw_tint=tint;
            }
        }
        if(t.opticsSpecified){
            edits.optics_known=1;
            edits.enlarger_lens_blur_um=num(e,prop(e,target,"lensBlurMicrometers"));
            edits.lens_blur_model=t.options.lens_blur_model;edits.print_midgray_model=t.options.print_midgray_model;
            edits.film_gamma=num(e,prop(e,target,"filmGamma"));edits.print_gamma=num(e,prop(e,target,"printGamma"));
            if(edits.enlarger_lens_blur_um!=info.enlarger_lens_blur_um||edits.lens_blur_model!=info.lens_blur_model)
                edits.mask|=AR_PROJECT_EDIT_ENLARGER_LENS;
            if(edits.print_midgray_model!=info.print_midgray_model)edits.mask|=AR_PROJECT_EDIT_MIDGRAY;
            if(edits.film_gamma!=info.film_gamma)edits.mask|=AR_PROJECT_EDIT_FILM_GAMMA;
            if(edits.print_gamma!=info.print_gamma)edits.mask|=AR_PROJECT_EDIT_PRINT_GAMMA;
        }
        if(t.developmentSpecified){
            edits.development_known=1;edits.film_development_seconds=t.options.film_development_seconds;
            edits.print_development_seconds=t.options.print_development_seconds;
            if(!info.development_known||edits.film_development_seconds!=info.film_development_seconds)edits.mask|=AR_PROJECT_EDIT_FILM_DEVELOPMENT;
            if(!info.development_known||edits.print_development_seconds!=info.print_development_seconds)edits.mask|=AR_PROJECT_EDIT_PRINT_DEVELOPMENT;
        }
        if(t.toneSpecified){
            edits.tone_curve_known=1;edits.tone_curve=t.options.tone_curve;
            if(!info.tone_curve_known||!ar_tone_curve_equal(&edits.tone_curve,&info.tone_curve))
                edits.mask|=AR_PROJECT_EDIT_TONE_CURVE;
        }
        if(!t.rotationSpecified&&info.rotation!=0)
            throw std::runtime_error("old native project has an unrepresented original rotation; reimport the original project first");
        const bool rotationChanged=t.rotationSpecified&&t.options.manual_rotation!=info.rotation;
        if(rotationChanged){
            edits.mask|=AR_PROJECT_EDIT_ROTATION;edits.manual_rotation=t.options.manual_rotation;
        }
        const bool crop=boolean(e,prop(e,target,"cropActive"));
        bool cropChanged=crop!=(info.crop_active!=0)||(rotationChanged&&(crop||info.crop_active));
        if(crop){
            edits.crop_center_x=num(e,prop(e,target,"cropCenterX"));edits.crop_center_y=num(e,prop(e,target,"cropCenterY"));
            edits.crop_size_x=num(e,prop(e,target,"cropSizeX"));edits.crop_size_y=num(e,prop(e,target,"cropSizeY"));
            cropChanged=cropChanged||edits.crop_center_x!=info.crop_center_x||edits.crop_center_y!=info.crop_center_y||
                edits.crop_size_x!=info.crop_size_x||edits.crop_size_y!=info.crop_size_y;
        }
        if(cropChanged){
            if(info.has_unmapped_geometry||info.has_unmapped_masks||info.has_unmapped_stamp)
                throw std::runtime_error("original project has unsupported crop-dependent controls");
            if(crop){
                int x,y,w,h;
                if(ar_crop_rect(integer(e,a[2],1,20000),integer(e,a[3],1,20000),
                    float(edits.crop_center_x),float(edits.crop_center_y),float(edits.crop_size_x),float(edits.crop_size_y),
                    &x,&y,&w,&h))throw std::runtime_error("crop has no proven source samples");
            }
            edits.mask|=AR_PROJECT_EDIT_CROP;edits.crop_active=crop?1:0;
        }
        if(!edits.mask)throw std::runtime_error("no supported changed controls; copy original project instead");
        struct Owned { AREditedManifest v{};~Owned(){ar_camera_project_edited_manifest_free(&v);} } out;
        if(ar_camera_project_edit_manifest(static_cast<const uint8_t*>(data),length,&edits,&out.v)){
            if(changedMaterials||changedFrame)
                throw std::runtime_error("原工程含尚未等价适配的显影、相纸或片边路径（旧本机未确认高光扩展、负片扫描 / DI、专门冲洗、银盐级别或片边标记等）；可复制原 Android 工程，或保留独立本机版本。");
            throw std::runtime_error("changed controls are not compatible with the original Android recipe");
        }
        napi_value result;void* dst=nullptr;AR_NAPI(napi_create_arraybuffer(e,out.v.length,&dst,&result));
        std::memcpy(dst,out.v.bytes,out.v.length);return result;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value developmentChoices(napi_env e,napi_callback_info call){
    try{
        size_t n=1;napi_value a;AR_NAPI(napi_get_cb_info(e,call,&n,&a,nullptr,nullptr));
        if(n!=1)throw std::runtime_error("expected development family");
        const int family=integer(e,a,0,1);
        napi_value result;AR_NAPI(napi_create_array_with_length(e,5,&result));
        for(int i=0;i<5;++i){napi_value v;AR_NAPI(napi_create_int32(e,ar_development_time_at(family,i),&v));AR_NAPI(napi_set_element(e,result,i,v));}
        return result;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value supportsDevelopment(napi_env e,napi_callback_info call){
    try{
        size_t n=4;napi_value a[4];AR_NAPI(napi_get_cb_info(e,call,&n,a,nullptr,nullptr));
        if(n!=4)throw std::runtime_error("expected film, paper, route and development family");
        auto film=str(e,a[0]),paper=str(e,a[1],true);
        const int v=ar_camera_project_development_available(film.c_str(),paper.c_str(),integer(e,a[2],0,3),integer(e,a[3],0,1));
        if(v<0)throw std::runtime_error("unknown development material");
        napi_value result;AR_NAPI(napi_get_boolean(e,v!=0,&result));return result;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value sampleToneCurve(napi_env e,napi_callback_info call){
    try{
        size_t n=4;napi_value a[4];AR_NAPI(napi_get_cb_info(e,call,&n,a,nullptr,nullptr));
        if(n!=4)throw std::runtime_error("expected tone curve, channel, composed flag and sample count");
        auto tone=readTone(e,a[0]);const int channel=integer(e,a[1],0,3),count=integer(e,a[3],2,512);
        const int composed=boolean(e,a[2])?1:0;
        float points[512]{};
        if(ar_tone_curve_sample(&tone,channel,composed,points,count))throw std::runtime_error("invalid tone curve graph");
        napi_value result;AR_NAPI(napi_create_array_with_length(e,count,&result));
        for(int i=0;i<count;++i){napi_value v;AR_NAPI(napi_create_double(e,points[i],&v));AR_NAPI(napi_set_element(e,result,i,v));}
        return result;
    }catch(const std::exception& err){return error(e,err);}
}
napi_value cropRect(napi_env e,napi_callback_info call){
    try{
        size_t n=6;napi_value a[6];AR_NAPI(napi_get_cb_info(e,call,&n,a,nullptr,nullptr));
        if(n!=6)throw std::runtime_error("expected crop source dimensions and normalized geometry");
        int x,y,w,h;
        if(ar_crop_rect(integer(e,a[0],1,20000),integer(e,a[1],1,20000),
            float(num(e,a[2])),float(num(e,a[3])),float(num(e,a[4])),float(num(e,a[5])),&x,&y,&w,&h))
            throw std::runtime_error("crop geometry has no source samples");
        napi_value o;AR_NAPI(napi_create_object(e,&o));
        setInt(e,o,"x",x);setInt(e,o,"y",y);setInt(e,o,"width",w);setInt(e,o,"height",h);return o;
    }catch(const std::exception& err){return error(e,err);}
}
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
napi_value outputStorageStats(napi_env e,napi_callback_info){
    try{
        napi_value o,a,b;AR_NAPI(napi_create_object(e,&o));
        AR_NAPI(napi_create_double(e,double(liveExternalBytes.load()),&a));
        AR_NAPI(napi_create_double(e,double(finalizedExternalBytes.load()),&b));
        AR_NAPI(napi_set_named_property(e,o,"liveBytes",a));
        AR_NAPI(napi_set_named_property(e,o,"finalizedBytes",b));return o;
    }catch(const std::exception& err){return error(e,err);}
}
#endif
napi_value registerModule(napi_env e,napi_value exports){
    napi_property_descriptor desc[]={
        {"configure",nullptr,configure,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"cancel",nullptr,cancel,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"releasePreview",nullptr,releasePreview,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"normalizeRgba",nullptr,ar_harmony::normalize_raster,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"renderRgba",nullptr,rgba,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"renderRaw",nullptr,raw,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"inspectProject",nullptr,inspectProject,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"cropRect",nullptr,cropRect,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"sampleToneCurve",nullptr,sampleToneCurve,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"developmentChoices",nullptr,developmentChoices,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"supportsDevelopment",nullptr,supportsDevelopment,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"validateRecipe",nullptr,validateRecipe,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"deriveProjectManifest",nullptr,deriveProjectManifest,nullptr,nullptr,nullptr,napi_default,nullptr},
        {"supportsPrintHighlightExpansion",nullptr,supportsPrintHighlightExpansion,nullptr,nullptr,nullptr,napi_default,nullptr}
#ifdef AR_NAPI_OUTPUT_DIAGNOSTICS
        ,{"outputStorageStats",nullptr,outputStorageStats,nullptr,nullptr,nullptr,napi_default,nullptr}
#endif
    };
    napi_define_properties(e,exports,sizeof(desc)/sizeof(desc[0]),desc);return exports;
}
}
#if defined(__OHOS__)
static napi_module module={.nm_version=1,.nm_flags=0,.nm_filename=nullptr,.nm_register_func=registerModule,.nm_modname="entry",.nm_priv=nullptr,.reserved={0}};
extern "C" __attribute__((constructor)) void RegisterArgentroom(){napi_module_register(&module);}
#else
NAPI_MODULE(NODE_GYP_MODULE_NAME,registerModule)
#endif
