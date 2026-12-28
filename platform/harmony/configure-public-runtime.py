#!/usr/bin/env python3
"""Generate only the explicitly documented public OpenHarmony profile variants.
The source of truth is the Huawei phone/tablet project. A wrapper restores the
three canonical files after the isolated engineering build.
"""
import json, pathlib, sys
ROOT=pathlib.Path(__file__).resolve().parent
FILES=("build-profile.json5","entry/build-profile.json5","entry/src/main/module.json5")
def public_config(root:pathlib.Path):
    app,module,manifest=(json.loads((root/p).read_text()) for p in FILES)
    products=app["app"]["products"]; targets=module["targets"]
    assert len(products)==1 and len(targets)==1
    product, target=products[0],targets[0]
    assert product["runtimeOS"]=="HarmonyOS" and target["runtimeOS"]=="HarmonyOS"
    assert product["compatibleSdkVersion"]=="26.0.0" and product["targetSdkVersion"]=="26.0.0"
    assert manifest["module"]["deviceTypes"]==["phone","tablet"]
    assert not app["app"]["signingConfigs"]
    product["runtimeOS"]="OpenHarmony"; product["compileSdkVersion"]="26.0.0"
    target["runtimeOS"]="OpenHarmony"
    # Official public OH uses default for a general phone-like device; keep
    # the explicit tablet enum also documented in public OpenHarmony.
    manifest["module"]["deviceTypes"]=["default","tablet"]
    return [app,module,manifest]
if __name__=="__main__":
    vals=public_config(ROOT)
    for rel,value in zip(FILES,vals):
        (ROOT/rel).write_text(json.dumps(value,ensure_ascii=False,indent=2)+"\n")
    print("Public OpenHarmony API26 runtime, default/tablet. No signing.")
