"""Build a dedicated-server companion from a reobfuscated WorldMotion release.

python tools/optical_server.py build/libs/worldmotion.jar output.jar --classpath "<Forge compile classpath>"
Use a Java 17+ JDK. The input JAR must already include OpticalTerrain.
"""
import argparse
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory
from zipfile import ZipFile, ZipInfo, ZIP_DEFLATED

root = "top/tv90/worldmotion/"
classes = ("OpticalTerrain", "OpticalTerrain$Entry", "TerrainSource", "TerrainSource$SceneKey",
           "TerrainSource$Atmosphere", "TerrainRay", "TerrainRay$Index", "TerrainRay$Missing")
# The ordinary entry's NestMembers table also names render-only subscribers.
entry = """package top.tv90.worldmotion;
@net.minecraftforge.fml.common.Mod(WorldMotion.ID)
public final class WorldMotion {
    static final String ID="worldmotion";
    static final org.slf4j.Logger LOG=com.mojang.logging.LogUtils.getLogger();
    static java.nio.file.Path folder(){return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve(ID);}
}
"""
p = argparse.ArgumentParser(description=__doc__)
p.add_argument("release", type=Path)
p.add_argument("output", type=Path)
p.add_argument("--classpath", required=True)
p.add_argument("--javac", default="javac")
args = p.parse_args()
if args.output.resolve() == args.release.resolve():
    p.error("Choose a separate output JAR")
with ZipFile(args.release) as source:
    selected = {root + c + ".class": source.read(root + c + ".class") for c in classes}
    pack = source.read("pack.mcmeta")
    metadata = source.read("META-INF/mods.toml").decode().split("[[dependencies.worldmotion]]")[0]
    metadata = metadata.split("description=")[0].rstrip() + '\ndescription="Server optical terrain queries for missing chunks."\n'
    metadata += """
[[dependencies.worldmotion]]
modId="minecraft"
mandatory=true
versionRange="[1.20.1,1.20.2)"
side="SERVER"
ordering="NONE"
"""
with TemporaryDirectory() as d:
    java = Path(d) / "WorldMotion.java"
    java.write_text(entry, encoding="utf-8")
    subprocess.run([args.javac, "-proc:none", "--release", "17", "-encoding", "UTF-8",
                    "-classpath", args.classpath, "-d", d, java], check=True)
    selected[root + "WorldMotion.class"] = (Path(d) / root / "WorldMotion.class").read_bytes()
for k, data in selected.items():
    if any(x in data for x in (b"net/minecraft/client/", b"net/minecraftforge/client/",
                               b"com/mojang/blaze3d/", b"org/lwjgl/", b"org/spongepowered/asm/")):
        raise ValueError(f"Client or mixin dependency in {k}")
with ZipFile(args.output, "w") as jar:
    jar.writestr(ZipInfo("META-INF/MANIFEST.MF"), b"Manifest-Version: 1.0\r\n\r\n")
    jar.writestr(ZipInfo("META-INF/mods.toml"), metadata)
    jar.writestr(ZipInfo("pack.mcmeta"), pack)
    for name, data in selected.items():
        jar.writestr(ZipInfo(name), data, compress_type=ZIP_DEFLATED)
