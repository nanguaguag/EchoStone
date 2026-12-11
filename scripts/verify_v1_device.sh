#!/usr/bin/env bash
set -euo pipefail

package=com.melonhu.echovault
serial=
soak_dir=
interval=900
soak_seconds=604800
adb_bin=${ADB:-adb}
if [[ -z ${ADB:-} && -n ${ANDROID_HOME:-} && -x "$ANDROID_HOME/platform-tools/adb" ]]; then
    adb_bin="$ANDROID_HOME/platform-tools/adb"
fi

usage() {
    printf '%s\n' 'Usage: verify_v1_device.sh [--serial DEVICE] [--soak NEW_DIRECTORY] [--interval SECONDS]' \
        'The default run checks the attached device and current EchoVault logs.' \
        'With --soak, record seven days of battery and service samples in a new directory.'
}

while (($#)); do
    case "$1" in
        --serial) serial=${2:?Missing device serial}; shift 2 ;;
        --soak) soak_dir=${2:?Missing output directory}; shift 2 ;;
        --interval) interval=${2:?Missing sampling interval}; shift 2 ;;
        -h|--help) usage; exit 0 ;;
        *) printf 'Unknown argument %s\n' "$1" >&2; usage >&2; exit 1 ;;
    esac
done
if [[ ! "$interval" =~ ^[1-9][0-9]{0,4}$ ]] || ((interval > 86400)); then
    printf 'Sampling interval must be an integer from 1 to 86400 seconds.\n' >&2
    exit 1
fi
if ! command -v "$adb_bin" >/dev/null 2>&1; then
    printf 'PENDING_DEVICE: adb is unavailable. Set ADB or ANDROID_HOME.\n' >&2
    exit 2
fi

device_list=$("$adb_bin" devices) || { printf 'PENDING_DEVICE: adb cannot list devices.\n'; exit 2; }
if [[ -z "$serial" ]]; then
    active_devices=$(printf '%s\n' "$device_list" | awk '$2 == "device" && $1 !~ /^emulator-/ {print $1}')
    device_count=$(printf '%s\n' "$active_devices" | awk 'NF {n++} END {print n+0}')
    if ((device_count != 1)); then
        printf 'PENDING_DEVICE: expected one connected physical device. Use --serial to select a device.\n'
        exit 2
    fi
    serial=$active_devices
fi

device() {
    "$adb_bin" -s "$serial" "$@"
}

if ! printf '%s\n' "$device_list" | awk -v target="$serial" '$1 == target && $2 == "device" {ok=1} END {exit !ok}'; then
    printf 'PENDING_DEVICE: the selected device is offline or unauthorized.\n'
    exit 2
fi
if [[ "$serial" == emulator-* || "$(device shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]; then
    printf 'PENDING_DEVICE: selected target is an emulator.\n'
    exit 2
fi

printf '\nDevice and privileges\n'
sdk=$(device shell getprop ro.build.version.sdk | tr -d '\r')
printf 'Android SDK %s\n' "$sdk"
package_dump=$(device shell dumpsys package "$package")
blocked=0
if grep -Eq '(privateFlags|privatePkgFlags)=\[[^]]*\bPRIVILEGED\b' <<< "$package_dump"; then
    printf 'Package has the privileged system flag.\n'
else
    printf 'PENDING_DEVICE: package is missing the privileged system flag.\n'
    blocked=1
fi
for permission in CAPTURE_AUDIO_OUTPUT CONTROL_INCALL_EXPERIENCE; do
    if grep -Eq "android\.permission\.$permission: granted=true([,[:space:]]|$)" <<< "$package_dump"; then
        printf '%s granted\n' "$permission"
    else
        printf 'PENDING_DEVICE: %s unavailable.\n' "$permission"
        blocked=1
    fi
done

printf '\nDoze and Direct Boot\n'
whitelist=$(device shell dumpsys deviceidle whitelist | tr -d '\r')
if grep -Eq "(^|,)com\.melonhu\.echovault(,|$)" <<< "$whitelist"; then
    printf 'EchoVault is on the Doze allowlist.\n'
else
    printf 'Doze allowlist entry is absent.\n'
fi
if grep -Eq 'DIRECT_BOOT_AWARE|DirectBootAware' <<< "$package_dump"; then
    printf 'Package has Direct Boot aware components.\n'
else
    printf 'Direct Boot component flag was unavailable in dumpsys.\n'
fi
user_state=$(device shell am get-started-user-state 0 2>/dev/null | tr -d '\r' || true)
case "$user_state" in
    RUNNING_LOCKED|RUNNING_UNLOCKED|RUNNING_UNLOCKING) printf 'Primary user state %s\n' "$user_state" ;;
    *) printf 'Primary user state unavailable from this Android build.\n' ;;
esac

printf '\nLogcat privacy\n'
capture_logs() {
    device logcat -d -v raw -s EchoVaultCapture:I EchoVaultPolicy:I EchoVaultVerify:I \
        EchoBridgeProvider:I EchoVaultModule:I EchoVaultNative:I EchoVaultJni:I '*:S'
}
logs=$(capture_logs)
if grep -Eq '(^|[^0-9])(\+?[0-9][ .()\-]?){10,15}([^0-9]|$)|(^|[^0-9])[0-9]{3}[-. ][0-9]{4}([^0-9]|$)' <<< "$logs"; then
    printf 'FAIL: a phone-number-like value was found in EchoVault logs.\n'
    exit 1
fi
if [[ -n "$logs" ]]; then
    printf 'No phone-number-like values detected in the available EchoVault tags.\n'
else
    printf 'PENDING_DEVICE: exercise capture and repeat the scan to obtain log evidence.\n'
fi

printf '\nLive scenarios\n'
printf '%s\n' \
    'PENDING_DEVICE: document a consented cellular call and the resulting indexed Opus segment.' \
    'PENDING_DEVICE: measure mic contention, speaker/headset routing, and capture across locked boot.' \
    'PENDING_DEVICE: collect the seven-day power and stability samples.'
if ((blocked)); then exit 2; fi
if [[ -z "$soak_dir" ]]; then exit 0; fi

mkdir "$soak_dir"
samples="$soak_dir/samples.tsv"
printf 'utc_time\tepoch_s\tlevel_pct\tcharge_counter_uah\tac_power\tusb_power\twireless_power\tguardian_running\tuptime_s\n' > "$samples"

sample() {
    local battery services uptime
    battery=$(device shell dumpsys battery | tr -d '\r') || return 1
    services=$(device shell dumpsys activity services "$package") || return 1
    uptime=$(device shell cat /proc/uptime | awk '{print int($1)}') || return 1
    local running=0
    if grep -q "$package/.service.EchoKeepAliveService" <<< "$services"; then running=1; fi
    local values
    values=$(awk -F: '
        {key=$1; value=$2; gsub(/^[ \t]+|[ \t]+$/, "", key); gsub(/^[ \t]+|[ \t]+$/, "", value)}
        key == "level" || key == "Charge counter" || key == "AC powered" || key == "USB powered" || key == "Wireless powered" {
            x[key]=value
        }
        END {printf "%s\t%s\t%s\t%s\t%s", x["level"], x["Charge counter"],
             x["AC powered"], x["USB powered"], x["Wireless powered"]}' <<< "$battery")
    printf '%s\t%s\t%s\t%s\t%s\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$(date +%s)" "$values" "$running" "$uptime"
}

printf 'Sampling for seven days into %s\n' "$samples"
started=$(date +%s)
while true; do
    if measurement=$(sample); then
        printf '%s\n' "$measurement" >> "$samples"
    else
        printf '%s\t%s\t\t\t\t\t\t\t\n' "$(date -u '+%Y-%m-%dT%H:%M:%SZ')" "$(date +%s)" >> "$samples"
    fi
    elapsed=$(( $(date +%s) - started ))
    if ((elapsed >= soak_seconds)); then break; fi
    remaining=$((soak_seconds - elapsed))
    wait_for=$interval
    if ((remaining < wait_for)); then wait_for=$remaining; fi
    sleep "$wait_for"
done
printf 'Seven-day sample window ended. Review device gaps, unplugged power samples, and manual scenarios.\n'
