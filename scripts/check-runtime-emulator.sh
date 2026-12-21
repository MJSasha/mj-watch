#!/bin/sh
set -eu

module=$1
shards=$2
shard=$3
started="$RUNNER_TEMP/mjwatch-runtime-started"
device_lost="$RUNNER_TEMP/mjwatch-runtime-device-lost"
rm -f "$device_lost"
touch "$started"

record_runtime_exit() {
    [ "$1" -ne 0 ] || return 0
    # The emulator runner stops the device after this script exits. Check ADB while it is still running.
    [ "$(adb get-state 2>/dev/null || true)" != device ] || return 0
    if python3 - "$module/build/outputs/androidTest-results" "$started" <<'PY'
from pathlib import Path
import sys
import xml.etree.ElementTree as ET

started = Path(sys.argv[2]).stat().st_mtime
for report in Path(sys.argv[1]).rglob("TEST-*.xml"):
    if report.stat().st_mtime < started:
        continue
    for failure in ET.parse(report).iter("failure"):
        if failure.attrib or (failure.text or "").strip():
            sys.exit(1)
PY
    then
        echo "::warning::Emulator disconnected during runtime checks before a test failure was reported"
        touch "$device_lost"
    fi
}
trap 'record_runtime_exit "$?"' EXIT

echo "Emulator ready at $(date -u +%FT%TZ)"

if [ "$module" = core ]; then
    ./gradlew --profile --build-cache :core:connectedDebugAndroidTest :design-system:connectedDebugAndroidTest :app-mobile:assembleDebug :app-mobile:assembleDebugAndroidTest
    bash scripts/check-offline-emulator.sh
else
    case "$module" in
        app-mobile|app-tv)
            # The existing UI assertions use the Russian copy on both AVDs.
            ./gradlew --build-cache ":${module}:installDebug"
            package="dev.mjwatch.${module#app-}"
            if [ "${MJWATCH_FLAKY_HUNT:-0}" = 1 ]; then
                adb shell pm clear "$package" | grep -qx Success
                # Complete package-data-cleared broadcasts before restoring the app locale.
                timeout 30s adb shell am wait-for-broadcast-idle
            fi
            adb shell cmd locale set-app-locales "$package" --locales ru
            adb shell cmd locale get-app-locales "$package" | grep -F '[ru]'
            ;;
    esac
    ./gradlew --profile --build-cache ":${module}:connectedDebugAndroidTest" \
        "-Pandroid.testInstrumentationRunnerArguments.numShards=$shards" \
        "-Pandroid.testInstrumentationRunnerArguments.shardIndex=$shard"
fi

echo "Runtime checks passed at $(date -u +%FT%TZ)"
