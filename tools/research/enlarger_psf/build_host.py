#!/usr/bin/env python3
"""Compile the exact production C++ source list with consistent host flags."""
import argparse, concurrent.futures, os, pathlib, re, subprocess
p=argparse.ArgumentParser()
p.add_argument("--source",type=pathlib.Path,required=True)
p.add_argument("--out",type=pathlib.Path,required=True)
p.add_argument("--jobs",type=int,default=2)
p.add_argument("--vulkan",action="store_true")
p.add_argument("--jdk-include",type=pathlib.Path)
a=p.parse_args()
src=a.source.resolve();out=a.out.resolve();out.mkdir(parents=True,exist_ok=True)
entry=(src/"CMakeLists.txt").read_text().split("add_library(spektra SHARED",1)[1].split("\n)",1)[0]
files=[src/x for x in re.findall(r"(?m)^\s*([\w./-]+\.cpp)\s*(?:#.*)?$",entry)]
if not a.jdk_include:files=[f for f in files if f.name!="spektra_jni.cpp"]
assert len(files)>=40 and len(files)==len(set(files))
common=[os.environ.get("CXX","g++"),"-std=c++17","-O2","-DNDEBUG","-fPIC","-pthread","-I"+str(src)]
if a.jdk_include:common += ["-I"+str(a.jdk_include.resolve()),"-I"+str(a.jdk_include.resolve()/"linux")]
if a.vulkan:common+=["-DSPK_ENABLE_VULKAN=1"]
def compile(f):
    dest=out/("_".join(f.relative_to(src).parts)+".o")
    flags=["-fno-fast-math","-ffp-contract=off"] if f.name=="unpack_srgb.cpp" else []
    subprocess.run(common+flags+["-c",str(f),"-o",str(dest)],check=True)
    print(f.relative_to(src),flush=True)
    return dest
with concurrent.futures.ThreadPoolExecutor(max_workers=a.jobs) as pool:
    objects=list(pool.map(compile,files))
subprocess.run([common[0],"-shared","-pthread","-Wl,--no-undefined","-o",str(out/"libspektra.so"),*map(str,objects)] + (["-lvulkan"] if a.vulkan else []),check=True)
