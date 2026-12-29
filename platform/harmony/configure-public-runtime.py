#!/usr/bin/env python3
"""Generate only the explicitly documented public OpenHarmony profile variants.
The source of truth is the Huawei phone/tablet project. A wrapper restores the
three canonical files after the isolated engineering build.
"""
import json, pathlib, sys
ROOT=pathlib.Path(__file__).resolve().parent
FILES=("build-profile.json5","entry/build-profile.json5","entry/src/main/module.json5")
def public_config(root:pathlib.Path, probe_min:int=26):
    if probe_min not in (12,26):
        raise ValueError("only the explicit public API12 probe or unchanged API26 profile is supported")
    app,module,manifest=(json.loads((root/p).read_text()) for p in FILES)
    products=app["app"]["products"]; targets=module["targets"]
    assert len(products)==1 and len(targets)==1
    product, target=products[0],targets[0]
    assert product["runtimeOS"]=="HarmonyOS" and target["runtimeOS"]=="HarmonyOS"
    assert product["compatibleSdkVersion"]=="26.0.0" and product["targetSdkVersion"]=="26.0.0"
    assert manifest["module"]["deviceTypes"]==["phone","tablet"]
    assert not app["app"]["signingConfigs"]
    product["runtimeOS"]="OpenHarmony"; product["compileSdkVersion"]="26.0.0"
    if probe_min==12:
        # Before OpenHarmony API26 the compatibility field uses a number,
        # not the HarmonyOS release string e.g. "5.0.0(12)".
        product["compatibleSdkVersion"]=12
    target["runtimeOS"]="OpenHarmony"
    # Official public OH uses default for a general phone-like device; keep
    # the explicit tablet enum also documented in public OpenHarmony.
    manifest["module"]["deviceTypes"]=["default","tablet"]
    return [app,module,manifest]
if __name__=="__main__":
    probe_min=int(sys.argv[1]) if len(sys.argv)==2 else 26
    if len(sys.argv)>2: raise SystemExit("usage: configure-public-runtime.py [12|26]")
    vals=public_config(ROOT,probe_min)
    for rel,value in zip(FILES,vals):
        (ROOT/rel).write_text(json.dumps(value,ensure_ascii=False,indent=2)+"\n")
    print(f"Public OpenHarmony API26 compiler/target, minimum={probe_min}, default/tablet. Engineering probe only. No signing.")
