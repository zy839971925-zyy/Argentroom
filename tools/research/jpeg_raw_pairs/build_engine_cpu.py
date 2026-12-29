#!/usr/bin/env python3
"""Compile the fixed worktree CPU optical implementation for a host-only comparison."""
from pathlib import Path
import concurrent.futures as futures
import re,subprocess,sys
src=Path(__file__).resolve().parents[3]/'engine/spektra-core/src/main/cpp'
out=Path(sys.argv[1]).resolve()
out.mkdir(parents=True,exist_ok=True)
cmake=(src/'CMakeLists.txt').read_text().split('add_library(spektra SHARED',1)[1].split('\n)',1)[0]
files=[src/x for x in re.findall(r'(?m)^\s*([\w./-]+\.cpp)\s*(?:#.*)?$',cmake) if x!='spektra_jni.cpp']
common=['g++','-std=c++17','-O2','-DNDEBUG','-fPIC','-pthread','-I'+str(src)]
def build(f):
 p=out/('_'.join(f.relative_to(src).parts)+'.o')
 flags=['-fno-fast-math','-ffp-contract=off'] if f.name=='unpack_srgb.cpp' else []
 subprocess.run(common+flags+['-c',str(f),'-o',str(p)],check=True)
 print(f.relative_to(src),flush=True)
 return p
with futures.ThreadPoolExecutor(2) as pool: objects=list(pool.map(build,files))
subprocess.run(['g++','-shared','-pthread','-Wl,--no-undefined','-o',str(out/'libspektra-cpu.so'),*map(str,objects)],check=True)

subprocess.run(['g++','-std=c++17','-O2','-I'+str(src),
    str(Path(__file__).with_name("render.cpp")),'-L'+str(out),'-lspektra-cpu',
    '-Wl,-rpath,'+str(out),'-o',str(out/'render-pair')], check=True)
