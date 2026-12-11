#!/system/bin/sh
ev_module_dir=${0%/*}
ev_package=com.melonhu.echovault
ev_receipt="$ev_module_dir/.deviceidle-added"

if [ -f "$ev_receipt" ] && command -v dumpsys >/dev/null 2>&1; then
  dumpsys deviceidle whitelist "-$ev_package" >/dev/null 2>&1 || :
fi
if command -v log >/dev/null 2>&1; then
  log -t EchoVaultModule 'Overlay removal requested; app storage preserved' >/dev/null 2>&1 || :
fi
exit 0
