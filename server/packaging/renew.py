#!/usr/bin/env python3
"""Run recurring deployment maintenance without restarting streams."""
import fcntl,json,os,pathlib,re,shutil,subprocess,sys,time
ROOT=pathlib.Path('/var/lib/mjwatch-install')
TLS=pathlib.Path('/etc/mjwatch')
def run(*args):subprocess.run(args,check=True,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
def prune_releases(current):
 try:
  releases=current.parent/'releases'
  active=current.resolve(strict=True)
  if active.parent!=releases or not active.is_dir():
   return
  # Persist the active symlink before removing the rollback binaries.
  directory=os.open(current.parent,os.O_RDONLY|os.O_DIRECTORY)
  try:os.fsync(directory)
  finally:os.close(directory)
  for release in releases.iterdir():
   marker=release/'.mjwatch-owned'
   if (release!=active and re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+',release.name)
       and not release.is_symlink() and release.is_dir() and not marker.is_symlink() and marker.is_file()):
    try:shutil.rmtree(release)
    except OSError as error:print(f'event=release_cleanup_failed error={error}',file=sys.stderr)
 except OSError as error:print(f'event=release_cleanup_failed error={error}',file=sys.stderr)
def prune_verified_update(current, status_path):
 try:status=json.loads(status_path.read_text())
 except (OSError, ValueError):return
 # An older updater may have installed this release without pruning.
 if isinstance(status,dict) and status.get('action')=='update' and status.get('state')=='complete' and status.get('verified') is True:
  prune_releases(current)
def renew_leaf():
 if subprocess.run(['openssl','x509','-checkend','2592000','-noout','-in',str(TLS/'tls.crt')],stdout=subprocess.DEVNULL).returncode==0:raise SystemExit(0)
 temporary=TLS/('leaf-'+str(time.time_ns()));temporary.mkdir(mode=0o700)
 try:
  run('openssl','req','-new','-newkey','rsa:3072','-nodes','-subj','/CN=MJWatch','-keyout',str(temporary/'tls.key'),'-out',str(temporary/'tls.csr'))
  run('openssl','x509','-req','-in',str(temporary/'tls.csr'),'-CA',str(TLS/'ca.crt'),'-CAkey',str(TLS/'ca.key'),'-CAcreateserial','-days','365','-extfile',str(TLS/'san.cnf'),'-out',str(temporary/'tls.crt'))
  for name in ['tls.key','tls.crt']:shutil.chown(temporary/name,'root','mjwatch');(temporary/name).chmod(0o640 if name=='tls.key' else 0o644)
  os.replace(temporary/'tls.crt',TLS/'tls.crt');os.replace(temporary/'tls.key',TLS/'tls.key')
 finally:shutil.rmtree(temporary)

if __name__=='__main__':
 with (ROOT/'lock').open('w') as lock:
  fcntl.flock(lock,fcntl.LOCK_EX)
  prune_verified_update(pathlib.Path('/opt/mjwatch/current'), ROOT/'maintenance-status.json')
  renew_leaf()
