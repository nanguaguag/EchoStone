# Work Order `V2-01`: Hot Vault `AES-256-GCM` Chunk Crypto & Direct Boot DE Asymmetric Sealing

* **Status**: `TODO`
* **Module**: `:app` (`crypto/`, `storage/`, `audio/`, `core/ports/`)
* **Depends On**: `V1-12`

---

## 1. Objective

Implement `HotVaultCryptoPort` to protect audio payloads at rest across both storage tiers:
1. **CE Hot Vault**: Hardware-backed Android Keystore KEK wrapping a random data-encryption key (DEK) for chunked `AES-256-GCM` encryption (`.opus.enc`), supporting random-access frame/chunk decryption without writing plaintext temp files to disk.
2. **Direct Boot DE Staging**: Asymmetric public-key sealing (`X25519` or `EC` P-256 ECIES envelope + `AES-256-GCM`) using a public key stored in DE (`de_files/config/`) before unlock, while the private unsealing key stays CE/Keystore-protected until `USER_UNLOCKED`.

---

## 2. Deliverables

1. **Chunked AEAD Format & CE Keystore Wrapper (`crypto/ChunkedAesGcmCipher.kt`, `crypto/HotVaultKeyManager.kt`)**:
   - Define a versioned `.opus.enc` binary format (magic header, chunk size e.g. `64 KiB`, 12-byte deterministic/random nonce per chunk + chunk index in AAD, 16-byte GCM tag) supporting both streaming seal and byte-offset/chunk seek decryption.
   - Generate and store the master Keystore `AES/GCM/NoPadding` key (`userAuthenticationRequired` configurable, unlocked-device gated) and wrapped DEK in CE storage (`ce_files/vault/`). Never hardcode keys, salts, or IVs.
   - Implement `HotVaultCryptoPort` cleanly and maintain read compatibility with legacy unencrypted V1 `.opus` files in `ce_files/vault/audio/`.
2. **DE Public-Key Asymmetric Sealing (`crypto/DeSealingEnvelope.kt`)**:
   - Generate an asymmetric keypair once after first unlock: store the public key in `de_files/config/` and seal the private key inside CE/Keystore.
   - Implement `sealDeSegment(plainPath, sealedPath)` (ephemeral keypair + ECDH/HKDF + `AES-256-GCM`) usable in Direct Boot prior to `USER_UNLOCKED`, and `unsealToCeEncrypted(...)` run during `StorageTierManager` unlock migration.
3. **Publisher & Migration Wiring (`audio/SegmentPublisher.kt`, `storage/StorageTierManager.kt`, `storage/SegmentRecord.kt`)**:
   - Seal finalized `.opus` capture files atomically (into `.opus.enc` in CE or DE-sealed `.opus.enc` in staging) and delete plaintext capture files via atomic replace/unlink after `fsync`.
   - Keep `SegmentRecord` / `SqliteSegmentStore` `relativePath` rules and `RetentionCleaner` compatible with both `.opus` and `.opus.enc`.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/HotVaultCryptoTest.kt`)**:
   - Round-trip streaming encrypt + arbitrary chunk-seek decrypt test.
   - Tampered ciphertext / mismatched chunk index AAD / truncated tag rejection tests.
   - DE public-key seal while locked -> private-key unseal + CE re-seal after unlock simulation (verifying DE public key alone cannot decrypt sealed bytes!).

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/INTERFACES.md`, `docs/DECISIONS.md` (if ADR added), `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(crypto): implement AES-256-GCM chunk vault and Direct Boot DE sealing [V2-01]`
