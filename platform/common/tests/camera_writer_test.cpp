// SPDX-License-Identifier: GPL-3.0-or-later
#include "ARCameraProjectWriter.hpp"
#include "ARBridge.h"
#include <fstream>
#include <iostream>
#include <iterator>
#include <limits>
using namespace ar::portable;
int main(int argc,char** argv) {
    if (argc!=5 && argc!=6) return 2;
    try {
        Input input{argv[1],argv[2],{}};
        if (argc==6) {
            std::ifstream file(argv[5],std::ios::binary);
            input.verifiedManifest=std::string(std::istreambuf_iterator<char>(file),{});
        }
        std::string kind=argv[4];
        Changes c;
        Policy p;
        int polls=0;
        if (kind=="a") {
            c.filmEV=1.25; c.paperEV=-1; c.highlights=-32; c.shadows=18;
            c.whites=7; c.blacks=-4; c.halation=.5; c.headroom=2;
            c.autoExposure=false; c.grain=true; c.customWB=CustomWB{4900,1.125};
            c.crop=Crop{true,.45,.55,.5,.375};
        } else if (kind=="b" || kind=="jpeg") {
            c.filmEV=-.75; c.paperEV=1; c.shadows=-12;
            c.crop=Crop{true,.62,.39,.35,.25};
        } else if (kind=="wb-warm") {
            c.nativeCreativeWBKnown=true;c.creativeTemperature=35;c.creativeTint=-20;
        } else if (kind=="wb-cold") {
            c.nativeCreativeWBKnown=true;c.creativeTemperature=-35;c.creativeTint=20;
        } else if (kind=="wb-neutral") {
            c.nativeCreativeWBKnown=true;c.creativeTemperature=0;c.creativeTint=0;
        } else if (kind=="wb-other") {
            c.nativeCreativeWBKnown=true;c.shadows=-12;
        } else if (kind=="development-lab" || kind=="development-reactivate" || kind=="development-legacy"){
            c.nativeDevelopmentKnown=kind!="development-legacy";
            c.materials=Materials{"lab_double_x","lab_print_2302",true,AR_ROUTE_PRINT};
        } else if (kind=="development-short" || kind=="development-long" || kind=="development-standard" || kind=="development-invalid"){
            c.nativeDevelopmentKnown=true;
            c.filmDevelopment=kind=="development-short"?240:kind=="development-long"?720:kind=="development-invalid"?241:0;
            c.printDevelopment=kind=="development-short"?120:kind=="development-long"?540:0;
        } else if (kind=="development-print-only"){
            c.nativeDevelopmentKnown=true;c.printDevelopment=210;
        } else if (kind=="development-di"){
            c.nativeDevelopmentKnown=true;c.outputRoute=AR_ROUTE_DI;c.currentNativeRoute=AR_ROUTE_DI;
        } else if (kind=="development-dormant"){
            c.nativeDevelopmentKnown=true;c.materials=Materials{"kodak_portra_400","kodak_2383",true,AR_ROUTE_PRINT};
        } else if(kind=="optical-revision"){
            c.nativeOpticsKnown=true;c.currentNativeRoute=AR_ROUTE_PRINT;
            c.enlargerLens=EnlargerLens{12.25,1};c.printMidgray=1;
            c.filmGamma=.75;c.printGamma=1.25;
        } else if(kind=="optical-ev"){
            c.nativeOpticsKnown=true;c.currentNativeRoute=AR_ROUTE_PRINT;c.filmEV=1.75;
        } else if(kind=="optical-old-client"){
            c.currentNativeRoute=AR_ROUTE_PRINT;c.filmEV=1.75;
        } else if (kind=="tone-mixed" || kind=="tone-dormant" || kind=="tone-neutral") {
            c.nativeToneKnown=true;c.toneCurve=ARToneCurve{};
            if(kind!="tone-neutral"){
                c.toneCurve->active=kind=="tone-mixed";c.toneCurve->contrast=35.5f;
                float x[]={0,.3f,.7f,1},m[]={.04f,.17f,.81f,.98f},
                    r[]={0,.36f,.66f,1},g[]={.02f,.27f,.74f,.97f},b[]={0,.2f,.8f,1};
                if(ar_tone_curve_set_channel(&*c.toneCurve,0,x,m,4)||
                   ar_tone_curve_set_channel(&*c.toneCurve,1,x,r,4)||
                   ar_tone_curve_set_channel(&*c.toneCurve,2,x,g,4)||
                   ar_tone_curve_set_channel(&*c.toneCurve,3,x,b,4))return 2;
            }
            if(kind=="tone-mixed"){c.nativeGradeKnown=true;c.saturation=28;}
            else if(kind=="tone-dormant"||kind=="tone-neutral"){c.nativeGradeKnown=true;}
        } else if (kind=="tone-other") {
            c.nativeToneKnown=true;c.nativeGradeKnown=true;c.shadows=-12;
        } else if (kind=="tone-invalid") {
            c.nativeToneKnown=true;c.toneCurve=ARToneCurve{};c.toneCurve->contrast=101;
        } else if (kind=="grade-mixed") {
            c.nativeGradeKnown=true;c.saturation=28;c.vibrance=-19;c.gamut=53;
        } else if (kind=="grade-muted") {
            c.nativeGradeKnown=true;c.saturation=-45;c.vibrance=32;c.gamut=18;
        } else if (kind=="grade-neutral") {
            c.nativeGradeKnown=true;c.saturation=0;c.vibrance=0;c.gamut=0;
        } else if (kind=="grade-other") {
            c.nativeGradeKnown=true;c.shadows=-12;
        } else if (kind=="route-scan") {
            c.outputRoute=AR_ROUTE_DIRECT_SCAN;c.currentNativeRoute=AR_ROUTE_DIRECT_SCAN;
        } else if (kind=="route-di") {
            c.outputRoute=AR_ROUTE_DI;c.currentNativeRoute=AR_ROUTE_DI;
        } else if (kind=="route-blue") {
            c.diBlue=true;c.currentNativeRoute=AR_ROUTE_DI;
        } else if (kind=="route-di-frame") {
            c.currentNativeRoute=AR_ROUTE_DI;c.frame=FilmRebate{"135",.5,0};
            c.crop=Crop{true,.5,.5,.55,.4};
        } else if (kind=="route-di-film") {
            c.materials=Materials{"kodak_vision3_500t","",true,AR_ROUTE_DI};
        } else if (kind=="route-scan-film") {
            c.materials=Materials{"kodak_vision3_500t","",true,AR_ROUTE_DIRECT_SCAN};
        } else if (kind=="route-positive") {
            c.materials=Materials{"fujifilm_velvia_100","",true,AR_ROUTE_DIRECT_SCAN};
            c.outputRoute=AR_ROUTE_DIRECT_SCAN;
        } else if (kind=="route-back-print") {
            c.outputRoute=AR_ROUTE_PRINT;c.currentNativeRoute=AR_ROUTE_PRINT;c.currentNativeEDR=true;
        } else if (kind=="route-back-negative") {
            c.materials=Materials{"kodak_portra_400","",true,AR_ROUTE_PRINT};
            c.outputRoute=AR_ROUTE_PRINT;
        } else if (kind=="route-wrong-native") {
            c.currentNativeRoute=AR_ROUTE_PRINT;c.filmEV=-1;
        } else if (kind=="route-print-legacy") {
            c.outputRoute=AR_ROUTE_PRINT;
        } else if (kind=="edr-on") {
            c.printEDR=true;
        } else if (kind=="edr-off") {
            c.printEDR=false;
        } else if (kind=="edr-switch") {
            c.materials=Materials{"kodak_vision3_500t","",true};
        } else if (kind=="edr-enable-switch") {
            c.materials=Materials{"kodak_portra_400","kodak_portra_endura",true};c.printEDR=true;
        } else if (kind=="edr-disable-switch") {
            c.materials=Materials{"kodak_vision3_500t","",false};c.printEDR=false;
        } else if (kind=="edr-positive") {
            c.materials=Materials{"fujifilm_velvia_100","",true};
        } else if (kind=="edr-legacy-off") {
            c.materials=Materials{"kodak_vision3_500t","",false};
        } else if (kind=="slide") {
            c.materials=Materials{"fujifilm_velvia_100",""};
        } else if (kind=="negative") {
            c.materials=Materials{"kodak_vision3_500t","fujifilm_crystal_archive_typeii"};
        } else if (kind=="silver") {
            c.materials=Materials{"kodak_tri_x_400",""};
        } else if (kind=="silverbad") {
            c.materials=Materials{"kodak_tri_x_400","kodak_2383"};
        } else if (kind=="colouronsilver") {
            c.materials=Materials{"kodak_portra_400","ilford_multigrade_iv_rc"};
        } else if (kind=="paper") {
            c.materials=Materials{"kodak_portra_400","kodak_portra_endura"};
        } else if (kind=="portra") {
            c.materials=Materials{"kodak_portra_400",""};
        } else if (kind=="unknownfilm") {
            c.materials=Materials{"not_a_real_stock",""};
        } else if (kind=="wrongstage") {
            c.materials=Materials{"kodak_2383",""};
        } else if (kind=="frame") {
            c.frame=FilmRebate{"120_645",.6,.35};
        } else if (kind=="frameoff") {
            c.frame=FilmRebate{"",0,0};
        } else if (kind=="framebad") {
            c.frame=FilmRebate{"bad",0,0};
        } else if (kind=="off") {
            c.crop=Crop{false,0,0,0,0};
        } else if (kind=="bad") {
            c.shadows=std::numeric_limits<double>::quiet_NaN();
        } else if (kind=="invalidCrop") {
            c.crop=Crop{true,.5,.5,0,.5};
        } else {
            c.filmEV=-1.5;
            if (kind=="cancel" || kind=="readback")
                p.cancelled=[&] { return ++polls==(kind=="cancel"?5:170); };
            else if (kind=="space") p.reserveBytes=UINT64_MAX;
            else if (kind!="ev") return 2;
        }
        auto r=derive(input,c,argv[3],p);
        std::cout<<r.parentSHA256<<" "<<r.sourceSHA256<<" "<<r.sourceBytes<<" "
                 <<r.packageSHA256<<" "<<r.bodySHA256<<" "<<r.packageBytes<<"\n";
        std::cout.write(r.parentManifest.data(),r.parentManifest.size());
    } catch (const std::exception& e) {
        std::cerr<<e.what()<<"\n"; return 1;
    }
}
