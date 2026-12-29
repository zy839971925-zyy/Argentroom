// SPDX-License-Identifier: GPL-3.0-or-later
#include "ARCameraProject.h"
#include "NativeDevelopment.h"
#include "profiles/json_min.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <iterator>
#include <limits>
#include <stdexcept>
#include <string>

namespace {
using spk::json::Value;
using spk::json::Type;
constexpr size_t max_header=(4u<<20)+32u*1024;
constexpr uint64_t max_source=512ull*1024*1024;
void require(bool ok){if(!ok)throw std::runtime_error("invalid camera project manifest");}
const Value* child(const Value& v,const char* key){return v.has(key)?&v.at(key):nullptr;}
bool identifier(const std::string& id,bool allow_empty=false){
    return (allow_empty||!id.empty())&&id.size()<=100&&
      std::all_of(id.begin(),id.end(),[](unsigned char c){
        return(c>='a'&&c<='z')||(c>='A'&&c<='Z')||(c>='0'&&c<='9')||c=='_'||c=='-';
      });
}
template<size_t N> void copy(char (&out)[N],const std::string& s){
    require(s.size()<N);std::memcpy(out,s.data(),s.size());out[s.size()]='\0';
}
bool source_name(const std::string& s){
    // Exactly Android's retained camera filename, not a generic path.
    const std::string stem="Argentroom_";
    if(s.size()>128||s.rfind(stem,0)!=0)return false;
    const size_t dot=s.rfind('.');
    if(dot==std::string::npos || (s.substr(dot)!=".dng"&&s.substr(dot)!=".jpg"))return false;
    const auto base=s.substr(stem.size(),dot-stem.size());
    if(base.size()<19)return false; // YYYYMMDD_HHMMSS_mmm
    for(size_t i=0;i<base.size();++i){
        if(i==8||i==15||(i==19&&base.size()>19)){
            if(base[i]!='_')return false;
        } else if(base[i]<'0'||base[i]>'9')return false;
    }
    return base.size()==19||base.size()>=21;
}
uint64_t uint_field(const Value& v,uint64_t max){
    require(v.is_number()&&!v.is_null_number&&v.plain_integer_token&&
        std::isfinite(v.number)&&v.number>=0&&v.number<=double(max)&&std::floor(v.number)==v.number);
    return static_cast<uint64_t>(v.number);
}
double num(const Value* v,double fallback,double lo,double hi){
    if(!v)return fallback;
    require(v->is_number()&&!v->is_null_number&&std::isfinite(v->number)&&v->number>=lo&&v->number<=hi);
    return v->number;
}
bool boolean(const Value* v,bool fallback){
    if(!v)return fallback;
    require(v->type==Type::Bool);return v->boolean;
}
std::string string(const Value* v,const char* fallback=""){
    return v?v->as_string():std::string(fallback);
}
const Value& object(const Value& v,const char* key){
    const auto& child=v.at(key);require(child.is_object());return child;
}
void initialise(ARCameraProjectInfo& out){
    out={};
    copy(out.film_id,"fujifilm_velvia_100");
    out.auto_exposure=1;out.halation=1;out.headroom=4;
    out.raw_temperature=6504;out.raw_tint=1;
    out.film_gamma=1;out.print_gamma=1;
}
}

extern "C" int32_t ar_camera_project_manifest(const uint8_t* bytes,size_t count,ARCameraProjectInfo* output){
    if(!output)return 1;
    *output={};
    try{
        require(bytes&&count>0&&count<=max_header);
        const std::string text(reinterpret_cast<const char*>(bytes),count);
        const auto root=spk::json::Parser(text,spk::json::Parser::Document::PortableCameraProject).parse();
        require(root->is_object()&&root->at("schema").as_string()=="org.argentroom.camera-project"&&
                uint_field(root->at("version"),1)==1);
        ARCameraProjectInfo out;
        initialise(out);
        const auto name=root->at("source").as_string();
        const auto sha=root->at("sourceSha256").as_string();
        require(source_name(name)&&sha.size()==64&&std::all_of(sha.begin(),sha.end(),[](char c){
            return(c>='0'&&c<='9')||(c>='a'&&c<='f');
        }));
        copy(out.source_name,name);copy(out.source_sha256,sha);
        out.source_bytes=uint_field(root->at("sourceBytes"),max_source);require(out.source_bytes>0);
        out.is_raw=name.substr(name.rfind('.'))==".dng";
        const auto state=root->at("recipeState").as_string();
        out.recipe_state=state=="ORIGINAL_ONLY"?0:state=="RESET"?1:state=="EDITED"?2:-1;
        require(out.recipe_state>=0);
        out.rotation=static_cast<int32_t>(uint_field(root->at("rotation"),270));
        require(out.rotation%90==0);
        auto& tags=object(*root,"shotTags");
        require(tags.object.size()<=10&&(out.is_raw||tags.object.empty()));
        for(const auto& kv:tags.object){
            static const char* allowed[]={"Make","Model","FocalLength","FocalLengthIn35mmFilm","FNumber",
                "ApertureValue","ExposureTime","ShutterSpeedValue","PhotographicSensitivity","ISOSpeed"};
            require(std::find(std::begin(allowed),std::end(allowed),kv.first)!=std::end(allowed));
            const auto& value=kv.second->as_string();
            require(!value.empty()&&value.size()<=512);
        }
        if(out.recipe_state!=2){
            require(out.rotation==0&&!root->has("recipe"));
            *output=out;return 0;
        }
        const auto& recipe=object(*root,"recipe");
        // Keep all original Android JSON bytes separately. A projection does
        // not invent support for newer preset schemas or unknown film IDs.
        require(recipe.at("schema").as_string()=="org.argentroom.preset"&&
                uint_field(recipe.at("version"),2)==2);
        const auto film=recipe.at("filmProfile").as_string();
        const auto paper=string(child(recipe,"printProfile"));
        require(identifier(film)&&identifier(paper,true));
        copy(out.film_id,film);copy(out.print_id,paper);
        const auto& camera=object(recipe,"camera");
        out.film_ev=num(child(camera,"exposureCompensationEv"),0,-8,8);
        out.highlights=num(child(camera,"toneHighlights"),0,-100,100);
        out.shadows=num(child(camera,"toneShadows"),0,-100,100);
        out.whites=num(child(camera,"toneWhites"),0,-100,100);
        out.blacks=num(child(camera,"toneBlacks"),0,-100,100);
        out.auto_exposure=boolean(child(camera,"autoExposure"),true);
        if(const auto* printSettings=child(recipe,"print")){
            require(printSettings->is_object());
            out.print_extended_range=boolean(child(*printSettings,"extendedDynamicRange"),false);
        }
        if(const auto* route=child(recipe,"output")){
            require(route->is_object());
            out.scan_film=boolean(child(*route,"scanFilm"),false);
            out.digital_intermediate=boolean(child(*route,"digitalIntermediate"),false);
            out.di_blue=boolean(child(*route,"diBlue"),false);
        }
        if(const auto* creative=child(recipe,"creativeWb")){
            require(creative->is_object());
            out.creative_temperature=num(child(*creative,"temp"),0,-100,100);
            out.creative_tint=num(child(*creative,"tint"),0,-100,100);
            out.has_unmapped_stock_balance=boolean(child(*creative,"balanceToFilmStock"),false);
        }
        double contrast=0;
        if(const auto* grade=child(recipe,"grade")){
            require(grade->is_object());
            out.grade_saturation=num(child(*grade,"saturation"),0,-100,100);
            out.grade_vibrance=num(child(*grade,"vibrance"),0,-100,100);
            out.grade_gamut=num(child(*grade,"gamutCompress"),0,0,100);
            out.has_unmapped_display_look=!string(child(*grade,"displayLook")).empty();
            contrast=num(child(*grade,"contrast"),0,-100,100);
        }
        // Android's supported point curves are represented even while
        // dormant. Do not silently clamp, invent tangents or drop a legal
        // unusual channel. A malformed/unsupported model remains foreign.
        ARToneCurve tone{};tone.contrast=static_cast<float>(contrast);
        bool validTone=true;
        try{
            if(const auto* curve=child(recipe,"toneCurve")){
                require(curve->is_object());
                tone.active=boolean(child(*curve,"active"),false)?1:0;
                int c=0;
                for(const char* key:{"master","red","green","blue"}){
                    if(const auto* channel=child(*curve,key)){
                        require(channel->is_array()&&channel->array.size()<=AR_TONE_POINTS);
                        float x[AR_TONE_POINTS]{},y[AR_TONE_POINTS]{};
                        int i=0;
                        for(const auto& point:channel->array){
                            require(point->is_array()&&point->array.size()==2);
                            x[i]=static_cast<float>(num(point->array[0].get(),0,0,1));
                            y[i]=static_cast<float>(num(point->array[1].get(),0,0,1));
                            ++i;
                        }
                        require(ar_tone_curve_set_channel(&tone,c,x,y,i)==0);
                    }
                    ++c;
                }
            }
            require(ar_tone_curve_validate(&tone)==0);
        }catch(...){validTone=false;}
        out.tone_curve_known=validTone?1:0;out.has_unmapped_curve=validTone?0:1;
        if(validTone)out.tone_curve=tone;
        // Retain the actual Android discrete clock states, even if the
        // current material/route renders them dormant. Unknown times are
        // not silently converted into a represented native edit.
        try{
            const auto read=[&](const char* key,int family){
                const auto* v=child(recipe,key);
                const int time=v?int(uint_field(*v,INT32_MAX)):0;
                const int stored=ar_development::stored(family,time);require(stored>=0);return stored;
            };
            const int film=read("filmDevelopmentSeconds",AR_DEVELOPMENT_FILM),
                      paper=read("printDevelopmentSeconds",AR_DEVELOPMENT_PRINT);
            out.development_known=1;out.film_development_seconds=film;out.print_development_seconds=paper;
        }catch(...){out.has_unmapped_development=1;}
        const auto& print=object(recipe,"enlarger");
        out.paper_ev=std::log2(num(child(print,"printExposure"),1,1.0/256.0,256));
        // Keep unknown optics as preserved foreign bytes, never a falsely
        // equivalent derived recipe. Old unversioned lens values were inert.
        try{
            const auto revision=[](const Value* v){return v?int32_t(uint_field(*v,1)):0;};
            const int lens=revision(child(print,"lensBlurModelVersion"));
            const double maximum=std::numeric_limits<float>::max();
            const double blur=num(child(print,"lensBlur"),0,lens==1?0:-maximum,lens==1?20:maximum);
            int midgray=0;
            if(const auto* p=child(recipe,"print")){
                require(p->is_object());midgray=revision(child(*p,"midgrayReferenceModelVersion"));
            }
            double filmGamma=1,paperGamma=1;
            if(const auto* e=child(recipe,"experimental")){
                require(e->is_object());
                filmGamma=num(child(*e,"filmGammaFactor"),1,.05,3);
                paperGamma=num(child(*e,"printGammaFactor"),1,.05,3);
            }
            out.optics_known=1;out.lens_blur_model=lens;out.enlarger_lens_blur_um=blur;
            out.print_midgray_model=midgray;out.film_gamma=filmGamma;out.print_gamma=paperGamma;
        }catch(...){out.has_unmapped_optics=1;}
        const auto& hal=object(recipe,"halation");
        out.halation=num(child(hal,"halationAmount"),1,0,4);
        if(!boolean(child(hal,"active"),true))out.halation=0;
        out.headroom=num(child(hal,"headroomEv"),4,0,8);
        out.grain=boolean(child(object(recipe,"grain"),"active"),false);
        const auto& raw=object(recipe,"raw");
        const auto mode=string(child(raw,"whiteBalance"),"AS_SHOT");
        out.raw_white_balance=mode=="AS_SHOT"?0:mode=="DAYLIGHT"?1:mode=="TUNGSTEN"?2:
            mode=="CUSTOM"?3:mode=="CALIBRATED_AS_SHOT"?4:-1;
        require(out.raw_white_balance>=0);
        out.raw_temperature=num(child(raw,"temperature"),6504,1000,12000);
        out.raw_tint=num(child(raw,"tint"),1,0.2,1.8);
        const auto& input=object(recipe,"input");
        const auto straighten=num(child(input,"straighten"),0,-180,180);
        out.has_unmapped_geometry=straighten!=0;
        if(boolean(child(input,"crop"),false)){
            auto& center=input.at("cropCenter");auto& size=input.at("cropSize");
            require(center.is_array()&&center.array.size()==2&&size.is_array()&&size.array.size()==2);
            const double cx=num(center.array[0].get(),.5,0,1),cy=num(center.array[1].get(),.5,0,1);
            const double sx=num(size.array[0].get(),1,0.00001,1),sy=num(size.array[1].get(),1,0.00001,1);
            // Orthogonal manual turns share the actual Android upright
            // coordinate system. Non-orthogonal straighten is still
            // unsupported; never apply its crop to the wrong space.
            if(!out.has_unmapped_geometry){
                out.crop_active=1;out.crop_center_x=cx;out.crop_center_y=cy;
                out.crop_size_x=sx;out.crop_size_y=sy;
            }
        }
        if(const auto masks=child(recipe,"masks")){
            require(masks->is_object()||masks->is_array());
            if(masks->is_object()){
                require(masks->at("schema").as_string()=="org.argentroom.mask-set"&&
                    uint_field(masks->at("version"),1)==1);
                const auto& adjustments=masks->at("adjustments");
                require(adjustments.is_array());
                out.has_unmapped_masks=!adjustments.array.empty();
            }else out.has_unmapped_masks=!masks->array.empty();
        }
        if(const auto edge=child(camera,"filmEdge")){
            require(edge->is_object());
            if(boolean(child(*edge,"active"),false)){
                const auto format=edge->at("format").as_string();
                require(identifier(format));
                // Match only the upright composition-preserving native edge.
                if(boolean(child(*edge,"preserveComposition"),false)){
                    copy(out.frame_format,format);
                    out.frame_fog=num(child(*edge,"fog"),0,0,4);
                    out.frame_leaks=num(child(*edge,"leaks"),0,0,4);
                }else out.has_unmapped_geometry=1;
                out.has_unmapped_stamp=boolean(child(*edge,"dateActive"),false);
            }
        }
        if(const auto stamp=child(camera,"dateStamp"))
            out.has_unmapped_stamp=out.has_unmapped_stamp||boolean(child(*stamp,"active"),false);
        out.has_unmapped_stamp=out.has_unmapped_stamp||camera.has("captureOutputFrame");
        *output=out;
        return 0;
    }catch(...){return 1;}
}
