# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify real Android project's original bytes and native exact-token revisions."""
import hashlib,json,os,struct,subprocess,sys
from pathlib import Path
COMMON=Path(__file__).resolve().parents[1]
parent,out=map(lambda p:Path(p).resolve(),sys.argv[1:])
out.mkdir(exist_ok=False)
writer=out/'optical-writer'
subprocess.run([sys.executable,COMMON/'generate-project-catalog.py',out/'ARProjectCatalog.inc'],check=True)
subprocess.run([os.environ.get('CXX','c++'),'-std=c++17','-Wall','-Wextra','-Werror','-O2','-fno-fast-math',
 '-I',out,'-I',COMMON/'include','-I',COMMON.parents[1]/'engine/spektra-core/src/main/cpp',
 COMMON/'ARCameraProject.cpp',COMMON/'ARCameraProjectEdits.cpp',COMMON/'ARToneCurve.cpp',COMMON/'ARDevelopment.cpp',
 COMMON/'ARCameraProjectWriter.cpp',COMMON/'tests/camera_writer_test.cpp','-o',writer]+([] if sys.platform=='darwin' else ['-lcrypto']),check=True)
def sha(b): return hashlib.sha256(b).hexdigest()
def read(path):
 b=path.read_bytes();assert b[:8]==b'ARGPROJ\x01' and sha(b[:-32])==b[-32:].hex()
 n=struct.unpack('>I',b[8:12])[0];m=b[12:12+n];raw=b[12+n:-32];j=json.loads(m)
 assert len(raw)==j['sourceBytes']==10290665
 assert sha(raw)==j['sourceSha256']=='50bc64ee8cfbbfb6c0531e29ab428ff985506a16fe2d1d2e74656f21b54505f6'
 return b,m,raw
assert sha(parent.read_bytes())=='b127ea35d3cf135cb046c83688b69d9627f9fe1b047963ac16de789f4abf08c6'
def derive(src,kind,expected):
 b,m,raw=read(src);target=out/(kind+'.argentroom')
 receipt=subprocess.check_output([writer,src,sha(b),target,kind]).split(b'\n',1);assert receipt[1]==m
 child,derived,payload=read(target)
 assert payload==raw and src.read_bytes()==b and derived==expected
 print('PASS',kind,'package',sha(child),'source',sha(payload),'unchanged',len(payload),'bytes')
 return target
_,m,raw=read(parent)
expected=m.replace(b'"lensBlur":0,"diffusion"',b'"lensBlur":12.25,"diffusion"').replace(
 b'"paperGrade":"2"}',b'"paperGrade":"2","lensBlurModelVersion":1}').replace(
 b'"extendedDynamicRange":false}',b'"extendedDynamicRange":false,"midgrayReferenceModelVersion":1}').replace(
 b'"filmGammaFactor":1',b'"filmGammaFactor":0.75').replace(
 b'"printGammaFactor":1',b'"printGammaFactor":1.25')
assert expected!=m
a=derive(parent,'optical-revision',expected)
second=expected.replace(b'"exposureCompensationEv":0.5',b'"exposureCompensationEv":1.75')
b=derive(a,'optical-ev',second)
def reject(src,name):
 original=src.read_bytes();target=out/(name+'.argentroom')
 result=subprocess.run([writer,src,sha(original),target,'optical-old-client' if name=='old-client' else 'optical-ev'],capture_output=True)
 assert result.returncode==1 and not target.exists() and src.read_bytes()==original
 print('PASS refused',name,result.stderr.decode().strip())
reject(a,'old-client')
bad=expected.replace(b'"midgrayReferenceModelVersion":1',b'"midgrayReferenceModelVersion":9')
body=b'ARGPROJ\x01'+struct.pack('>I',len(bad))+bad+raw
unknown=out/'unknown-model-original.argentroom';unknown.write_bytes(body+hashlib.sha256(body).digest())
reject(unknown,'unknown-model')
