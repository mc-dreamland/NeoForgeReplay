"""Build against the actual local NeoForge 1.21.11 profile and Replay Mod JAR."""
import argparse
import re
import json
import os
from pathlib import Path
import subprocess
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile

ROOT = Path(__file__).resolve().parent
TARGET = "ReplayDesk-1.6.4-mc1.21.11-neoforge.jar"


def libraries(game):
    root = game / "libraries"
    version = json.loads((game / "versions/1.21.11/1.21.11.json").read_text("utf-8"))
    paths = [root / "net/neoforged/minecraft-client-patched/21.11.45/minecraft-client-patched-21.11.45.jar",
             root / "net/neoforged/neoforge/21.11.45/neoforge-21.11.45-universal.jar"]
    for library in version["libraries"]:
        artifact = library.get("downloads", {}).get("artifact", {})
        if "path" in artifact and (root / artifact["path"]).is_file():
            paths.append(root / artifact["path"])
    return paths


def build():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("game", type=Path)
    parser.add_argument("replay", type=Path)
    parser.add_argument("--javac", default="javac")
    args = parser.parse_args()
    with ZipFile(args.replay) as replay:
        if "com/replaymod/simplepathing/gui/GuiPathing.class" not in replay.namelist():
            parser.error("Expected the built NeoForge Replay Mod jar")
        metadata = replay.read("META-INF/neoforge.mods.toml").decode()
        match = re.search(r'(?m)^\s*version\s*=\s*"([^"]+)"', metadata)
        if not match or not match[1].startswith("1.21.11-neoforge-"):
            parser.error("Expected a Replay Mod build for 1.21.11 NeoForge")
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        classes = work / "classes"
        classes.mkdir()
        deps = libraries(args.game)
        with ZipFile(deps[1]) as loader:
            extras = next(n for n in loader.namelist() if n.startswith("META-INF/jarjar/mixinextras-") and n.endswith(".jar"))
            deps.append(Path(loader.extract(extras, work)))
        cp = os.pathsep.join(p.resolve().as_posix() for p in [args.replay, *deps])
        sources = sorted((ROOT / "src/main/java").rglob("*.java"))
        argfile = work / "javac.args"
        arguments = ["--release", "21", "-encoding", "UTF-8", "-proc:none", "-classpath", cp, "-d",
                     classes.as_posix(), *(p.as_posix() for p in sources)]
        argfile.write_text("\n".join('"' + arg + '"' for arg in arguments), encoding="utf-8")
        subprocess.run([args.javac, "@" + str(argfile)], check=True)
        result = ROOT / TARGET
        extension = work / TARGET
        with ZipFile(extension, "w", ZIP_DEFLATED) as jar:
            jar.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\r\nAutomatic-Module-Name: studio.replaydesk\r\n\r\n")
            for base in (classes, ROOT / "src/main/resources"):
                for file in sorted(base.rglob("*")):
                    if file.is_file():
                        name = file.relative_to(base).as_posix()
                        if name == "META-INF/neoforge.mods.toml":
                            jar.writestr(name, file.read_text("utf8").replace("@replayVersion@", match[1]))
                        else:
                            jar.write(file, name)
            if (ROOT / "LICENSE").exists():
                jar.write(ROOT / "LICENSE", "LICENSE")
        result.write_bytes((work / TARGET).read_bytes())
        print(result)


if __name__ == "__main__":
    build()
