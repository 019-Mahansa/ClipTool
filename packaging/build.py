#!/usr/bin/env python3
"""Build a portable ClipTool bundle for the current OS.

The bundle ships its own Python and ffmpeg so users do not need to install
anything. Run this on the OS you are building for (Windows or Linux x64).
"""
from __future__ import annotations

import argparse
import hashlib
import platform
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACKAGING = ROOT / "packaging"
CACHE = PACKAGING / ".cache"
DIST = ROOT / "dist"
WORK = ROOT / "build"

PY_TAG = "20261201"
PY_VERSION = "3.12.16"
PY_ASSETS = {
    "windows": f"cpython-{PY_VERSION}+{PY_TAG}-x86_64-pc-windows-msvc-install_only_stripped.tar.gz",
    "linux": f"cpython-{PY_VERSION}+{PY_TAG}-x86_64-unknown-linux-gnu-install_only_stripped.tar.gz",
}
PY_BASE = f"https://github.com/astral-sh/python-build-standalone/releases/download/{PY_TAG}"

# BtbN rotates old autobuild releases, so use the rolling `latest` release
# aliases instead of a pinned autobuild tag that can disappear.
FF_RELEASE = "latest"
FF_ASSETS = {
    "windows": "ffmpeg-n8.1-latest-win64-gpl-8.1.zip",
    "linux": "ffmpeg-n8.1-latest-linux64-gpl-8.1.tar.xz",
}
FF_BASE = f"https://github.com/BtbN/FFmpeg-Builds/releases/download/{FF_RELEASE}"

SOURCE_ITEMS = ["app.py", "core", "static", "LICENSE", "README.md", "README.id.md"]


def target_platform() -> str:
    if sys.platform.startswith("win"):
        return "windows"
    if sys.platform.startswith("linux"):
        return "linux"
    raise SystemExit(f"Platform belum didukung: {sys.platform}. Build di Windows atau Linux x64.")


def check_arch() -> None:
    machine = platform.machine().lower()
    if machine not in {"x86_64", "amd64"}:
        raise SystemExit(f"Arsitektur belum didukung: {machine}. Build x64 dulu.")


def sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def download(url: str, dest: Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists():
        return
    print(f"  unduh {url.rsplit('/', 1)[-1]}")
    request = urllib.request.Request(url, headers={"User-Agent": "cliptool-build"})
    with urllib.request.urlopen(request, timeout=120) as response, dest.open("wb") as out:
        shutil.copyfileobj(response, out)


def verify_asset(asset: Path, sums: Path, name: str) -> None:
    expected = None
    for line in sums.read_text(encoding="utf-8").splitlines():
        parts = line.split()
        if len(parts) < 2:
            continue
        filename = parts[-1].lstrip("*")
        if filename == name:
            expected = parts[0]
            break
    if not expected:
        raise SystemExit(f"Checksum untuk {name} tidak ditemukan di {sums.name}")
    actual = sha256(asset)
    if actual != expected:
        raise SystemExit(f"Checksum salah untuk {name}\n  harap: {expected}\n  dapat: {actual}")
    print(f"  checksum ok: {name}")


def fetch_asset(platform_name: str, kind: str) -> Path:
    if kind == "python":
        name = PY_ASSETS[platform_name]
        base = PY_BASE
        sums_name = "SHA256SUMS"
    else:
        name = FF_ASSETS[platform_name]
        base = FF_BASE
        sums_name = "checksums.sha256"

    asset = CACHE / name
    sums = CACHE / f"{kind}-{sums_name}"
    download(f"{base}/{sums_name}", sums)
    download(f"{base}/{name}", asset)
    verify_asset(asset, sums, name)
    return asset


def extract(archive: Path, dest: Path) -> None:
    dest.mkdir(parents=True, exist_ok=True)
    if archive.suffix == ".zip":
        with zipfile.ZipFile(archive) as bundle:
            bundle.extractall(dest)
    else:
        with tarfile.open(archive, "r:*") as bundle:
            bundle.extractall(dest, filter="data")


def find_one(root: Path, names: set[str]) -> Path:
    for path in root.rglob("*"):
        if path.is_file() and path.name in names:
            return path
    raise SystemExit(f"File {names} tidak ditemukan di {root}")


def install_python(bundle: Path, archive: Path, platform_name: str) -> Path:
    with tempfile.TemporaryDirectory(dir=WORK) as temp:
        extract(archive, Path(temp))
        source = Path(temp) / "python"
        if not source.is_dir():
            raise SystemExit("Struktur Python portable tidak dikenal.")
        shutil.move(str(source), str(bundle / "python"))
    return bundle / "python" / ("python.exe" if platform_name == "windows" else "bin/python3")


def install_ffmpeg(bundle: Path, archive: Path, platform_name: str) -> None:
    with tempfile.TemporaryDirectory(dir=WORK) as temp:
        extract(archive, Path(temp))
        bin_dir = bundle / "bin"
        bin_dir.mkdir()
        names = {"ffmpeg.exe", "ffprobe.exe"} if platform_name == "windows" else {"ffmpeg", "ffprobe"}
        for name in names:
            source = find_one(Path(temp), {name})
            target = bin_dir / name
            shutil.copy2(source, target)
            if platform_name == "linux":
                target.chmod(0o755)


def copy_sources(bundle: Path) -> None:
    for item in SOURCE_ITEMS:
        source = ROOT / item
        target = bundle / item
        if source.is_dir():
            shutil.copytree(source, target, ignore=shutil.ignore_patterns("__pycache__", "*.pyc"))
        else:
            shutil.copy2(source, target)
    shutil.copy2(PACKAGING / "default-config.json", bundle / "config.json")
    shutil.copy2(PACKAGING / "THIRD_PARTY_NOTICES.txt", bundle / "THIRD_PARTY_NOTICES.txt")
    (bundle / "channels.json").write_text("{}\n", encoding="utf-8")


def copy_launcher(bundle: Path, platform_name: str) -> None:
    name = "run.bat" if platform_name == "windows" else "run.sh"
    target = bundle / name
    shutil.copy2(PACKAGING / name, target)
    if platform_name == "linux":
        target.chmod(0o755)


def make_archive(bundle: Path, platform_name: str, out_dir: Path) -> Path:
    out_dir.mkdir(parents=True, exist_ok=True)
    if platform_name == "windows":
        out = out_dir / "ClipTool-windows-x64.zip"
        if out.exists():
            out.unlink()
        shutil.make_archive(str(out.with_suffix("")), "zip", root_dir=bundle.parent, base_dir=bundle.name)
        return out

    out = out_dir / "ClipTool-linux-x64.tar.gz"
    if out.exists():
        out.unlink()
    with tarfile.open(out, "w:gz") as archive:
        archive.add(bundle, arcname="ClipTool")
    return out


def main() -> None:
    parser = argparse.ArgumentParser(description="Build portable ClipTool")
    parser.add_argument("--keep", action="store_true", help="keep build/ for debugging")
    args = parser.parse_args()

    platform_name = target_platform()
    check_arch()
    print(f"Build ClipTool untuk {platform_name} x64")

    if WORK.exists():
        shutil.rmtree(WORK)
    WORK.mkdir()
    CACHE.mkdir(parents=True, exist_ok=True)

    bundle = WORK / "ClipTool"
    bundle.mkdir()

    print("[1/5] Python portable")
    python = install_python(bundle, fetch_asset(platform_name, "python"), platform_name)
    subprocess.run([str(python), "-m", "ensurepip", "--upgrade"], check=False)
    runtime_requirements = WORK / "requirements-runtime.txt"
    runtime_requirements.write_text(
        "\n".join(
            line
            for line in (ROOT / "requirements.txt").read_text(encoding="utf-8").splitlines()
            if line.strip() and not line.strip().startswith("pytest")
        )
        + "\n",
        encoding="utf-8",
    )
    subprocess.run(
        [
            str(python),
            "-m",
            "pip",
            "install",
            "--no-cache-dir",
            "--disable-pip-version-check",
            "--no-warn-script-location",
            "-r",
            str(runtime_requirements),
        ],
        check=True,
    )

    print("[2/5] ffmpeg")
    install_ffmpeg(bundle, fetch_asset(platform_name, "ffmpeg"), platform_name)

    print("[3/5] Source dan config")
    copy_sources(bundle)
    copy_launcher(bundle, platform_name)

    print("[4/5] Arsip")
    out = make_archive(bundle, platform_name, DIST)

    print("[5/5] Selesai")
    print(f"  {out} ({out.stat().st_size / 1024 / 1024:.1f} MB)")
    print(f"  sha256 {sha256(out)}")

    if not args.keep:
        shutil.rmtree(WORK)


if __name__ == "__main__":
    main()
