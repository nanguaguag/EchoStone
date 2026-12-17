#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
default_java_home=/Users/huzongyao/.jenv/versions/21.0.10
if [ -z "${JAVA_HOME:-}" ] && [ -d "$default_java_home" ]; then
    export JAVA_HOME="$default_java_home"
fi
if [ -n "${JAVA_HOME:-}" ]; then
    export PATH="$JAVA_HOME/bin:$PATH"
fi
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
pkg=com.melonhu.echovault
module=app/build/outputs/magisk/EchoVault-magisk-0.4.0-v4.zip

inspect_device() {
    adb devices >/dev/null
    local serial="$1" installed expected
    local device=(adb -s "$serial" shell)
    installed=$("${device[@]}" pm path "$pkg" | tr -d '\r' | sed -n '1s/^package://p')
    [[ "$installed" =~ ^/[a-zA-Z0-9_./=+~-]+\.apk$ ]] || { echo 'PENDING_DEVICE package unavailable'; return 1; }
    expected=$(unzip -p "$module" system/priv-app/EchoVault/EchoVault.apk | shasum -a 256 | awk '{print $1}')
    if "${device[@]}" sha256sum "$installed" | grep -q "^$expected "; then
        echo 'PASS installed APK matches audited module'
    else
        echo 'PENDING_PRIV_DEVICE installed APK differs or is unreadable'
    fi
    if "${device[@]}" pm list packages -s "$pkg" | tr -d '\r' | grep -Fxq "package:$pkg"; then
        echo 'Observed system package'
    fi
    if "${device[@]}" pidof "$pkg:guardian" >/dev/null; then echo 'Observed guardian process'; fi
    if "${device[@]}" dumpsys deviceidle whitelist | grep -F ",$pkg," >/dev/null; then echo 'Observed Doze exemption'; fi
    for op in RUN_IN_BACKGROUND RUN_ANY_IN_BACKGROUND; do
        if "${device[@]}" cmd appops get "$pkg" "$op" | grep -F "$op: allow" >/dev/null; then
            echo "Observed $op allow"
        else
            echo "PENDING_PRIV_DEVICE $op"
        fi
    done
    echo 'PENDING_DEVICE functional checks and PENDING_PRIV_DEVICE scope checks require separate evidence'
}

if [[ $# == 2 && "$1" == --inspect ]]; then
    inspect_device "$2"
    exit 0
fi
[[ $# == 0 ]] || { echo "Usage: $0 [--inspect SERIAL]" >&2; exit 2; }
bash -n scripts/verify_v4_device.sh
for f in magisk-module/*.sh; do sh -n "$f"; done
cmake -S native-audio-engine -B build-host -G Ninja
cmake --build build-host
ctest --test-dir build-host --output-on-failure --verbose
report=$(mktemp)
trap 'rm -f "$report"' EXIT
./gradlew :xposed-module:compileDebugKotlin :app:compileDebugKotlin :xposed-module:testDebugUnitTest --rerun \
    :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug \
    :xposed-module:dependencies --configuration debugRuntimeClasspath --no-daemon | tee "$report"
python3 - "$report" <<'PY'
import pathlib, re, sys
text = pathlib.Path(sys.argv[1]).read_text()
tree = text.split("debugRuntimeClasspath - ", 1)[1].split("\n\n", 1)[0]
deps = re.findall(r'--- ([^ ]+?:[^: ]+):', tree)
if sorted(deps) != sorted(["org.jetbrains.kotlin:kotlin-stdlib", "org.jetbrains:annotations"]):
    raise SystemExit("Unexpected Xposed runtime dependencies")
print("PASS Xposed runtime")
PY
python3 scripts/verify_v2_apks.py
./gradlew -PechoInstallId="$pkg" :app:packageMagiskModule --no-daemon
python3 scripts/verify_v2_apks.py --module "$module"
echo 'PENDING_DEVICE no device accessed during host checks'
