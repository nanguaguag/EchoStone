#!/usr/bin/env bash
# Read-only snapshot. No install, microphone activation, root, test messages or power changes.
set -euo pipefail
pkg=com.melonhu.echodebug
adb_bin=${ADB:-adb}
serial=${1:-}
pending() { printf 'PENDING_DEVICE %s\n' "$1"; exit 2; }
fail() { printf 'FAIL %s\n' "$1" >&2; exit 1; }
command -v "$adb_bin" >/dev/null || pending "adb unavailable"
devices=$("$adb_bin" devices) || pending "cannot list devices"
if [[ -z "$serial" ]]; then
    serial=$(awk '$2=="device" && $1 !~ /^emulator-/ {print $1}' <<<"$devices")
fi
[[ -n "$serial" && "$serial" != *$'\n'* && "$serial" != emulator-* ]] || pending "select one physical serial"
awk -v s="$serial" '$1==s && $2=="device" {ok=1} END {exit !ok}' <<<"$devices" || pending "offline"
device() { "$adb_bin" -s "$serial" "$@"; }
packages=$(device shell pm list packages com.melonhu.echo | tr -d '\r')
grep -Fxq "package:$pkg" <<<"$packages" || pending "EchoDebug missing"
grep -Fxq 'package:com.melonhu.echovault' <<<"$packages" || pending "V1 coexistence unconfirmed"
printf 'PASS both IDs installed\n'
details=$(device shell dumpsys package "$pkg")
grep -Fq "$pkg.bridge" <<<"$details" || fail "bridge missing"
if grep -q 'android.permission.RECORD_AUDIO: granted=true' <<<"$details"; then
    printf 'Microphone permission granted. Check active usage separately.\n'
else
    printf 'Microphone permission not granted\n'
fi
for permission in CAPTURE_AUDIO_OUTPUT CONTROL_INCALL_EXPERIENCE; do
    if ! grep -q "android.permission.$permission: granted=true" <<<"$details"; then
        printf 'PENDING_PRIV_DEVICE %s\n' "$permission"
    fi
done
allowlist=$(device shell dumpsys deviceidle whitelist)
grep -Fq ",$pkg," <<<"$allowlist" || printf 'PENDING_PRIV_DEVICE Doze allowlist\n'
uid_line=$(device shell pm list packages -U "$pkg" | tr -d '\r')
app_uid=$(awk -v p="package:$pkg" '$1==p {sub(/^uid:/,"",$2); print $2}' <<<"$uid_line")
[[ "$app_uid" =~ ^[0-9]+$ ]] || pending "app UID unavailable"
# Read only EchoDebug's UID. Never echo or persist raw lines.
if ! logs=$(device logcat -d --uid="$app_uid" -v raw -s EchoVaultCapture:I EchoVaultPolicy:I \
    EchoVaultVerify:I EchoBridgeProvider:I EchoVaultNative:I EchoVaultJni:I '*:S'); then
    pending "UID-filtered logs unavailable"
fi
if grep -Eiq 'transcript|pcm[=:]|<\||[.](opus|wav)|[0-9]{10,}|-?[0-9]{1,3}[.][0-9]{3,} *, *-?[0-9]' <<<"$logs"; then
    fail "sensitive marker in app logs (redacted)"
fi
if [[ -z "$logs" ]]; then printf 'PENDING_DEVICE no matching log samples\n'; fi
grep -Fq 'SystemBridge heartbeat received' <<<"$logs" || printf 'PENDING_PRIV_DEVICE bridge heartbeat\n'
if ! cache=$(device shell run-as "$pkg" find cache code_cache -type f 2>/dev/null); then
    pending "private cache inaccessible"
fi
if grep -Eiq '[.](opus|wav|pcm|raw|txt)([.]part)?[[:space:]]*$' <<<"$cache"; then
    fail "potential plaintext in cache (redacted)"
fi
printf 'PASS cache filename scan\n'
if device shell run-as "$pkg" test -s files/ce_files/vault/db/vault.db; then
    printf 'PASS CE database present\n'
else
    printf 'PENDING_DEVICE CE database unavailable\n'
fi
battery=$(device shell dumpsys battery)
ai=$(device shell "pidof $pkg:ai || true" | tr -d '\r')
if [[ -n "$ai" ]]; then
    owner=$(device shell "pidof $pkg || true" | tr -d '\r')
    [[ "$ai" != "$owner" ]] || fail "AI shares main PID"
    if ! grep -Eiq 'powered: true' <<<"$battery"; then
        printf 'PENDING_DEVICE cached :ai process on battery, inspect execution counters\n'
    else
        printf 'Separate :ai PID observed on external power\n'
    fi
else
    printf 'No :ai process at snapshot\n'
fi
printf 'PENDING_DEVICE unplug cancellation and flash persistence need dedicated fixtures\n'
printf 'PENDING_PRIV_DEVICE VOICE_CALL and physical key gestures\n'
services=$(device shell dumpsys activity services "$pkg")
if grep -Fq 'EchoKeepAliveService' <<<"$services"; then
    printf 'CHECK EchoDebug Guardian service present\n'
else
    printf 'PASS no EchoDebug Guardian service observed\n'
fi
# Only numeric debug results are read. Absence is never reported as a benchmark pass.
metrics=$(device shell run-as "$pkg" cat shared_prefs/v2_metrics.xml 2>/dev/null || true)
metric() {
    sed -n "s/.*name=\"$1\" value=\"\\([0-9]*\\)\".*/\\1/p" <<<"$metrics" | tr -d '\r'
}
check_below() {
    local value
    value=$(metric "$1")
    if [[ ! "$value" =~ ^[0-9]+$ ]]; then
        printf 'PENDING_DEVICE %s\n' "$1"
    elif ((value >= $2)); then
        fail "$1 outside target"
    else
        printf 'PASS last %s=%s\n' "$1" "$value"
    fi
}
check_below search_ms 100
main_metrics=$metrics
metrics=$(device shell run-as "$pkg" cat shared_prefs/guardian_metrics.xml 2>/dev/null || true)
check_below sos_first_ms 5000
printf 'Guardian notification deletion result (1 complete, 0 failed): %s\n' "$(metric shred_completed)"
metrics=$main_metrics
if [[ $(metric asr_audio_ms) == 3600000 ]]; then
    check_below asr_wall_ms 300000
else
    printf 'PENDING_DEVICE exact one-hour ASR fixture\n'
fi
case $(metric shred_completed) in
    1) printf 'PASS last shred operation completed, inspect fixture separately\n' ;;
    0) fail "shred incomplete" ;;
    *) printf 'PENDING_DEVICE shred fixture\n' ;;
esac
# This is a separate, explicitly invoked disposable fixture, never a live vault benchmark.
probe=$(device shell run-as "$pkg" cat shared_prefs/vault_probe.xml 2>/dev/null || true)
if grep -q 'name="passed" value="false"' <<<"$probe"; then
    fail "last synthetic vault probe"
elif grep -q 'name="passed" value="true"' <<<"$probe"; then
    metrics=$probe
    check_below p95_us 100000
    printf 'PASS last synthetic migration, AES seek, FTS and purge fixture, median_us=%s\n' "$(metric median_us)"
else
    printf 'PENDING_DEVICE synthetic vault probe\n'
fi
