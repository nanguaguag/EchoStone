package com.melonhu.echovault.core.ports

/**
 * V2/V3 placeholder boundaries.
 * Implementations are strictly excluded from V1 builds (no sherpa-onnx, llama.cpp, SQLCipher, or S3 SDK).
 */
interface AsrEnginePort {
    suspend fun transcribeSegment(opusFilePath: String): Result<Unit>
}

interface LlmSummarizerPort {
    suspend fun summarizeDay(dateIso: String): Result<String>
}

interface HotVaultCryptoPort {
    suspend fun sealDeSegment(plainPath: String, sealedPath: String): Result<Unit>
}

interface ColdBackupPort {
    suspend fun archiveDay(dateIso: String): Result<Unit>
}

internal object NoOpFuturePorts :
    AsrEnginePort,
    LlmSummarizerPort,
    HotVaultCryptoPort,
    ColdBackupPort {

    override suspend fun transcribeSegment(opusFilePath: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("ASR is scheduled for V2"))

    override suspend fun summarizeDay(dateIso: String): Result<String> =
        Result.failure(UnsupportedOperationException("Local LLM is scheduled for V3"))

    override suspend fun sealDeSegment(plainPath: String, sealedPath: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("DE public-key sealing is scheduled for V2"))

    override suspend fun archiveDay(dateIso: String): Result<Unit> =
        Result.failure(UnsupportedOperationException("Cold backup is scheduled for V3"))
}
