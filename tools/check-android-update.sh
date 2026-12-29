#!/usr/bin/env bash
# Run only on a fresh, disposable GitHub runner emulator after :app:assembleDebug.
set -euo pipefail
cd "$(dirname "$0")/.."
fail() { echo "Android migration check: $*" >&2; exit 1; }
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]] ||
    fail "only a disposable GitHub-hosted runner is supported"
ANDROID_SERIAL="$(adb get-serialno)"
export ANDROID_SERIAL
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]] || fail "expected an emulator"
[[ "$(adb shell -T getprop ro.kernel.qemu)" == 1 || "$(adb shell -T getprop ro.boot.qemu)" == 1 ]] ||
    fail "device does not identify itself as an emulator"
[[ "$(adb shell -T am get-current-user)" == 0 ]] || fail "expected primary user"
[[ "$(adb shell -T getprop sys.boot_completed)" == 1 ]] || fail "boot not completed"

pkg=com.dpsmpx.dptasker.debug
legacy="/data/user_de/0/$pkg/databases"
db=private-tasker.db
installed=$(adb shell -T pm list packages -u "$pkg")
[[ -z "$installed" ]] || fail "refusing to overwrite an existing package"
adb install -g app/build/outputs/apk/debug/app-debug.apk
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
app() { adb shell -T run-as "$pkg" "$@"; }
# adb shell joins argv with spaces. Preserve the quotes for the on-device shell.
app_sh() { app sh -c "'$1'"; }
diagnose() {
    echo 'Checking device and credential database directories' >&2
    app ls -l "$legacy" databases >&2 || true
    adb logcat -d -b crash -t 80 >&2 || true
}
trap diagnose ERR

echo 'Seeding device-protected schema 3 with outstanding WAL transaction'
python3 tools/android-update-fixture.py seed "$tmp"
app mkdir -p "$legacy"
for file in tasker.db tasker.db-wal; do
    app_sh "cat > $legacy/$file" < "$tmp/$file"
    app cat "$legacy/$file" | cmp - "$tmp/$file"
done

for pass in 1 2; do
    echo "Starting DP Tasker (pass $pass)"
    adb shell -T am start -W -n "$pkg/com.dpsmpx.dptasker.MainActivity"
    for attempt in {1..60}; do
        if app_sh "test -s databases/$db && ! test -e $legacy/tasker.db"; then break; fi
        sleep 1
    done
    # Ensure the process survives the first Room queries after each launch.
    sleep 3
    adb shell -T pidof "$pkg"
    adb shell -T am force-stop "$pkg"
    files=$(app ls -1 "$legacy")
    if [[ "$files" == *tasker.db* ]]; then
        diagnose
        fail "device-protected copy still present"
    fi
    mkdir "$tmp/$pass"
    app cat "databases/$db" > "$tmp/$pass/$db"
    if app_sh "test -s databases/$db-wal"; then
        app cat "databases/$db-wal" > "$tmp/$pass/$db-wal"
    fi
    python3 tools/android-update-fixture.py verify "$tmp/$pass"
done
