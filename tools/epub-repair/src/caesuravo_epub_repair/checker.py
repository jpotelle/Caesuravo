"""Find Java and cache the official W3C EPUBCheck distribution."""

import hashlib
import os
import shutil
import subprocess
from pathlib import Path
from tempfile import TemporaryDirectory
from urllib.request import urlopen
from zipfile import ZipFile

VERSION = "5.3.0"
URL = f"https://github.com/w3c/epubcheck/releases/download/v{VERSION}/epubcheck-{VERSION}.zip"
SHA256 = "6c07e68584b2e2ce2f89fe06e1246dfead3eb36b46b340e7d93524f29dcff6c5"


def java():
    if "JAVA_HOME" in os.environ:
        candidate = (
            Path(os.environ["JAVA_HOME"]) / "bin" / ("java.exe" if os.name == "nt" else "java")
        )
        if candidate.is_file():
            return str(candidate)
    if os.name == "nt":
        root = Path(os.environ.get("PROGRAMFILES", r"C:\Program Files"))
        jbr = root / "Android/Android Studio/jbr/bin/java.exe"
        if jbr.is_file():
            return str(jbr)
    exe = shutil.which("java")
    if not exe:
        raise ValueError(
            "Java is required for EPUBCheck. Set JAVA_HOME to a JDK such as Android Studio jbr."
        )
    return exe


def checker_jar():
    base = Path(
        os.environ.get("LOCALAPPDATA") or os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache"
    )
    cache = base / "Caesuravo" / "epub-repair"
    cache.mkdir(parents=True, exist_ok=True)
    target = cache / f"epubcheck-{VERSION}"
    jar = target / "epubcheck.jar"
    if not jar.is_file():
        print(f"Downloading W3C EPUBCheck {VERSION} to {target} ...", flush=True)
        with TemporaryDirectory(dir=cache) as tmp:
            bundle = Path(tmp) / "epubcheck.zip"
            with urlopen(URL, timeout=90) as response, bundle.open("wb") as dest:
                shutil.copyfileobj(response, dest)
            with bundle.open("rb") as stream:
                if hashlib.file_digest(stream, "sha256").hexdigest() != SHA256:
                    raise ValueError("EPUBCheck checksum mismatch. Download discarded.")
            with ZipFile(bundle) as z:
                z.extractall(tmp)
            if not jar.is_file():
                (Path(tmp) / target.name).rename(target)
    return jar


def validate(path, jar=None):
    runtime = java()
    jar = jar or checker_jar()
    if not jar.is_file():
        raise ValueError(f"Cannot find EPUBCheck at {jar}.")
    print("  Running EPUBCheck ...", flush=True)
    subprocess.run([runtime, "-jar", str(jar), str(path)], check=True)
