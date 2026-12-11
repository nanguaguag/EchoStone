# Work Order `V1-11`: Magisk/KSU Module Hardening & Xposed Bridge Verification

* **Status**: `TODO`
* **Modules**: `magisk-module/`, `:xposed-module`, `:app` (`ipc/`)
* **Depends On**: `V1-00`, `V1-05`

---

## 1. Objective

Harden the Magisk/KernelSU/APatch module scripts (`customize.sh`, optional `service.sh` Doze/boot-state helper), verify `privapp-permissions-echovault.xml` and `echovault-sysconfig.xml`, and add deterministic tests for `EchoBridgeProvider` kernel-UID authorization and `HookEntry`/`SystemServerHook` non-blocking contract.

## 2. Deliverables

1. **Magisk / KernelSU / APatch Scripts (`magisk-module/`)**:
   - Review and harden `customize.sh` (strict POSIX `sh`, clean permission setting for `priv-app`, `permissions/`, `sysconfig/`).
   - Add `magisk-module/service.sh` (strict POSIX `sh`, waiting `sys.boot_completed=1`, applying `dumpsys deviceidle whitelist +com.melonhu.echovault` safely if available, without breaking KernelSU/APatch or blocking boot).
   - Add `magisk-module/uninstall.sh` (POSIX `sh`, clean removal log).
2. **Xposed Bridge & Provider Hardening (`:xposed-module`, `ipc/EchoBridgeProvider.kt`)**:
   - Extract pure UID-authorization helper `isAuthorizedSystemUid(callingUid: Int): Boolean` (`callingUid % 100_000 == Process.SYSTEM_UID`) in `EchoBridgeProvider` so it is directly unit-testable.
   - Add `IpcBridgeClient.sendHeartbeatAsync(...)` helper inside `:xposed-module` executed off main/input thread via single background thread/handler (never blocking `system_server` main/input thread!).
   - Verify `:xposed-module` `build.gradle.kts` still pulls ZERO Compose/WorkManager/DB dependencies.
3. **Unit Tests & Archive Checks**:
   - Unit test `EchoBridgeProvider.isAuthorizedSystemUid` (`1000` -> true, `1001000` -> true, `10250` -> false, `0` -> false).
   - Validate all `.sh` files in `magisk-module/` with `sh -n`.
   - Build `packageMagiskModule` and assert ZIP contents via `unzip -l`.

## 3. Acceptance & Verification Commands

```bash
sh -n magisk-module/customize.sh && sh -n magisk-module/service.sh && sh -n magisk-module/uninstall.sh
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest :app:packageMagiskModule --no-daemon
unzip -l app/build/outputs/magisk/EchoVault-magisk-0.1.0-v1.zip
```

## 4. Commit Standard

Update `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(magisk,xposed): harden root module scripts and UID-verified IPC bridge [V1-11]`
