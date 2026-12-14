#!/system/bin/sh
# Strict POSIX sh for Magisk / KernelSU / APatch BusyBox ash

ui_print "- Installing EchoStone Privileged Core"

case "${API:-}" in
  ''|*[!0-9]*) abort "! Cannot determine Android API level" ;;
esac
[ "$API" -ge 29 ] || abort "! EchoStone requires Android 10 (API 29) or newer"
[ -n "${MODPATH:-}" ] && [ -d "$MODPATH/system" ] || abort "! Missing EchoStone overlay directory"

for ev_file in \
  system/priv-app/EchoVault/EchoVault.apk \
  system/etc/permissions/privapp-permissions-echovault.xml \
  system/etc/sysconfig/echovault-sysconfig.xml \
  service.sh uninstall.sh
do
  [ -s "$MODPATH/$ev_file" ] || abort "! Missing module entry: $ev_file"
done

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- Privileged permissions configured for com.melonhu.echovault"
ui_print "- Reboot required to activate /system/priv-app overlay"
