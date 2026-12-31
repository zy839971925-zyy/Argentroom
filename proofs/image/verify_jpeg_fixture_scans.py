#!/usr/bin/env python3
"""Compare actual JPEG scan bytes without transcoding. Fixtures are licensed images."""
import hashlib,pathlib,sys
d=pathlib.Path(sys.argv[1])
prefix=b"urn:iso:std:iso:ts:21496:-1\0"
def scans(path):
    f=path.read_bytes(); pos=0; out=[]
    while pos<len(f):
        assert f[pos:pos+2]==b"\xff\xd8"
        pos+=2
        while True:
            assert f[pos]==255
            marker=f[pos+1]; start=pos;pos+=2
            n=int.from_bytes(f[pos:pos+2],"big")
            assert n>=2 and pos+n<=len(f)
            segment=f[pos+2:pos+n];pos+=n
            if segment.startswith(prefix):print(path.name,"ISO",segment[len(prefix):].hex())
            if marker==0xda:
                end=f.index(b"\xff\xd9",pos)+2
                out.append(hashlib.sha256(f[start:end]).hexdigest());pos=end;break
    return out
for ident in ("01","05"):
    before=scans(d/f"ultrahdr-{ident}.jpg")
    after=scans(d/f"iso-{ident}.jpg")
    assert before==after and len(before)==2
    print("same compressed primary and auxiliary scans",ident,*before)
assert scans(d/"iso-alternate.jpg")==scans(d/"ultrahdr-01.jpg")
# A deliberate metadata-only unsupported-direction fixture, NOT a claimed
# valid HDR-base image. No compressed image scan is changed.
p=d/"iso-01.jpg";data=bytearray(p.read_bytes())
i=data.rindex(prefix)+len(prefix)+4
assert data[i]==0x40
data[i]|=4
q=d/"iso-backward-marker.jpg";q.write_bytes(data)
assert scans(q)==scans(p)
