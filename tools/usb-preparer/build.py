"""Split the release USB into a pinned core and two self-contained USB preparers."""
import argparse
import hashlib
import re
import stat
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

HERE = Path(__file__).resolve().parent
VERSION = '1.0.0'
PREFIX = 'blackr-wireless-projection-' + VERSION
CORE = PREFIX + '-core.zip'
SCRIPT = PREFIX + '-script.zip'
ORIGINAL = HERE.parents[1] / 'out' / f'IONIQ5-USB-Wireless-Projection-{VERSION}-USB.zip'
CORE_URL = 'https://github.com/neev-c5g/hmgapi-wireless-cp-aa/releases/download/v' + VERSION + '/' + CORE
DRIVER = 'HKG_5W_USBWifi_Hotspot.zip'
DRIVER_URL = 'https://github.com/GRT47/HKG_5W_USB_Wlan/releases/download/v2.0.2/' + DRIVER
DRIVER_SHA = '7a7e5c7a46fbf160d7b9b91fe4333ea55e4865233450c285361f9ef1a11059d7'
MEMBER = 'packages/usbwifi.hotspot.zip'
MEMBER_SHA = 'd9077ba275398c1578444fdea479a5675e21f1b36f9ad3217e57b65aeadc512b'
LAUNCHERS = ('Prepare-USB-macOS.command', 'Prepare-USB-Windows.cmd')


def sha(data):
    return hashlib.sha256(data).hexdigest()


def write_member(archive, name, data, executable):
    entry = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
    entry.create_system = 3
    entry.external_attr = (0o100755 if executable else 0o100644) << 16
    archive.writestr(entry, data, compress_type=ZIP_DEFLATED, compresslevel=9)


def build(source, out, online_core=False):
    allowed = (HERE / 'core-files.txt').read_text().splitlines()
    out.mkdir(parents=True, exist_ok=True)
    core = out / CORE
    with ZipFile(source) as original:
        if sorted(original.namelist()) != sorted(allowed + [MEMBER]):
            raise ValueError('Release file list has changed; check it against the public file list.')
        if sha(original.read(MEMBER)) != MEMBER_SHA:
            raise ValueError('USB contains a different dongle package.')
        with ZipFile(core, 'w') as package:
            for name in allowed:
                mode = original.getinfo(name).external_attr >> 16
                if stat.S_IFMT(mode) not in (0, stat.S_IFREG):
                    raise ValueError('Unexpected entry type: ' + name)
                write_member(package, name, original.read(name), mode & 0o100)

    pins = dict(VERSION=VERSION, CORE=CORE, CORE_SHA=sha(core.read_bytes()),
                CORE_URL=CORE_URL if online_core else '', DRIVER=DRIVER, DRIVER_URL=DRIVER_URL,
                DRIVER_SHA=DRIVER_SHA, MEMBER_SHA=MEMBER_SHA)
    with ZipFile(out / SCRIPT, 'w') as bundle:
        for name in LAUNCHERS:
            template = (HERE / (name + '.in')).read_text()
            script = re.sub(r'@([A-Z_]+)@', lambda m: pins[m[1]], template)
            if name.endswith('.cmd'):
                script = script.replace('\n', '\r\n')
            write_member(bundle, name, script.encode('utf-8'), name.endswith('.command'))
    return core, out / SCRIPT


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--source', type=Path, default=ORIGINAL)
    parser.add_argument('--out', type=Path, default=HERE / 'build')
    parser.add_argument('--online-core', action='store_true',
                        help='Use the approved public release URL for missing local core archives.')
    args = parser.parse_args()
    for artifact in build(args.source, args.out, args.online_core):
        print(sha(artifact.read_bytes()), artifact.name)
