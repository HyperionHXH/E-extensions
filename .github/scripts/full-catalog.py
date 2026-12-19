#!/usr/bin/env python3
"""Plan Keiyoushi builds and assemble the independently signed Hyperion index."""

import argparse
import hashlib
import json
import re
import subprocess
from pathlib import Path

CERT = "d70301d33161d183345fa7cd4d651cd0ff892ea9be280e7a4df4f3c532d02c54"
REPO = "HyperionHXH/E-extensions"
RAW = f"https://raw.githubusercontent.com/{REPO}/hyperion-full"
TRIOMI = {"indexUrl": "https://raw.githubusercontent.com/HyperionHXH/Mihon-Extensions/main/repo/triomi/index.json",
          "name": "Hyperion Triomi Sources"}
WARNINGS = ("CONTENT_WARNING_UNSPECIFIED", "CONTENT_WARNING_SAFE", "CONTENT_WARNING_MIXED", "CONTENT_WARNING_NSFW")


def read(path):
    return json.loads(path.read_text(encoding="utf-8"))


def write(path, value):
    path.write_text(json.dumps(value, ensure_ascii=False, separators=(",", ":")) + "\n", encoding="utf-8")


def packages(index):
    return index["extensionList"]["extensions"]


def plan(source, maintained, output):
    # The applicationId override is part of upstream's Gradle DSL. Do not build
    # an upstream duplicate of one of our independently maintained packages.
    own = {entry["packageName"] for entry in packages(read(maintained / "index.json"))}
    modules = []
    for path in sorted(source.glob("src/*/*/build.gradle.kts"), key=lambda path: path.as_posix()):
        lang, module = path.relative_to(source).parts[1:3]
        if not all(re.fullmatch(r"[a-zA-Z0-9_]+", part) for part in (lang, module)):
            raise ValueError(f"Invalid module path: {path}")
        match = re.search(r'''\bpkgName\s*=\s*["']([^"']+)["']''', path.read_text(encoding="utf-8"))
        suffix = match[1] if match else f"{lang}.{module}"
        if f"eu.kanade.tachiyomi.extension.{suffix}" not in own:
            modules.append(f"{lang}/{module}")
    if not modules:
        raise ValueError("Upstream checkout contains no buildable extensions")
    shards = [{"id": i // 64 + 1, "modules": modules[i:i + 64]} for i in range(0, len(modules), 64)]
    write(output, shards)
    print(f"Planned {len(modules)} upstream modules in {len(shards)} jobs")


def command(*args):
    return subprocess.check_output(args, text=True, stderr=subprocess.STDOUT)


def certificate(output):
    digests = re.findall(
        r"^([^\r\n]+) certificate SHA-256 digest:[ \t]*([0-9a-fA-F:]+)[ \t]*$",
        output,
        re.MULTILINE,
    )
    signers = [(label, value.replace(":", "").lower()) for label, value in digests
               if not label.startswith("Source Stamp Signer")]
    if {value for _, value in signers} != {CERT}:
        raise ValueError(f"Artifact does not have the Hyperion certificate; verifier reported {signers}")


def sign(source, artifacts, output, modules, tag, revision, apksigner, aapt, keystore):
    output.mkdir(parents=True)
    entries = []
    for module in modules:
        build = artifacts / module
        info = read(build / "keiyoushi-source-info.json")
        apk, = (build / "outputs/apk/release").glob("*.apk")
        jar = build / "intermediates/extension_jar/release/unsigned.jar"
        signed_apk = output / apk.name
        signed_jar = signed_apk.with_suffix(".jar")
        if signed_apk.exists():
            raise ValueError(f"Duplicate build artifact: {apk.name}")
        signing = (apksigner, "sign", "--ks", str(keystore), "--ks-key-alias", "eextensions",
                   "--ks-pass", "env:SIGNING_PASSWORD", "--key-pass", "env:SIGNING_PASSWORD")
        # Match the maintained APKs: v2 covers every supported device (API 26+).
        command(*signing, "--v1-signing-enabled", "false", "--v2-signing-enabled", "true",
                "--v3-signing-enabled", "false", "--v4-signing-enabled", "false",
                "--out", str(signed_apk), str(apk))
        command(*signing, "--min-sdk-version", "26", "--v1-signing-enabled", "true",
                "--v2-signing-enabled", "false", "--v3-signing-enabled", "false",
                "--v4-signing-enabled", "false", "--out", str(signed_jar), str(jar))
        certificate(command(apksigner, "verify", "--print-certs", str(signed_apk)))
        certificate(command(apksigner, "verify", "--min-sdk-version", "26", "--max-sdk-version", "26",
                            "--print-certs", str(signed_jar)))
        package = re.search(r"package: name='([^']+)' versionCode='([^']+)' versionName='([^']+)'",
                            command(aapt, "dump", "badging", str(signed_apk)))
        if not package or package.groups() != (info["packageName"], str(info["versionCode"]), info["versionName"]):
            raise ValueError(f"APK identity mismatch: {module}")
        icons = [f"src/{module}/res/mipmap-xxxhdpi/ic_launcher.png"]
        if info.get("theme"):
            icons.append(f"lib-multisrc/{info['theme']}/res/mipmap-xxxhdpi/ic_launcher.png")
        icons.append("core/src/main/res/mipmap-xxxhdpi/ic_launcher.png")
        icon = next(path for path in icons if (source / path).is_file())
        release = f"https://github.com/{REPO}/releases/download/{tag}"
        entries.append({
            "name": info["name"], "packageName": info["packageName"],
            "resources": {"apkUrl": f"{release}/{signed_apk.name}", "jarUrl": f"{release}/{signed_jar.name}",
                          "iconUrl": f"https://raw.githubusercontent.com/keiyoushi/extensions-source/{revision}/{icon}"},
            "extensionLib": info["extensionLib"], "versionCode": str(info["versionCode"]),
            "versionName": info["versionName"], "contentWarning": WARNINGS[info["contentWarning"]],
            "sources": [{"id": str(s["id"]), "name": s["name"], "language": s["lang"], "homeUrl": s.get("baseUrl", ""),
                         **({"mirrorUrls": s["mirrorUrls"]} if s.get("mirrorUrls") else {})} for s in info["sources"]],
        })
    checksums = {path.name: sha256(path) for path in output.iterdir()}
    write(output / "shard.json", {"tag": tag, "modules": modules, "extensions": entries, "checksums": checksums})


def sha256(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verify_shard(directory):
    manifest = read(directory / "shard.json")
    artifacts = {path.name: path for path in directory.iterdir() if path.suffix in (".apk", ".jar")}
    referenced = set()
    base = f"https://github.com/{REPO}/releases/download/{manifest['tag']}/"
    for extension in manifest["extensions"]:
        for key, suffix in (("apkUrl", ".apk"), ("jarUrl", ".jar")):
            url = extension["resources"][key]
            name = url.removeprefix(base)
            if not url.startswith(base) or name not in artifacts or not name.endswith(suffix) or name in referenced:
                raise ValueError(f"Unexpected shard asset: {url}")
            referenced.add(name)
    if referenced != artifacts.keys() or referenced != manifest["checksums"].keys():
        raise ValueError(f"Extra or missing shard assets: {directory}")
    for name, path in artifacts.items():
        if sha256(path) != manifest["checksums"][name]:
            raise ValueError(f"Shard checksum mismatch: {name}")
    return manifest


def assemble(shards, plan_path, maintained, output, revision, maintained_revision):
    planned = {tuple(row["modules"]) for row in read(plan_path)}
    own = read(maintained / "index.json")
    if own["signingKey"] != CERT:
        raise ValueError("Maintained index certificate differs")
    seen = set()
    third_party = []
    for shard in sorted(shards.glob("*/shard.json")):
        manifest = verify_shard(shard.parent)
        modules = tuple(manifest["modules"])
        if modules not in planned or modules in seen or len(modules) != len(manifest["extensions"]):
            raise ValueError(f"Unexpected or incomplete shard: {shard}")
        seen.add(modules)
        third_party.extend(manifest["extensions"])
    if seen != planned:
        raise ValueError("Cannot publish an incomplete upstream build")
    extensions = sorted(packages(own) + third_party, key=lambda entry: entry["packageName"])
    if len({e["packageName"] for e in extensions}) != len(extensions):
        raise ValueError("Duplicate package in unified index")
    output.mkdir(parents=True, exist_ok=True)
    write(output / "index.json", {"name": "Hyperion Extensions", "badgeLabel": "HYP",
                                   "signingKey": CERT, "contact": {"website": f"https://github.com/{REPO}", "discord": None},
                                   "extensionListUrl": f"{RAW}/extensions.json", "triomi": TRIOMI})
    write(output / "extensions.json", {"extensions": extensions})
    write(output / "build-info.json", {"upstream": revision, "maintained": maintained_revision,
                                       "upstreamCount": len(third_party), "maintainedCount": len(packages(own))})


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="action", required=True)
    for action, paths, values in (
        ("plan", ("source", "maintained", "output"), ()),
        ("sign", ("source", "artifacts", "output", "keystore"), ("modules", "tag", "revision", "apksigner", "aapt")),
        ("assemble", ("shards", "plan_path", "maintained", "output"), ("revision", "maintained_revision")),
        ("verify", ("directory",), ()),
    ):
        sub = commands.add_parser(action)
        for name in paths:
            sub.add_argument(name, type=Path)
        for name in values:
            sub.add_argument(name)
    args = vars(parser.parse_args())
    action = args.pop("action")
    if action == "sign":
        args["modules"] = json.loads(args["modules"])
    {"plan": plan, "sign": sign, "verify": verify_shard, "assemble": assemble}[action](**args)


if __name__ == "__main__":
    main()
