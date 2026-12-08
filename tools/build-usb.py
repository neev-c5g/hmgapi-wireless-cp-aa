"""Build a signed HMG module or the complete external-dongle USB archive."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo


ROOT = Path(__file__).resolve().parents[1]
MODULE = ROOT / "wireless-carplay-aa"
BUILD = ROOT / "blackr-usb"
VENDOR_SHA256 = "d9077ba275398c1578444fdea479a5675e21f1b36f9ad3217e57b65aeadc512b"
VENDOR_SIZE = 5933961
VENDOR_FILE = "packages/usbwifi.hotspot.zip"
UUID = re.compile(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}")


def vendor_payload(path):
    # Accept the pinned inner ZIP directly or its original wrapper, without extracting it.
    if path.stat().st_size == VENDOR_SIZE:
        data = path.read_bytes()
        if hashlib.sha256(data).hexdigest() == VENDOR_SHA256:
            return data
    with ZipFile(path) as wrapper:
        entries = [item for item in wrapper.infolist() if item.filename == VENDOR_FILE]
        if len(entries) != 1 or entries[0].file_size != VENDOR_SIZE:
            raise ValueError("Supply the original HKG hotspot ZIP or its packages/usbwifi.hotspot.zip")
        data = wrapper.read(entries[0])
    if hashlib.sha256(data).hexdigest() != VENDOR_SHA256:
        raise ValueError("Vendor USB payload differs from the supported original")
    return data


def make_signer(hmg, work):
    java_bin = Path(os.environ["JAVA_HOME"]) / "bin"
    classes = work / "signing-classes"
    classes.mkdir()
    sources = sorted((hmg / "core/runtime/java/hmgapi/engine").glob("*.java"))
    if not any(src.name == "Signing.java" for src in sources):
        raise ValueError("--hmg-api requires the HMG-API v1.1.0 source directory")
    subprocess.run([java_bin / "javac", "--release", "8", "-encoding", "UTF-8",
                    "-d", classes, *sources], check=True)
    return [java_bin / "java", "-cp", classes, "hmgapi.engine.Signing"]


def copy_file(source, dest):
    if not source.is_file() or source.is_symlink():
        raise ValueError(f"Missing regular input file: {source}")
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, dest)


def assemble_module(components, dest):
    # Only these runtime assets are installed. Native sources, build tools and keys stay outside the module.
    files = [MODULE / name for name in ("mod.json", "settings.json", "patches.json", "NOTICE",
             "ap/service.sh", "ap/runtime.sh", "ap/driver-ids", "files/libcarplayidentity.so",
             "files/libcarplaylog.so", "files/libleafiaaac.so", "stubs/README.md")]
    manifest = json.loads((MODULE / "mod.json").read_bytes())
    recipes = {name for group in manifest["hooks"]["native"].values() for name in group}
    for recipe in sorted(recipes):
        if not re.fullmatch(r"recipes/[A-Za-z0-9._-]+\.recipe", recipe):
            raise ValueError(f"Unexpected native recipe path: {recipe}")
        files.append(MODULE / recipe)
    for pattern in ("patches/*/stock", "patches/*/expect", "stubs/**/*.java"):
        files.extend(sorted(MODULE.glob(pattern)))
    for file in files:
        copy_file(file, dest / file.relative_to(MODULE))
    copy_file(ROOT / "LICENSE", dest / "LICENSE")
    for name in ("hooks.jar", "provider.jar"):
        copy_file(components / name, dest / name)
    return manifest


def archive(source, output):
    with ZipFile(output, "w") as dest:
        for file in sorted(source.rglob("*")):
            if file.is_file():
                entry = ZipInfo(file.relative_to(source).as_posix(), (1980, 1, 1, 0, 0, 0))
                entry.create_system = 3
                entry.compress_type = ZIP_DEFLATED
                entry.external_attr = (0o100755 if file.suffix == ".sh" else 0o100644) << 16
                dest.writestr(entry, file.read_bytes())
    with ZipFile(output) as dest:
        if dest.testzip() is not None:
            raise ValueError("Output ZIP failed its integrity check")


def create_usb(usb, module, components, signer_uuid, vendor):
    coordinator = components / "coordinator.jar"
    if (components / "coordinator-signer.txt").read_text().strip() != signer_uuid:
        raise ValueError("Coordinator was built for a different signer; rebuild the components")
    with ZipFile(coordinator) as jar:
        dex = jar.read("classes.dex")
    if set(UUID.findall(dex.decode("latin1"))) != {signer_uuid}:
        raise ValueError("Coordinator DEX does not contain the expected signer UUID")
    kit = usb / "NEEV_UNIFIED"
    kit.mkdir(parents=True)
    module.rename(kit / "ap")
    for name in ("coordinator.jar", "setup.jar", "vendor-import.jar", "provider.jar"):
        copy_file(components / name, kit / name)
    copy_file(BUILD / "installer/prepare-ap.sh", kit / "prepare-ap.sh")
    copy_file(BUILD / "installer/NEMESIS.data", usb / "NEMESIS.data")
    vendor_file = usb / VENDOR_FILE
    vendor_file.parent.mkdir()
    vendor_file.write_bytes(vendor)
    entries = [f"{hashlib.md5(file.read_bytes()).hexdigest()}  {file.relative_to(kit).as_posix()}\n"
               for file in sorted(kit.rglob("*")) if file.is_file()]
    inventory = "".join(entries).encode("utf-8")
    (kit / "LAUNCHER.md5").write_bytes(inventory)
    signature = (kit / "ap/META-HMGAPI/manifest.json").read_bytes()
    launcher = (BUILD / "installer/launcher.sh.in").read_text()
    for token, digest in (("@SOURCE_PIN@", hashlib.md5(inventory).hexdigest()),
                          ("@MOD_MANIFEST_SHA256@", hashlib.sha256(signature).hexdigest())):
        if launcher.count(token) != 1:
            raise ValueError(f"Unexpected number of {token} placeholders in the NEMESIS launcher")
        launcher = launcher.replace(token, digest)
    (usb / "NEMESIS.sh").write_text(launcher)
    for script in (usb / "NEMESIS.sh", kit / "prepare-ap.sh"):
        subprocess.run(["sh", "-n", script], check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--hmg-api", type=Path, required=True, help="HMG-API v1.1.0 source checkout")
    parser.add_argument("--signing-key", type=Path, required=True, help="Your HMG signing key, outside this repository")
    parser.add_argument("--components", type=Path, help="Optional existing build_components.py output for this signer")
    parser.add_argument("--legacy-r8", type=Path,
                        help="Use the release's R8 8.3.37 for the setup and vendor-import components")
    parser.add_argument("--out-dir", type=Path, default=ROOT / "out")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--vendor-zip", type=Path, help="Original HKG hotspot archive for the full USB")
    mode.add_argument("--mod-only", action="store_true", help="Produce the signed HMG module without an installer")
    args = parser.parse_args()
    key = args.signing_key.resolve()
    if (not key.is_file() or not Path(str(key) + ".pub").is_file() or
            key.suffix == ".pub" or key.is_relative_to(ROOT)):
        parser.error("Supply an HMG private key outside this checkout with its matching .pub file alongside")
    if not os.environ.get("JAVA_HOME"):
        parser.error("Set JAVA_HOME to a JDK")
    if args.legacy_r8 and args.components:
        parser.error("--legacy-r8 is only used when compiling new components")
    vendor = vendor_payload(args.vendor_zip) if args.vendor_zip else None
    args.out_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix=".usb-build-", dir=args.out_dir) as tmp:
        work = Path(tmp).resolve()
        hmg = args.hmg_api.resolve()
        signing = make_signer(hmg, work)
        signer_uuid = subprocess.check_output([*signing, "uuid", key], text=True).strip()
        if not UUID.fullmatch(signer_uuid):
            raise ValueError("HMG signing tool did not return a valid signer UUID")
        components = args.components or work / "components"
        if args.components is None:
            command = [sys.executable, BUILD / "build_components.py", "--signer-uuid", signer_uuid,
                       "--hmg-api", hmg, "--out", components]
            if args.legacy_r8:
                command.extend(["--legacy-r8", args.legacy_r8])
            subprocess.run(command, check=True)
        module = work / "signed-module"
        manifest = assemble_module(components, module)
        subprocess.run([*signing, "sign", module, key], check=True)
        subprocess.run([*signing, "verify", module, signer_uuid], check=True)
        version = manifest["version"]
        if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
            raise ValueError("Invalid USB release version")
        if vendor is None:
            source = module
            name = f"{manifest['id']}-{version}.zip"
        else:
            source = work / "usb"
            create_usb(source, module, components, signer_uuid, vendor)
            name = f"IONIQ5-USB-Wireless-Projection-{version}-USB.zip"
        output = work / name
        archive(source, output)
        destination = args.out_dir / name
        if destination.resolve() in {key, Path(str(key) + ".pub").resolve()}:
            raise ValueError("Output path would replace the signing key")
        output.replace(destination)
        print(f"{destination}  SHA-256 {hashlib.sha256(destination.read_bytes()).hexdigest()}")


if __name__ == "__main__":
    main()
