#!/usr/bin/env bash
set -euo pipefail

module=$1
reports="$module/build/outputs/androidTest-results"
summary=${GITHUB_STEP_SUMMARY:-/dev/stdout}
root=flaky-hunter-results
passed=0
failed=0
{
    echo "| $module ($3/$2) | Result |"
    echo '| --- | --- |'
} >> "$summary"

for attempt in {1..5}; do
    mkdir -p "$root/$attempt"
    if (( attempt > 1 )) && [[ "$module" == app-mobile ]]; then
        # Phone UI shards change system keyboard and rotation state.
        adb reboot
        timeout 120s bash -c '
            adb wait-for-disconnect && adb wait-for-device || exit 1
            until [[ $(adb shell getprop sys.boot_completed) == 1 ]]; do sleep 2; done
        '
        adb shell wm dismiss-keyguard
    fi
    rm -rf "$reports"
    if MJWATCH_FLAKY_HUNT=1 sh scripts/check-runtime-emulator.sh "$@" 2>&1 | tee "$root/$attempt/run.log"; then
        passed=$((passed + 1))
        result=passed
    else
        failed=$((failed + 1))
        result=failed
        adb logcat -d -t 4000 > "$root/$attempt/logcat.txt" 2>&1 || true
    fi
    if [[ -d "$reports" ]]; then
        cp -R "$reports" "$root/$attempt/"
    fi
    echo "| $attempt | $result |" >> "$summary"
done

if (( passed && failed )); then
    echo 'Mixed results on this revision. See the per-attempt logs and test reports.' >> "$summary"
fi
if (( failed )); then
    python3 - "$root" >> "$summary" <<'PY'
from collections import defaultdict
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

passed, failed = defaultdict(set), defaultdict(set)
for attempt in sorted(Path(sys.argv[1]).iterdir()):
    for report in attempt.rglob("TEST-*.xml"):
        for case in ET.parse(report).iter("testcase"):
            if case.find("skipped") is not None:
                continue
            name = f"{case.get('classname')}.{case.get('name')}"
            results = failed if case.find("failure") is not None or case.find("error") is not None else passed
            results[name].add(attempt.name)

for name in sorted(passed.keys() & failed.keys()):
    print(f"- `{name}` passed in {', '.join(sorted(passed[name]))} and failed in {', '.join(sorted(failed[name]))}.")
PY
fi
(( failed == 0 ))
