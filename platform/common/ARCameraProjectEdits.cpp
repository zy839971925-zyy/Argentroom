// SPDX-License-Identifier: GPL-3.0-or-later
#include "ARCameraProjectWriter.hpp"
#include "ARCameraProject.h"
#include "ARBridge.h"
#include "NativeDevelopment.h"
#include "profiles/json_min.h"
#include <algorithm>
#include <cmath>
#include <iterator>
#include <cstdlib>
#include <cstring>
#include <iomanip>
#include <locale>
#include <limits>
#include <map>
#include <new>
#include <sstream>
#include <stdexcept>
#include <string_view>
namespace ar::portable {
namespace {
using spk::json::Parser;
using spk::json::Value;
void check(bool ok,const char* message){if(!ok)throw std::runtime_error(message);}
ARCameraProjectInfo inspect(const std::string& s){
    ARCameraProjectInfo info{};
    check(!ar_camera_project_manifest(reinterpret_cast<const uint8_t*>(s.data()),s.size(),&info),"invalid manifest");
    check(info.recipe_state==2,"requires an edited Android recipe");
    return info;
}
std::string number(double value,double lo,double hi) {
    check(std::isfinite(value) && value>=lo && value<=hi,"edit out of bounds");
    std::ostringstream out;
    out.imbue(std::locale::classic());
    out<<std::setprecision(std::numeric_limits<double>::max_digits10)<<value;
    return out.str();
}
// Generated from the same canonical stock data actually used by Android
// and verified against the optical profiles. The portable bridge can
// independently resolve a default paper without trusting a UI label.
struct Material {
    const char* id;
    bool film, positive, silver,printEDR;
    const char* target;
};
constexpr Material catalog[]{
#include "ARProjectCatalog.inc"
};
Material material(const std::string& id,bool film) {
    auto at=std::lower_bound(std::begin(catalog),std::end(catalog),id,
        [](const Material& m,const std::string& key){return std::string_view(m.id)<key;});
    check(at!=std::end(catalog)&&id==at->id&&at->film==film,"unknown or wrong-stage stock");
    return *at;
}
int route(const Material& film,bool scan,bool di){
    if(scan)return AR_ROUTE_DIRECT_SCAN;
    return di&&!film.positive?AR_ROUTE_DI:AR_ROUTE_PRINT;
}
const Value* child(const Value& node,const char* key) {
    check(node.is_object(),"missing object");
    return node.has(key)?&node.at(key):nullptr;
}
bool flagValue(const Value& node,const char* key,bool fallback=false) {
    const auto* v=child(node,key);
    if(!v)return fallback;
    check(v->type==spk::json::Type::Bool,"invalid route flag");return v->boolean;
}
double numericValue(const Value& node,const char* key,double fallback=0) {
    const auto* v=child(node,key);
    if(!v)return fallback;
    check(v->is_number()&&!v->is_null_number&&std::isfinite(v->number),"invalid route number");
    return v->number;
}
std::string stringValue(const Value& node,const char* key,const char* fallback="") {
    const auto* v=child(node,key);
    return v?v->as_string():std::string(fallback);
}
bool rebateFormat(const std::string& format) {
    static constexpr const char* formats[]={"135","135_half","120_645","120_6x6","120_6x7",
        "120_6x8","120_6x9","135_xpan","120_6x12","120_6x17"};
    return std::find(std::begin(formats),std::end(formats),format)!=std::end(formats);
}
// Replace only explicitly targeted value tokens. Never round-trip unrelated
// numbers through double, re-escape strings or search for keys by substring.
std::string editTokens(const std::string& s,const ARCameraProjectInfo& info,const Changes& c) {
    Parser::Spans spans;
    auto root=Parser(s,Parser::Document::PortableCameraProject).parse(&spans);
    const auto& r=root->at("recipe");
    const auto& cam=r.at("camera");
    const auto& hal=r.at("halation");
    std::map<size_t,std::pair<size_t,std::string>> patches;
    auto set=[&](const Value& node,std::string text) {
        auto [start,end]=spans.at(&node);
        check(patches.emplace(start,std::make_pair(end,std::move(text))).second,"duplicate edit");
    };
    std::map<size_t,std::string> insertions;
    auto put=[&](const Value& object,const char* key,std::string text) {
        check(object.is_object(),"missing edit object");
        if(object.has(key)){set(object.at(key),std::move(text));return;}
        // Insert a missing known member immediately before its actual closing
        // brace; preserve all original whitespace and unknown/key spellings.
        const size_t pos=spans.at(&object).second-1;
        check(s[pos]=='}',"invalid object span");
        auto& inserted=insertions[pos];
        if(!object.object.empty()||!inserted.empty())inserted+=',';
        inserted+='"';inserted+=key;inserted+="\":";inserted+=text;
    };
    auto flag=[&](const Value& node,bool b) { set(node,b?"true":"false"); };
    if (c.filmEV) set(cam.at("exposureCompensationEv"),number(*c.filmEV,-8,8));
    if (c.paperEV) {
        check(std::abs(*c.paperEV)<=8,"paper EV");
        set(r.at("enlarger").at("printExposure"),number(std::exp2(*c.paperEV),1./256,256));
    }
    if (c.highlights) set(cam.at("toneHighlights"),number(*c.highlights,-100,100));
    if (c.shadows) set(cam.at("toneShadows"),number(*c.shadows,-100,100));
    if (c.whites) set(cam.at("toneWhites"),number(*c.whites,-100,100));
    if (c.blacks) set(cam.at("toneBlacks"),number(*c.blacks,-100,100));
    if (c.autoExposure) flag(cam.at("autoExposure"),*c.autoExposure);
    if (c.grain) flag(r.at("grain").at("active"),*c.grain);
    if (c.halation) {
        // Do not turn on the whole scattering/halation block implicitly.
        check(hal.at("active").boolean,"inactive halation");
        set(hal.at("halationAmount"),number(*c.halation,0,4));
    }
    if (c.headroom) {
        check(hal.at("headroomRev").as_number()==1,"legacy headroom");
        set(hal.at("headroomEv"),number(*c.headroom,0,8));
    }
    if (c.customWB) {
        check(info.is_raw,"RAW WB on JPEG");
        const auto& raw=r.at("raw");
        set(raw.at("whiteBalance"),"\"CUSTOM\"");
        set(raw.at("temperature"),number(c.customWB->kelvin,1000,12000));
        set(raw.at("tint"),number(c.customWB->tint,.2,1.8));
    }
    if(c.rotation){
        check(!info.has_unmapped_geometry&&!info.has_unmapped_masks&&!info.has_unmapped_stamp,
              "unsupported rotation space");
        check(*c.rotation==0||*c.rotation==90||*c.rotation==180||*c.rotation==270,
              "unsupported manual rotation");
        // An existing crop's coordinates must be explicitly represented
        // in the new upright space, even when the numeric crop is symmetric.
        check(*c.rotation==info.rotation||!info.crop_active||c.crop.has_value(),
              "missing rotated crop coordinates");
        set(root->at("rotation"),std::to_string(*c.rotation));
    }
    if (c.crop) {
        check(!info.has_unmapped_geometry && !info.has_unmapped_masks && !info.has_unmapped_stamp,
              "unsupported crop space");
        const auto& input=r.at("input");
        const auto& crop=*c.crop;
        flag(input.at("crop"),crop.enabled);
        if (crop.enabled) {
            auto pair=[](double x,double y,double lo) {
                return "["+number(x,lo,1)+","+number(y,lo,1)+"]";
            };
            set(input.at("cropCenter"),pair(crop.centerX,crop.centerY,0));
            set(input.at("cropSize"),pair(crop.sizeX,crop.sizeY,.00001));
        }
    }
    const auto originalFilm=material(info.film_id,true);
    const int originalRoute=route(originalFilm,info.scan_film,info.digital_intermediate);
    const int originalAuto=originalFilm.positive?AR_ROUTE_DIRECT_SCAN:AR_ROUTE_PRINT;
    // An old local project with no route field must not export a different
    // optical process from its actual displayed result.
    const int knownRoute=c.currentNativeRoute?c.currentNativeRoute:
        (c.materials?c.materials->nativeRoute:0);
    if(!c.outputRoute&&!c.materials){
        check(knownRoute ? knownRoute==originalRoute : originalRoute==originalAuto,
              "native projection does not represent original output route");
    }
    // Preserve every inactive field, and never use a historical native
    // projection (which had no tone-curve model) to claim an active
    // original curve was rendered equivalently.
    auto effect=[](const ARToneCurve& tone){
        if(!tone.active)return false;
        if(tone.contrast!=0)return true;
        for(int ch=0;ch<AR_TONE_CHANNELS;++ch)if(tone.count[ch]>=2)
            for(int i=0;i<tone.count[ch];++i)if(tone.x[ch][i]!=tone.y[ch][i])return true;
        return false;
    };
    check(!info.tone_curve_known||!effect(info.tone_curve)||c.nativeToneKnown,
          "legacy native project did not represent the original active tone curve");
    check(!info.has_unmapped_curve,"unmapped tone curve; preserve the original recipe");
    check(!info.has_unmapped_optics&&info.optics_known,"unmapped optical revision; preserve the original recipe");
    const bool opticsEdit=c.enlargerLens.has_value()||c.printMidgray.has_value()||
        c.filmGamma.has_value()||c.printGamma.has_value();
    // Even dormant non-unity controls can become active after material or
    // route changes. A legacy native view cannot claim it represented them.
    check(c.nativeOpticsKnown||(!opticsEdit&&info.lens_blur_model==0&&
        info.print_midgray_model==0&&info.film_gamma==1&&info.print_gamma==1),
        "legacy native project did not represent optical revisions");
    const bool toneEdit=c.toneCurve.has_value();
    if(toneEdit){
        check(c.nativeToneKnown&&info.tone_curve_known&&!info.has_unmapped_curve,
              "unmapped tone curve; preserve the original recipe");
        check(!info.has_unmapped_display_look,"unmapped display look; preserve the original recipe");
        check(ar_tone_curve_validate(&*c.toneCurve)==0,"invalid tone curve");
    }
    const bool contrastEdit=toneEdit&&c.toneCurve->contrast!=info.tone_curve.contrast;
    const bool gradeEdit=c.saturation.has_value()||c.vibrance.has_value()||c.gamut.has_value();
    const bool oldGrade=info.grade_saturation!=0||info.grade_vibrance!=0||info.grade_gamut!=0;
    check(!oldGrade||c.nativeGradeKnown,"legacy native project did not represent the original creative colour grade");
    if(gradeEdit){
        check(c.nativeGradeKnown,"missing current creative grade");
        check(!info.has_unmapped_curve,"unmapped active tone curve; preserve the original recipe");
        if(info.has_unmapped_display_look){
            const auto& g=r.at("grade");
            check(c.materials&&c.materials->film!=info.film_id&&stringValue(g,"displayLook")=="filmic.lc_standard.219e3035",
                  "unmapped display look cannot be represented as a creative grade");
        }
    }
    if(gradeEdit||contrastEdit){
        if(const auto* g=child(r,"grade")){
            if(c.saturation)put(*g,"saturation",number(*c.saturation,-100,100));
            if(c.vibrance)put(*g,"vibrance",number(*c.vibrance,-100,100));
            if(c.gamut)put(*g,"gamutCompress",number(*c.gamut,0,100));
            if(contrastEdit)put(*g,"contrast",number(c.toneCurve->contrast,-100,100));
        }else{
            std::string grade="{";
            auto add=[&](const char* key,const std::optional<double>& v,double lo){
                if(!v)return;
                if(grade.size()>1)grade+=",";
                grade+="\""+std::string(key)+"\":"+number(*v,lo,100);
            };
            add("saturation",c.saturation,-100);add("vibrance",c.vibrance,-100);add("gamutCompress",c.gamut,0);
            if(contrastEdit)add("contrast",double(c.toneCurve->contrast),-100);
            grade+="}";put(r,"grade",grade);
        }
    }
    if(toneEdit){
        const auto& next=*c.toneCurve;const auto& old=info.tone_curve;
        const bool activeChanged=next.active!=old.active;
        const char* names[]={"master","red","green","blue"};
        auto equalChannel=[&](int ch){
            if(next.count[ch]!=old.count[ch])return false;
            for(int i=0;i<next.count[ch];++i)
                if(next.x[ch][i]!=old.x[ch][i]||next.y[ch][i]!=old.y[ch][i])return false;
            return true;
        };
        auto channelJson=[&](int ch){
            std::string text="[";
            for(int i=0;i<next.count[ch];++i){
                if(i)text+=",";
                text+="["+number(next.x[ch][i],0,1)+","+number(next.y[ch][i],0,1)+"]";
            }
            return text+"]";
        };
        if(const auto* existing=child(r,"toneCurve")){
            if(activeChanged)put(*existing,"active",next.active?"true":"false");
            for(int ch=0;ch<AR_TONE_CHANNELS;++ch)
                if(!equalChannel(ch))put(*existing,names[ch],channelJson(ch));
        }else{
            std::string obj="{";
            auto append=[&](const char* name,const std::string& value){
                if(obj.size()>1)obj+=",";
                obj+="\""+std::string(name)+"\":"+value;
            };
            if(activeChanged)append("active",next.active?"true":"false");
            for(int ch=0;ch<AR_TONE_CHANNELS;++ch)if(!equalChannel(ch))append(names[ch],channelJson(ch));
            if(obj.size()>1)put(r,"toneCurve",obj+"}");
        }
    }
    const bool oldCreativeWB=std::abs(float(info.creative_temperature))>=1e-3f||
        std::abs(float(info.creative_tint))>=1e-3f;
    const bool creativeEdit=c.creativeTemperature.has_value()||c.creativeTint.has_value();
    check(!oldCreativeWB||c.nativeCreativeWBKnown,
          "legacy native project did not represent original creative white balance");
    if(creativeEdit){
        check(c.nativeCreativeWBKnown,"missing current creative white balance");
        check(!info.has_unmapped_stock_balance,"unmapped film-stock balance is not creative white balance");
        if(const auto* existingWB=child(r,"creativeWb")){
            if(c.creativeTemperature)put(*existingWB,"temp",number(*c.creativeTemperature,-100,100));
            if(c.creativeTint)put(*existingWB,"tint",number(*c.creativeTint,-100,100));
        }else{
            std::string wb="{";
            if(c.creativeTemperature)wb+="\"temp\":"+number(*c.creativeTemperature,-100,100);
            if(c.creativeTint){
                if(wb.size()>1)wb+=",";
                wb+="\"tint\":"+number(*c.creativeTint,-100,100);
            }
            wb+="}";put(r,"creativeWb",wb);
        }
    }
    int destinationRoute=0;
    std::string destinationPaper;
    if (c.materials||c.outputRoute||c.diBlue) {
        const auto old=material(info.film_id,true);
        const std::string nextID=c.materials?c.materials->film:std::string(info.film_id);
        const auto next=material(nextID,true);
        const auto& output=r.at("output");
        const bool scan=flagValue(output,"scanFilm"),di=flagValue(output,"digitalIntermediate");
        const bool filmChanged=nextID!=info.film_id;
        const int previousRoute=route(old,scan,di);
        bool nextScan=scan,nextDI=di;
        if(filmChanged&&(old.positive||next.positive)){
            nextScan=next.positive;nextDI=false;
        }
        // Select an explicit route only when selected by the native user.
        // A direct scan with a dormant DI flag remains exactly that until
        // the effective route is deliberately changed.
        if(c.outputRoute){
            check(*c.outputRoute>=AR_ROUTE_PRINT&&*c.outputRoute<=AR_ROUTE_DI,"invalid route edit");
            check(!(next.positive&&*c.outputRoute==AR_ROUTE_DI),"positive film has no DI route");
            if(route(next,nextScan,nextDI)!=*c.outputRoute){
                nextScan=*c.outputRoute==AR_ROUTE_DIRECT_SCAN;
                nextDI=*c.outputRoute==AR_ROUTE_DI;
            }
        }
        destinationRoute=route(next,nextScan,nextDI);
        if(c.materials){
            const int native=c.materials->nativeRoute;
            if(native){
                check(native>=AR_ROUTE_PRINT&&native<=AR_ROUTE_DI&&native==destinationRoute,
                      "inconsistent native material route");
            }else{
                // Pre-route native projects only displayed native auto.
                check(!di&&previousRoute==(old.positive?AR_ROUTE_DIRECT_SCAN:AR_ROUTE_PRINT)
                      &&destinationRoute==(next.positive?AR_ROUTE_DIRECT_SCAN:AR_ROUTE_PRINT),
                      "legacy native project did not represent prior material route");
            }
        }
        if(c.diBlue)check(destinationRoute==AR_ROUTE_DI,"blue compensation requires DI");
        if(c.outputRoute){
            check(!knownRoute||knownRoute==destinationRoute,"inconsistent explicit native route");
            if(destinationRoute==AR_ROUTE_PRINT&&previousRoute!=AR_ROUTE_PRINT&&info.print_extended_range){
                const bool wanted=c.printEDR.value_or(true);
                const bool matches=c.currentNativeEDR.has_value()?
                    c.currentNativeEDR.value_or(!wanted)==wanted:
                    (c.materials&&c.materials->nativePrintEDR.value_or(!wanted)==wanted);
                check(matches,"activating print requires an explicit highlight expansion value");
            }
        }
        const bool desiredEDR=c.printEDR.value_or(info.print_extended_range!=0);
        // A legacy native project never rendered EDR merely because its
        // foreign original contained it. Require an explicit local value
        // when an active material route must carry that control.
        if(c.materials&&(destinationRoute==AR_ROUTE_PRINT||previousRoute==AR_ROUTE_PRINT)){
            check(!desiredEDR||(c.materials->nativePrintEDR && *c.materials->nativePrintEDR),
                  "legacy native project did not represent print highlight recovery");
            if(c.materials->nativePrintEDR)
                check(*c.materials->nativePrintEDR==desiredEDR,"inconsistent material highlight recovery");
        }
        const auto& enlarger=r.at("enlarger");
        if(!old.positive||!next.positive){
            check(stringValue(enlarger,"paperGrade","2")=="2","unsupported non-standard paper grade");
            check(stringValue(enlarger,"illuminant","TH-KG3")=="TH-KG3"&&
                  numericValue(enlarger,"yFilterShift")==0&&numericValue(enlarger,"mFilterShift")==0&&
                  numericValue(enlarger,"preflashExposure")==0&&numericValue(enlarger,"preflashYFilterShift")==0&&
                  numericValue(enlarger,"preflashMFilterShift")==0&&
                  flagValue(enlarger,"printExposureCompensation",true),"unsupported precision enlarger controls");
            if(const auto* diffusion=child(enlarger,"diffusion"))
                check(!flagValue(*diffusion,"active"),"unsupported enlarger diffusion");
        }
        // Android disables the three colour grain sub-layers for silver
        // negatives. Until the native grade/grain path is extended, don't
        // assert interchangeability of an enabled silver grain simulation.
        check(!(old.silver||next.silver)||!info.grain,"unsupported silver grain configuration");
        auto validatePartner=[](const Material& film,const std::string& id) {
            const auto chosen=material(id,false);
            check(!film.silver||chosen.silver,"incompatible silver film and paper");
            // Native default neutral CC uses the profile database; colour
            // negatives on graded silver paper use Android's explicit
            // {C=0,M=0,Y=68} instead, so those routes are not yet equivalent.
            check(film.silver||!chosen.silver||id=="lab_print_2302","unsupported colour negative on graded silver paper");
        };
        if(previousRoute==AR_ROUTE_PRINT)validatePartner(old,info.print_id);
        if(const auto* balance=child(r,"creativeWb"))
            check(!flagValue(*balance,"balanceToFilmStock"),"unsupported film-balanced color correction");
        if(const auto* grade=child(r,"grade")){
            const auto look=stringValue(*grade,"displayLook");
            check(look.empty()||(look=="filmic.lc_standard.219e3035"&&filmChanged),
                  "unsupported display look");
            if(!look.empty())set(grade->at("displayLook"),"\"\""); // plain stock selection leaves LC
        }
        std::string paper=c.materials?c.materials->paper:std::string(info.print_id);
        if(next.positive&&destinationRoute==AR_ROUTE_DIRECT_SCAN) {
            // The native reversal route has no paper picker. Android keeps
            // the dormant prior paper ID; it has no effect on the scan.
            check(paper.empty()||paper==info.print_id,"positive film has no active print partner");
            paper=info.print_id;
            if(paper.empty())paper="kodak_2383";
            material(paper,false);
        } else {
            if(paper.empty())paper=next.target;
            if(destinationRoute==AR_ROUTE_PRINT)validatePartner(next,paper);
            else material(paper,false);
        }
        if(filmChanged)set(r.at("filmProfile"),"\""+nextID+"\"");
        if(paper!=info.print_id)put(r,"printProfile","\""+paper+"\"");
        if(scan!=nextScan)put(output,"scanFilm",nextScan?"true":"false");
        if(di!=nextDI)put(output,"digitalIntermediate",nextDI?"true":"false");
        if(c.diBlue&&*c.diBlue!=flagValue(output,"diBlue"))put(output,"diBlue",*c.diBlue?"true":"false");
        destinationPaper=paper;
    }
    // A native client that did not have the clock must not publish an
    // edit as though it had represented an active original timing.
    check(!info.has_unmapped_development,"unknown development timing; preserve the original recipe");
    if(c.filmDevelopment||c.printDevelopment)
        check(c.nativeDevelopmentKnown&&info.development_known,"missing current development clock");
    const auto nextFilm=c.materials?material(c.materials->film,true):originalFilm;
    const int nextRoute=destinationRoute?destinationRoute:originalRoute;
    std::string oldPaper=info.print_id;
    if(oldPaper.empty())oldPaper=originalFilm.target;
    std::string nextPaper=destinationPaper.empty()?oldPaper:destinationPaper;
    if(nextPaper.empty())nextPaper=nextFilm.target;
    const int f=ar_development::stored(AR_DEVELOPMENT_FILM,c.filmDevelopment.value_or(info.film_development_seconds));
    const int p=ar_development::stored(AR_DEVELOPMENT_PRINT,c.printDevelopment.value_or(info.print_development_seconds));
    check(f>=0&&p>=0,"invalid development time");
    const bool oldFilmClock=info.film_development_seconds>0&&ar_development::supported(AR_DEVELOPMENT_FILM,originalFilm.id);
    const bool oldPaperClock=info.print_development_seconds>0&&originalRoute==AR_ROUTE_PRINT&&ar_development::supported(AR_DEVELOPMENT_PRINT,oldPaper);
    const bool filmClock=f>0&&ar_development::supported(AR_DEVELOPMENT_FILM,nextFilm.id);
    const bool paperClock=p>0&&nextRoute==AR_ROUTE_PRINT&&ar_development::supported(AR_DEVELOPMENT_PRINT,nextPaper);
    check(!(oldFilmClock||oldPaperClock||filmClock||paperClock)||c.nativeDevelopmentKnown,
          "legacy native project did not represent active development time");
    if((c.filmDevelopment||c.printDevelopment)&&(oldFilmClock||oldPaperClock||filmClock||paperClock)){
        // The tested equivalence is the standard silver path, no
        // unrepresented grain sublayers or variable enlarger grade.
        check(!info.grain||(!originalFilm.silver&&!nextFilm.silver),"unsupported silver grain configuration");
        check(!info.has_unmapped_display_look&&!info.has_unmapped_stock_balance,"unsupported creative source controls");
        if(originalRoute==AR_ROUTE_PRINT||nextRoute==AR_ROUTE_PRINT){
            const auto& enlarger=r.at("enlarger");
            check(stringValue(enlarger,"paperGrade","2")=="2"&&stringValue(enlarger,"illuminant","TH-KG3")=="TH-KG3"&&
                numericValue(enlarger,"yFilterShift")==0&&numericValue(enlarger,"mFilterShift")==0&&
                numericValue(enlarger,"preflashExposure")==0&&
                numericValue(enlarger,"preflashYFilterShift")==0&&numericValue(enlarger,"preflashMFilterShift")==0&&
                flagValue(enlarger,"printExposureCompensation",true),"unsupported precision enlarger controls");
            if(const auto* diffusion=child(enlarger,"diffusion"))
                check(!flagValue(*diffusion,"active"),"unsupported enlarger diffusion");
        }
    }
    if(c.filmDevelopment&&f!=info.film_development_seconds)put(r,"filmDevelopmentSeconds",std::to_string(f));
    if(c.printDevelopment&&p!=info.print_development_seconds)put(r,"printDevelopmentSeconds",std::to_string(p));
    if(c.enlargerLens){
        check(nextRoute==AR_ROUTE_PRINT,"lens PSF requires physical printing");
        const auto lens=*c.enlargerLens;
        // Activation is deliberate. A historical inert value can be kept
        // unchanged; switching a live control off must not rewrite its value.
        check(lens.model==1||(lens.model==0&&lens.micrometers==info.enlarger_lens_blur_um),
              "legacy lens value must be preserved");
        const auto& enlarger=r.at("enlarger");
        if(lens.micrometers!=info.enlarger_lens_blur_um)
            put(enlarger,"lensBlur",number(lens.micrometers,0,20));
        if(lens.model!=info.lens_blur_model){
            if(lens.model==1)number(lens.micrometers,0,20);
            put(enlarger,"lensBlurModelVersion",std::to_string(lens.model));
        }
    }
    if(c.printMidgray){
        check(nextRoute==AR_ROUTE_PRINT&&(*c.printMidgray==0||*c.printMidgray==1),
            "midgray revision requires physical printing");
    }
    if(c.filmGamma||c.printGamma){
        check(!c.printGamma||nextRoute==AR_ROUTE_PRINT,"paper gamma requires physical printing");
        const std::string film=c.filmGamma?number(*c.filmGamma,.05,3):"";
        const std::string paper=c.printGamma?number(*c.printGamma,.05,3):"";
        if(const auto* e=child(r,"experimental")){
            if(c.filmGamma)put(*e,"filmGammaFactor",film);
            if(c.printGamma)put(*e,"printGammaFactor",paper);
        }else{
            std::string exp="{";
            if(c.filmGamma)exp+="\"filmGammaFactor\":"+film;
            if(c.printGamma){if(c.filmGamma)exp+=",";exp+="\"printGammaFactor\":"+paper;}
            put(r,"experimental",exp+"}");
        }
    }
    if(c.printEDR) {
        const auto current=material(info.film_id,true);
        const auto next=c.materials?material(c.materials->film,true):current;
        if(!destinationRoute)destinationRoute=route(current,info.scan_film,info.digital_intermediate);
        std::string paper=destinationPaper.empty()?std::string(info.print_id):destinationPaper;
        if(paper.empty())paper=next.target;
        // Like Android, EDR is paper highlight expansion, not a negative
        // scan / reversal or silver-paper effect. Keep dormant original
        // flags untouched unless the user selected a real colour print route.
        check(destinationRoute==AR_ROUTE_PRINT&&!next.silver&&material(paper,false).printEDR,"highlight recovery requires a colour print with a bundled expansion table");
    }
    if(c.printEDR||c.printMidgray){
        if(const auto* settings=child(r,"print")){
            if(c.printEDR)put(*settings,"extendedDynamicRange",*c.printEDR?"true":"false");
            if(c.printMidgray)put(*settings,"midgrayReferenceModelVersion",std::to_string(*c.printMidgray));
        }else{
            std::string settingsJson="{";
            if(c.printEDR)settingsJson+=*c.printEDR?"\"extendedDynamicRange\":true":"\"extendedDynamicRange\":false";
            if(c.printMidgray){
                if(c.printEDR)settingsJson+=",";
                settingsJson+="\"midgrayReferenceModelVersion\":"+std::to_string(*c.printMidgray);
            }
            put(r,"print",settingsJson+"}");
        }
    }
    if(c.frame) {
        check(!info.has_unmapped_geometry&&!info.has_unmapped_masks&&!info.has_unmapped_stamp,
              "unsupported previous frame geometry or annotation");
        const auto& edge=cam.at("filmEdge");
        check(!flagValue(edge,"dateActive")&&!flagValue(edge,"dateWithData")&&stringValue(edge,"edgeText").empty(),
              "unsupported frame annotation");
        // Native uses the shared engine's standard strip and fixed seeds.
        // Do not invent a mapping from a custom legacy carrier or gate.
        check(stringValue(edge,"mode","strip")=="strip"&&stringValue(edge,"gate","auto")=="auto"&&
              stringValue(edge,"holes","white")=="white"&&stringValue(edge,"carrier","none")=="none"&&
              numericValue(edge,"cameraSeed",1)==1&&numericValue(edge,"frameSeed",1)==1&&
              numericValue(edge,"frameNumber",0)==0,"unsupported non-standard film rebate");
        const auto& frame=*c.frame;
        if(frame.format.empty()){
            if(flagValue(edge,"active"))set(edge.at("active"),"false");
        }else{
            check(rebateFormat(frame.format),"unknown film rebate format");
            put(edge,"active","true");
            put(edge,"format","\""+frame.format+"\"");
            put(edge,"preserveComposition","true");
            put(edge,"fog",number(frame.fog,0,4));
            put(edge,"leaks",number(frame.leaks,0,4));
        }
    }
    for(auto& [pos,member]:insertions)
        check(patches.emplace(pos,std::make_pair(pos,std::move(member))).second,"overlapping insertion");
    std::string result;
    size_t cursor=0;
    for (const auto& [start,patch]:patches) {
        result.append(s,cursor,start-cursor);
        result+=patch.second;
        cursor=patch.first;
    }
    result.append(s,cursor);
    check(s!=result,"no change");
    // Leave room for the Android working recipe envelope, separate from
    // the v1 header limit. Strict Android validation remains authoritative.
    check(result.size()<=(4u<<20)-32768,"working recipe size");
    inspect(result);
    return result;
}
}
int defaultRoute(const std::string& filmID){return material(filmID,true).positive?AR_ROUTE_DIRECT_SCAN:AR_ROUTE_PRINT;}
int effectiveRoute(const std::string& filmID,bool scan,bool di){
    return route(material(filmID,true),scan,di);
}
bool printEDRAvailable(const std::string& filmID,const std::string& paperID,int selectedRoute){
    const auto film=material(filmID,true);
    check(selectedRoute>=AR_ROUTE_LEGACY_AUTO&&selectedRoute<=AR_ROUTE_DI,"invalid output route");
    const int actual=selectedRoute?selectedRoute:defaultRoute(filmID);
    return actual==AR_ROUTE_PRINT&&!film.silver&&material(paperID.empty()?film.target:paperID,false).printEDR;
}
bool developmentAvailable(const std::string& filmID,const std::string& paperID,int selectedRoute,int family){
    const auto film=material(filmID,true);
    check(selectedRoute>=AR_ROUTE_LEGACY_AUTO&&selectedRoute<=AR_ROUTE_DI,"invalid route");
    if(family==AR_DEVELOPMENT_FILM)return ar_development::supported(family,filmID);
    check(family==AR_DEVELOPMENT_PRINT,"invalid time family");
    if((selectedRoute?selectedRoute:defaultRoute(filmID))!=AR_ROUTE_PRINT)return false;
    const std::string paper=paperID.empty()?film.target:paperID;
    return !paper.empty()&&ar_development::supported(family,material(paper,false).id);
}
std::string editManifest(const std::string& original,const Changes& changes){
    return editTokens(original,inspect(original),changes);
}
}
extern "C" {
int32_t ar_camera_project_default_route(const char* film){
    if(!film)return -1;
    try{return ar::portable::defaultRoute(film);}catch(...){return -1;}
}
int32_t ar_camera_project_effective_route(const char* film,int32_t scan,int32_t di){
    if(!film||scan<0||scan>1||di<0||di>1)return -1;
    try{return ar::portable::effectiveRoute(film,scan!=0,di!=0);}catch(...){return -1;}
}
int32_t ar_camera_project_print_edr_available(const char* film,const char* paper){
    if(!film||!paper)return -1;
    try{return ar::portable::printEDRAvailable(film,paper,AR_ROUTE_LEGACY_AUTO)?1:0;}catch(...){return -1;}
}
int32_t ar_camera_project_print_edr_available_for_route(const char* film,const char* paper,int32_t route){
    if(!film||!paper)return -1;
    try{return ar::portable::printEDRAvailable(film,paper,route)?1:0;}catch(...){return -1;}
}
int32_t ar_camera_project_development_available(const char* film,const char* paper,int32_t route,int32_t family){
    if(!film||!paper)return -1;
    try{return ar::portable::developmentAvailable(film,paper,route,family)?1:0;}catch(...){return -1;}
}
int32_t ar_camera_project_edit_manifest(const uint8_t* original,size_t length,const ARProjectEdits* e,AREditedManifest* out){
    if(!out)return 1;
    *out={};
    if(!original||!length||length>(4u<<20)+32768||!e||!e->mask||(e->mask&~AR_PROJECT_EDIT_ALL))return 1;
    try{
        ar::portable::Changes c;
        if(e->mask&AR_PROJECT_EDIT_FILM_EV)c.filmEV=e->film_ev;
        if(e->mask&AR_PROJECT_EDIT_PAPER_EV)c.paperEV=e->paper_ev;
        if(e->mask&AR_PROJECT_EDIT_HIGHLIGHTS)c.highlights=e->highlights;
        if(e->mask&AR_PROJECT_EDIT_SHADOWS)c.shadows=e->shadows;
        if(e->mask&AR_PROJECT_EDIT_WHITES)c.whites=e->whites;
        if(e->mask&AR_PROJECT_EDIT_BLACKS)c.blacks=e->blacks;
        if(e->mask&AR_PROJECT_EDIT_HALATION)c.halation=e->halation;
        if(e->mask&AR_PROJECT_EDIT_HEADROOM)c.headroom=e->headroom;
        auto flag=[](int32_t x){if(x!=0&&x!=1)throw std::runtime_error("invalid edit flag");return x!=0;};
        if(e->mask&AR_PROJECT_EDIT_GRAIN)c.grain=flag(e->grain);
        if(e->mask&AR_PROJECT_EDIT_AUTO_EXPOSURE)c.autoExposure=flag(e->auto_exposure);
        if(e->mask&AR_PROJECT_EDIT_RAW_WB)c.customWB=ar::portable::CustomWB{e->raw_temperature,e->raw_tint};
        if(e->mask&AR_PROJECT_EDIT_ROTATION)c.rotation=e->manual_rotation;
        if(e->mask&AR_PROJECT_EDIT_CROP)c.crop=ar::portable::Crop{flag(e->crop_active),e->crop_center_x,e->crop_center_y,e->crop_size_x,e->crop_size_y};
        if(e->mask&AR_PROJECT_EDIT_MATERIALS){
            if(!e->film_id||!e->print_id)return 1;
            c.materials=ar::portable::Materials{e->film_id,e->print_id};
            if(flag(e->material_edr_known))c.materials->nativePrintEDR=flag(e->print_extended_range);
            c.materials->nativeRoute=e->output_route;
        }
        c.currentNativeRoute=e->output_route;
        c.nativeGradeKnown=flag(e->grade_known);
        c.nativeCreativeWBKnown=flag(e->creative_wb_known);
        c.nativeDevelopmentKnown=flag(e->development_known);
        c.nativeOpticsKnown=flag(e->optics_known);
        if(e->mask&AR_PROJECT_EDIT_ENLARGER_LENS)c.enlargerLens=ar::portable::EnlargerLens{e->enlarger_lens_blur_um,e->lens_blur_model};
        if(e->mask&AR_PROJECT_EDIT_MIDGRAY)c.printMidgray=e->print_midgray_model;
        if(e->mask&AR_PROJECT_EDIT_FILM_GAMMA)c.filmGamma=e->film_gamma;
        if(e->mask&AR_PROJECT_EDIT_PRINT_GAMMA)c.printGamma=e->print_gamma;
        if(e->mask&AR_PROJECT_EDIT_FILM_DEVELOPMENT)c.filmDevelopment=e->film_development_seconds;
        if(e->mask&AR_PROJECT_EDIT_PRINT_DEVELOPMENT)c.printDevelopment=e->print_development_seconds;
        c.nativeToneKnown=flag(e->tone_curve_known);
        if(e->mask&AR_PROJECT_EDIT_TONE_CURVE)c.toneCurve=e->tone_curve;
        if(e->mask&AR_PROJECT_EDIT_CREATIVE_TEMP)c.creativeTemperature=e->creative_temperature;
        if(e->mask&AR_PROJECT_EDIT_CREATIVE_TINT)c.creativeTint=e->creative_tint;
        if(e->mask&AR_PROJECT_EDIT_SATURATION)c.saturation=e->grade_saturation;
        if(e->mask&AR_PROJECT_EDIT_VIBRANCE)c.vibrance=e->grade_vibrance;
        if(e->mask&AR_PROJECT_EDIT_GAMUT)c.gamut=e->grade_gamut;
        if(flag(e->material_edr_known))c.currentNativeEDR=flag(e->print_extended_range);
        if(e->mask&AR_PROJECT_EDIT_ROUTE)c.outputRoute=e->output_route;
        if(e->mask&AR_PROJECT_EDIT_DI_BLUE)c.diBlue=flag(e->di_blue);
        if(e->mask&AR_PROJECT_EDIT_PRINT_EDR)c.printEDR=flag(e->print_extended_range);
        if(e->mask&AR_PROJECT_EDIT_FRAME){
            if(!e->frame_format)return 1;
            c.frame=ar::portable::FilmRebate{e->frame_format,e->frame_fog,e->frame_leaks};
        }
        const std::string edited=ar::portable::editManifest(std::string(reinterpret_cast<const char*>(original),length),c);
        auto* memory=static_cast<uint8_t*>(std::malloc(edited.size()));
        if(!memory)return 2;
        std::memcpy(memory,edited.data(),edited.size());
        out->bytes=memory;out->length=edited.size();return 0;
    }catch(const std::bad_alloc&){return 2;}catch(...){return 1;}
}
void ar_camera_project_edited_manifest_free(AREditedManifest* output){
    if(output){std::free(output->bytes);*output={};}
}
}
