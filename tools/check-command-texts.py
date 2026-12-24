#!/usr/bin/env python3
"""Every visible sub-command needs a usage line and a description in its module's messages.yml.

Without them /<command> help prints a bare name with no explanation and tab completion cannot read the
argument list. Sub-commands marked .hidden() and the built-in help are exempt.
"""
import glob
import os
import re
import sys

import yaml

root = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
create_re = re.compile(r'\.create\([^;]*?,\s*"(\w+)",\s*"(\w+)"')
sub_re = re.compile(r'SubCommand\.of\("([\w-]+)"\)(.*?)(?=SubCommand\.of\(|\Z)', re.S)

problems = []
checked = 0
for module in sorted(glob.glob(os.path.join(root, "Nexus*"))):
    name = os.path.basename(module)
    texts = {}
    messages = os.path.join(module, "src/main/resources/messages.yml")
    if os.path.exists(messages):
        with open(messages, encoding="utf-8") as fh:
            texts = (yaml.safe_load(fh) or {}).get("commands") or {}
    for source in glob.glob(os.path.join(module, "src/main/java/**/*.java"), recursive=True):
        with open(source, encoding="utf-8") as fh:
            code = fh.read()
        for chunk in re.split(r'(?=\.create\([^;]*?"\w+",\s*"\w+")', code):
            head = create_re.match(chunk)
            if not head:
                continue
            section = texts.get(head.group(1)) or {}
            for sub in sub_re.finditer(chunk):
                if sub.group(1) == "help" or ".hidden()" in sub.group(2):
                    continue
                checked += 1
                entry = section.get(sub.group(1))
                for field in ("usage", "description"):
                    if not isinstance(entry, dict) or not entry.get(field):
                        problems.append(f"{name}: commands.{head.group(1)}.{sub.group(1)}.{field} is missing")

for line in problems:
    print(f"::error::{line}")
print(f"{checked} sub-commands checked, {len(problems)} text(s) missing")
sys.exit(1 if problems else 0)
