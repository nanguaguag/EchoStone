#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
grep -qx 'echoInstallId=com.melonhu.echodebug' gradle.properties
python3 scripts/verify_v2_apks.py
if [[ $# == 0 ]]; then
    echo 'PENDING_DEVICE No device requested. See docs/V3_DEVICE_VERIFICATION.md'
    exit 0
fi
[[ $# == 2 && $1 == --inspect-idle && -n $2 ]] || exit 2
device=(adb -s "$2" shell)
pkg=com.melonhu.echodebug
"${device[@]}" pm path "$pkg" | grep -q '^package:'
for suffix in '' ':guardian' ':ai'; do
    if ! state=$("${device[@]}" "pidof $pkg$suffix || test \$? -eq 1"); then
        echo 'PENDING_DEVICE Could not determine process state'
        exit 1
    fi
    if [[ -n $state ]]; then
        echo 'PENDING_DEVICE EchoDebug process present. No changes made.'
        exit 1
    fi
done
echo 'PASS EchoDebug installed and inactive at inspection'
echo 'PENDING_DEVICE Functional, privacy and resource checks require a dedicated test device.'
echo 'PENDING_PRIV_DEVICE System integration requires a separate privileged device.'
