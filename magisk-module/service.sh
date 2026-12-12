#!/system/bin/sh
# Optional late-start helper. Permanent system exemptions are supplied by sysconfig.
ev_module_dir=${0%/*}
ev_package=com.melonhu.echovault
ev_receipt="$ev_module_dir/.deviceidle-added"

[ -f "$ev_module_dir/enable-doze-helper" ] || exit 0
command -v dumpsys >/dev/null 2>&1 || exit 0

(
  ev_attempts=0
  while [ "$(getprop sys.boot_completed 2>/dev/null)" != 1 ]; do
    [ "$ev_attempts" -lt 120 ] || exit 0
    ev_attempts=$((ev_attempts + 1))
    sleep 2
  done

  [ -f "$ev_module_dir/enable-doze-helper" ] || exit 0
  [ ! -f "$ev_module_dir/disable" ] && [ ! -f "$ev_module_dir/remove" ] || exit 0
  if ! pm path "$ev_package" 2>/dev/null | grep -q '^package:/system/priv-app/'; then
    dumpsys package "$ev_package" 2>/dev/null | grep -Eq '(privateFlags|privatePkgFlags)=\[[^]]*PRIVILEGED' || exit 0
  fi

  ev_whitelist=$(dumpsys deviceidle whitelist 2>/dev/null) || exit 0
  if printf '%s\n' "$ev_whitelist" | grep -Fq ",$ev_package,"; then
    exit 0
  fi
  ev_added=$(dumpsys deviceidle whitelist "+$ev_package" 2>/dev/null) || exit 0
  case "$ev_added" in
    *"Added: $ev_package"*) touch "$ev_receipt" ;;
  esac
) </dev/null >/dev/null 2>&1 &
