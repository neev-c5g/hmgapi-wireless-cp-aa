"""Compile the USB projection components from Java source. Run on a host, off the car."""
import argparse
import filecmp
import hashlib
import os
from pathlib import Path
import subprocess
import tempfile
from uuid import UUID
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent


def sources(*roots):
    # The CarPlay settings row is used by both the upstream entry and the settings bridge.
    files = {}
    for root in roots:
        group = sorted(root.rglob('*.java'))
        if not group:
            raise ValueError(f'Missing Java source under {root}')
        for file in group:
            key = file.relative_to(root)
            if key in files and not filecmp.cmp(file, files[key], shallow=False):
                raise ValueError(f'Two different implementations of {key}')
            files[key] = file
    return list(files.values())


def run(*args):
    subprocess.run([str(arg) for arg in args], check=True)


def compile_components(options, work, output):
    jdk = Path(os.environ['JAVA_HOME']) / 'bin'
    android = Path(os.environ['ANDROID_JAR'])
    d8 = Path(os.environ['D8'])
    runtime = options.hmg_api / 'core/runtime'
    installer = HERE / 'installer'

    def compile_java(name, files, dependencies=()):
        dest = work / name
        dest.mkdir()
        cp = os.pathsep.join(map(str, [android, *dependencies]))
        run(jdk / 'javac', '--release', '8', '-encoding', 'UTF-8', '-classpath', cp,
            '-sourcepath', '', '-d', dest, *files)
        return dest

    rt_stubs = compile_java('runtime-stubs', sources(runtime / 'stubs'))
    core = compile_java('runtime', sources(runtime / 'java'), [rt_stubs])
    car_stubs = compile_java('vehicle-stubs', sources(options.projection / 'stubs', HERE / 'stubs'))
    deps = [rt_stubs, core, car_stubs]

    def dex(filename, files, classpath, legacy_tool=False):
        flags = [v for dep in classpath for v in ('--classpath', dep)]
        dest = output / filename
        command = [d8]
        if legacy_tool and options.legacy_r8:
            if hashlib.sha256(options.legacy_r8.read_bytes()).hexdigest() != '900dfbc649519969fc5a4c7520d6b7355338e565fa1249874e0190b8d61b1199':
                raise ValueError('Expected the R8 8.3.37 release JAR')
            command = [jdk / 'java', '-cp', options.legacy_r8, 'com.android.tools.r8.D8']
        run(*command, '--release', '--min-api', '19', '--lib', android, *flags,
            '--output', dest, *sorted(files))
        with ZipFile(dest) as jar:
            if jar.namelist() != ['classes.dex'] or not jar.read('classes.dex').startswith(b'dex\n035\0'):
                raise ValueError(f'Expected one KitKat DEX in {dest.name}')

    provider = compile_java('provider', sources(HERE / 'provider'), deps)
    dex('provider.jar', provider.rglob('*.class'), deps)
    hooks = compile_java('hooks', sources(options.projection / 'src', HERE / 'bridge'), deps)
    dex('hooks.jar', hooks.rglob('*.class'), deps)
    json_source = HERE / 'third-party/hmgapi/engine/Json.java'
    if not filecmp.cmp(json_source, runtime / 'java/hmgapi/engine/Json.java', shallow=False):
        raise ValueError('The supplied HMG runtime Json.java differs from the release source')
    setup = compile_java('setup', [installer / 'Setup.java', json_source])
    dex('setup.jar', setup.rglob('*.class'), [], legacy_tool=True)
    vendor = compile_java('vendor', [installer / 'VendorAssets.java'])
    dex('vendor-import.jar', vendor.rglob('*.class'), [], legacy_tool=True)

    template = (installer / 'UnifiedInstaller.java').read_text(encoding='utf-8')
    field = 'static final String UUID="bd5f651c-38f9-8ef4-827c-34ad706c2b5c";'
    if template.count(field) != 1:
        raise ValueError('Unexpected coordinator signing UUID declaration')
    owner_source = work / 'UnifiedInstaller.java'
    owner_source.write_text(template.replace(field, f'static final String UUID="{options.signer_uuid}";'),
                            encoding='utf-8')
    coord = compile_java('coordinator', [owner_source, installer / 'MapStage.java',
                                         installer / 'DurableJournal.java'], deps)
    dex('coordinator.jar', coord.rglob('*.class'), deps)
    (output / 'coordinator-signer.txt').write_text(str(options.signer_uuid) + '\n', encoding='ascii')

    tests = compile_java('tests', sources(HERE / 'tests'), [provider, *deps])
    test_cp = os.pathsep.join(map(str, [tests, provider, *deps, android]))
    for name in ('IgnitionDoorTest', 'UsbPowerEvidenceTest', 'Wlan0IdentityTest'):
        run(jdk / 'java', '-ea', '-cp', test_cp, 'kr.ioniq5.usbcp.' + name, work / ('test-' + name))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--signer-uuid', type=UUID, required=True, help='Public module signing-key UUID')
    parser.add_argument('--hmg-api', type=Path, required=True, help='HMG-API 1.1.0 source root')
    parser.add_argument('--projection', type=Path, default=HERE.parent / 'wireless-carplay-aa')
    parser.add_argument('--legacy-r8', type=Path, help='R8 8.3.37 JAR for the original setup and vendor-import DEX bytes')
    parser.add_argument('--out', type=Path, required=True, help='New directory for the compiled components')
    opts = parser.parse_args()
    target = opts.out.absolute()
    if target.exists() or target.is_symlink():
        parser.error('--out must name a new directory')
    target.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=target.parent) as directory:
        work = Path(directory)
        result = work / 'output'
        result.mkdir()
        compile_components(opts, work, result)
        result.rename(target)
    print(target)


if __name__ == '__main__':
    main()
