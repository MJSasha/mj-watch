#!/bin/sh
set -eu
cd "$(dirname "$0")"
python3 ../scripts/check_catalogue_rules.py
go test -race ./...
go vet ./...
python3 packaging/test_install_status.py
python3 packaging/test_health_tls.py
PYTHONDONTWRITEBYTECODE=1 python3 packaging/test_management.py
PYTHONDONTWRITEBYTECODE=1 python3 packaging/test_prowlarr.py
python3 - <<'PY'
import ast,pathlib
for path in pathlib.Path('packaging').glob('*.py'):ast.parse(path.read_text())
print('Packaging syntax verified')
PY
sh -n packaging/install.sh packaging/mjwatchctl
