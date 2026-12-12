# Work Order `V3-03`: RFC 3161 TSA Evidence Anchoring, App Lock, Launcher Disguise & Duress Wipe

* **Status**: `TODO`
* **Modules**: `:app` (`crypto/`, `storage/`, `ui/`, `AndroidManifest.xml`)
* **Depends On**: `V3-01`

---

## 1. Objective

Add cryptographic tamper-evident timestamping (`RFC 3161 TSA` / `OpenTimestamps`) for critical pinned evidence segments (`sha256_hex`), plus physical-access defenses: Biometric App Lock, launcher icon disguise (`activity-alias`), and a Decoy/Duress PIN that cleanly wipes sensitive local keys and indices on entry.

---

## 2. Deliverables

1. **RFC 3161 TSA / OpenTimestamps Proof Manager (`crypto/EvidenceAnchorManager.kt`)**:
   - Compute and persist `sha256_hex` for pinned/dispute segments (over both sealed `.opus.enc` and authenticated OggOpus payload stream).
   - Build minimal ASN.1 DER `TimeStampReq` (`SHA-256`) and verify `TimeStampResp` token integrity/nonce/messageImprint locally, storing `.tsr` proof bytes in CE metadata (`evidence_proofs` table or CE proof store) ONLY on explicit user action (never unattended).
   - Support offline proof export (`.opus.enc` / `.opus` + `.tsr` verification bundle) with explicit user confirmation.
2. **Biometric App Lock & Launcher Disguise (`ui/AppLockGate.kt`, `AndroidManifest.xml`)**:
   - Add `androidx.biometric` (exact verified version in `gradle/libs.versions.toml`) opt-in App Lock gating `MainActivity` / `MemoryScreen` on foreground resume, with `FLAG_SECURE` retained.
   - Add `activity-alias` launcher entries (default EchoVault vs disguised System Diagnostics / Calculator entry) toggled cleanly via `PackageManager.setComponentEnabledSetting`.
3. **Duress / Decoy Wipe PIN (`crypto/DuressWipeManager.kt`)**:
   - Allow configuring a separate decoy PIN (stored as salted PBKDF2/Argon2 hash in DE/CE config, never plaintext).
   - Entering the decoy PIN destroys CE vault keys (`keys.v1`, `db.key`), unlinks/overwrites `vault.db` and staged/hot `.opus.enc` files via `StorageTierManager` + `RecentAudioShredder`, and drops cleanly into an empty decoy screen without crashing or hanging the UI thread.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/EvidenceAndDuressTest.kt`)**:
   - Test `TimeStampReq` DER encoding, nonce/imprint mismatch rejection, and SHA-256 evidence verification.
   - Test decoy PIN verification, non-collision with normal PIN/biometric, and complete CE key/index teardown on duress trigger.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(crypto,ui): add RFC 3161 evidence anchoring, app lock, disguise, and duress wipe [V3-03]`
