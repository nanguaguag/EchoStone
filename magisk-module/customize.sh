#!/system/bin/sh
# Strict POSIX sh for Magisk / KernelSU / APatch BusyBox ash

ui_print "- Installing EchoStone Privileged Core"

case "${API:-}" in
  ''|*[!0-9]*) abort "! Cannot determine Android API level" ;;
esac
[ "$API" -ge 29 ] || abort "! EchoStone requires Android 10 (API 29) or newer"
[ -n "${MODPATH:-}" ] && [ -d "$MODPATH/system" ] || abort "! Missing EchoStone overlay directory"

case "${ARCH:-}" in
  arm64) ev_lib_dir="system/priv-app/EchoVault/lib/arm64" ;;
  x64)   ev_lib_dir="system/priv-app/EchoVault/lib/x86_64" ;;
  *)     abort "! Unsupported device architecture for EchoStone: ${ARCH:-unknown}" ;;
esac

for ev_file in \
  system/priv-app/EchoVault/EchoVault.apk \
  system/etc/permissions/privapp-permissions-echovault.xml \
  system/etc/sysconfig/echovault-sysconfig.xml \
  service.sh uninstall.sh
do
  [ -s "$MODPATH/$ev_file" ] || abort "! Missing module entry: $ev_file"
done

[ -d "$MODPATH/$ev_lib_dir" ] || abort "! Missing native library directory: $ev_lib_dir"
for ev_so in \
  libechovault_jni.so \
  libc++_shared.so \
  libsqlcipher.so \
  libsherpa-onnx-jni.so \
  libonnxruntime.so \
  libechovault_llm.so \
  libechovault_search.so
do
  [ -s "$MODPATH/$ev_lib_dir/$ev_so" ] || abort "! Missing native library: $ev_lib_dir/$ev_so"
done

set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm_recursive "$MODPATH/$ev_lib_dir" 0 0 0755 0755
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- Privileged permissions configured for com.melonhu.echovault"
ui_print "- Reboot required to activate /system/priv-app overlay"
