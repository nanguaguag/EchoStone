package com.melonhu.echovault.ui

import com.melonhu.echovault.core.VerificationMetrics
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melonhu.echovault.core.ai.ModelAsset
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.playback.EncryptedOpusPlayer
import com.melonhu.echovault.playback.ColdPlayback
import com.melonhu.echovault.core.sync.ColdConfig
import com.melonhu.echovault.core.sync.ColdRemote
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import java.io.File

internal data class SearchFilters(
    val term: String = "", val source: String? = null, val emotion: String? = null, val anchor: String? = null,
    val speaker: String? = null, val cell: String? = null, val hybrid: Boolean = true,
    val inspirationOnly: Boolean = false
) {
    val related get() = term.isNotBlank() && hybrid && this == SearchFilters(term = term)
}

internal data class TimelineState(
    val filters: SearchFilters = SearchFilters(),
    val hits: List<Triple<SegmentRecord, String, Long>> = emptyList(),
    val conflicts: Set<String> = emptySet(),
    val speakers: List<String> = emptyList(),
    val cells: List<String> = emptyList(),
    val refreshing: Boolean = false,
    val anchors: List<String> = emptyList(),
    val selected: SegmentRecord? = null,
    val selectedNeedsColdUnlock: Boolean = false,
    val turns: List<Utterance> = emptyList(),
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val status: String = "",
    val models: Map<String, Boolean> = emptyMap()
) {
    fun withFlags(id: Long, flags: Int) =
        if (selected?.id == id) copy(selected = selected.copy(flags = flags)) else this

    fun clearedSelection() = copy(
        selected = null, selectedNeedsColdUnlock = false, turns = emptyList(), positionMs = 0, playing = false
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<SearchFilters>.debouncedSearch() = mapLatest { delay(70); it }

internal class TimelineViewModel(private val app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(TimelineState())
    val state = mutable.asStateFlow()
    private val storage by lazy { StorageTierManager.create(app) }
    private var playback: Job? = null
    private var detail: Job? = null
    private val audioLock = kotlinx.coroutines.sync.Mutex()
    private val store by lazy { SqlcipherSegmentStore(app, storage) }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            state.map { it.filters }.distinctUntilChanged().debouncedSearch().collectLatest { load(it) }
        }
    }

    fun filters(value: SearchFilters) = mutable.update { it.copy(filters = value) }

    suspend fun places(key: String, days: Int) = withContext(Dispatchers.IO) {
        val until = System.currentTimeMillis() + 1
        store.soundMap(key, until - days * 86400000L, until)
    }

    private suspend fun load(filter: SearchFilters) {
        try {
            val start = VerificationMetrics.now()
            val term = filter.term.trim()
            val lexical = store.timeline(
                term, filter.source, filter.emotion, filter.anchor, filter.speaker, filter.cell, filter.inspirationOnly
            )
            val results = if (filter.related) {
                val models = ModelManager(storage)
                val query = if (models.installed(ModelManager.bge) && models.installed(ModelManager.vocab)) {
                    runCatching {
                        com.melonhu.echovault.core.ai.SenseVoiceAsrEngine(app, storage).embedQuery(term)
                    }.getOrNull()
                } else null
                currentCoroutineContext().ensureActive()
                runCatching { store.related(lexical, query) }.getOrDefault(lexical)
            } else lexical
            val elapsed = VerificationMetrics.now() - start
            if (term.codePointCount(0, term.length) >= 3) {
                VerificationMetrics.record(app, "search_ms", elapsed)
            }
            val anchors = store.anchors()
            val speakers = store.facets(true)
            val cells = store.facets(false) + store.wifiPlaces()
            val conflicts = store.conflictUuids()
            mutable.update {
                if (it.filters == filter) {
                    val clearedStatus = if (it.status == "暂时无法读取加密索引") "" else it.status
                    it.copy(
                        hits = results, conflicts = conflicts, anchors = anchors,
                        speakers = speakers, cells = cells, status = clearedStatus
                    )
                } else it
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            mutable.update { it.copy(status = "暂时无法读取加密索引") }
        }
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(refreshing = true) }
            try { load(state.value.filters) } finally { mutable.update { it.copy(refreshing = false) } }
        }
    }

    fun jump(uuid: String, offset: Long) {
        viewModelScope.launch {
            val row = withContext(Dispatchers.IO) { runCatching { store.byUuid(uuid) }.getOrNull() }
            if (row != null) open(row, offset)
            else mutable.update { it.copy(status = "来源已不可用") }
        }
    }

    fun open(row: SegmentRecord, offset: Long) {
        detail?.cancel()
        pause()
        mutable.update {
            it.copy(selected = row, selectedNeedsColdUnlock = false, positionMs = offset, turns = emptyList(), status = "")
        }
        detail = viewModelScope.launch(Dispatchers.IO) {
            val turns = runCatching { store.transcripts.utterancesForSegment(row.segmentUuid) }.getOrDefault(emptyList())
            val needsCold = !File(storage.ceAudioRoot(), row.relativePath).exists() && row.coldArchiveKey != null
            ensureActive()
            mutable.update {
                if (it.selected?.id == row.id) it.copy(turns = turns, selectedNeedsColdUnlock = needsCold) else it
            }
        }
        seekTo(offset)
    }

    fun pause() {
        playback?.cancel()
        mutable.update { it.copy(playing = false) }
    }

    fun back() {
        pause()
        detail?.cancel()
        mutable.update { it.clearedSelection() }
        refresh()
    }

    fun recoverAndPlay(words: List<String>, password: String) = seekTo(state.value.positionMs) {
        ColdKeyCustody(storage, app).recover(words, password) { it.copyOf() }
    }

    fun biometricPlay(cipher: javax.crypto.Cipher) = seekTo(state.value.positionMs) {
        ColdKeyCustody(storage, app).unlock(cipher) { it.copyOf() }
    }

    fun seekTo(offset: Long) = seekTo(offset, null)

    private fun seekTo(offset: Long, recover: (() -> ByteArray)?) {
        val row = state.value.selected ?: return
        pause()
        val start = offset.coerceIn(0, row.durationMs)
        mutable.update { it.copy(positionMs = start, playing = true, status = "") }
        playback = viewModelScope.launch(Dispatchers.IO) {
            var secret: ByteArray? = null
            audioLock.lock()
            try {
                val current = checkNotNull(store.findById(row.id))
                val remote = !File(storage.ceAudioRoot(), current.relativePath).exists() &&
                    current.coldArchiveKey != null
                if (remote && recover == null) {
                    mutable.update { it.copy(playing = false, status = "请先解锁冷归档") }
                    return@launch
                }
                if (remote) secret = requireNotNull(recover).invoke()
                val cold = secret?.let {
                    val config = checkNotNull(ColdConfig(storage).load())
                    ColdPlayback(store, ColdRemote(config) { ensureActive() }, it)
                }
                EncryptedOpusPlayer.play(storage, current, start, cold) { ms ->
                    if (isActive) mutable.update { it.copy(positionMs = ms.coerceAtMost(row.durationMs)) }
                }
                ensureActive()
                mutable.update { it.copy(playing = false, positionMs = 0) }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (isActive) mutable.update { it.copy(playing = false, status = "无法解密或播放此片段") }
            } finally {
                secret?.fill(0)
                audioLock.unlock()
            }
        }
    }

    fun enroll(label: String, self: Boolean) {
        val row = state.value.selected ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val success = runCatching {
                require(row.flags and SegmentRecord.FLAG_PINNED != 0 && row.durationMs >= 1000)
                store.speakers.queue(row.segmentUuid, label.trim(), self)
            }.isSuccess
            mutable.update { it.copy(status = if (success) "已加入夜间声纹登记队列" else "无法登记此片段") }
        }
    }

    fun pin() {
        val row = state.value.selected ?: return
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                storage.withPublicationLock {
                    val current = store.findById(row.id) ?: return@withPublicationLock
                    val flags = current.flags xor SegmentRecord.FLAG_PINNED
                    check(store.setFlags(row.id, flags))
                    mutable.update { it.withFlags(row.id, flags) }
                }
            }.onFailure { mutable.update { it.copy(status = "无法更新收藏") } }
        }
    }

    fun shred() {
        pause()
        viewModelScope.launch(Dispatchers.IO) {
            val success = RecentAudioShredder.run(app)
            withContext(Dispatchers.Main) { back() }
            if (!success) mutable.update { it.copy(status = "删除未完成，请检查 Guardian 连接") }
        }
    }

    fun keyword(phrase: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val clean = phrase.trim()
            val ok = app.getSharedPreferences("kws", 0).edit().putString("phrase", clean).commit()
            runCatching {
                com.melonhu.echovault.ipc.GuardianControlClient(app).call { it.setLiveKwsPhrase(clean) }
            }
            mutable.update { it.copy(status = if (ok) "灵感关键词已更新" else "无法保存设置") }
        }
    }

    fun models(asset: ModelAsset? = null, uri: Uri? = null, delete: Boolean = false) {
        viewModelScope.launch(Dispatchers.IO) {
            mutable.update { it.copy(status = "正在校验本地模型…") }
            try {
                val manager = ModelManager(storage)
                if (asset != null && uri != null) {
                    manager.install(asset) { requireNotNull(app.contentResolver.openInputStream(uri)) }
                } else if (asset != null && delete) {
                    java.nio.file.Files.deleteIfExists(File(storage.ceModelsDir(), asset.name).toPath())
                }
                val models = ModelManager.assets.associate { it.name to runCatching { manager.verified(it) }.isSuccess }
                mutable.update { it.copy(models = models, status = "校验完成") }
            } catch (_: Exception) {
                mutable.update { it.copy(status = "操作失败，请检查文件版本、完整性和可用空间") }
            }
        }
    }

    fun closeStoreForDuress() {
        playback?.cancel()
        detail?.cancel()
        runCatching { store.close() }
        mutable.value = TimelineState()
    }

    override fun onCleared() {
        playback?.cancel()
        CoroutineScope(Dispatchers.IO).launch { runCatching { store.close() } }
    }
}
