#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Original 384×216 film-label faces, informed by the 34 untouched Silverphase covers.

No box mock-up, external bitmap, downloaded logo, or runtime drawing. Shape, ink,
type and hierarchy differ by actual film family. Rebuild with Pillow and the
Debian fonts-dejavu + fonts-liberation packages (fonts are not distributed).
"""
from __future__ import annotations
import argparse
from functools import lru_cache
from hashlib import sha256
import json
import math
from pathlib import Path
import random
from PIL import Image, ImageChops, ImageColor, ImageDraw, ImageFilter, ImageFont, ImageOps

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "app/src/main/assets/silverphase"
SOURCE = ROOT / "tools/artwork/package_studies.json"
DEST = ASSETS / "package-studies"
W, H, S = 384, 216, 2
RS = Image.Resampling.LANCZOS
GOLD, RED, DARK, WHITE = "#ffc20b", "#d30c19", "#121310", "#f7f5e9"
GREEN, FUJIGOLD, SILVER = "#008c40", "#f1d486", "#d7dbcf"
FONTS = {
    "black":"DejaVuSans-Bold.ttf", "blackit":"DejaVuSans-BoldOblique.ttf",
    "bold":"LiberationSans-Bold.ttf", "ital":"LiberationSans-BoldItalic.ttf",
    "reg":"LiberationSans-Regular.ttf", "light":"DejaVuSans-ExtraLight.ttf",
    "slant":"LiberationSans-Italic.ttf", "cond":"DejaVuSansCondensed-Bold.ttf",
    "roman":"LiberationSerif-Regular.ttf", "book":"LiberationSerif-Bold.ttf",
    "swash":"LiberationSerif-Italic.ttf", "bookit":"LiberationSerif-BoldItalic.ttf",
    "mono":"DejaVuSansMono.ttf"
}
def rgb(c):
    return ImageColor.getrgb(c) if isinstance(c,str) else c
def mix(a,b,k):
    return tuple(round(x+(y-x)*k) for x,y in zip(rgb(a),rgb(b)))
def u(n): return int(round(n*S))
@lru_cache(maxsize=32)
def typeface(role):
    return ImageFont.truetype(FONTS[role],240)
@lru_cache(maxsize=1024)
def ink_text(text,role,track,weight):
    ft=typeface(role);pad=9+weight
    if track:
        # Optical spacing with natural kerning preserved; track is in 1/1000 em.
        chars = list(text)
        stop = [ft.getlength(text[:i+1]) - ft.getlength(chars[i])+i*.24*track for i in range(len(chars))]
        layer=Image.new("L",(max(1,math.ceil(stop[-1]+ft.getlength(chars[-1]))+pad*2+40),370))
        d=ImageDraw.Draw(layer)
        for x,ch in zip(stop,chars):
            d.text((x+pad,265),ch,font=ft,anchor="ls",fill=255,stroke_width=weight,stroke_fill=255)
    else:
        bb=ft.getbbox(text,stroke_width=weight)
        layer=Image.new("L",(max(1,bb[2]-bb[0]+2*pad),max(1,bb[3]-bb[1]+2*pad)))
        ImageDraw.Draw(layer).text((pad-bb[0],pad-bb[1]),text,font=ft,fill=255,stroke_width=weight,stroke_fill=255)
    return layer.crop(layer.getbbox()) if layer.getbbox() else layer
class Face:
    def __init__(self,bg):
        self.im=Image.new("RGB",(W*S,H*S),bg)
        self.d=ImageDraw.Draw(self.im)
    def rect(self,x,y,w,h,col):
        # Half-open bounds meet without redundant seams.
        self.d.rectangle((u(x),u(y),u(x+w)-1,u(y+h)-1),fill=col)
    def poly(self,pts,col):
        self.d.polygon([(u(x),u(y)) for x,y in pts],fill=col)
    def oval(self,x,y,w,h,col):
        self.d.ellipse((u(x),u(y),u(x+w),u(y+h)),fill=col)
    def line(self,pts,col,width=1):
        self.d.line([(u(x),u(y)) for x,y in pts],fill=col,width=max(1,u(width)),joint="curve")
    def fade(self,x,y,w,h,colors,horizontal=False):
        # Piecewise process ink blend, no outer frame or synthetic backlight.
        n=u(w if horizontal else h)
        for j in range(n):
            t=(j/max(1,n-1))*(len(colors)-1); k=min(int(t),len(colors)-2)
            co=mix(colors[k],colors[k+1],t-k)
            if horizontal:self.d.line((u(x)+j,u(y),u(x)+j,u(y+h)-1),fill=co)
            else:self.d.line((u(x),u(y)+j,u(x+w)-1,u(y)+j),fill=co)
    def type(self,txt,x,y,w,h,role="bold",ink=DARK,*,track=0,weight=0,center=False):
        """Exact visible ink footprint; all coordinates in master pixels, not baseline."""
        if not txt:return
        m=ink_text(txt,role,track,weight).resize((max(1,u(w)),max(1,u(h))),RS)
        self.im.paste(ink,(u(x-w/2) if center else u(x),u(y)),m)
    def folio(self,txt,x,y,w,color=DARK,*,h=10):
        self.type(txt,x,y,w,h,"bold",color,track=65)
    def finish(self,row):
        # Low-contrast print/capture character, not a patterned wallpaper. Grain
        # exists on ink as well as paper; no skin, stock image, lens flare or badge.
        rnd=random.Random(sha256(("label-face-v2/"+row["id"]).encode()).digest())
        im=self.im.resize((W,H),RS)
        a=Image.frombytes("L",(W,H),rnd.randbytes(W*H))
        b=Image.frombytes("L",(7,5),rnd.randbytes(35)).resize((W,H),Image.Resampling.BICUBIC)
        c=Image.frombytes("L",(44,33),rnd.randbytes(44*33)).resize((W,H),Image.Resampling.BILINEAR)
        for src,rng in [(a,6),(b,5),(c,3)]:
            plane=src.point([128+round((i-127.5)*rng/127.5) for i in range(256)])
            im=ImageChops.add(im,Image.merge("RGB",(plane,plane,plane)),offset=-128)
        return im
def maker_k(f,x,y,w,h,prof=False,dark=False):
    f.type("Kodak",x,y,w,h,"black","#f13c46" if dark else RED,track=-58)
    if prof:
        f.type("Professional",x+w+5,y+h*.20, min(152,376-(x+w+5)),h*.75,
               "reg",WHITE if dark else DARK,track=-50)
def maker_f(f,x=14,y=17,col=WHITE,w=116,h=20):
    f.type("FUJIFILM",x,y,w,h,"black",col,track=-22)
def labelf(f,x,y,w,h,txt,col=WHITE):
    f.type(txt,x,y,w,h,"swash",col)
def extra(f,r,*,x=16,y=197,col=DARK):
    # Secondary credits, not an opaque sticker ruining an actual word or speed.
    flag={"family":"FAMILY STUDY","derived":"PROFILE STUDY"}.get(r["evidence"])
    if flag:f.folio(flag,x,y,78,col,h=7)
def fuji(r):
    q=r["layout"];n=r["line"];s=r["speed"];a=r["ink"];sub=r["secondary"]
    f=Face(GREEN)
    if q=="fuji_speed":
        # Same sweeping white stock field, speed band and italic numerals as
        # legacy C200; no invented retro left carton flap.
        f.fade(0,0,384,216,["#007331","#078b40","#008d42"],True)
        for off,v in [(0,"#f5b734"),(9,"#e54b2d"),(18,"#ed9317")]:
            f.poly([(3+off,0),(29+off,0),(139+off,119),(115+off,119)],v)
        f.poly([(23,0),(384,0),(384,100),(123,100)],"#f5f3e8")
        f.poly([(118,95),(384,95),(384,159),(180,159)],a)
        maker_f(f,133,25,DARK,229,35)
        f.type(s,181,99,171,56,"bookit",WHITE)
        f.type("ISO",18,162,32,12,"bold",WHITE); f.type(s,58,151,62,25,"bold",WHITE)
        f.folio("COLOR NEGATIVE FILM",19,198,123,WHITE,h=8)
    elif q in {"fuji_64t","fuji_cine_day"}:
        # Actual examples are metal cans: depict the printed label face, as the
        # inherited VISION3 face does, not the silver rim or a disc on a desk.
        f.rect(0,0,W,59,"#007636"); maker_f(f,14,18,WHITE,138,27)
        f.type("Professional",255,26,111,17,"swash",WHITE)
        f.fade(0,59,W,105,["#fff2d3","#e7d3a1"] if q=="fuji_64t" else ["#f9e8a5","#ecce67"])
        f.rect(0,164,W,52,a if q=="fuji_64t" else "#e9e6d8")
        if q=="fuji_64t":
            f.type("FUJICHROME",16,71,147,19,"bold","#30372e",track=10)
            f.type("64T",13,100,171,54,"book","#212d2a")
            f.type("TYPE II",199,113,165,40,"book","#27352f")
            f.folio("TUNGSTEN BALANCED",15,179,131,WHITE,h=11)
        else:
            f.type("REALA" if n=="REALA" else "Fujicolor",14,67,188,28,"bookit",DARK)
            f.type(s,15,103,214,52,"ital",a,track=-32)
            f.type(sub,271,115,93,32,"cond",DARK)
            f.folio("DAYLIGHT  /  MOTION PICTURE",15,179,174,DARK,h=11)
    elif q=="fuji_cine":
        # Bronze-on-charcoal oval-petal label with large numeral on its lower
        # stock code strip. Colour and stock number separate daylight siblings.
        f.fade(0,0,W,139,["#0f0d0e","#211b19","#33261e"],True)
        f.poly([(232,0),(384,0),(384,136),(197,136),(293,25)],mix(a,"#30271c",.20))
        f.poly([(324,0),(384,0),(384,128),(292,128),(348,31)],mix(a,"#111111",.40))
        maker_f(f,15,20,WHITE,115,21)
        f.type("ETERNA",15,64,261 if "VIVID" not in n else 214,47,"light","#f0d698",track=42)
        if "VIVID" in n: f.type("VIVID",240,84,110,25,"ital",WHITE)
        strip="#d5e0df" if s.endswith("D") else "#ebd9aa"
        f.rect(0,130,W,86,strip);f.rect(0,130,W,4,a)
        f.type(s,16,142,194 if len(s)>3 else 158,51,"black",DARK,track=-58)
        f.type(sub,284,159,83,24,"reg",DARK)
        f.folio("MOTION PICTURE COLOR NEGATIVE",16,201,165,DARK,h=7)
    elif q=="fuji_pro_neg":
        f.fade(0,0,W,H,["#067c40","#008c42","#096236"])
        f.poly([(0,0),(157,0),(221,66),(0,66)],"#f4f1de")
        maker_f(f,14,20,DARK,143,25)
        labelf(f,247,29,124,20,"Professional",WHITE)
        f.fade(0,76,W,85,["#e4e0cb","#c8ccbf","#b2b6ad"],True)
        f.poly([(232,76),(384,76),(384,161),(205,161)],"#201f21")
        f.type("NPL",15,92,162,48,"roman",DARK)
        f.type("160",235,96,135,45,"bold",WHITE)
        f.folio("TUNGSTEN BALANCED",15,184,146,WHITE,h=11)
    elif q=="fuji_pro_modern":
        f.fade(0,0,W,216,["#00882e","#029438","#01713a"])
        maker_f(f,14,22,WHITE,133,27)
        f.type("FUJICOLOR",260,12,108,14,"bold",WHITE)
        labelf(f,254,35,115,15,"Professional")
        f.rect(0,72,W,99,"#131313")
        # Gold/silver large hairline framing is the specific treatment of PRO 400H.
        f.rect(0,78,W,3,a);f.rect(0,157,W,2,a)
        f.type(n,16,91,132,50,"book" if q=="fuji_pro_modern" else "roman",FUJIGOLD)
        f.type(s,167,89,199,53,"bold",a if q=="fuji_pro_modern" else "#e7e7d5")
        f.fade(0,171,W,45,["#1f1124","#59165f","#231127"],True)
        f.folio("COLOR NEGATIVE FILM" if not sub else sub + "  /  NEGATIVE",14,182,129,WHITE,h=8)
    elif q=="fuji_sensia_late":
        f.fade(0,0,W,H,["#087c3e","#048b46","#076537"],True)
        f.rect(0,25,W,82,"#f1f1e3")
        f.rect(11,36,48,45,"#a4d4dd")
        f.poly([(16,77),(53,43),(53,77)],"#238cb4")
        f.type("Sensia",76,41,272,47,"book",DARK)
        f.rect(160,107,224,62,a);f.type(s,214,114,149,45,"bold",WHITE)
        maker_f(f,14,180,WHITE,111,19)
    elif q in {"fuji_astia","fuji_pro_slide","fuji_sensia"}:
        f.fade(0,0,W,216,["#007932","#009841","#00903a"])
        consumer=q.startswith("fuji_sensia")
        if consumer:
            f.poly([(0,0),(145,0),(211,65),(0,65)],"#f4f1e5")
            maker_f(f,13,20,DARK,126,23)
            f.type("FUJICHROME",227,26,140,17,"bold",WHITE)
        else:maker_f(f,14,22,WHITE,141,26)
        f.fade(0,62,W,154,["#061e80",a,"#0a2359"],True)
        dark="#14171b"
        f.rect(0,64,W,37,dark)
        labelf(f,16,69,166,24,"Color Reversal" if consumer else "Professional",FUJIGOLD)
        accent= ("#d1d3c4" if n=="PROVIA" else "#f0d497")
        f.rect(0,101,W,77,accent)
        # Historical Provia: black face and outlined speed. Velvia: reverse
        # black name on metal-gold field, numeral on blue; not simply a recolour.
        reverse=n=="VELVIA" or n=="ASTIA" or consumer
        if not reverse:f.rect(3,104,233,70,dark)
        else:f.rect(3,104,233,70,"#f3ead6" if consumer else accent)
        f.rect(242,104,139,70,a)
        name=({"VELVIA":"Velvia","SENSIA":"Sensia","ASTIA":"ASTIA","PROVIA":"PROVIA"})[n]
        f.type(name,10,113,215,47,"book" if reverse else "roman",DARK if reverse else accent,track=-40)
        f.type(s,258 if len(s)==2 else 250,115,104 if len(s)==2 else 123,46,"book",accent if not consumer else WHITE,track=-65)
        f.folio("COLOR REVERSAL FILM",15,191,124,WHITE,h=8)
    elif q=="fuji_reala":
        f.fade(0,0,W,H,["#0a753e","#007639","#10492e"],True); maker_f(f,13,19,WHITE,133,26)
        f.poly([(28,156),(143,140),(338,34),(384,27),(384,52),(180,160),(78,174)],"#b89263")
        f.folio("S U P E R I A",15,63,111,"#e9d49e",h=12)
        f.rect(0,85,384,66,"#163c2c")
        f.type("Reala",13,91,201,51,"bookit","#f3d59a")
        f.type("100",243,101,126,40,"bookit",WHITE)
        f.folio("COLOR NEGATIVE FILM",15,184,142,WHITE,h=10)
    elif q=="fuji_400_alias":
        f.fade(0,0,W,H,["#f1f1e6","#e1e7d9"],True)
        f.rect(0,0,W,61,"#00873c");maker_f(f,12,19,WHITE,139,26)
        f.type("True",12,77,137,34,"ital","#205038"); f.type("Definition",16,116,214,41,"ital","#205038")
        f.poly([(262,62),(384,62),(384,171),(215,171)],a)
        f.type("400",251,109,120,44,"blackit",WHITE)
        f.rect(0,172,W,44,"#077f3b");f.folio("FAMILY STUDY",15,187,114,WHITE,h=9)
    elif q=="fuji_superia":
        f.fade(0,0,W,216,["#00913a","#008639","#087836"])
        # Soft yellow bands are printed facets in legacy Superia X-TRA, not
        # solid four-colour tape drawn over the product name.
        for start,end,c in [(41,96,"#36a042"),(91,172,"#f1ca41"),(168,202,"#ed7930")]:
            f.poly([(0,start),(W,start-19),(W,(start+end)//2-17),(0,(start+end)//2)],mix(c,"#3e922a",.48))
            f.poly([(0,(start+end)//2),(W,(start+end)//2-17),(W,end-14),(0,end)],mix(c,"#5c9a30",.79))
        maker_f(f,13,18,WHITE,142,28)
        text=("X-TRA" if n=="X-TRA" else "Reala" if n=="REALA" else "SUPERIA" if n=="SUPERIA" else "TRUE DEFINITION")
        tiny="SUPERIA" if n in ("X-TRA","REALA") else "FUJICOLOR"
        f.type(tiny,186,51,175,20,"ital","#f8e076",track=-13)
        f.type(text,31,77,324,57 if len(text)<11 else 45,"bookit" if n=="REALA" else "blackit","#47341a",track=-38)
        f.type(text,28,73,324,57 if len(text)<11 else 45,"bookit" if n=="REALA" else "blackit","#ffe790",track=-38)
        f.poly([(0,150),(W,148),(W,166),(232,166),(190,209),(0,209)],a)
        f.type(s,15,154,131 if len(s)<=3 else 160,42,"bookit",WHITE,track=-48)
        if n=="X-TRA":f.folio("SUPERIA  X-TRA",205,186,144,WHITE,h=8)
    elif q=="fuji_neopan_fast":
        f.fade(0,0,W,H,["#148759","#047443","#077743"],True)
        maker_f(f,16,19,WHITE,117,20)
        f.type("NEOPAN",16,63,233,42,"bold",WHITE)
        f.type("1600",16,119,198,47,"black","#f9f5dd")
        f.rect(0,174,W,42,"#17221b");labelf(f,16,184,129,18,"Professional")
    elif q=="fuji_neopan":
        f.fade(0,0,W,216,["#0b7a32","#118b3c","#047630"])
        f.poly([(0,16),(135,16),(161,52),(0,52)],WHITE)
        maker_f(f,11,23,DARK,111,22)
        f.type("NEOPAN",217,23,153,26,"bold",WHITE)
        f.rect(0,77,W,83,"#222722")
        duo="PRESTO" if q=="fuji_neopan" else "NEOPAN"
        f.type(duo,12,98,189,39,"reg",SILVER)
        f.rect(217,78,167,81,SILVER)
        f.type(s,225,96,149,45,"black",DARK)
        f.folio("PROFESSIONAL  /  BLACK & WHITE",13,183,180,WHITE,h=10)
    elif q in {"fuji_aps","fuji_aps_fast"}:
        f.fade(0,0,W,216,["#007d44","#0a8247","#125134"],True)
        f.poly([(0,0),(197,0),(145,57),(0,57)],"#f7f1d7")
        maker_f(f,13,15,DARK,127,25)
        f.type("APS",303,20,65,24,"roman",WHITE)
        if q=="fuji_aps_fast": f.rect(0,65,W,76,"#18291d")
        f.type("nexia",16,69,231,66,"blackit","#fee16c" if q=="fuji_aps" else WHITE,track=-64)
        f.poly([(4,130),(109,144),(262,87),(261,100),(103,167),(6,144)],"#efd363")
        f.poly([(246,118),(384,118),(384,181),(214,181)],a)
        f.type(s,238,130,131,39,"ital",DARK if r["id"].endswith("800") else WHITE)
        f.folio("ADVANCED PHOTO SYSTEM",14,192,131,WHITE,h=8)
    else: raise ValueError(q)
    return f
def ilford(r):
    s=r["speed"]; n=r["line"]; a=r["ink"]; sub=r["secondary"]
    neg=r["layout"]=="ilford_black"
    bg="#111311" if neg else "#f3f3ee"
    ink="#f4f3ec" if neg else "#10110e"
    f=Face(bg)
    if n=="DELTA":
        # Proven black side bar and colour per emulsion. HP5 & Multigrade's
        # optical reference is dense black ink, generous white, not a grey bevel.
        f.rect(0,0,13,H,"#141512")
        f.type("ILFORD",28,22,178,37,"black",ink,track=-76,weight=3)
        f.type("DELTA",28,80,187,54,"black",a,track=-48)
        f.type(s,226,80,144,54,"cond",ink,track=-44)
        f.rect(0,151,W,42,"#191c1b")
        f.folio("PROFESSIONAL",29,162,222,WHITE,h=17)
        f.folio("BLACK & WHITE FILM",29,200,98,ink,h=7)
    elif n in {"FP4 PLUS","PAN F PLUS","XP2 SUPER"}:
        # The centered, four-part stacked front of the old HP5 carton.
        name=n.split(" ")[0] if n!="PAN F PLUS" else "PAN F"
        flag=n.split(" ")[-1]
        f.type("ILFORD",192,24,203,34,"black",ink,track=-85,weight=4,center=True)
        f.type(name,192,64,233 if name!="PAN F" else 273,66,
               "black",a,track=-74,weight=3,center=True)
        f.rect(192-99,134,198,32,ink)
        f.type(flag,192,138,132 if flag=="PLUS" else 161,23,
               "black",bg,track=8,center=True)
        f.type(s,192,169,59 if len(s)==2 else 79,22,"black",ink,track=-30,center=True)
        if n=="XP2 SUPER":
            f.folio("C-41",326,187,39,ink,h=10)
    else:
        # ORTHO / SFX: product line occupies the optical axis; speed is on a
        # second register rather than jammed beside the long name.
        f.type("ILFORD",15,21,193,40,"black",ink,track=-80,weight=3)
        if n.startswith("ORTHO"):
            f.type("ORTHO",13,78,246,60,"black",a,track=-66,weight=2)
            f.type("PLUS",273,104,95,28,"black",ink,track=-45)
        else:
            f.type("SFX",14,73,208,68,"black",a,track=-64,weight=3)
            f.type("200",246,95,119,48,"black",WHITE,track=-45)
        f.rect(0,160,W,36,ink)
        f.folio("BLACK & WHITE FILM",16,174,137,bg,h=9)
        if n.startswith("ORTHO"): f.type(s,312,164,58,27,"black",bg,track=-40)
    return f

def kodak(r):
    q=r["layout"];n=r["line"];s=r["speed"];a=r["ink"];sub=r["secondary"]
    f=Face(GOLD); light="#fff6df"; pro="Professional"
    if q in {"kodak_vision","kodak_vision_old","kodak_eastman"}:
        # VISION3 originals are black/gold horizontal panels, not tins.
        # Printed product names and the two five-hundred variants' negative
        # numbers must still be read within the central 92:42 camera crop.
        f.fade(0,0,W,107,["#10110e","#0a0a09","#14120e"],True)
        if q=="kodak_vision":
            maker_k(f,16,18,93,26,dark=True)
            if "EXPRESSION" in n:
                f.type("VISION",16,51,181,40,"light","#e6b344",track=45)
                f.type("2",204,39,39,55,"roman","#f9c960")
                f.folio("EXPRESSION",258,67,111,WHITE,h=13)
            else:
                f.type("VISION",16,52,226,41,"light","#e8b344",track=42)
                f.type("2",249,34,45,62,"roman","#ffcd68")
                f.folio("COLOR NEGATIVE",310,76,59,"#dac68b",h=6)
        elif q=="kodak_vision_old":
            f.type("Eastman",15,19,77,19,"roman",WHITE)
            maker_k(f,99,14,86,26,dark=True)
            f.type("VISION",16,50,250,44,"light","#ecc46f",track=60)
        else:
            f.type("EASTMAN",16,18,112,19,"bold",WHITE,track=55)
            maker_k(f,140,15,91,24,dark=True)
            f.type("DOUBLE-X",15,54,290,39,"cond","#f6d17c",track=12)
        f.fade(0,107,W,109,["#ffd02f","#f9b909","#fac005"],True)
        if q=="kodak_eastman":
            f.type(s,16,119,217,57,"black",DARK,track=-34)
            f.folio("PANCHROMATIC NEGATIVE",16,188,188,DARK,h=9)
        else:
            f.type(s,15,117,219 if len(s)>=4 else 189,58,"black",DARK,track=-45)
            if q=="kodak_vision_old" and s=="500T": f.type(sub,249,137,120,32,"bold",DARK,track=-18)
            else: f.type(sub,297,144,70,23,"bold",DARK,track=-18)
            f.folio("COLOR NEGATIVE FILM",16,184,148,DARK,h=9)
        extra(f,r,x=280,y=193)
    elif q in {"kodak_ekt_new","kodak_super8"}:
        # E100's warm header / dense blue emulsion, anchored lower right by
        # white product number. Each derived profile remains overtly identified.
        maker_k(f,16,22,127,34,True)
        f.fade(0,66,W,150,["#00369a",a,"#0b349a"],True)
        f.folio("EKTACHROME",16,83,185,WHITE,h=18)
        f.folio("COLOR REVERSAL FILM",17,110,157,WHITE,h=9)
        if q=="kodak_super8":
            f.type(s,156,128,209,51,"black",WHITE,track=-55)
            f.folio("SUPER 8   /   "+sub,17,183,118,WHITE,h=10)
        elif r["evidence"]=="derived":
            f.type(s,173,128,192,52,"bold",WHITE,track=-67)
            f.folio("PROFILE STUDY 02",17,182,136,WHITE,h=10)
        else:
            if s in {"E100G","E100VS"}:
                suffix=s[4:]; start=302 if suffix=="G" else 274
                f.rect(start,122,384-start,61,"#098093" if suffix=="G" else "#504297")
                f.type("E100",start-156,130,147,45,"bold",WHITE,track=-61)
                f.type(suffix,start+4,130,371-start,45,"bold",WHITE,track=-61)
                f.rect(0,193,W,23,GOLD)
            else:
                f.type(s,150,126,216,54,"bold",WHITE,track=-55)
            f.folio("PROFESSIONAL",18,173,101,WHITE,h=8)
    elif q=="kodak_ekt_old":
        # Older EPR/EPP/EPT cartons are predominantly yellow, unlike E100.
        f.fade(0,0,W,65,["#094469",a],True)
        for y in (47,53,59): f.rect(0,y,W,2,"#88c5da")
        f.type("Kodak",14,13,122,28,"black",GOLD,track=-56)
        f.type("Ektachrome",15,77,255,35,"reg",DARK,track=-33)
        ww={2:84,3:124,4:172}.get(len(s),245)
        if s=="400X":
            f.rect(8,116,ww+19,59,a);f.type(s,16,125,ww,42,"black",WHITE,track=-45)
        else: f.type(s,14,123,ww,49,"black",DARK,track=-50)
        tag="#b21e23" if s.endswith("T") else a
        f.rect(304,128,65,33,tag);f.folio(sub,310,136,51,WHITE,h=15)
        f.rect(0,182,W,4,a);f.folio("COLOR REVERSAL FILM",15,195,130,DARK,h=8)
    elif q=="kodak_chrome":
        maker_k(f,15,18,135,44)
        f.rect(0,77,W,82,"#c90e17")
        f.type("Kodachrome",13,93,261,42,"black",light,track=-64)
        f.type(s,288,88,80,53,"bold",light,track=-53)
        f.folio("COLOR REVERSAL FILM",16,143,150,light,h=8)
        for y,h in [(166,4),(178,9),(195,5)]:f.rect(0,y,W,h,"#ca181d")
    elif q in {"kodak_portra_legacy","kodak_portra_grid"}:
        # The original 160/400/800 use large type and a compact Kodak footer;
        # their older NC/VC/100T siblings retain their documented yellow front
        # and large violet wedge/grid. Not a reprint of the modern purple box.
        if q=="kodak_portra_legacy":
            f.poly([(202,0),(384,0),(384,216),(247,216)],a)
            f.poly([(202,0),(209,0),(253,216),(246,216)],mix(a,"#e2c58d",.28))
            f.type("PORTRA",12,70,183,46,"roman","#34262a",track=-40)
            f.type(s,234,80,137,42,"roman",light,track=-65)
            f.folio("COLOR NEGATIVE FILM",16,137,125,DARK,h=8)
            maker_k(f,15,170,92,25);f.type(pro,113,176,103,17,"reg",DARK,track=-47)
        else:
            maker_k(f,14,23,110,32,True)
            f.rect(211,70,173,109,a)
            for x in range(215,382,12): f.rect(x,70,1,109,mix(a,light,.33))
            for y in range(74,178,12): f.rect(211,y,173,1,mix(a,light,.33))
            f.type("PORTRA",14,90,194,47,"roman","#412a30",track=-40)
            f.rect(219,94,165,52,a);f.type(s,232,101,135,36,"roman",WHITE,track=-31)
            f.folio("TUNGSTEN COLOR NEGATIVE",14,180,156,DARK,h=9)
    elif q=="kodak_tmax":
        f.rect(0,0,W,69,"#161316"); maker_k(f,13,20,97,29,True,True)
        f.type("T-MAX",12,92,204,58,"blackit",DARK,track=-85,weight=1)
        f.type(s,222,97,150,50,"reg","#632852" if len(s)>3 else "#214b3a",track=-58)
        f.folio("BLACK & WHITE NEGATIVE FILM",15,171,192,DARK,h=10)
        f.rect(0,202,W,14,a)
    elif q=="kodak_royal_gold":
        if s=="100":
            f.rect(0,0,W,65,"#211b17")
            f.type("Kodak",16,18,126,36,"black",GOLD,track=-55)
            f.type("Royal",15,76,98,34,"swash","#453124")
            f.type("GOLD",14,114,209,52,"book","#39291c",track=-49)
            f.type(s,236,117,137,49,"bold",RED,track=-41)
            f.folio("COLOR PRINT FILM",16,187,136,DARK,h=9)
        else:
            f.fade(0,0,W,162,["#11120f","#211c17","#11120e"],True)
            f.type("Royal",16,24,114,32,"swash","#e8c97e")
            f.type("GOLD",12,70,210,57,"book","#ecca7b",track=-32)
            f.type(s,235,82,135,45,"roman",WHITE,track=-42)
            f.rect(0,150,W,3,"#be9856")
            maker_k(f,15,175,98,26);f.folio("SELECT SERIES",245,183,121,DARK,h=10)
    elif q=="kodak_400mc":
        maker_k(f,14,15,126,39)
        f.poly([(0,65),(229,65),(198,99),(0,99)],WHITE)
        f.poly([(242,44),(384,44),(280,183),(138,183)],"#24292a")
        f.type("PRO",15,69,123,33,"black",RED,track=-58)
        # All numerals fully on the charcoal slash; MC on unprinted yellow.
        f.type("400",150,109,133,44,"ital",WHITE,track=-57)
        f.type("MC",292,119,76,36,"blackit","#bd2026",track=-38)
        f.rect(0,183,W,33,"#902b20");f.folio("COLOR NEGATIVE FILM",15,191,149,"#ffe1a2",h=9)
    elif q=="kodak_elite":
        maker_k(f,16,21,119,35)
        f.folio("SELECT SERIES",246,38,120,DARK,h=11)
        f.fade(0,70,W,111,["#0b2c78",a,"#235f95"],True)
        f.type("Elite",13,80,175,66,"ital",WHITE,track=-50)
        f.type("CHROME",17,150,147,18,"bold","#e8d59a",track=74)
        f.type(s,222,102,147,49,"light",WHITE,track=-57)
        f.rect(0,179,182,5,RED);f.folio("COLOR REVERSAL FILM",15,195,134,DARK,h=8)
    elif q=="kodak_hd":
        f.fade(0,0,W,166,["#f2f1df","#c4c8c1","#a7b3c3"],True)
        maker_k(f,15,20,119,36)
        f.type("High",15,72,99,32,"reg",DARK,track=-56)
        f.type("Definition",13,113,210,39,"bold",DARK,track=-40)
        f.rect(236,79,148,87,a)
        f.type(s,247,98,124,47,"bold",WHITE,track=-48)
        f.folio("HIGH DEFINITION COLOR FILM",15,184,197,DARK,h=11)
    elif q=="kodak_ultracolor":
        f.fade(0,0,W,174,["#101013","#1c1520","#211425"],True)
        f.poly([(289,0),(384,0),(384,174),(108,174),(185,141),(261,83)],a)
        maker_k(f,14,16,94,26,True,True)
        f.type("ULTRA",14,68,157,41,"light",WHITE)
        f.type("COLOR",177,68,184,41,"light",WHITE)
        f.type(s[:-2],15,128,111,33,"bold",WHITE)
        f.type("UC",139,141,42,17,"reg",WHITE)
        f.folio("PROFESSIONAL COLOR NEGATIVE",14,187,180,DARK,h=9)
    elif q=="kodak_proimage":
        f.rect(0,51,W,118,"#191715")
        maker_k(f,15,17,92,28,True)
        f.type("Pro Image",13,76,205,44,"bold",WHITE,track=-55)
        f.type(s,226,88,62,30,"light",WHITE)
        # Three warm/cool strip proofs suggest the package's printed photo
        # areas without embedding a photograph from a retailer.
        for j,c in enumerate(("#ad765d","#c5a070","#768369")):
            x=298+j*27
            f.fade(x,57,23,106,[mix(c,DARK,.27),c,mix(c,"#eee1b2",.42)])
            for y in (87,125):f.rect(x,y,23,2,"#29211a")
        f.folio("COLOR NEGATIVE FILM",15,184,147,DARK,h=10)
    elif q in {"kodak_supra","kodak_royal"}:
        maker_k(f,15,18,103,30,True)
        bg=a if q=="kodak_royal" else mix(a,"#231224",.25)
        f.fade(0,65,W,110,["#1c1520",bg,"#1d2021"],True)
        if q=="kodak_royal":f.type("Royal",16,73,86,26,"swash","#e5c26c")
        f.type("SUPRA",15,103 if q=="kodak_royal" else 91,205,45,"ital",WHITE if q=="kodak_royal" else "#f3d386",track=-49)
        f.type(s,240,103,129,43,"ital","#dfc46d" if q=="kodak_royal" else "#9dc8d5",track=-37)
        f.folio("COLOR NEGATIVE FILM",15,187,149,DARK,h=9);extra(f,r,x=280,y=190)
    elif q=="kodak_profoto":
        f.rect(0,49,W,167,"#242523")
        maker_k(f,14,11,95,29,True)
        f.type("ProFoto",11,80,217,51,"ital",WHITE,track=-58)
        f.type(s,241,92,126,40,"light",WHITE)
        f.folio("COLOR NEGATIVE FILM",16,167,137,"#e2bf7e",h=10)
    elif q in {"kodak_press_pj","kodak_press","kodak_colour"}:
        maker_k(f,15,19,122,35);f.folio("COLOR NEGATIVE FILM",220,39,148,DARK,h=10)
        f.rect(0,69,W,147,a)
        if q=="kodak_press_pj":
            f.poly([(265,68),(384,68),(384,94),(220,94)],GOLD)
        f.type(n,14,85,243 if len(n)>6 else 135,34,"cond",WHITE,track=-15)
        f.type(s,144,129,225,53,"black",WHITE,track=-48)
        if q=="kodak_colour":f.rect(0,187,W,29,GOLD)
        extra(f,r,x=15,y=193,col=DARK if q=="kodak_colour" else WHITE)
    elif q=="kodak_vericolor":
        f.rect(0,0,W,12,a);f.rect(0,18,W,3,a)
        maker_k(f,15,34,128,37)
        f.type("Vericolor",14,99,257,52,"reg",DARK,track=-52)
        f.type("III",289,106,79,45,"roman",a,track=-60)
        f.rect(0,170,W,9,a);f.folio("PROFESSIONAL COLOR NEGATIVE",15,189,187,DARK,h=8)
    elif q=="kodak_plusx":
        # Restrained older two-ink yellow/umber overprint.
        for y in (8,13,187,194):f.rect(0,y,W,2,a)
        f.type("Kodak",15,30,112,36,"book",a,track=-65)
        f.type("PLUS-X",14,93,209,49,"book","#32291e",track=-34)
        f.type(s,244,98,125,43,"book",a,track=-44)
        f.folio("PANCHROMATIC BLACK & WHITE FILM",16,160,212,DARK,h=9)
    else:raise ValueError(q)
    return f
def lab(r):
    q=r["layout"];n=r["line"];s=r["speed"];a=r["ink"];key=r["id"]
    ivory="#f4e9cc"; coal="#131b1b"
    f=Face(coal)
    if q=="preset":
        # Kept deterministic solely for the legacy recipe catalogue. A white
        # photographic-print layout belongs to the separate media/editor change.
        f.rect(0,0,W,H,"#f6f2e9")
        f.folio("A R G E N T R O O M",15,22,186,coal,h=13)
        f.rect(0,57,W,107,coal);f.rect(0,58,5,106,"#b93f34")
        f.type("LC",15,76,118,66,"roman",ivory)
        f.type("Standard",149,103,220,36,"reg",ivory,track=-28)
        f.folio("UNOFFICIAL COLOR PROFILE",17,187,199,coal,h=10)
        return f
    paper=q=="lab_print"
    f.fade(0,0,W,H,[mix(a,"#08272b",.26),a,mix(a,"#c3c2a3",.14)],True)
    if q=="lab_can":
        f.rect(0,0,W,122,"#272925"); f.rect(0,122,W,94,a)
        for j in range(4): f.rect(0,114+2*j,W,1,mix(a,coal,j*.16))
        f.folio("ARGENTROOM  /  FILM LAB",16,22,231,ivory,h=15)
        f.type("DOUBLE-X" if n.startswith("DOUBLE") else "TRI-X",14,65,260 if n.startswith("DOUBLE") else 189,40,"cond",ivory,track=-30)
        if "TRI-X" in n:f.type("R",214,70,39,34,"swash",ivory)
        f.type(s,14,135,185,45,"black",coal,track=-36)
        f.folio("STUDY "+r["secondary"].split(" · ")[-1],249,161,122,coal,h=14)
        f.folio("EXPERIMENTAL  /  NOT A RETAIL STOCK",15,196,197,coal,h=7)
        return f
    # Linework is actual package graphics, sans commercial maker marks. All
    # occupy the right half only. They remain secondary to the material name.
    if key=="lab_quartz_25":
        f.fade(0,0,W,H,["#19564e","#246d60","#308276"],True)
        for pts,col in [([(215,168),(267,45),(317,53),(266,157)],"#68a596"),
                        ([(267,45),(339,82),(325,133),(317,53)],"#479181"),
                        ([(267,45),(282,165),(321,137),(317,53)],"#3d8171"),
                        ([(282,165),(339,82),(325,133)],"#92bc99")]:
            f.poly(pts,col)
    elif key=="lab_altitude_d":
        for j in range(5):
            f.line([(181+j*19,156),(238+j*19,86),(255+j*19,96),(303+j*19,40),(343+j*19,97)],mix(a,ivory,.30),1.4)
    elif key=="lab_silver_r":
        for j in range(5): f.poly([(210+15*j,162),(292+15*j,51),(302+15*j,51),(222+15*j,162)],mix(a,ivory,.17+.10*j))
    elif key=="lab_blue_hour":
        f.oval(275,49,70,70,"#99a9c7")
        for i in range(6): f.rect(228,98+i*10,156,3+i,mix(a,"#17243b",.2+i*.10))
    elif key=="lab_nocturne_t":
        for k in range(4):
            f.oval(232+k*13,49+k*9,122-k*22,128-k*22,mix(a,"#e3b6ac",.20+.10*k))
        f.oval(259,37,100,105,"#743248")
    elif key=="lab_prism_64":
        f.poly([(230,151),(285,49),(356,151)],mix(a,ivory,.37))
        f.poly([(238,150),(286,66),(318,150)],mix(a,"#34223f",.42))
        for i,c in enumerate(("#978eaf","#c8ab91","#d3ba93")):
            f.line([(292,108+i*5),(384,72+i*12)],c,2)
    elif paper:
        # Paper cartons are not film boxes with a renamed speed. Optical
        # density wedges, laid fibres, sensitometry and contact strips differ.
        f.rect(0,0,W,H,"#e6d7b8")
        if key=="lab_umber_fibre":
            for i in range(14):
                f.line([(233,51+i*6),(285,46+i*6),(345,53+i*6),(384,47+i*6)],mix(a,ivory,.37+(i%4)*.09),1.5)
        elif key=="lab_carbon_print":
            for i in range(8):f.rect(232+i*19,48,19,82,mix(a,"#eee8d4",i/8))
        elif key=="lab_print_2302":
            for i in range(5):
                x=235+i*31;f.rect(x,51,29,74,mix(a,ivory,.09*i))
                for j in range(3):
                    f.rect(x+4+j*8,54,4,3,ivory);f.rect(x+4+j*8,119,4,3,ivory)
        elif key=="lab_lumen_40":
            for i in range(8):
                f.oval(240+i*7,46+i*6,138-i*14,106-i*12,mix(a,ivory,i/8))
        else:raise ValueError(key)
    else:raise ValueError(key)
    f.rect(0,0,W,42,coal)
    f.folio("ARGENTROOM",14,16,141,ivory,h=15)
    f.folio("FILM LAB",276,17,93,ivory,h=12)
    name={"lab_umber_fibre":"UMBER","lab_carbon_print":"CARBON","lab_print_2302":"SILVER","lab_lumen_40":"LUMEN",
          "lab_altitude_d":"ALTITUDE","lab_silver_r":"SILVER","lab_blue_hour":"BLUE HOUR","lab_nocturne_t":"NOCTURNE",
          "lab_prism_64":"PRISM","lab_quartz_25":"QUARTZ"}[key]
    face=coal if paper else ivory
    f.type(name,12,82,210 if paper or len(name)<7 else 248,48 if len(name)<8 else 40,
           "roman" if paper else "bold",face,track=-36)
    if paper:
        label={"lab_carbon_print":"PRINT","lab_print_2302":"PRINT 2302","lab_umber_fibre":"FIBRE","lab_lumen_40":"40"}[key]
        f.type(label,15,137,107 if len(label)<6 else 144,24,"reg",face)
        f.rect(0,171,W,45,a);f.folio("PAPER STUDY" if key=="lab_print_2302" else "EXPERIMENTAL PAPER",15,185,168,ivory,h=10)
    else:
        if s: f.type(s,15,135,62 if len(s)>1 else 29,31,"roman",ivory)
        # Blue Hour has no ISO/number in its name; show its truthful process
        # designation rather than adding a variant number.
        if not s:
            f.folio("NEGATIVE",15,148,73,ivory,h=10)
        f.rect(0,174,W,42,coal);f.folio(r["secondary"].replace(" · ","  /  "),15,187,139,ivory,h=10)
    return f

def draw(row):
    family=row["layout"].split("_")[0]
    face={"fuji":fuji,"ilford":ilford,"kodak":kodak,"lab":lab,"preset":lab}[family](row)
    return face.finish(row)

def contact_sheet(rows,folder,file,width=96,height=54):
    cols=6
    cw=max(140,width+8);ch=height+24
    out=Image.new("RGB",(cols*cw, math.ceil(len(rows)/cols)*ch),"#252622")
    g=ImageDraw.Draw(out)
    for j,row in enumerate(rows):
        x=j%cols*cw;y=j//cols*ch
        with Image.open(folder / (row["id"]+".webp")) as im:
            out.paste(ImageOps.fit(im,(width,height),RS),(x,y))
        g.text((x,y+height+1),row["id"].replace("fujifilm_","F / ").replace("kodak_","K / ").replace("ilford_","I / "),fill="#eee8d9",font=ImageFont.truetype("DejaVuSans.ttf",9))
    out.save(file)
def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--out",type=Path,default=DEST)
    p.add_argument("--proof-dir",type=Path)
    p.add_argument("--only",nargs="+",help="draw just designated stock IDs (for proof sheets)")
    ns=p.parse_args()
    rows=json.loads(SOURCE.read_text())["stocks"]
    if ns.only:
        possible={x["id"] for x in rows}
        if missing:=set(ns.only)-possible:p.error("Unknown IDs: "+", ".join(sorted(missing)))
        rows=[r for r in rows if r["id"] in ns.only]
    ns.out.mkdir(parents=True,exist_ok=True)
    for r in rows:draw(r).save(ns.out / (r["id"]+".webp"),quality=87,method=5)
    if ns.proof_dir:
        ns.proof_dir.mkdir(parents=True,exist_ok=True)
        for name,w,h in [("editor-96x54",96,54),("camera-92x42",92,42),("package-detail",184,104)]:
            contact_sheet(rows,ns.out,ns.proof_dir/(name+".png"),w,h)
if __name__=="__main__":main()
