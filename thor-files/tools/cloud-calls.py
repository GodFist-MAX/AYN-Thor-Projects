#!/usr/bin/env python3
"""Compares test/files/cloud/calls.txt with what the four cloud services say about their own calls.

The stand-ins in the tests only take the calls in that list, so a name that a service doesn't know would go unnoticed
there. Run this after a change of the list: tools/cloud-calls.py FOLDER. It loads what isn't in the folder yet, about
55 MB, and needs PyYAML.
"""
import html
import json
import os
import re
import sys
import urllib.request

import yaml

LIST = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "test", "files", "cloud", "calls.txt")
GOOGLE = "https://www.googleapis.com/discovery/v1/apis/drive/v3/rest"
DROPBOX = "https://docs.dropboxapi.com/openapi/dropbox-api.json"
GRAPH = "https://raw.githubusercontent.com/microsoftgraph/msgraph-metadata/master/openapi/v1.0/openapi.yaml"
PCLOUD = "https://docs.pcloud.com/methods/"
PCLOUD_ITEM = "https://docs.pcloud.com/structures/metadata.html"
# Pages for people, where a name only has to appear.
PAGES = {
    "https://accounts.google.com/o/oauth2/v2/auth": ["https://developers.google.com/identity/protocols/oauth2/native-app",
                                                     "https://developers.google.com/identity/protocols/oauth2/web-server"],
    "https://oauth2.googleapis.com/token": ["https://developers.google.com/identity/protocols/oauth2/native-app",
                                            "https://www.rfc-editor.org/rfc/rfc6749.txt"],
    "https://oauth2.googleapis.com/revoke": ["https://developers.google.com/identity/protocols/oauth2/native-app"],
    "https://www.dropbox.com/oauth2/authorize": ["https://docs.dropboxapi.com/dropbox-api/docs/get-started/authorization.md"],
    "https://api.dropboxapi.com/oauth2/token": ["https://docs.dropboxapi.com/dropbox-api/docs/get-started/authorization.md",
                                                "https://www.rfc-editor.org/rfc/rfc6749.txt"],
    "https://login.microsoftonline.com/common/oauth2/v2.0/authorize": [
        "https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow"],
    "https://login.microsoftonline.com/common/oauth2/v2.0/token": [
        "https://learn.microsoft.com/en-us/entra/identity-platform/v2-oauth2-auth-code-flow"],
    "https://my.pcloud.com/oauth2/authorize": [PCLOUD + "oauth_2.0/authorize.html"],
}
# Names that a service only explains in its guides, or that only its own app shows.
EXPLAINED = {"@microsoft.graph.conflictBehavior": "https://learn.microsoft.com/en-us/graph/api/driveitem-createuploadsession",
             "$skiptoken": "https://learn.microsoft.com/en-us/graph/api/driveitem-list-children",
             "encrypted": "https://raw.githubusercontent.com/pcloudcom/console-client/master/pCloudCC/lib/pclsync/pdiff.c"}

folder = sys.argv[1] if len(sys.argv) == 2 else sys.exit(__doc__)
faults = []


def load(url):
    path = os.path.join(folder, re.sub(r"[^A-Za-z0-9.]+", "_", url.split("//")[1]))
    if not os.path.exists(path):
        os.makedirs(folder, exist_ok=True)
        q = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0 thor-files"})
        with urllib.request.urlopen(q, timeout=300) as r, open(path, "wb") as f:
            f.write(r.read())
    with open(path, encoding="utf-8") as f:
        return f.read()


def calls():
    all = []
    for line in open(LIST, encoding="utf-8"):
        line = line.rstrip()
        if not line or line.startswith("#"):
            continue
        if line.startswith("  "):
            all[-1][line[2]] = line[4:].split(" ")
        else:
            method, url = line.split(" ")
            all.append({"method": method, "url": url, "?": [], ":": [], "<": []})
    return all


class Schema:
    """Finds a name such as "item.fileSystemInfo" in the schemas of a description."""

    def __init__(self, schemas, hidden=""):
        self.schemas, self.hidden = schemas, hidden

    def parts(self, s):
        """The schema itself and all others that it consists of."""
        seen, todo = [], [s]
        while todo:
            s = todo.pop()
            ref = s.get("$ref")
            if ref:
                todo.append(self.schemas(ref.split("/")[-1]))
                continue
            seen.append(s)
            for k in ("allOf", "oneOf", "anyOf"):
                todo += s.get(k, [])
            if "items" in s:
                todo.append(s["items"])
        return seen

    def has(self, s, name):
        # ".tag" starts with a dot, so it isn't a step.
        steps = [x.replace("\0", ".tag") for x in re.sub(r"(^|\.)\.tag", "\\1\0", name).split(".")]
        if name.startswith("@microsoft.graph.") or ".@microsoft.graph." in name:
            return "@microsoft.graph.conflictBehavior" in name
        here = [s]
        for step in steps:
            found = [p["properties"][step] for h in here for p in self.parts(h) if step in p.get("properties", {})]
            if self.hidden and any(self.hidden in f.get("description", "") for f in found):
                return False
            if not found:
                return False
            here = found
        return True


def report(call, what, missing):
    if missing:
        faults.append("%s %s: %s doesn't have %s" % (call["method"], call["url"], what, " ".join(missing)))


def google(call, d=[]):
    if not d:
        d.append(json.loads(load(GOOGLE)))
    methods = {}

    def walk(r):
        for m in r.get("methods", {}).values():
            methods[m["httpMethod"] + " /drive/v3/" + re.sub(r"\{.*?\}", "{}", m["path"])] = m
            for p in m.get("mediaUpload", {}).get("protocols", {}).values():
                methods[m["httpMethod"] + " " + re.sub(r"\{.*?\}", "{}", p["path"])] = m
        for s in r.get("resources", {}).values():
            walk(s)

    walk(d[0])
    m = methods.get(call["method"] + " " + call["url"].replace("https://www.googleapis.com", ""))
    if not m:
        return faults.append("Google doesn't have %(method)s %(url)s" % call)
    known = set(m.get("parameters", {})) | set(d[0]["parameters"])
    report(call, "the address", [n for n in call["?"] if n not in known])
    send, take = Schema(d[0]["schemas"].get, "Output only"), Schema(d[0]["schemas"].get)
    report(call, "the body", [n for n in call[":"] if not send.has(m.get("request", {}), n)])
    report(call, "the answer", [n for n in call["<"] if not take.has(m.get("response", {}), n)])


def dropbox(call, d=[]):
    if not d:
        d.append(json.loads(load(DROPBOX)))
    m = d[0]["paths"].get(re.sub(r"https://[a-z.]+", "", call["url"]), {}).get("post")
    if not m:
        return faults.append("Dropbox doesn't have %(url)s" % call)
    server = (m.get("servers") or d[0]["servers"])[0]["url"]
    if not call["url"].startswith(server) and not d[0]["paths"][re.sub(r"https://[a-z.]+", "", call["url"])].get("servers"):
        faults.append("%s is at %s" % (call["url"], server))
    schema = Schema(d[0]["components"]["schemas"].get)
    takes = [p["schema"] for p in m["parameters"] if p["name"] == "Dropbox-API-Arg"]
    takes += [c["schema"] for c in m.get("requestBody", {}).get("content", {}).values()]
    gives = [c["schema"] for c in m["responses"]["200"].get("content", {}).values()]
    report(call, "the argument", [n for n in call[":"] if not any(schema.has(s, n) for s in takes)])
    report(call, "the answer", [n for n in call["<"] if not n.endswith(".tag") and not any(schema.has(s, n) for s in gives)])


def graph(call, d={}):
    """Its description is too big for a YAML reader, so only the parts that matter are read."""
    if not d:
        text = load(GRAPH)
        at = text.index("\ncomponents:")
        d["paths"], d["rest"], d["known"] = text[:at], text[at:], {}

    def block(text, indent, name):
        m = re.search(r"^ {%d}'?%s'?:\n((?: {%d,}.*\n|\n)*)" % (indent, re.escape(name), indent + 1), text, re.M)
        return yaml.safe_load(m.group(0))[name] if m else None

    def schema(name):
        if name not in d["known"]:
            d["known"][name] = block(d["rest"], 4, name) or {}
        return d["known"][name]

    path = call["url"].replace("https://graph.microsoft.com/v1.0", "").replace("/drives/{}", "/drives/{drive-id}").replace("{item}", "{driveItem-id}")
    if path.startswith("/me/drive/"):
        path = "/drives/{drive-id}/" + path[10:]
    m = (block(d["paths"], 2, path) or {}).get(call["method"].lower())
    if not m:
        return faults.append("Graph doesn't have %s %s" % (call["method"], path))
    names = ["$" + p["$ref"].split("/")[-1] if "$ref" in p else p["name"] for p in m.get("parameters", [])]
    report(call, "the address", [n for n in call["?"] if n not in names and n not in EXPLAINED])
    s = Schema(schema)
    takes = [c["schema"] for c in m.get("requestBody", {}).get("content", {}).values()]
    gives = [c["schema"] for r in m["responses"].values() for c in r.get("content", {}).values() if "schema" in c]
    # A list's answer has the same name as its schema.
    gives += [r for r in m["responses"].values() if "$ref" in r]
    report(call, "the body", [n for n in call[":"] if not any(s.has(t, n) for t in takes)])
    report(call, "the answer", [n for n in call["<"] if not n.startswith("@odata.") and not any(s.has(g, n) for g in gives)])


def words(url):
    return set(re.findall(r"[A-Za-z_][A-Za-z0-9_]*", html.unescape(re.sub(r"<[^>]+>", " ", load(url)))))


def pcloud(call):
    name = call["url"].split("/")[-1]
    groups = {"userinfo": "general", "logout": "auth", "trash_restore": "trash", "getfilelink": "streaming", "oauth2_token": "oauth_2.0"}
    group = groups.get(name, "file" if "file" in name or name == "stat" else "folder")
    page, item = PCLOUD + group + "/" + name + ".html", words(PCLOUD_ITEM)
    here = words(page) | {"timeformat", "result"}
    report(call, "the page", [n for n in call["?"] + call[":"] if n not in here])
    report(call, "the answer", [n for n in call["<"] if not set(n.split(".")) <= here | item | {"metadata", "error"} | set(EXPLAINED)])


count = 0
for call in calls():
    count += 1
    url = call["url"]
    if url in PAGES:
        known = set().union(*[words(p) for p in PAGES[url]])
        report(call, "the page", [n for n in call["?"] + call[":"] + call["<"] if n not in known])
    elif "googleapis" in url:
        google(call)
    elif "dropboxapi" in url:
        dropbox(call)
    elif "graph.microsoft" in url:
        graph(call)
    else:
        pcloud(call)
for name, url in EXPLAINED.items():
    if name.split(".")[-1].lstrip("$").lower() not in load(url).lower():
        faults.append("%s isn't on %s any more" % (name, url))
print("\n".join(faults) if faults else "%d calls, all as the services describe them" % count)
sys.exit(1 if faults else 0)
