#!/usr/bin/env python3
"""Build exact production C++/JNI source list for filesystem-mode host tests.
CPU only, no AndroidBitmap, no APK, no replacement of render/allocation JNI.
"""
import argparse, concurrent.futures, os, pathlib, re, subprocess
p=argparse.ArgumentParser()
p.add_argument("--out",type=pathlib.Path,required=True)
p.add_argument("--jdk-include",type=pathlib.Path,required=True)
p.add_argument("--jobs",type=int,default=2)
a=p.parse_args()
out=a.out.resolve(); out.mkdir(parents=True,exist_ok=True)
root=pathlib.Path(__file__).resolve().parents[2]
src=root/"engine/spektra-core/src/main/cpp"
cmake=(src/"CMakeLists.txt").read_text()
entry=cmake.split("add_library(spektra SHARED",1)[1].split("\n)",1)[0]
files=[src/x for x in re.findall(r"(?m)^\s*([\w./-]+\.cpp)\s*(?:#.*)?$",entry)]
assert len(files)>=40 and len(files)==len(set(files))
common=[os.environ.get("CXX","g++"),"-std=c++17","-O2","-DNDEBUG","-fPIC","-pthread",
        "-I"+str(src),"-I"+str(a.jdk_include.resolve()),"-I"+str(a.jdk_include.resolve()/"linux")]
def compile(f):
    dest=out/("_".join(f.relative_to(src).parts)+".o")
    flags=["-fno-fast-math","-ffp-contract=off"] if f.name=="unpack_srgb.cpp" else []
    subprocess.run(common+flags+["-c",str(f),"-o",str(dest)],check=True)
    print(f.relative_to(src),flush=True)
    return dest
with concurrent.futures.ThreadPoolExecutor(max_workers=a.jobs) as pool:
    objects=list(pool.map(compile,files))
subprocess.run([common[0],"-shared","-pthread","-Wl,--no-undefined","-o",str(out/"libspektra.so"),*map(str,objects)],check=True)
print("actual JNI library",out/"libspektra.so")
