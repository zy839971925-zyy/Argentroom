// SPDX-License-Identifier: GPL-3.0-or-later
// Source-owned private COW proof, plus real public DNG decoder/copy equivalence.
#include "raw_input_snapshot.h"
#include "raw_decoder.h"
#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <string>
#include <thread>
#include <vector>
#include <fcntl.h>
#include <sys/resource.h>
#include <sys/stat.h>
#include <time.h>
#include <unistd.h>
using namespace argentroom;
namespace sfraw::test {
void setMetadataNormalizationObserverForTest(void(*observer)(bool,std::size_t,void*),void* context) noexcept;
void refuseMetadataPrivateMapForTest(bool refuse) noexcept;
void setLibRawOpenAttemptObserverForTest(void(*observer)(void*),void* context) noexcept;
}
namespace {
struct Fd {
    int v=-1;
    ~Fd(){if(v>=0) close(v);}
    Fd()=default;
    explicit Fd(int f):v(f){}
    Fd(const Fd&)=delete;
    Fd& operator=(const Fd&)=delete;
};
void check(bool ok,const char* why){if(!ok){std::cerr<<"FAIL "<<why<<'\n';std::exit(1);}}
int temporary(){char path[]="/tmp/argent-metadata-proof-XXXXXX";int f=mkstemp(path);if(f>=0)unlink(path);return f;}
void writeBytes(int fd,const std::vector<uint8_t>& data){
    size_t done=0;while(done<data.size()){ssize_t n=write(fd,data.data()+done,data.size()-done);if(n<0&&errno==EINTR)continue;check(n>0,"write test fixture");done+=n;}
    check(lseek(fd,0,SEEK_SET)==0,"rewind");
}
bool exactFd(int a,int b,size_t count){
    std::vector<uint8_t> left(1<<16),right(left.size());size_t at=0;
    while(at<count){auto n=std::min(count-at,left.size());
        if(pread(a,left.data(),n,static_cast<off_t>(at))!=static_cast<ssize_t>(n)||
           pread(b,right.data(),n,static_cast<off_t>(at))!=static_cast<ssize_t>(n)||
           std::memcmp(left.data(),right.data(),n))return false;
        at+=n;
    }
    uint8_t byte;
    return pread(a,&byte,1,static_cast<off_t>(count))==0&&
           pread(b,&byte,1,static_cast<off_t>(count))==0;
}
bool originalFd(int fd,const std::vector<uint8_t>& expected){
    Fd control(temporary());check(control.v>=0,"control");writeBytes(control.v,expected);
    return exactFd(fd,control.v,expected.size());
}
#ifdef __linux__
bool readOnlyPrivate(const uint8_t* bytes){
    if(!bytes)return false;
    const uintptr_t address=reinterpret_cast<uintptr_t>(bytes);
    std::ifstream maps("/proc/self/maps");std::string line;
    while(std::getline(maps,line)){
        unsigned long long first=0,end=0;char perm[5]{};
        if(std::sscanf(line.c_str(),"%llx-%llx %4s",&first,&end,perm)==3&&
           address>=first&&address<end)return perm[0]=='r'&&perm[1]=='-'&&perm[3]=='p';
    }
    return false;
}
#else
bool readOnlyPrivate(const uint8_t* bytes){return bytes!=nullptr;}
#endif
long peakKiB(){struct rusage r{};getrusage(RUSAGE_SELF,&r);return r.ru_maxrss;}

void privateMapContract(){
    const size_t page=static_cast<size_t>(sysconf(_SC_PAGESIZE));
    check(page>=4096U,"host page size");
    std::vector<uint8_t> original(3*page+19U);
    for(size_t i=0;i<original.size();++i)original[i]=static_cast<uint8_t>((i*17U+i/7U)&255U);
    Fd source(temporary()),scratch(temporary()),secondScratch(temporary());
    check(source.v>=0&&scratch.v>=0&&secondScratch.v>=0,"private fds");
    writeBytes(source.v,original);
    DecodeOptions options;
    DecodeResult fail;
    RawInputSnapshot first,second;
    check(first.load(source.v,scratch.v,options,&fail),"load first private map");
    check(lseek(source.v,0,SEEK_SET)==0,"rewind independent source");
    check(second.load(source.v,secondScratch.v,options,&fail),"load second private map");
    check(readOnlyPrivate(first.data())&&readOnlyPrivate(second.data()),"maps begin private r--");
    auto edit=first.editPrivateMetadata([&](uint8_t* bytes,size_t n){
        check(n==original.size()&&first.data()==nullptr,"exclusive edit view");
        bytes[page-1]^=0x11;bytes[page]^=0x22;bytes[n-1]^=0x55;
        return true;
    });
    check(edit==RawInputSnapshot::EditResult::edited&&readOnlyPrivate(first.data())&&
        readOnlyPrivate(first.data()+original.size()-1),"actual read-only restore");
    check(first.editPrivateMetadata([](uint8_t*,size_t){return true;})==RawInputSnapshot::EditResult::unavailable,
        "accepted edit is one-shot; never lose prior private metadata");
    check(first.data()[page-1]==(original[page-1]^0x11)&&first.data()[page]==(original[page]^0x22)&&
          first.data()[original.size()-1]==(original.back()^0x55),"COW metadata bytes");
    check(std::memcmp(second.data(),original.data(),original.size())==0,"another snapshot never sees private changes");
    check(originalFd(source.v,original)&&exactFd(source.v,scratch.v,original.size())&&
          exactFd(source.v,secondScratch.v,original.size()),"source and both disk snapshots unchanged");

    bool called=false;
    check(second.editPrivateMetadata([&](uint8_t*,size_t){called=true;return true;},
        &::mprotect,[](void*,size_t,int,int,int,off_t)->void*{return MAP_FAILED;})==
        RawInputSnapshot::EditResult::unavailable,
        "write-protection refusal leaves copy fallback");
    check(!called&&readOnlyPrivate(second.data()),"refusal did not expose a mutable mapping");
    check(second.editPrivateMetadata([](uint8_t* bytes,size_t){bytes[0]^=0xff;return false;})==
        RawInputSnapshot::EditResult::rejected&&readOnlyPrivate(second.data())&&
        std::memcmp(second.data(),original.data(),original.size())==0,"rejected edit discarded, original remains readonly");

    try{second.editPrivateMetadata([](uint8_t*,size_t)->bool{throw 1;});check(false,"exception expected");}
    catch(int){check(readOnlyPrivate(second.data()),"exception restored readonly");}
    check(second.editPrivateMetadata([](uint8_t* bytes,size_t){bytes[1]^=0x22;return true;},
        [](void*,size_t,int){return -1;})
          ==RawInputSnapshot::EditResult::restore_failed,"simulated protection restoration failure");
    check(second.data()==nullptr,"poisoned mapping never available to decoder");
    check(second.editPrivateMetadata([](uint8_t*,size_t){return true;})==RawInputSnapshot::EditResult::unavailable,
        "poisoned mapping cannot be reused");
    check(exactFd(source.v,secondScratch.v,original.size()),"failure still cannot modify disk");
    std::cout<<"PASS MAP_PRIVATE COW boundary, independent snapshots, real readonly restoration, refusals/errors\n";
}

struct Observation{int events=0;bool cow=false;size_t copied=0;};
void observe(bool cow,size_t bytes,void* context){
    auto& o=*static_cast<Observation*>(context);++o.events;o.cow=cow;o.copied=bytes;
}
std::vector<uint8_t> readFile(const char* path){
    std::ifstream in(path,std::ios::binary|std::ios::ate);check(in.good(),"public source available");
    const auto n=in.tellg();check(n>0&&n<=128*1024*1024,"bounded public fixture");
    in.seekg(0);std::vector<uint8_t> data(static_cast<size_t>(n));
    in.read(reinterpret_cast<char*>(data.data()),n);check(in.good(),"fixture read");return data;
}
DecodeResult decodeSnapshot(const char* file,const std::vector<uint8_t>& original,DecodeOptions options,Observation& o,bool forceCopy=false){
    Fd source(open(file,O_RDONLY)),scratch(temporary());
    check(source.v>=0&&scratch.v>=0,"open real read-only source and exclusive scratch");
    options.inputScratchFd=scratch.v;
    sfraw::test::setMetadataNormalizationObserverForTest(observe,&o);
    sfraw::test::refuseMetadataPrivateMapForTest(forceCopy);
    auto begin=std::chrono::steady_clock::now();
    auto result=decodeFromFd(source.v,options);
    const double elapsed=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-begin).count();
    const auto peak=peakKiB();
    sfraw::test::setMetadataNormalizationObserverForTest(nullptr,nullptr);
    sfraw::test::refuseMetadataPrivateMapForTest(false);
    if(!result.ok)std::cerr<<result.error<<'\n';
    check(result.ok,"real actual LibRaw snapshot decode");
    check(o.events==1&&o.cow!=forceCopy&&o.copied==(forceCopy?original.size():0U),
        "real private COW used or the actual old fd copy on protection refusal");
    check(exactFd(source.v,scratch.v,original.size())&&originalFd(source.v,original),"real original + disk snapshot original bytes");
    std::cout<<(forceCopy?"COPY_FALLBACK":"COW")<<" w="<<result.width<<" h="<<result.height<<" file_bytes="<<original.size()
        <<" copied="<<o.copied<<" decoded_bytes="<<result.rgb.size()*sizeof(float)
        <<" host_peakKiB="<<peak<<" host_ms="<<elapsed<<'\n';
    return result;
}
void malformed(const std::vector<uint8_t>& original){
    check(original.size()>8U&&original[0]=='I'&&original[1]=='I',"known public TIFF little endian");
    auto read16=[&](size_t at){check(at<=original.size()-2,"fixture TIFF u16");return uint16_t(original[at])|(uint16_t(original[at+1])<<8);};
    auto read32=[&](size_t at){check(at<=original.size()-4,"fixture TIFF u32");return uint32_t(original[at])|(uint32_t(original[at+1])<<8)|
        (uint32_t(original[at+2])<<16)|(uint32_t(original[at+3])<<24);};
    size_t main=read32(4),raw=0,entry=0;
    for(size_t i=0;i<read16(main);++i){size_t e=main+2+12*i;
        if(read16(e)==330){check(read32(e+4)==1,"known fixture single raw SubIFD");raw=read32(e+8);}}
    check(raw!=0,"fixture actual raw SubIFD");
    for(size_t i=0;i<read16(raw);++i){size_t e=raw+2+12*i;
        if(read16(e)==50714){check(read16(e+2)==5&&read32(e+4)>=1,"known fractional RATIONAL BlackLevel");entry=e;}}
    check(entry!=0,"fixture BlackLevel tag");
    const auto values=read32(entry+8);check(values>0&&values<original.size()-8U,"fixture BlackLevel values");
    for(bool outOfBounds:{false,true}){
        auto hostile=original;
        const size_t at=outOfBounds?entry+8U:values+4U;
        const uint32_t value=outOfBounds?static_cast<uint32_t>(hostile.size()-1):0U;
        for(size_t b=0;b<4;++b)hostile[at+b]=static_cast<uint8_t>(value>>(8U*b));
        Fd input(temporary()),scratch(temporary());check(input.v>=0&&scratch.v>=0,"hostile test fds");
        writeBytes(input.v,hostile);DecodeOptions opt;opt.inputScratchFd=scratch.v;
        opt.admittedBytes=2200ull*1024*1024;
        int attempted=0;
        sfraw::test::setLibRawOpenAttemptObserverForTest([](void* p){++*static_cast<int*>(p);},&attempted);
        auto result=decodeFromFd(input.v,opt);
        sfraw::test::setLibRawOpenAttemptObserverForTest(nullptr,nullptr);
        check(!result.ok&&attempted==0&&result.status==SFRAW_ERR_PRECISION_METADATA,
            "hostile BlackLevel rejected before LibRaw open, no result");
        check(originalFd(input.v,hostile)&&exactFd(input.v,scratch.v,hostile.size()),"hostile disk bytes unchanged");
        std::cout<<"PASS malformed fractional "<<(outOfBounds?"offset":"denominator")<<" before-open rejection\n";
    }
}
void actual(const char* file){
    const auto original=readFile(file);
    malformed(original);
    for(WhiteBalanceMode wb:{WhiteBalanceMode::AsShot,WhiteBalanceMode::Custom}){
        DecodeOptions options;options.whiteBalance=wb;options.temperatureK=4173.;options.tint=1.13;options.admittedBytes=2200ull*1024*1024;
        Observation copy, mapped;
        sfraw::test::setMetadataNormalizationObserverForTest(observe,&copy);
        auto reference=decodeFromBuffer(original.data(),original.size(),options);
        sfraw::test::setMetadataNormalizationObserverForTest(nullptr,nullptr);
        if(!reference.ok)std::cerr<<reference.error<<'\n';
        check(reference.ok&&copy.events==1&&!copy.cow&&copy.copied==original.size(),"old owned-copy normalization oracle");
        auto candidate=decodeSnapshot(file,original,options,mapped);
        check(reference.width==candidate.width&&reference.height==candidate.height&&reference.colorSpace==candidate.colorSpace&&
            reference.rgb.size()==candidate.rgb.size()&&reference.descriptor.effectiveBitsPerSample==candidate.descriptor.effectiveBitsPerSample&&
            reference.descriptor.processedBitsPerSample==candidate.descriptor.processedBitsPerSample&&
            !std::memcmp(reference.rgb.data(),candidate.rgb.data(),reference.rgb.size()*sizeof(float)),
            "all actual full FP32 bytes unchanged");
        std::cout<<"PASS real fractional WB="<<static_cast<int>(wb)<<" complete float bytes="
            <<reference.rgb.size()*sizeof(float)<<" avoided_encoded_copy="<<copy.copied<<'\n';
        if(wb==WhiteBalanceMode::AsShot){
            // Free the COW output before the forced old-copy path. Full-source
            // oracle remains live only to compare every resulting sample.
            candidate.rgb.reset();
            Observation refusal;
            auto fallback=decodeSnapshot(file,original,options,refusal,true);
            check(reference.width==fallback.width&&reference.height==fallback.height&&
                reference.rgb.size()==fallback.rgb.size()&&
                !std::memcmp(reference.rgb.data(),fallback.rgb.data(),reference.rgb.size()*sizeof(float)),
                "actual fd decode on private-map refusal uses byte-exact original copy");
        }
    }
}

double cpuMillis(){struct timespec t{};clock_gettime(CLOCK_PROCESS_CPUTIME_ID,&t);return t.tv_sec*1000.+t.tv_nsec/1e6;}
void bench(const char* file,bool forceCopy){
    Fd source(open(file,O_RDONLY)),scratch(temporary());
    struct stat st{};
    check(source.v>=0&&scratch.v>=0&&fstat(source.v,&st)==0&&st.st_size>0,"bench source");
    const auto bytes=static_cast<size_t>(st.st_size);
    DecodeOptions options;options.inputScratchFd=scratch.v;options.admittedBytes=2200ull*1024*1024;
    Observation route;sfraw::test::setMetadataNormalizationObserverForTest(observe,&route);
    sfraw::test::refuseMetadataPrivateMapForTest(forceCopy);
    const double startCpu=cpuMillis();const auto start=std::chrono::steady_clock::now();
    auto result=decodeFromFd(source.v,options);
    const double cpu=cpuMillis()-startCpu;
    const double wall=std::chrono::duration<double,std::milli>(std::chrono::steady_clock::now()-start).count();
    const long peak=peakKiB();
    sfraw::test::setMetadataNormalizationObserverForTest(nullptr,nullptr);
    sfraw::test::refuseMetadataPrivateMapForTest(false);
    check(result.ok&&route.events==1&&route.cow!=forceCopy&&route.copied==(forceCopy?bytes:0U),"actual isolated benchmark route");
    check(exactFd(source.v,scratch.v,bytes),"benchmark scratch byte exact");
    uint64_t digest=1469598103934665603ULL;
    const auto* rgb=reinterpret_cast<const uint8_t*>(result.rgb.data());
    for(size_t i=0;i<result.rgb.size()*sizeof(float);++i){digest^=rgb[i];digest*=1099511628211ULL;}
    std::cout<<"BENCH route="<<(forceCopy?"copy":"cow")<<" source_bytes="<<bytes<<" copied="<<route.copied
        <<" w="<<result.width<<" h="<<result.height<<" digest="<<digest<<" peak_kib="<<peak
        <<" cpu_ms="<<cpu<<" wall_ms="<<wall<<'\n';
}

}
int main(int argc,char**argv){
    if(argc==4&&std::strcmp(argv[1],"--bench")==0){
        const std::string route=argv[3];check(route=="copy"||route=="cow","benchmark route");
        bench(argv[2],route=="copy");return 0;
    }
    privateMapContract();for(int i=1;i<argc;++i)actual(argv[i]);return 0;
}
