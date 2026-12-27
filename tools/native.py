"""Build the two Android variants of librarycore for Gradle."""
from pathlib import Path
import os
import platform
import shutil
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
sdk = Path(os.environ.get("ANDROID_HOME", "."))
ndk = Path(os.environ.get("ANDROID_NDK_HOME", sdk / "ndk" / "27.3.13750724"))
host = platform.system().lower()
tools = ndk / "toolchains/llvm/prebuilt" / (host + "-x86_64") / "bin"
output = Path(sys.argv[1])
targets = Path(os.environ.get("CARGO_TARGET_DIR", root / "core/target")).resolve()
for abi, triple in [("arm64-v8a", "aarch64-linux-android"), ("x86_64", "x86_64-linux-android")]:
    cc = tools / (triple + "26-clang" + (".cmd" if host == "windows" else ""))
    env = os.environ.copy()
    key = "CARGO_TARGET_" + triple.upper().replace("-", "_")
    env[key + "_LINKER"] = str(cc)
    env[key + "_RUSTFLAGS"] = "-C link-arg=-Wl,-z,max-page-size=16384"
    subprocess.run(["cargo", "build", "--locked", "--release", "--target", triple],
                   cwd=root / "core", env=env, check=True)
    dest = output / abi / "liblibrarycore.so"
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(targets / triple / "release" / dest.name, dest)
