#!/usr/bin/env python3
"""Validate the offline reader catalogue, not historical authenticity of a measured emulsion."""
import json
from pathlib import Path
import re
from urllib.parse import urlsplit

ROOT = Path(__file__).resolve().parents[2]

def load(name):
    def unique(pairs):
        result = {}
        for k, v in pairs:
            if k in result: raise ValueError("Duplicate JSON key: " + k)
            result[k] = v
        return result
    return json.loads((ROOT / name).read_text(), object_pairs_hook=unique)

def main():
    catalog = load("app/src/main/assets/silverphase/stock_catalog.json")["stocks"]
    native = load("engine/spektra-core/src/main/assets/spektra/catalog.json")["stocks"]
    book = load("app/src/main/assets/silverphase/stock_field_notes.json")
    ids = {s["id"] for s in catalog}
    assert len(ids) == len(catalog) and book["schema"] == 1
    assert ids == set(native) == set(book["entries"]), "All and only genuine selectable stock/print IDs"
    entries, sources = book["entries"], book["sources"]
    assert set(sources) == {e["source"] for e in entries.values()}
    for pub in sources.values():
        url = urlsplit(pub["url"])
        assert url.scheme == "https" and url.hostname and "@" not in url.netloc and len(pub["title"]) >= 6
    for lang in ("zh", "en"):
        assert len({e[lang] for e in entries.values()}) == len(entries)
    for key,e in entries.items():
        assert 16 <= len(e['zh']) <= 160 and 42 <= len(e['en']) <= 360
        assert re.search(r'[\u4e00-\u9fff]',e['zh']) and not re.search(r'[\u4e00-\u9fff]',e['en'])
        assert e["basis"] in {"stock","family","process","variant","lab"}
        assert (e["basis"] == "lab") == key.startswith("lab_")
        if "_push" in key: assert e["basis"] == "process"
    assert entries["kodak_ektachrome_e100_2"]["basis"] == "variant"
    assert "filmic_lc" not in entries and "special.lc" not in entries
    print(f"{len(ids)} distinct bilingual records, {len(sources)} named sources, complete published/native catalogue join")
if __name__ == "__main__": main()
