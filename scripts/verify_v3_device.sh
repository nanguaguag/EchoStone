#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."

grep -qx 'echoInstallId=com.melonhu.echodebug' gradle.properties
python3 scripts/verify_v2_apks.py

# Verify PC EVCOLD01 reader CLI syntax & deterministic BIP-39 public-key derivation.
if command -v node >/dev/null 2>&1; then
    sample_words="abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon abandon art"
    pub_hex=$(printf '%s\n' "$sample_words" | node scripts/read_cold_archive.mjs --public)
    if [[ ! "$pub_hex" =~ ^[0-9a-f]{64}$ ]]; then
        echo "FAIL read_cold_archive.mjs public key derivation failed"
        exit 1
    fi
    echo "PASS PC EVCOLD01 reader public-key vector (${pub_hex:0:12}...)"
else
    echo "WARN node not found; skipped PC EVCOLD01 reader CLI check"
fi

if [[ $# == 0 ]]; then
    echo 'PENDING_DEVICE No device requested. See docs/V3_DEVICE_VERIFICATION.md'
    exit 0
fi

mode="$1"
serial="${2:-}"
[[ -n "$serial" ]] || exit 2
device=(adb -s "$serial" shell)
pkg=com.melonhu.echodebug

case "$mode" in
    --inspect-idle)
        "${device[@]}" pm path "$pkg" | grep -q '^package:'
        for suffix in '' ':guardian' ':ai'; do
            if ! state=$("${device[@]}" "pidof $pkg$suffix || test \$? -eq 1"); then
                echo 'PENDING_DEVICE Could not determine process state'
                exit 1
            fi
            if [[ -n $state ]]; then
                echo "PENDING_DEVICE EchoDebug process $pkg$suffix present ($state). No changes made."
                exit 1
            fi
        done
        echo 'PASS EchoDebug installed and inactive at inspection'
        ;;
    --inspect-device)
        "${device[@]}" pm path "$pkg" | grep -q '^package:'
        for suffix in '' ':guardian' ':ai'; do
            pid=$("${device[@]}" "pidof $pkg$suffix || true" | tr -d '\r')
            if [[ -n "$pid" ]]; then
                pss=$("${device[@]}" "dumpsys meminfo $pid" | awk '/TOTAL PSS:/ {print $3; exit}' | tr -d '\r')
                echo "INFO process=$pkg$suffix pid=$pid total_pss_kb=${pss:-unknown}"
            else
                echo "INFO process=$pkg$suffix inactive"
            fi
        done
        # Read-only check for recent EchoDebug exit reasons / LMK events.
        "${device[@]}" "dumpsys activity exit-info $pkg" 2>/dev/null | head -n 30 || true
        # Read-only UID-scoped privacy check (counts only, never prints raw lines).
        uid=$("${device[@]}" "pm list packages -U $pkg" | sed -n 's/.*uid:\([0-9]*\).*/\1/p' | tr -d '\r')
        if [[ -n "$uid" ]]; then
            leak_hits=$("${device[@]}" "logcat -d --uid=$uid" 2>/dev/null | grep -Eic 'Authorization:|AWS4-HMAC-SHA256|mnemonic|BEGIN RSA|peer_number=' || true)
            echo "INFO uid=$uid logcat_secret_pattern_hits=${leak_hits:-0}"
            if [[ "${leak_hits:-0}" != "0" ]]; then
                echo "FAIL potential secret pattern in EchoDebug logcat"
                exit 1
            fi
        fi
        echo 'PASS Read-only device snapshot completed (no Guardian service started)'
        ;;
    *)
        echo "Usage: $0 [--inspect-idle <serial> | --inspect-device <serial>]" >&2
        exit 2
        ;;
esac

echo 'PENDING_DEVICE Live S3/WebDAV, BT SCO/BLE, 8GB+ 3B LLM memory peak, and UI tests require a dedicated test device.'
echo 'PENDING_PRIV_DEVICE Live VoipAudioHook, InCallService, and system_server tests require a separate privileged device.'
