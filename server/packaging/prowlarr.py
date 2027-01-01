#!/usr/bin/env python3
"""Install, inspect and update the managed Prowlarr service."""
import grp
import hashlib
import json
import os
from pathlib import Path
import platform
import pwd
import re
import secrets
import shutil
import socket
import subprocess
import sys
import tarfile
import tempfile
import time
from urllib.request import ProxyHandler, Request, build_opener

VERSION = '3.2.1.5871'
ASSETS = {
    'x86_64': ('x64', '70997b717873236879c997141d52d30f767aad8f5c0bdb230559262a7c675593'),
    'aarch64': ('arm64', '4b2b644e2dc9be3bbed3492dc593c2c62b574df1b378b098701dd919accb31b8'),
}
RELEASE = re.compile(r'[0-9]{1,8}(?:\.[0-9]{1,8}){3}')
LATEST = 'https://api.github.com/repos/Prowlarr/Prowlarr/releases/latest'
MAX_ARCHIVE = 128 << 20
USER = 'mjwatch-prowlarr'
PORT = 19696
CONTROL = Path('/var/lib/mjwatch-install/prowlarr')
ROOT = Path('/opt/mjwatch-prowlarr')
BINARY = ROOT / VERSION / 'Prowlarr'
UNIT = Path(f'/etc/systemd/system/{USER}.service')
ENV = CONTROL / 'environment'
OPERATION = CONTROL / 'status.json'
ACCESS = Path('/etc/mjwatch/search-provider.json')
JOB = 'mjwatch-prowlarr-install.service'
DATA = Path('/var/lib') / USER


def atomic(path, content, mode=0o600, group=0):
    with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as f:
        temp = Path(f.name)
        try:
            os.fchmod(f.fileno(), mode)
            os.fchown(f.fileno(), 0, group)
            f.write(content.encode())
            f.flush()
            os.replace(temp, path)
        finally:
            temp.unlink(missing_ok=True)


def load(path, default):
    try:
        return json.loads(path.read_text())
    except FileNotFoundError:
        return default


def systemctl(*args):
    return subprocess.run(('systemctl', *args), capture_output=True, timeout=40)


def active(unit):
    return systemctl('is-active', '--quiet', str(unit)).returncode == 0


def report(state, code='', action='install'):
    atomic(OPERATION, json.dumps(dict(state=state, code=code, action=action)))


def key():
    return ENV.read_text().strip().split('=', 1)[1]


def api(path):
    request = Request(f'http://127.0.0.1:{PORT}/api/v1/{path}', headers={'X-Api-Key': key()})
    with build_opener(ProxyHandler({})).open(request, timeout=3) as response:
        return json.loads(response.read(1 << 20))


def indexers():
    return api('indexer')


def installed_version():
    # The unit may point to a newer release than the one bundled with MJ Watch.
    if UNIT.is_file() and ENV.is_file():
        prefix = f'ExecStart={ROOT}/'
        for line in UNIT.read_text().splitlines():
            if line.startswith(prefix):
                version, _, command = line[len(prefix):].partition('/')
                if RELEASE.fullmatch(version) and command.startswith('Prowlarr '):
                    return version
    return ''


def status():
    version = installed_version()
    installed = bool(version) or (BINARY.is_file() and UNIT.is_file())
    running = installed and active(UNIT.name)
    ready = False
    trackers = []
    configured = False
    if running:
        try:
            trackers = indexers()
            ready = True
            configured = any(item.get('enable') and item.get('supportsSearch')
                             and item.get('protocol') == 'torrent' for item in trackers)
        except (OSError, ValueError):
            pass
    operation = load(OPERATION, {})
    if systemctl('show', '-p', 'ActiveState', '--value', JOB).stdout.strip() in (b'active', b'activating'):
        operation = dict(state='running', action=operation.get('action', 'install'))
    elif operation.get('state') == 'running':
        operation = dict(state='failed', code='interrupted', action=operation.get('action', 'install'))
    return dict(installed=installed, running=running, ready=ready, configured=configured,
                version=version, supportsUpdate=True,
                trackers=[dict(id=item['id'], name=item.get('name', ''), enabled=item.get('enable', False),
                               supportsSearch=item.get('supportsSearch', False))
                          for item in trackers if item.get('protocol') == 'torrent'],
                operation=operation)


def asset_name(version, arch):
    return f'Prowlarr.master.{version}.linux-core-{arch}.tar.gz'


def release_asset(metadata, arch):
    tag = metadata.get('tag_name', '')
    if (metadata.get('draft') is not False or metadata.get('prerelease') is not False
            or not isinstance(tag, str) or not tag.startswith('v') or not RELEASE.fullmatch(tag[1:])):
        raise ValueError('unexpected release')
    version = tag[1:]
    for item in metadata['assets']:
        if item.get('name') == asset_name(version, arch):
            digest = item.get('digest')
            if (not isinstance(digest, str) or not re.fullmatch(r'sha256:[0-9a-f]{64}', digest)
                    or not 0 < item['size'] <= MAX_ARCHIVE):
                break
            return version, digest[7:]
    raise ValueError('missing release asset')


def latest():
    asset = ASSETS.get(platform.machine())
    if not asset:
        raise RuntimeError('unsupported_architecture')
    arch = asset[0]
    req = Request(LATEST, headers={'User-Agent': 'MJWatch', 'Accept': 'application/vnd.github+json'})
    try:
        with build_opener(ProxyHandler({})).open(req, timeout=8) as response:
            version, checksum = release_asset(json.loads(response.read(1 << 20)), arch)
    except (OSError, ValueError, TypeError, KeyError, AttributeError) as error:
        raise RuntimeError('update_check_failed') from error
    if version == VERSION and checksum != asset[1]:
        raise RuntimeError('checksum_mismatch')
    return version, arch, checksum


def newer(version, current):
    return tuple(map(int, version.split('.'))) > tuple(map(int, current.split('.')))


def unpack(archive, staging):
    # Never extract links, device files, owners or elevated permission bits as root.
    remaining = 512 << 20
    with tarfile.open(archive, 'r:gz') as bundle:
        for count, member in enumerate(bundle):
            path = Path(member.name)
            remaining -= member.size
            if (count >= 10000 or remaining < 0 or not path.parts or path.parts[0] != 'Prowlarr'
                    or '..' in path.parts or not (member.isdir() or member.isfile())):
                raise RuntimeError('unsafe_archive')
            target = staging / path
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True)
                continue
            target.parent.mkdir(parents=True, exist_ok=True)
            with bundle.extractfile(member) as source, target.open('xb') as output:
                shutil.copyfileobj(source, output)
            target.chmod(0o755 if member.mode & 0o111 else 0o644)
    folder = staging / 'Prowlarr'
    if not (folder / 'Prowlarr').is_file() or not os.access(folder / 'Prowlarr', os.X_OK):
        raise RuntimeError('unsafe_archive')
    for directory, _, _ in os.walk(folder):
        Path(directory).chmod(0o755)


def stage_release(version, arch, checksum):
    name = asset_name(version, arch)
    url = f'https://github.com/Prowlarr/Prowlarr/releases/download/v{version}/{name}'
    with tempfile.TemporaryDirectory(dir=ROOT) as temp:
        staging = Path(temp)
        archive = staging / name
        try:
            subprocess.run(('curl', '--fail', '--silent', '--show-error', '--location',
                            '--proto', '=https', '--max-time', '240', '--max-filesize', str(MAX_ARCHIVE),
                            '--output', archive, url), check=True, timeout=245)
        except subprocess.SubprocessError as error:
            raise RuntimeError('download_failed') from error
        digest = hashlib.sha256()
        with archive.open('rb') as stream:
            for chunk in iter(lambda: stream.read(1 << 20), b''):
                digest.update(chunk)
        if digest.hexdigest() != checksum:
            raise RuntimeError('checksum_mismatch')
        try:
            unpack(archive, staging)
        except tarfile.TarError as error:
            raise RuntimeError('unsafe_archive') from error
        (staging / 'Prowlarr').rename(ROOT / version)


def wait_ready(expected):
    deadline = time.monotonic() + 30
    while time.monotonic() < deadline:
        try:
            info = api('system/status')
            if isinstance(info, dict) and info.get('version') == expected and isinstance(indexers(), list):
                return
        except (OSError, ValueError):
            pass
        time.sleep(1)
    raise RuntimeError('service_unavailable')


def start_version(unit, version):
    atomic(UNIT, unit, 0o644)
    systemctl('daemon-reload').check_returncode()
    systemctl('start', UNIT.name).check_returncode()
    wait_ready(version)


def switch_release(current, version):
    previous = UNIT.read_text()
    before = f'ExecStart={ROOT}/{current}/Prowlarr '
    after = f'ExecStart={ROOT}/{version}/Prowlarr '
    if previous.count(before) != 1 or not DATA.is_dir() or DATA.is_symlink():
        raise RuntimeError('service_unavailable')
    if DATA.stat().st_dev != CONTROL.stat().st_dev or os.path.ismount(DATA):
        raise RuntimeError('backup_failed')  # Rollback requires a same-filesystem rename.
    backup = Path(tempfile.mkdtemp(prefix=f'before-{version}-', dir=CONTROL))
    atomic(backup / UNIT.name, previous)
    # Stop before copying SQLite, its WAL and the private indexer configuration.
    try:
        systemctl('stop', UNIT.name).check_returncode()
        subprocess.run(('cp', '-a', DATA, backup / 'data'), check=True, timeout=60)
    except (OSError, subprocess.SubprocessError) as error:
        systemctl('start', UNIT.name).check_returncode()
        raise RuntimeError('backup_failed') from error
    try:
        start_version(previous.replace(before, after), version)
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as failure:
        # A new version can migrate the database before becoming healthy.
        try:
            systemctl('stop', UNIT.name).check_returncode()
            DATA.rename(backup / 'failed-data')
            (backup / 'data').rename(DATA)
            start_version(previous, current)
        except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
            raise RuntimeError('rollback_failed') from error
        raise RuntimeError('update_rolled_back') from failure


def update(requested):
    report('running', action='update')
    try:
        current = installed_version()
        if not current or not active(UNIT.name) or api('system/status')['version'] != current:
            raise RuntimeError('service_unavailable')
        version, arch, checksum = latest()
        if requested != version or not newer(version, current):
            raise RuntimeError('update_changed')
        stage_release(version, arch, checksum)
        try:
            switch_release(current, version)
        except (RuntimeError, OSError, subprocess.SubprocessError):
            if installed_version() == current and active(UNIT.name):
                shutil.rmtree(ROOT / version, ignore_errors=True)
            raise
    except RuntimeError as error:
        report('failed', str(error), 'update')
    except (OSError, KeyError, ValueError, subprocess.SubprocessError):
        report('failed', 'install_failed', 'update')
    else:
        report('complete', action='update')


def install():
    report('running')
    try:
        # Repair starts the configured build. An older client must never downgrade it.
        current = installed_version()
        if current and (ROOT / current / 'Prowlarr').is_file():
            systemctl('enable', '--now', UNIT.name).check_returncode()
            wait_ready(current)
            publish_key()
            report('complete')
            return
        if current and current != VERSION:
            raise RuntimeError('service_unavailable')
        asset = ASSETS.get(platform.machine())
        if not asset:
            raise RuntimeError('unsupported_architecture')
        if not ENV.exists():
            if any(os.path.lexists(path) for path in (UNIT, ROOT, Path(f'/var/lib/{USER}'))):
                raise RuntimeError('existing_service_conflict')
            try:
                pwd.getpwnam(USER)
            except KeyError:
                pass
            else:
                raise RuntimeError('existing_service_conflict')
            with socket.socket() as listener:
                try:
                    listener.bind(('127.0.0.1', PORT))
                except OSError as error:
                    raise RuntimeError('port_in_use') from error
            atomic(ENV, 'PROWLARR__AUTH__APIKEY=' + secrets.token_hex(32) + '\n')
        try:
            pwd.getpwnam(USER)
        except KeyError:
            subprocess.run(('useradd', '--system', '--user-group', '--no-create-home',
                            '--shell', '/usr/sbin/nologin', USER), check=True, timeout=15)
        if not Path('/usr/bin/sqlite3').is_file():
            try:
                subprocess.run(('apt-get', 'install', '-y', 'sqlite3'), check=True, timeout=90,
                               env={**os.environ, 'DEBIAN_FRONTEND': 'noninteractive'})
            except subprocess.SubprocessError as error:
                raise RuntimeError('dependency_install_failed') from error
        ROOT.mkdir(mode=0o755, exist_ok=True)
        ROOT.chmod(0o755)  # The management service uses UMask=0077.
        if not BINARY.is_file():
            stage_release(VERSION, *asset)
        atomic(UNIT, f"""[Unit]
Description=MJWatch Prowlarr
After=network-online.target
[Service]
User={USER}
Group={USER}
StateDirectory={USER}
StateDirectoryMode=0700
EnvironmentFile={ENV}
Environment=PROWLARR__SERVER__BINDADDRESS=127.0.0.1
Environment=PROWLARR__SERVER__PORT={PORT}
Environment=PROWLARR__SERVER__ENABLESSL=false
Environment=PROWLARR__SERVER__URLBASE=
Environment=PROWLARR__AUTH__REQUIRED=Enabled
ExecStart={BINARY} -nobrowser -data=/var/lib/{USER}
Restart=on-failure
UMask=0077
NoNewPrivileges=yes
ProtectSystem=strict
ProtectHome=yes
PrivateTmp=yes
[Install]
WantedBy=multi-user.target
""", 0o644)
        systemctl('daemon-reload').check_returncode()
        systemctl('enable', '--now', UNIT.name).check_returncode()
        wait_ready(VERSION)
        publish_key()
        report('complete')
    except RuntimeError as error:
        report('failed', str(error))
    except (OSError, ValueError, subprocess.SubprocessError):
        report('failed', 'install_failed')


def publish_key():
    atomic(ACCESS, json.dumps(dict(provider='prowlarr', apiKey=key())), 0o640, grp.getgrnam('mjwatch').gr_gid)


def main(action, payload=None):
    if action == 'migrate':
        if ENV.is_file() and UNIT.is_file():
            # Preserve the previously selected provider if this release is rolled back.
            current = load(ACCESS, {})
            if current.get('apiKey') != key():
                current['apiKey'] = key()
                atomic(ACCESS, json.dumps(current), 0o640, grp.getgrnam('mjwatch').gr_gid)
        systemctl('disable', '--now', 'mjwatch-jacred-index.timer', 'mjwatch-jacred-index.path',
                  'mjwatch-jacred-index.service', 'mjwatch-jacred.service')
        systemctl('stop', 'mjwatch-jacred-operation.service')
        return {}

    if action == 'setup':
        CONTROL.mkdir(mode=0o700, exist_ok=True)
        if active(JOB):
            return {}
        if ENV.is_file() and UNIT.is_file() and BINARY.is_file() and active(UNIT.name):
            publish_key()
        else:
            install()
        return {}

    if action == 'check':
        current = installed_version()
        if not current:
            return dict(error='service_unavailable')
        try:
            version, _, _ = latest()
        except RuntimeError as error:
            return dict(error=str(error))
        return dict(version=current, latestVersion=version, updateAvailable=newer(version, current))

    if action in ('install', 'update'):
        args = ['run']
        if action == 'update':
            version = (payload or {}).get('version')
            if not isinstance(version, str) or not RELEASE.fullmatch(version) or payload.get('confirmed') is not True:
                return dict(error='invalid_request')
            args = ['run-update', version]
        CONTROL.mkdir(mode=0o700, exist_ok=True)
        if active(JOB):
            return dict(error='busy')
        result = subprocess.run(('systemd-run', '--unit=' + JOB, '--collect',
                                 '--property=RuntimeMaxSec=720', '/usr/bin/python3', '-B',
                                 str(Path(__file__).resolve()), *args), capture_output=True)
        if result.returncode:
            return dict(error='busy' if active(JOB) else 'install_failed')
        return dict(operation=dict(state='running', action=action))
    if action == 'run-update':
        update(sys.argv[2])
        return {}
    if action == 'run':
        install()
        return {}
    return status()


if __name__ == '__main__':
    action = sys.argv[1]
    print(json.dumps(main(action, json.load(sys.stdin) if action == 'update' else None)))
