import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch
import zipfile

from management import execute
import prowlarr
from update_supply import unpack


class ManagementTests(unittest.TestCase):
    def test_rejects_unknown_actions_and_unconfirmed_operations(self):
        with self.assertRaises(ValueError):
            execute('maintenance/start', {'operationId': 'fixture-operation-id', 'confirmed': True,
                                          'action': 'run-command'})
        with self.assertRaises(ValueError):
            execute('torr/start', {'operationId': 'fixture-operation-id'})
        with self.assertRaises(ValueError):
            execute('maintenance/status', {'operationId': '../fixture-id'})
        with self.assertRaises(ValueError):
            execute('jacred/exec', {'command': 'synthetic'})

    def test_fresh_setup_installs_search_and_retries_preserve_running_service(self):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            with (patch.multiple(prowlarr, CONTROL=root, ENV=root/'key', BINARY=root/'binary', UNIT=root/'unit'),
                  patch.object(prowlarr, 'active', side_effect=lambda name: name == 'unit'),
                  patch.object(prowlarr, 'install') as install,
                  patch.object(prowlarr, 'publish_key') as publish):
                prowlarr.main('setup')
                install.assert_called_once()
                publish.assert_not_called()
                for name in ('key','binary','unit'):
                    (root/name).touch()
                prowlarr.main('setup')
                install.assert_called_once()
                publish.assert_called_once()

    def test_prowlarr_status_and_key_publication(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for name in ('unit', 'binary'):
                (root / name).touch()
            (root / 'env').write_text('PROWLARR__AUTH__APIKEY=test-key')
            upstream = [
                {'id': 2, 'name': 'Test tracker', 'protocol': 'torrent', 'enable': True,
                 'supportsSearch': True, 'fields': [{'value': 'private'}]},
                {'id': 3, 'protocol': 'usenet'},
            ]
            with (patch.multiple(prowlarr, ACCESS=root / 'access', ENV=root / 'env',
                                 UNIT=root / 'unit', BINARY=root / 'binary', OPERATION=root / 'operation'),
                  patch.object(prowlarr, 'active', return_value=True),
                  patch.object(prowlarr, 'indexers', return_value=upstream),
                  patch.object(prowlarr, 'systemctl', return_value=subprocess.CompletedProcess([], 0, b'')),
                  patch.object(prowlarr.grp, 'getgrnam', return_value=type('Group', (), {'gr_gid': 0})()),
                  patch.object(prowlarr.os, 'fchown')):
                prowlarr.publish_key()
                self.assertEqual(json.loads((root / 'access').read_text())['apiKey'], 'test-key')
                state = prowlarr.status()
                self.assertTrue(state['configured'])
                self.assertEqual(state['trackers'], [
                    {'id': 2, 'name': 'Test tracker', 'enabled': True, 'supportsSearch': True},
                ])

    def test_bundle_rejects_modified_payload_with_valid_manifest_signature(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            private, public, manifest, signature = [root / name for name in
                                                     ('private.pem', 'public.pem', 'manifest.json', 'manifest.sig')]
            payload = b'signed deployment test'
            manifest.write_text(json.dumps({'version': '0.1.23', 'channel': 'release', 'files': [
                {'path': 'management.py', 'size': len(payload), 'sha256': hashlib.sha256(payload).hexdigest()},
            ]}))
            subprocess.run(['openssl', 'genpkey', '-algorithm', 'RSA', '-pkeyopt', 'rsa_keygen_bits:2048',
                            '-out', str(private)], check=True, capture_output=True)
            subprocess.run(['openssl', 'pkey', '-in', str(private), '-pubout', '-out', str(public)],
                           check=True, capture_output=True)
            subprocess.run(['openssl', 'dgst', '-sha256', '-sign', str(private), '-out', str(signature), str(manifest)],
                           check=True, capture_output=True)
            path = root / 'candidate.zip'
            for valid in (True, False):
                with zipfile.ZipFile(path, 'w') as archive:
                    archive.write(manifest, 'manifest.json')
                    archive.write(signature, 'manifest.sig')
                    archive.writestr('management.py', payload if valid else b'x' * len(payload))
                destination = root / str(valid)
                destination.mkdir()
                if valid:
                    unpack(path, destination, '0.1.23', public)
                    self.assertEqual(payload, (destination / 'management.py').read_bytes())
                else:
                    with self.assertRaisesRegex(RuntimeError, 'supply_integrity'):
                        unpack(path, destination, '0.1.23', public)


if __name__ == '__main__':
    unittest.main()
