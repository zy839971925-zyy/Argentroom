#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Visual review of actual untouched Silverphase labels beside related new stock.
Outputs are editorial proofs; never substitute a mocked sheet for device testing.
"""
from argparse import ArgumentParser
from pathlib import Path
from PIL import Image,ImageDraw,ImageFont,ImageOps
ROOT=Path(__file__).resolve().parents[2]
OLD=ROOT/"app/src/main/assets/silverphase/covers"
NEW=ROOT/"app/src/main/assets/silverphase/package-studies"
PAIRS=(("kodak_vision3_250d","kodak_vision2_250d","VISION3 250D","VISION2 250D"),
       ("kodak_kodachrome_64","kodak_kodachrome_25","Kodachrome 64","Kodachrome 25"),
       ("fujifilm_provia_100f","fujifilm_provia_400f","Provia 100F","Provia 400F"),
       ("ilford_hp5_plus_400","ilford_fp4_plus_125","HP5 Plus","FP4 Plus"),
       ("fujifilm_c200","fujifilm_200","C200","200"),
       ("kodak_ektachrome_100","kodak_ektachrome_e100g","Ektachrome E100","Ektachrome E100G"))
RES=Image.Resampling.LANCZOS
def ui_chip(path,dims):
    with Image.open(path) as a:
        return ImageOps.fit(a.resize((96,54),Image.Resampling.BOX),dims,RES)
def sheet(out,new=NEW):
    bg="#181a19";fg="#f6f4ea";dim="#a9aca3";label="#eac48a"
    title=ImageFont.truetype("DejaVuSans-Bold.ttf",24)
    subtitle=ImageFont.truetype("DejaVuSans.ttf",15)
    text=ImageFont.truetype("DejaVuSans-Bold.ttf",13)
    small=ImageFont.truetype("DejaVuSans.ttf",11)
    # Fixed-width mobile proof; both columns at each size use the same pass.
    can=Image.new("RGB",(644,134+len(PAIRS)*123+24),bg)
    d=ImageDraw.Draw(can)
    d.text((18,14),"01 / FILM LABEL FACES",font=title,fill=fg)
    d.text((18,48),"Paired by film family, not identical product or year.",font=subtitle,fill=dim)
    xs=(18,201)
    d.text((18,94),"ORIGINAL 34",font=text,fill=label)
    d.text((201,94),"NEW FACE",font=text,fill=label)
    d.text((410,75),"TOP  /  92 × 42 CAMERA",font=small,fill=dim)
    d.text((410,89),"BASE  /  96 × 54 EDITOR",font=small,fill=dim)
    d.text((410,104),"OLD",font=small,fill=label); d.text((514,104),"NEW",font=small,fill=label)
    for j,(old,stock,left,right) in enumerate(PAIRS):
        y=128+j*123;d.line((18,y-7,626,y-7),fill="#3e403b")
        paths=[OLD/(old+".webp"),new/(stock+".webp")]
        for i,(p,name) in enumerate(zip(paths,[left,right])):
            with Image.open(p) as a:can.paste(a.resize((174,98),RES),(xs[i],y))
            d.text((xs[i],y+101),name,fill=fg,font=small)
            can.paste(ui_chip(p,(92,42)),(410+104*i,y+8))
            can.paste(ui_chip(p,(96,54)),(410+104*i,y+60))
    can.save(out)
if __name__=="__main__":
    p=ArgumentParser(description=__doc__);p.add_argument("output",type=Path)
    p.add_argument("--new-dir",type=Path,default=NEW)
    args=p.parse_args();sheet(args.output,args.new_dir)
