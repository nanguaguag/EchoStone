#!/system/bin/sh
# Strict POSIX sh late-start helper for Magisk / KernelSU / APatch BusyBox ash.
# Applies Doze/AppOps exemptions and resurrects armed :guardian service on boot.
ev_module_dir=${0%/*}
ev_package=com.melonhu.echovault
ev_guardian_proc="${ev_package}:guardian"
ev_service="${ev_package}/com.melonhu.echovault.service.EchoKeepAliveService"
ev_service_short="${ev_package}/.service.EchoKeepAliveService"
ev_de_prefs="/data/user_de/0/${ev_package}/shared_prefs/echovault_de_boot_prefs.xml"
ev_receipt="$ev_module_dir/.deviceidle-added"

[ ! -f "$ev_module_dir/disable-doze-helper" ] || exit 0
command -v dumpsys >/dev/null 2>&1 || exit 0

(
  ev_attempts=0
  while [ "$(getprop sys.boot_completed 2>/dev/null)" != 1 ]; do
    [ "$ev_attempts" -lt 120 ] || exit 0
    ev_attempts=$((ev_attempts + 1))
    sleep 2
  done

  [ ! -f "$ev_module_dir/disable-doze-helper" ] || exit 0
  [ ! -f "$ev_module_dir/disable" ] && [ ! -f "$ev_module_dir/remove" ] || exit 0

  # Verify privileged /system/priv-app/EchoVault mount or privileged package flags.
  if [ ! -d /system/priv-app/EchoVault ] && \
     ! pm path "$ev_package" 2>/dev/null | grep -q '^package:/system/priv-app/'; then
    dumpsys package "$ev_package" 2>/dev/null | grep -Eq '(privateFlags|privatePkgFlags)=\[[^]]*PRIVILEGED' || exit 0
  fi

  # 1. Ensure Doze allowlist entry is active.
  ev_whitelist=$(dumpsys deviceidle whitelist 2>/dev/null) || ev_whitelist=""
  if ! printf '%s\n' "$ev_whitelist" | grep -Fq ",$ev_package,"; then
    ev_added=$(dumpsys deviceidle whitelist "+$ev_package" 2>/dev/null) || ev_added=""
    case "$ev_added" in
      *"Added: $ev_package"*) touch "$ev_receipt" ;;
    esac
  fi

  # 2. Ensure background execution AppOps are explicitly allowed.
  if command -v appops >/dev/null 2>&1; then
    appops set "$ev_package" RUN_IN_BACKGROUND allow >/dev/null 2>&1 || :
    appops set "$ev_package" RUN_ANY_IN_BACKGROUND allow >/dev/null 2>&1 || :
  fi

  # 3. If Guardian is armed in DE prefs and :guardian / EchoKeepAliveService is not running, launch it.
  if [ -r "$ev_de_prefs" ] && grep -Eq 'name=["'"'"']guardian_armed["'"'"'][[:space:]]+value=["'"'"']true["'"'"']' "$ev_de_prefs" 2>/dev/null; then
    ev_guardian_alive=0
    if command -v pidof >/dev/null 2>&1 && [ -n "$(pidof "$ev_guardian_proc" 2>/dev/null)" ]; then
      if dumpsys activity services "$ev_service" 2>/dev/null | grep -Fq "isForeground=true" || \
         dumpsys activity services "$ev_service_short" 2>/dev/null | grep -Fq "isForeground=true"; then
        ev_guardian_alive=1
      fi
    fi
    if [ "$ev_guardian_alive" -eq 0 ] && command -v am >/dev/null 2>&1; then
      am start-foreground-service -n "$ev_service" >/dev/null 2>&1 || \
        am startservice -n "$ev_service" >/dev/null 2>&1 || :
    fi
  fi
) </dev/null >/dev/null 2>&1 &
