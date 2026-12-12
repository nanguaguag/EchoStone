# Work Order `V3-01`: `age` (X25519 + XChaCha20-Poly1305) Seekable Cold Archive, BIP-39 Recovery & Permanent Offset Index

* **Status**: `TODO`
* **Modules**: `:app` (`crypto/`, `storage/`, `core/ports/`)
* **Depends On**: `V2-10`

---

## 1. Objective

Implement the Day 31+ cold archive cryptographic format and dual-tier key recovery architecture so audio segments older than 30 days can be packed into chunked, seekable encrypted daily archives (`HTTP Range` compatible) while **transcripts, FTS5 search, context anchors, and chunk byte offsets remain permanently in local SQLCipher storage**.

---

## 2. Deliverables

1. **Chunked Seekable Cold Archive Format (`crypto/ColdArchiveFormat.kt`)**:
   - Pack Day 31+ `.opus.enc` segments (re-encrypted stream without writing plaintext `.opus` temp files to disk) into chunked, seekable daily archives (`EVCOLD/01` header + fixed AEAD chunk table or `age`/X25519 + `HKDF-SHA256` + chunked `XChaCha20-Poly1305` / `ChaCha20-Poly1305` compatible blocks) supporting arbitrary byte-range decryption of individual segment slices.
   - Verify exact Maven coordinates (or Android JCA / verified pure-Kotlin/native crypto primitives supporting `minSdk 29`–`36` and 16KB ELF alignment if JNI is used) in `gradle/libs.versions.toml` before coding (`AGENTS.md` Red Line 5).
   - Provide a companion PC/CLI verification vector (or standard `age` X25519 stanza compatibility) so users can decrypt archives independently of the EchoVault app.
2. **Dual-Tier Key Custody (`crypto/ColdKeyCustody.kt`)**:
   - **Tier 1 (Zero-Knowledge One-Way Public Key Vault, Default)**: Derive an X25519 keypair from 24 BIP-39 mnemonic words (plus optional Argon2id passphrase). Store **only the public key** in CE `ce_files/vault/` — never persist the private key on-device. Require temporary mnemonic/QR entry to decrypt cold chunks.
   - **Tier 2 (TEE / StrongBox Escrowed Quick Playback, Opt-In)**: Wrap the cold X25519 private key via hardware Android Keystore (`setUserAuthenticationRequired(true)`) so biometric unlock authorizes `HTTP Range` playback without re-entering the mnemonic.
3. **SQLCipher Cold Offset Schema & Migration (`storage/SqlcipherSegmentStore.kt`, `assets/segment_schema.sql`)**:
   - Populate `cold_archive_key`, `cold_byte_offset`, and `cold_byte_length` on `audio_segments` for archived segments; store cold archive manifest headers / chunk tables cleanly in SQLCipher (`vault.db` schema v3 migration preserving all V1/V2 rows and FTS5 entries).
   - Update `RetentionCleaner` so Day 31+ segments are **only eligible for local payload deletion** after cold archive packing + verified remote commit (`V3-02`), while preserving database rows, transcripts, and byte offsets permanently.
4. **Unit Tests (`app/src/test/kotlin/com/melonhu/echovault/ColdArchiveCryptoTest.kt`)**:
   - Test BIP-39 24-word deterministic X25519 derivation and wrong-mnemonic rejection.
   - Test packing multiple `.opus.enc` segments -> seeking & decrypting a single target segment's exact byte range without decrypting neighboring segments.
   - Verify Tier 1 mode writes zero private key bytes to disk; verify tamper/wrong-chunk-index AAD rejection.

---

## 3. Acceptance & Verification Commands

```bash
JAVA_HOME=/Users/huzongyao/.jenv/versions/21.0.10 ./gradlew :xposed-module:compileDebugKotlin :app:testDebugUnitTest --rerun :app:lintDebug :app:assembleDebug --no-daemon
```

## 4. Commit Standard

Update `docs/DECISIONS.md` (cold archive format & dual custody ADR), `docs/INTERFACES.md`, `docs/ROADMAP.md` & `docs/PROGRESS.md`, then commit:
`feat(crypto,storage): implement seekable cold archive and BIP-39 dual-tier custody [V3-01]`
