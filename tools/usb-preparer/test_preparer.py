import os
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
from zipfile import ZipFile

from build import (CORE, CORE_URL, DRIVER, DRIVER_SHA, HERE, LAUNCHERS, MEMBER, MEMBER_SHA, ORIGINAL,
                   SCRIPT, build, sha)


class PreparerTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.release = self.root / 'release'
        build(ORIGINAL, self.release)

    def test_determinism_and_outer_checksums(self):
        second = self.root / 'second'
        build(ORIGINAL, second)
        for name in (SCRIPT, CORE):
            self.assertEqual((self.release / name).read_bytes(), (second / name).read_bytes())
        with ZipFile(self.release / CORE) as core, ZipFile(ORIGINAL) as usb:
            self.assertEqual(set(usb.namelist()) - {MEMBER}, set(core.namelist()))
            self.assertEqual(sha(usb.read(MEMBER)), MEMBER_SHA)
            for name in core.namelist():
                self.assertEqual(core.read(name), usb.read(name), name)
        build(ORIGINAL, second, online_core=True)
        with ZipFile(self.release / SCRIPT) as local, ZipFile(second / SCRIPT) as online:
            self.assertEqual(set(local.namelist()), set(LAUNCHERS))
            self.assertTrue(local.getinfo(LAUNCHERS[0]).external_attr >> 16 & 0o100)
            for name in LAUNCHERS:
                self.assertNotIn(CORE_URL.encode(), local.read(name))
                self.assertIn(CORE_URL.encode(), online.read(name))
                self.assertIn(DRIVER_SHA.encode(), online.read(name))
                self.assertIn(sha((second / CORE).read_bytes()).encode(), online.read(name))

    def exercise(self, windows):
        if windows:
            ps = os.environ.get('PWSH') or shutil.which('pwsh')
            if not ps:
                self.skipTest('Set PWSH to exercise the Windows launcher on PowerShell.')
        driver = Path(os.environ.get('PROJECTION_DRIVER_ZIP',
            HERE.parents[1] / 'out' / DRIVER))
        if not driver.is_file():
            self.skipTest('Set PROJECTION_DRIVER_ZIP to the original v2.0.2 archive.')
        folder = self.root / '동글 & (CarPlay)!'
        folder.mkdir()
        name = LAUNCHERS[int(windows)]
        with ZipFile(self.release / SCRIPT) as bundle:
            launcher = Path(bundle.extract(name, folder))
        cmd = ['/bin/sh', str(launcher)]
        if windows:
            # Execute the exact bootstrap embedded in the .cmd, including reading its UTF-8 payload.
            header = next(l for l in launcher.read_text().splitlines() if ' -Command "' in l)
            cmd = [ps, '-NoLogo', '-NoProfile', '-NonInteractive', '-Command', header.split(' -Command "',1)[1][:-1]]
        env = dict(os.environ, NEEV_PREPARER=str(launcher), POWERSHELL_TELEMETRY_OPTOUT='1')
        sentinel = folder / 'USB_READY-previous'
        sentinel.mkdir()
        (sentinel / 'keep.bin').write_bytes(b'keep')

        def run(ok):
            result = subprocess.run(cmd, cwd=self.root, env=env, capture_output=True, text=True, timeout=40)
            self.assertEqual(result.returncode == 0, ok, result.stderr + result.stdout)
            self.assertEqual((sentinel / 'keep.bin').read_bytes(), b'keep')
            self.assertEqual(list(folder.glob('.projection.*')), [])

        run(False)  # Local-only release, no core next to script.
        self.assertEqual(list(folder.glob('USB_READY-1.0.0-*')), [])
        (folder / CORE).write_bytes(b'damaged core')
        run(False)
        shutil.copyfile(self.release / CORE, folder / CORE)
        (folder / DRIVER).write_bytes(b'damaged driver')
        run(False)
        self.assertEqual(list(folder.glob('USB_READY-1.0.0-*')), [])
        shutil.copyfile(driver, folder / DRIVER)
        run(True)
        run(True)
        completed = list(folder.glob('USB_READY-1.0.0-*'))
        self.assertEqual(len(completed), 2)
        with ZipFile(ORIGINAL) as usb:
            for ready in completed:
                installed = {p.relative_to(ready).as_posix() for p in ready.rglob('*') if p.is_file()}
                self.assertEqual(installed, set(usb.namelist()))
                for path in installed:
                    self.assertEqual((ready / path).read_bytes(), usb.read(path), path)

    def test_macos(self):
        self.exercise(False)

    def test_windows_payload(self):
        self.exercise(True)


if __name__ == '__main__':
    unittest.main()
