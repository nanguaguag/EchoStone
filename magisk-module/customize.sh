#!/system/bin/sh
# Strict POSIX sh for Magisk / KernelSU / APatch BusyBox ash

SKIPUNZIP=0

ui_print "- Installing EchoVault Privileged Core"

if [ "$API" -lt 29 ]; then
  abort "! EchoVault requires Android 10 (API 29) or newer"
fi

if [ ! -f "$MODPATH/system/priv-app/EchoVault/EchoVault.apk" ]; then
  ui_print "! Warning: EchoVault.apk not bundled in module ZIP"
fi

set_perm_recursive "$MODPATH" 0 0 0755 0644

if [ -d "$MODPATH/system/priv-app/EchoVault" ]; then
  set_perm "$MODPATH/system/priv-app/EchoVault" 0 0 0755
fi

if [ -f "$MODPATH/system/priv-app/EchoVault/EchoVault.apk" ]; then
  set_perm "$MODPATH/system/priv-app/EchoVault/EchoVault.apk" 0 0 0644
fi

if [ -f "$MODPATH/system/etc/permissions/privapp-permissions-echovault.xml" ]; then
  set_perm "$MODPATH/system/etc/permissions/privapp-permissions-echovault.xml" 0 0 0644
fi

ui_print "- Privileged permissions configured for com.melonhu.echovault"
ui_print "- Reboot required to activate /system/priv-app overlay"
