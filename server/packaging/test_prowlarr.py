import io
import json
from pathlib import Path
import subprocess
import tarfile
import tempfile
import unittest
from unittest.mock import patch

import prowlarr as service


class ProwlarrUpdates(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        root = Path(folder.name)
        self.current = '3.1.0.5799'
        self.latest = service.VERSION
        self.unit = root / 'prowlarr.service'
        self.unit.write_text(f'ExecStart={root}/{self.current}/Prowlarr -nobrowser\n')
        self.original = self.unit.read_text()
        self.data = root / 'data'
        self.data.mkdir()
        (self.data / 'prowlarr.db').write_bytes(b'original')
        (root / 'environment').touch()
        overrides = patch.multiple(service, ROOT=root, CONTROL=root, UNIT=self.unit, DATA=self.data,
                                   ENV=root / 'environment', OPERATION=root / 'operation')
        overrides.start()
        self.addCleanup(overrides.stop)
        owner = patch.object(service.os, 'fchown')
        owner.start()
        self.addCleanup(owner.stop)

    def test_only_stable_official_asset_for_host_architecture(self):
        asset = dict(name=service.asset_name(self.latest, 'arm64'), size=42, digest='sha256:' + 'a' * 64)
        meta = dict(tag_name='v' + self.latest, draft=False, prerelease=False, assets=[asset])
        self.assertEqual(service.release_asset(meta, 'arm64'), (self.latest, 'a' * 64))
        for change in [dict(draft=True), dict(prerelease=True), dict(tag_name='v1.2.3.4/../x'),
                       dict(assets=[dict(asset, digest=None)]), dict(assets=[dict(asset, size=129 << 20)])]:
            with self.assertRaises(ValueError):
                service.release_asset({**meta, **change}, 'arm64')
        with self.assertRaises(ValueError):
            service.release_asset(meta, 'x64')
        self.assertTrue(service.newer('3.10.0.1', '3.9.0.9'))

    def test_check_and_changed_version_never_install_or_downgrade(self):
        with patch.object(service, 'latest', return_value=(self.latest, 'arm64', 'a' * 64)), \
                patch.object(service, 'active', return_value=True), \
                patch.object(service, 'api', return_value={'version': self.current}), \
                patch.object(service, 'stage_release') as stage:
            self.assertEqual(service.main('check'), dict(version=self.current, latestVersion=self.latest,
                                                         updateAvailable=True))
            service.update('1.0.0.1')
            self.assertEqual(json.loads(service.OPERATION.read_text())['code'], 'update_changed')
            stage.assert_not_called()
            self.unit.write_text(self.original.replace(self.current, '4.0.0.1'))
            self.assertFalse(service.main('check')['updateAvailable'])

    def test_update_requires_confirmation_and_shares_install_lock(self):
        for req in [{}, {'confirmed': True, 'version': 'v3.1.0.1;run'}, {'version': self.latest}]:
            self.assertEqual(service.main('update', req), dict(error='invalid_request'))
        with patch.object(service, 'active', return_value=True):
            self.assertEqual(service.main('update', dict(version=self.latest, confirmed=True)), dict(error='busy'))
        with patch.object(service, 'active', return_value=False), \
                patch.object(subprocess, 'run', return_value=subprocess.CompletedProcess([], 0)) as run:
            result = service.main('update', dict(version=self.latest, confirmed=True, url='http://invalid'))
            self.assertEqual(result['operation'], dict(state='running', action='update'))
            command = run.call_args.args[0]
            self.assertEqual(command[-2:], ('run-update', self.latest))
            self.assertNotIn('http://invalid', command)

    def test_archive_paths_links_and_invalid_checksum_are_rejected(self):
        for name, kind in [('Prowlarr/../outside', tarfile.REGTYPE), ('/absolute', tarfile.REGTYPE),
                           ('Prowlarr/link', tarfile.SYMTYPE), ('Prowlarr/device', tarfile.CHRTYPE)]:
            path = service.ROOT / 'release.tar.gz'
            with tarfile.open(path, 'w:gz') as archive:
                member = tarfile.TarInfo(name)
                member.type = kind
                archive.addfile(member, io.BytesIO())
            with self.assertRaisesRegex(RuntimeError, 'unsafe_archive'):
                service.unpack(path, service.ROOT)

        def wrong_file(command, **kwargs):
            Path(command[-2]).write_bytes(b'untrusted')

        with patch.object(subprocess, 'run', side_effect=wrong_file):
            with self.assertRaisesRegex(RuntimeError, 'checksum_mismatch'):
                service.stage_release(self.latest, 'arm64', 'a' * 64)
        self.assertFalse((service.ROOT / self.latest).exists())

    def test_switch_checks_new_version_and_preserves_backup(self):
        with patch.object(service, 'systemctl'), patch.object(service, 'wait_ready') as ready:
            service.switch_release(self.current, self.latest)
            ready.assert_called_once_with(self.latest)
        self.assertEqual(service.installed_version(), self.latest)
        backup = next(service.CONTROL.glob('before-*'))
        self.assertEqual((backup / 'data/prowlarr.db').read_bytes(), b'original')
        self.assertEqual((backup / self.unit.name).read_text(), self.original)

    def test_failed_health_check_restores_previous_binary_and_database(self):
        def verify(version):
            if version == self.latest:
                (self.data / 'prowlarr.db').write_bytes(b'migrated')
                raise RuntimeError('service_unavailable')
            self.assertEqual(version, self.current)
            self.assertEqual((self.data / 'prowlarr.db').read_bytes(), b'original')

        with patch.object(service, 'systemctl'), patch.object(service, 'wait_ready', side_effect=verify):
            with self.assertRaisesRegex(RuntimeError, 'update_rolled_back'):
                service.switch_release(self.current, self.latest)
        self.assertEqual(self.unit.read_text(), self.original)

    def test_repair_keeps_newer_build(self):
        version = '4.0.0.1'
        self.unit.write_text(self.original.replace(self.current, version))
        binary = service.ROOT / version / 'Prowlarr'
        binary.parent.mkdir()
        binary.touch()
        with patch.object(service, 'systemctl'), patch.object(service, 'wait_ready') as ready, \
                patch.object(service, 'publish_key'), patch.object(service, 'stage_release') as stage:
            service.install()
            ready.assert_called_once_with(version)
            stage.assert_not_called()


if __name__ == '__main__':
    unittest.main()
