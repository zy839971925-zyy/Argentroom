#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-only
"""Validate release JNI / instrumentation boundaries with one pass over dexdump.

The wrapper records its named requirements in the same TSV shape as jni_inventory.py.
Keep all superclass edges for Kotlin facades, but index members only for queried
classes. A member's *own* section, enclosing class, name and type must agree.
"""
from __future__ import annotations

import re
import sys
from dataclasses import dataclass, field
from pathlib import Path
from typing import Iterable, NamedTuple


class Requirement(NamedTuple):
    owner: str
    kind: str
    name: str = ""
    signature: str = ""

    def describe(self) -> str:
        label = {"ancestor": "superclass ancestor", "interface": "direct interface"}
        return " ".join(filter(None, (self.owner, label.get(self.kind, self.kind),
                                      self.name, self.signature)))


DESCRIPTOR = re.compile(r"L[^;\s]+;")
CLASS = re.compile(r"Class descriptor\s*:\s*'(.+)'")
PARENT = re.compile(r"Superclass\s*:\s*'(.+)'")
INTERFACE = re.compile(r"#\d+\s*:\s*'(.+)'")
MEMBER = re.compile(r"#\d+\s*:\s*\(in (.+)\)")
NAME = re.compile(r"name\s*:\s*'(.+)'")
TYPE = re.compile(r"type\s*:\s*'(.+)'")
VALUE_TYPE = r"\[*(?:[BCDFIJSZ]|L[^;]+;)"
FIELD_SIG = re.compile(VALUE_TYPE)
METHOD_SIG = re.compile(rf"\((?:{VALUE_TYPE})*\)(?:V|{VALUE_TYPE})")
SECTIONS = {"Static fields": "field", "Instance fields": "field",
            "Direct methods": "method", "Virtual methods": "method"}


def valid_signature(kind: str, signature: str) -> bool:
    matcher = METHOD_SIG if kind == "method" else FIELD_SIG
    return matcher.fullmatch(signature) is not None


def requirements(path: Path, *, native: bool = False) -> list[Requirement]:
    result = []
    for number, line in enumerate(path.read_text(encoding="utf-8").splitlines(), 1):
        cols = line.split("\t")
        if 2 <= len(cols) <= 4 and DESCRIPTOR.fullmatch(cols[0]):
            r = Requirement(*cols)
            if ((r.kind == "class" and len(cols) == 2)
                    or (r.kind in ("field", "method") and len(cols) == 4 and r.name
                        and (valid_signature(r.kind, r.signature)
                             or (native and r.kind == "method" and not r.signature)))
                    or (not native and r.kind in ("ancestor", "interface") and len(cols) == 3
                        and DESCRIPTOR.fullmatch(r.name))):
                result.append(r)
                continue
        raise ValueError(f"{path.name}:{number}: invalid boundary requirement")
    if not result:
        raise ValueError(f"{path.name}: empty boundary requirements")
    return result


@dataclass
class DexClass:
    parent: str = ""
    interfaces: set[str] = field(default_factory=set)
    members: set[tuple[str, str, str]] = field(default_factory=set)


def index_dump(lines: Iterable[str], owners: set[str]) -> dict[str, DexClass]:
    """Do not let a type, header or string literal from a neighbour satisfy a check."""
    classes: dict[str, DexClass] = {}
    owner = section = member = name = ""
    finished: set[str] = set()
    for raw in lines:
        line = raw.strip()
        if line.startswith("Class descriptor"):
            match = CLASS.fullmatch(line)
            if not match or member:
                raise ValueError(f"unexpected descriptor or truncated member after {owner}")
            owner = match[1]
            if owner in classes:
                raise ValueError(f"{owner}: duplicate class descriptor")
            cls = classes[owner] = DexClass()
            section = name = ""
        elif owner and line.startswith("Superclass"):
            match = PARENT.fullmatch(line)
            if not match or cls.parent:
                raise ValueError(f"{owner}: invalid superclass record")
            cls.parent = match[1]
        elif owner in owners:
            if line.startswith("source_file_idx"):
                if member or section != "Virtual methods" or owner in finished:
                    raise ValueError(f"{owner}: malformed class ending")
                finished.add(owner)
            elif line.endswith("-") and line[0].isalpha():
                header = line[:-1].strip()
                if header in SECTIONS or header == "Interfaces":
                    if member:
                        raise ValueError(f"{owner}: incomplete member in {section}")
                    section = header
            elif line.startswith("#"):
                if section == "Interfaces":
                    match = INTERFACE.fullmatch(line)
                    if not match:
                        raise ValueError(f"{owner}: malformed interface")
                    if match[1] in cls.interfaces:
                        raise ValueError(f"{owner}: duplicate interface")
                    cls.interfaces.add(match[1])
                elif section in SECTIONS:
                    match = MEMBER.fullmatch(line)
                    if member or not match or match[1] != owner:
                        raise ValueError(f"{owner}: missing or incorrect member owner")
                    member = SECTIONS[section]
            elif line.startswith("name") and (match := NAME.fullmatch(line)):
                if not member or name:
                    raise ValueError(f"{owner}: unexpected member name")
                name = match[1]
            elif line.startswith("type") and (match := TYPE.fullmatch(line)):
                if not member or not name or not valid_signature(member, match[1]):
                    raise ValueError(f"{owner}: type without its matching field or method")
                record = (member, name, match[1])
                if record in cls.members:
                    raise ValueError(f"{owner}: duplicate {member} {name} {match[1]}")
                cls.members.add(record)
                member = name = ""
    if member:
        raise ValueError(f"{owner}: incomplete final member")
    for desc in owners & classes.keys():
        # java.lang.Object alone has no superclass in a valid class definition.
        if desc not in finished or (not classes[desc].parent and desc != "Ljava/lang/Object;"):
            raise ValueError(f"{desc}: missing superclass or truncated dexdump block")
    return classes


def mismatch(r: Requirement, classes: dict[str, DexClass]) -> str:
    cls = classes.get(r.owner)
    if cls is None:
        return "class absent or not parsed"
    if r.kind == "class":
        return ""
    if r.kind == "interface":
        return "" if r.name in cls.interfaces else "direct interface changed"
    if r.kind == "ancestor":
        current = r.owner
        seen = {current}
        for _ in range(32):
            current = classes[current].parent if current in classes else ""
            if not current or current in seen:
                return "missing or cyclic superclass chain"
            if current == r.name:
                return ""
            seen.add(current)
        return "hierarchy exceeded 32 levels"
    if r.signature:
        if (r.kind, r.name, r.signature) in cls.members:
            return ""
    elif any((k, n) == (r.kind, r.name) for k, n, _ in cls.members):
        return ""
    return "missing member or changed kind/type/prototype"


def main(dump: Path, manual: Path, generated: Path) -> int:
    static = requirements(manual)
    native = requirements(generated, native=True)
    checks = static + native
    with dump.open(encoding="utf-8", errors="surrogateescape") as stream:
        classes = index_dump(stream, {r.owner for r in checks})
    failures = 0
    for index, r in enumerate(checks):
        if index == len(static):
            print("checking every member native code resolves by name (jni_inventory.py)")
        issue = mismatch(r, classes)
        if issue:
            print(f"  FAIL {r.describe()}  <-- {issue}")
            failures += 1
        else:
            print(f"  ok   {r.describe()}")
    print(f"  ({len(native)} native-resolved requirements checked)")
    return 1 if failures else 0


if __name__ == "__main__":
    try:
        sys.exit(main(*(Path(arg) for arg in sys.argv[1:])))
    except (OSError, ValueError) as error:
        sys.exit(f"release-dex: invalid input: {error}")
