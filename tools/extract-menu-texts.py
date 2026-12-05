#!/usr/bin/env python3
"""Moves menu texts (title, item name/lore) from a plugin's menus.yml into its messages.yml under menus.<menu path>.
These are the keys MenuTemplate reads (viewer language file, then menus.yml, then messages.yml), so behaviour is the
same and translators only need lang/messages_<code>.yml. Usage: tools/extract-menu-texts.py <Module>/src/main/resources"""
import sys, io
from ruamel.yaml import YAML
from ruamel.yaml.comments import CommentedMap, CommentedSeq

y = YAML()
y.preserve_quotes = True
y.width = 4096
y.indent(mapping=2, sequence=4, offset=2)

def load(p):
    with open(p, encoding="utf-8") as f:
        return y.load(f)

def collect(node, path, out):
    """Pulls name/lore/title out of node (a menu section or a nested item section) into out[path] = {key: value}."""
    if not isinstance(node, CommentedMap):
        return
    moved = {}
    for key in ("title", "name", "lore"):
        if key in node and (isinstance(node[key], str) or isinstance(node[key], CommentedSeq)) \
                and (key != "title" or not path.count(".") ):
            if key == "lore" and not isinstance(node[key], CommentedSeq):
                continue
            moved[key] = node[key]
    for k, v in moved.items():
        out.setdefault(path, {})[k] = v
        del node[k]
    for k in list(node.keys()):
        if k in ("layout",):
            continue
        child = node[k]
        if isinstance(child, CommentedMap):
            collect(child, path + "." + str(k), out)

def main(res):
    menus = load(f"{res}/menus.yml")
    msgs_path = f"{res}/messages.yml"
    msgs = load(msgs_path)
    out = {}
    for name in list(menus.keys()):
        node = menus[name]
        if isinstance(node, CommentedMap) and "layout" in node:
            collect(node, str(name), out)
    if not out:
        print("nothing to move in", res)
        return
    section = msgs.get("menus")
    if section is None:
        section = CommentedMap()
        msgs["menus"] = section
        msgs.yaml_set_comment_before_after_key("menus", before="\nMenu texts (title, item names and lore). Translate them in lang/messages_<code>.yml.")
    for path, texts in out.items():
        parts = path.split(".")
        cur = section
        for p in parts:
            nxt = cur.get(p)
            if not isinstance(nxt, CommentedMap):
                nxt = CommentedMap()
                cur[p] = nxt
            cur = nxt
        for k, v in texts.items():
            if k not in cur:
                cur[k] = v
    for p, d in ((msgs_path, msgs), (f"{res}/menus.yml", menus)):
        with open(p, "w", encoding="utf-8") as f:
            y.dump(d, f)
    print(res, "moved", sum(len(t) for t in out.values()), "texts")

main(sys.argv[1].rstrip("/"))
