#!/usr/bin/env python3
"""Measure actual DEX code_item sizes, not source line or JVM bytecode count.
Android DEX public format: https://source.android.com/docs/core/runtime/dex-format
ART pathological limit: https://android.googlesource.com/platform/art/+/master/compiler/compiler.cc
SPDX-License-Identifier: GPL-3.0-or-later
"""
import argparse, hashlib, json, struct, zipfile
from pathlib import Path
ROOT="Lcom/argentroom/app/camera/SpCameraScreenKt;"
LIMIT=65535//4

def dex_camera_methods(b,dex):
    assert b.startswith(b"dex\n") and b[7]==0
    U=lambda p:struct.unpack_from("<I",b,p)[0]
    H=lambda p:struct.unpack_from("<H",b,p)[0]
    assert U(36)==112 and U(40)==0x12345678, "unsupported DEX container/endian"
    assert U(32)==len(b),"truncated or combined DEX header"
    def leb(p):
        result=shift=0
        while True:
            value=b[p];p+=1;result|=(value&127)<<shift
            if value<128:return result,p
            shift+=7;assert shift<35
    def string(i):
        assert i<U(56)
        p=U(U(60)+4*i);_,p=leb(p)
        return b[p:b.index(0,p)].decode("utf8","replace")
    def type_name(i):
        assert i<U(64);return string(U(U(68)+4*i))
    rows=[]
    for i in range(U(96)):
        cl=U(100)+32*i;cls=type_name(U(cl))
        if not cls.startswith("Lcom/argentroom/app/camera/"):continue
        pos=U(cl+24)
        if pos==0:continue
        counts=[]
        for unused in range(4):
            n,pos=leb(pos);counts.append(n)
        for unused in range(sum(counts[:2])):_,pos=leb(pos);_,pos=leb(pos)
        for count in counts[2:]:
            idx=0
            for unused in range(count):
                delta,pos=leb(pos);idx+=delta;_,pos=leb(pos);code,pos=leb(pos)
                if code==0:continue
                assert idx<U(88)
                off=U(92)+idx*8
                assert type_name(H(off))==cls
                name=string(U(off+4));units=U(code+12)
                assert code+16+2*units<=len(b)
                rows.append({"dex":dex,"class":cls,"method":name,
                    "codeUnits":units,"registers":H(code),"incoming":H(code+2)})
    return rows

def report(apk):
    rows=[]
    with zipfile.ZipFile(apk) as z:
        for n in z.namelist():
            if n.startswith("classes") and n.endswith(".dex"):
                rows.extend(dex_camera_methods(z.read(n),n))
    root=[m for m in rows if m["class"]==ROOT and m["method"]=="SpCameraContent"]
    assert len(root)==1,root
    top=sorted(rows,key=lambda r:r["codeUnits"],reverse=True)
    screen=[m for m in rows if m["class"]==ROOT]
    return {"apkSha256":hashlib.sha256(apk.read_bytes()).hexdigest(),
        "artPathologicalLimitCodeUnits":LIMIT,"root":root[0],
        "rootBelowPathologicalLimit":root[0]["codeUnits"]<LIMIT,
        "cameraMethods":len(rows),"cameraCodeUnits":sum(x["codeUnits"] for x in rows),
        "screenKtMethods":len(screen),"screenKtCodeUnits":sum(x["codeUnits"] for x in screen),
        "oversizeCameraMethods":[m for m in top if m["codeUnits"]>=LIMIT or m["registers"]>=LIMIT],
        "largestCameraMethods":top[:25],
        "chromeBoundaryMethods":[m for m in rows if "CameraChromeBoundaryKt;" in m["class"]]}
if __name__=="__main__":
    parser=argparse.ArgumentParser()
    parser.add_argument("apk",type=Path);parser.add_argument("--out",type=Path)
    a=parser.parse_args();result=report(a.apk);body=json.dumps(result,indent=2)
    print(body)
    if a.out:a.out.write_text(body+"\n")
