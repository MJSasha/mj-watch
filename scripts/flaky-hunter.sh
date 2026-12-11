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
(( failed == 0 ))
