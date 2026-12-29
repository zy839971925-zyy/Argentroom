// SPDX-License-Identifier: GPL-3.0-or-later
// Real portable-engine oracle on a deterministic linear spatial chart.
// AR_OPTICS_BASELINE compiles against the historical (pre-tail) headers/library.
#include "ARBridge.h"
#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <iterator>
#include <memory>
#include <string>
#include <vector>
#ifndef AR_OPTICS_BASELINE
#include "spektra.h"
#include "DisplayPacking.h"
#endif
namespace {
void expect(bool ok,const char* why){if(!ok){std::cerr<<"FAIL "<<why<<": "<<ar_last_error()<<'\n';std::exit(1);}}
struct Image{ARImage x{};~Image(){ar_image_free(&x);}};
constexpr int w=960,h=384;
const std::vector<float> chart=[]{
    std::vector<float> v(size_t(w)*h*3);
    for(int y=0;y<h;++y)for(int x=0;x<w;++x){
        const float step=((x/3+y/6)%2)?1.0f:.08f;
        const float ramp=.15f+float((x/64)%8)*.11f;
        const size_t i=(size_t(y)*w+x)*3;
        v[i]=step*ramp;v[i+1]=step*(.9f-ramp*.3f);v[i+2]=step*(.24f+ramp*.54f);
    }return v;
}();
std::vector<uint8_t> render(ARContext* context,const AROptions& opts){
    Image im;expect(!ar_render_linear_romm(context,chart.data(),chart.size(),w,h,&opts,nullptr,&im.x),"real render");
    expect(im.x.width==w&&im.x.height==h&&im.x.byte_count==size_t(w)*h*4,"real geometry");
    return {im.x.rgba,im.x.rgba+im.x.byte_count};
}
std::string read(const std::string& p){std::ifstream f(p,std::ios::binary);return {std::istreambuf_iterator<char>(f),{}};}
void save(const std::string& p,const std::vector<uint8_t>& v){
    std::ofstream f(p,std::ios::binary);f.write(reinterpret_cast<const char*>(v.data()),v.size());expect(bool(f),"write evidence");
}
#ifndef AR_OPTICS_BASELINE
std::string replace(std::string s,const std::string& from,const std::string& to){
    const auto pos=s.find(from);expect(pos!=std::string::npos,"fixture token");s.replace(pos,from.size(),to);return s;
}
ARCameraProjectInfo inspect(const std::string& s){
    ARCameraProjectInfo i{};expect(!ar_camera_project_manifest(reinterpret_cast<const uint8_t*>(s.data()),s.size(),&i),"manifest projection");return i;
}
std::string edit(const std::string& src,const ARProjectEdits& e,bool good=true){
    AREditedManifest m{};int result=ar_camera_project_edit_manifest(reinterpret_cast<const uint8_t*>(src.data()),src.size(),&e,&m);
    expect(good?(result==0&&m.length>0):(result!=0&&m.length==0&&!m.bytes),"exact edit authorization");
    std::string s;
    if(!result)s.assign(reinterpret_cast<const char*>(m.bytes),m.length);
    ar_camera_project_edited_manifest_free(&m);return s;
}
void projection(const std::string& fixture){
    const auto legacy=replace(fixture,"\"lensBlur\":0","\"lensBlur\":12.25");
    auto p=inspect(legacy);
    expect(p.optics_known&&!p.has_unmapped_optics&&p.lens_blur_model==0&&p.print_midgray_model==0&&
           p.enlarger_lens_blur_um==12.25&&p.film_gamma==1&&p.print_gamma==1,"old dormant values");
    ARProjectEdits e{};e.mask=AR_PROJECT_EDIT_FILM_EV;e.film_ev=1.75;e.output_route=AR_ROUTE_PRINT;
    const auto ev=edit(legacy,e);
    expect(ev==replace(legacy,"\"exposureCompensationEv\":0.5","\"exposureCompensationEv\":1.75"),"old EV changes only original token");
    e={};e.output_route=AR_ROUTE_PRINT;e.optics_known=1;
    e.mask=AR_PROJECT_EDIT_ENLARGER_LENS|AR_PROJECT_EDIT_MIDGRAY|AR_PROJECT_EDIT_FILM_GAMMA|AR_PROJECT_EDIT_PRINT_GAMMA;
    e.lens_blur_model=1;e.enlarger_lens_blur_um=12.25;e.print_midgray_model=1;e.film_gamma=.75;e.print_gamma=1.25;
    const auto revised=edit(legacy,e);p=inspect(revised);
    expect(p.optics_known&&p.lens_blur_model==1&&p.enlarger_lens_blur_um==12.25&&
           p.print_midgray_model==1&&p.film_gamma==.75&&p.print_gamma==1.25,"all four explicit controls round-trip");
    auto expected=replace(legacy,"\"paperGrade\":\"2\"}","\"paperGrade\":\"2\",\"lensBlurModelVersion\":1}");
    expected=replace(expected,"\"extendedDynamicRange\":false}","\"extendedDynamicRange\":false,\"midgrayReferenceModelVersion\":1}");
    expected=replace(expected,"\"filmGammaFactor\":1","\"filmGammaFactor\":0.75");
    expected=replace(expected,"\"printGammaFactor\":1","\"printGammaFactor\":1.25");
    expect(revised==expected,"only four optical tokens modified, remaining foreign JSON identical");
    e={};e.mask=AR_PROJECT_EDIT_FILM_EV;e.film_ev=1.75;e.output_route=AR_ROUTE_PRINT;
    edit(revised,e,false);
    e.optics_known=1;
    expect(edit(revised,e)==replace(revised,"\"exposureCompensationEv\":0.5","\"exposureCompensationEv\":1.75"),"known revisions persist after unrelated EV edit");
    for(auto bad:{replace(revised,"\"lensBlurModelVersion\":1","\"lensBlurModelVersion\":2"),
                   replace(revised,"\"midgrayReferenceModelVersion\":1","\"midgrayReferenceModelVersion\":1.5"),
                   replace(revised,"\"midgrayReferenceModelVersion\":1","\"midgrayReferenceModelVersion\":2"),
                   replace(revised,"\"printGammaFactor\":1.25","\"printGammaFactor\":4"),
                   replace(revised,"\"lensBlur\":12.25","\"lensBlur\":21")}){
        auto info=inspect(bad);
        expect(info.has_unmapped_optics&&!info.optics_known&&std::string(info.source_sha256)==std::string(p.source_sha256),
               "unknown/malformed revision retains source identity and marks partial preview");
        edit(bad,e,false);
    }
    const auto direct=replace(revised,"\"scanFilm\":false","\"scanFilm\":true");
    e.output_route=AR_ROUTE_DIRECT_SCAN;
    expect(edit(direct,e)==replace(direct,"\"exposureCompensationEv\":0.5","\"exposureCompensationEv\":1.75"),"dormant print controls survive direct-scan edits");
    e.mask=AR_PROJECT_EDIT_ENLARGER_LENS;e.lens_blur_model=1;e.enlarger_lens_blur_um=3;
    edit(direct,e,false);
    e.mask=AR_PROJECT_EDIT_PRINT_GAMMA;e.print_gamma=2;edit(direct,e,false);
    e.mask=AR_PROJECT_EDIT_MIDGRAY;e.print_midgray_model=0;edit(direct,e,false);
    e.mask=AR_PROJECT_EDIT_FILM_GAMMA;e.film_gamma=1.5;
    expect(inspect(edit(direct,e)).film_gamma==1.5,"film curve valid on direct scan");
    // Existing print object may be absent. Two edits must create one object.
    const auto absent=replace(legacy,"\"print\":{\"extendedDynamicRange\":false},","");
    e={};e.mask=AR_PROJECT_EDIT_MIDGRAY|AR_PROJECT_EDIT_PRINT_EDR;e.print_midgray_model=1;e.print_extended_range=1;
    e.optics_known=1;e.output_route=AR_ROUTE_PRINT;
    p=inspect(edit(absent,e));
    expect(p.print_midgray_model==1&&p.print_extended_range==1,"one missing print object insertion, combined edits");
    std::cout<<"PASS legacy metadata, exact token roundtrip, old client/unknown version rejection, dormant route, combined insertion\n";
}
std::vector<uint8_t> independent(spk_engine* engine,const AROptions& o){
    spk_params p{};spk_default_params(&p);
    p.film_profile=o.film_id;p.print_profile=o.print_id;
    p.input_cctf_decoding=0;p.output_color_space=SPK_CS_SRGB;p.output_cctf_encoding=1;
    p.exposure_compensation_ev=o.film_ev;p.print_exposure=std::exp2(o.print_ev);
    p.fast_render=o.fast;p.grain_active=o.grain;p.auto_exposure=o.auto_exposure;
    p.halation_halation_amount=o.halation_amount;p.halation_headroom_ev=o.headroom_ev;
    p.density_curve_gamma=o.film_gamma;p.print_density_curve_gamma=o.print_gamma;
    p.enlarger_lens_blur=o.enlarger_lens_blur_um;
    p.print_midgray_reference_model=o.print_midgray_model;p.gpu_export=SPK_GPU_EXPORT_OFF;
    spk_image in{const_cast<float*>(chart.data()),w,h,SPK_CS_PROPHOTO},out{};
    expect(spk_simulate_cancellable(engine,&in,&p,&out,[](void*){return 0;},nullptr)==SPK_OK,"explicit native core parameters");
    std::vector<uint8_t> result;result.reserve(size_t(w)*h*4);
    for(int i=0;i<w*h;i++){for(int c=0;c<3;c++)result.push_back(ar_display::byte(out.data[i*3+c]));result.push_back(255);}
    spk_image_free(&out);return result;
}
size_t changed(const std::vector<uint8_t>& a,const std::vector<uint8_t>& b){
    expect(a.size()==b.size(),"same output sizes");
    size_t n=0;for(size_t i=0;i<a.size();++i)n+=a[i]!=b[i];return n;
}
#endif
}
int main(int argc,char** argv){
#ifdef AR_OPTICS_BASELINE
    if(argc!=3)return 2;
#else
    if(argc!=4)return 2;
    projection(read(argv[3]));
#endif
    const std::unique_ptr<ARContext,decltype(&ar_destroy)> c(ar_create(argv[1]),ar_destroy);
    expect(bool(c),"context");
    AROptions o{};ar_default_options(&o);
    o.film_id="kodak_portra_400";o.print_id="kodak_2383";o.auto_exposure=0;o.halation_amount=0;
    o.grain=0;
#ifndef AR_OPTICS_BASELINE
    spk_engine* raw=nullptr;expect(spk_engine_create(argv[1],&raw)==SPK_OK,"explicit engine");
    const std::unique_ptr<spk_engine,decltype(&spk_engine_destroy)> directEngine(raw,spk_engine_destroy);
#endif
    for(int mode:{1,0}){
        o.fast=mode;
        const std::string path=std::string(argv[2])+(mode?"/legacy-fast.rgba":"/legacy-exact.rgba");
        const auto legacy=render(c.get(),o);
#ifdef AR_OPTICS_BASELINE
        save(path,legacy);
#else
        const auto baseline=read(path);
        expect(std::vector<uint8_t>(baseline.begin(),baseline.end())==legacy,"historical independently built baseline exactly identical");
        auto old=o;old.enlarger_lens_blur_um=20;
        expect(render(c.get(),old)==legacy,"stored old blur inert");
        auto neutral=o;neutral.lens_blur_model=1;neutral.print_midgray_model=1;
        expect(render(c.get(),neutral)==legacy,"fresh unity models do not recolor historic neutral output");
        auto psf=neutral;psf.enlarger_lens_blur_um=20;psf.film_gamma=1;psf.print_gamma=1;
        auto blur=render(c.get(),psf);
        expect(changed(blur,legacy)>0&&blur==independent(raw,psf),"actual coherent PSF with independent parameter oracle");
        auto gamma=neutral;gamma.film_gamma=.75;gamma.print_gamma=1.25;
        auto corrected=render(c.get(),gamma);
        expect(corrected==independent(raw,gamma),"actual corrected print midgray with independent parameter oracle");
        auto wrong=gamma;wrong.print_midgray_model=0;
        auto historic=render(c.get(),wrong);
        expect(historic==independent(raw,wrong)&&changed(historic,corrected)>0,"historical and corrected unequal gammas genuinely diverge");
        auto both=gamma;both.enlarger_lens_blur_um=20;
        const auto combo=render(c.get(),both);
        expect(combo==independent(raw,both)&&changed(combo,corrected)>0&&changed(combo,blur)>0,"combined revisions use one real engine");
        expect(render(c.get(),o)==legacy&&render(c.get(),both)==combo,"cache state and toggle restoration exact");
        for(int route:{AR_ROUTE_DIRECT_SCAN,AR_ROUTE_DI}){
            auto a=o;a.output_route=route;
            auto b=a;b.lens_blur_model=1;b.enlarger_lens_blur_um=20;b.print_midgray_model=1;b.print_gamma=2;
            expect(render(c.get(),a)==render(c.get(),b),"all print-only optics dormant outside physical print");
            b.film_gamma=.75;expect(changed(render(c.get(),a),render(c.get(),b))>0,"film gamma still physical in nonprint route");
        }
        std::cout<<(mode?"FAST":"EXACT")<<" PASS historic baseline "<<legacy.size()<<" bytes exact, PSF changed "<<changed(blur,legacy)
                 <<", corrected reference changed "<<changed(historic,corrected)<<" byte codes; independent/core, reversible and inactive routes verified\n";
#endif
    }
}
