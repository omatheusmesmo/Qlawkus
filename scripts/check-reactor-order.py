#!/usr/bin/env python3
"""Fails when a module that runs the Quarkus build does not order the reactor on a deployment
artifact of this repository that the build resolves, which breaks a parallel build (mvn -T).

Usage: scripts/check-reactor-order.py [repository root]
"""

import pathlib
import sys
import xml.etree.ElementTree as ET

NS = {"m": "http://maven.apache.org/POM/4.0.0"}
GROUP = "dev.omatheusmesmo"


def text(node, path):
    found = node.find(path, NS)
    return found.text.strip() if found is not None and found.text else ""


def read(root):
    modules = {}
    for pom in sorted(root.rglob("pom.xml")):
        if {"target", "src"} & set(pom.relative_to(root).parts):
            continue
        project = ET.parse(pom).getroot()
        dependencies = []
        for dependency in project.findall("m:dependencies/m:dependency", NS):
            group = text(dependency, "m:groupId")
            if group in (GROUP, "${project.groupId}"):
                dependencies.append((text(dependency, "m:artifactId"), text(dependency, "m:scope") or "compile"))
        modules[text(project, "m:artifactId")] = {
            "path": pom.parent.relative_to(root),
            "dependencies": dependencies,
            "builds": text(project, "m:packaging") == "quarkus",
        }
    return modules


def closure(modules, start):
    seen = set()
    pending = [artifact for artifact, _ in modules[start]["dependencies"]]
    while pending:
        artifact = pending.pop()
        if artifact in seen or artifact not in modules:
            continue
        seen.add(artifact)
        pending += [a for a, scope in modules[artifact]["dependencies"] if scope in ("compile", "runtime")]
    return seen


def missing(modules):
    for name, module in modules.items():
        if not module["builds"]:
            continue
        reachable = closure(modules, name)
        for artifact in sorted(reachable):
            deployment = f"{artifact}-deployment"
            if deployment in modules and deployment not in reachable:
                yield module["path"], deployment


def main():
    root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else ".").resolve()
    found = list(missing(read(root)))
    for path, deployment in found:
        print(f"{path}/pom.xml: missing test dependency on {deployment}")
    if found:
        sys.exit(1)
    print("reactor order check passed")


if __name__ == "__main__":
    main()
