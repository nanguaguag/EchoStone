package com.melonhu.echovault.ui

import com.melonhu.echovault.core.VerificationMetrics
import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melonhu.echovault.core.ai.AiBatchPolicy
import com.melonhu.echovault.core.ai.AiPipelineState
import com.melonhu.echovault.core.ai.AiTaskStage
import com.melonhu.echovault.core.ai.CorruptAudioException
import com.melonhu.echovault.core.ai.DownloadState
import com.melonhu.echovault.core.ai.ManualAiBatchService
import com.melonhu.echovault.core.ai.ManualAiCoordinator
import com.melonhu.echovault.core.ai.ModelDownloadManager as Downloads
import com.melonhu.echovault.core.ai.ModelAsset
import com.melonhu.echovault.core.ai.ModelManager
import com.melonhu.echovault.core.ai.NightlyAiBatchWorker
import com.melonhu.echovault.core.ai.SenseVoiceAsrEngine
import com.melonhu.echovault.core.ai.TranscriptionPrefs
import com.melonhu.echovault.core.ai.TranscriptionSettings
import com.melonhu.echovault.playback.EncryptedOpusPlayer
import com.melonhu.echovault.playback.ColdPlayback
import com.melonhu.echovault.core.sync.ColdConfig
import com.melonhu.echovault.core.sync.ColdRemote
import com.melonhu.echovault.crypto.ColdKeyCustody
import com.melonhu.echovault.storage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.net.HttpURLConnection
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

internal data class SearchFilters(
    val term: String = "", val source: String? = null, val emotion: String? = null, val anchor: String? = null,
    val speaker: String? = null, val cell: String? = null, val hybrid: Boolean = true,
    val inspirationOnly: Boolean = false, val pinnedOnly: Boolean = false,
    val minTokens: Int = 2
) {
    fun atPlace(key: String?) = copy(cell = key)
    val related get() = term.isNotBlank() && hybrid && source == null && emotion == null &&
        anchor == null && speaker == null && cell == null && !inspirationOnly && !pinnedOnly
}

internal data class TimelineState(
    val filters: SearchFilters = SearchFilters(),
    val hits: List<Triple<SegmentRecord, String, Long>> = emptyList(),
    val initialLoaded: Boolean = false,
    val totalSegments: Long = 0L,
    val hasMore: Boolean = false,
    val loadingMore: Boolean = false,
    val conflicts: Set<String> = emptySet(),
    val speakers: List<String> = emptyList(),
    val cells: List<String> = emptyList(),
    val refreshing: Boolean = false,
    val anchors: List<String> = emptyList(),
    val selected: SegmentRecord? = null,
    val detailLoading: Boolean = false,
    val selectedNeedsColdUnlock: Boolean = false,
    val turns: List<Utterance> = emptyList(),
    val bins: FloatArray? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val status: String = "",
    val downloads: Map<String, DownloadState> = emptyMap(),
    val models: Map<String, Boolean> = emptyMap(),
    val kwsPhrase: String = "",
    val wifiOnlyDownload: Boolean = true,
    val transcriptionSettings: TranscriptionSettings = TranscriptionSettings(),
    val aiPipeline: AiPipelineState = AiPipelineState()
) {
    fun withFlags(id: Long, flags: Int) =
        if (selected?.id == id) copy(selected = selected.copy(flags = flags)) else this

    fun clearedSelection() = copy(
        selected = null, detailLoading = false, bins = null, selectedNeedsColdUnlock = false, turns = emptyList(), positionMs = 0, playing = false
    )
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun Flow<SearchFilters>.debouncedSearch() = mapLatest { delay(70); it }

internal fun shouldPollForegroundAi(
    autoTranscribeOnOpen: Boolean,
    userPausedThisSession: Boolean,
    duressClosed: Boolean = false
): Boolean = !duressClosed && autoTranscribeOnOpen && !userPausedThisSession

internal class TimelineViewModel(private val app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(TimelineState())
    val state = mutable.asStateFlow()
    private val storage by lazy { StorageTierManager.create(app) }
    private val waves = com.melonhu.echovault.playback.WaveformEnvelopeExtractor()

    private fun showBins(row: SegmentRecord, bins: FloatArray) = synchronized(waves) {
        if (state.value.selected?.relativePath == row.relativePath) {
            waves.put(row.relativePath, bins)
            mutable.update { if (it.selected?.relativePath == row.relativePath) it.copy(bins = bins) else it }
        }
    }

    private var playback: Job? = null
    private var detail: Job? = null
    private val watcherLock = Any()
    @Volatile private var foregroundWatcherJob: Job? = null
    private var loadMoreJob: Job? = null
    private val loadMoreLock = Mutex()
    @Volatile private var pagedFilter: SearchFilters? = null
    @Volatile private var nextRawOffset: Int = 0
    @Volatile private var loadedItemTarget: Int = HOME_PAGE_SIZE
    private val audioLock = kotlinx.coroutines.sync.Mutex()
    private val storeLazy = lazy { SqlcipherSegmentStore(app, storage) }
    private val store: SqlcipherSegmentStore get() = storeLazy.value
    @Volatile private var duressClosed = false

    init {
        viewModelScope.launch(Dispatchers.IO) {
            state.map { it.filters }.distinctUntilChanged().debouncedSearch().collectLatest {
                if (!duressClosed && !com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) {
                    load(it)
                }
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            var lastAsrDone = -1
            var lastLatestId = -1L
            ManualAiCoordinator.state.collect { pipeline ->
                if (duressClosed || com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return@collect
                mutable.update { it.copy(aiPipeline = pipeline) }
                val asrDone = pipeline.stages.firstOrNull { it.stage == AiTaskStage.ASR }?.done ?: -1
                val latestId = pipeline.latestSegmentId
                if ((lastAsrDone >= 0 && asrDone > lastAsrDone) || (lastLatestId >= 0L && latestId > lastLatestId)) {
                    load(state.value.filters)
                }
                lastAsrDone = asrDone
                lastLatestId = latestId
            }
        }
    }

    fun filters(value: SearchFilters) = mutable.update { it.copy(filters = value) }

    fun dismissStatus() = mutable.update { it.copy(status = "") }

    suspend fun places(key: String, days: Int) = withContext(Dispatchers.IO) {
        val until = System.currentTimeMillis() + 1
        val from = if (days <= 0) 0L else until - days * 86400000L
        store.soundMap(key, from, until)
    }

    suspend fun soundMapPoints(days: Int): List<SqlcipherSegmentStore.SoundMapPoint> = withContext(Dispatchers.IO) {
        val until = System.currentTimeMillis() + 1
        val from = if (days <= 0) 0L else until - days * 86400000L
        store.soundMapPoints(from, until)
    }

    suspend fun anchorPlaceToCurrentLocation(placeKey: String): Pair<Double, Double>? = withContext(Dispatchers.IO) {
        runCatching {
            val coords = com.melonhu.echovault.audio.PlaceSampler(app).currentLastKnownCoords() ?: return@withContext null
            store.savePlaceCoord(placeKey, coords.first, coords.second)
            (coords.first / 100_000.0) to (coords.second / 100_000.0)
        }.getOrNull()
    }

    private suspend fun load(filter: SearchFilters) {
        if (duressClosed || com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
        try {
            val start = VerificationMetrics.now()
            val term = filter.term.trim()
            val sameFilter = pagedFilter == filter
            if (!sameFilter) {
                loadMoreJob?.cancel()
                nextRawOffset = 0
                loadedItemTarget = HOME_PAGE_SIZE
            }
            val pageSize = if (filter.related) 100 else maxOf(HOME_PAGE_SIZE, loadedItemTarget)
            val page = store.timelinePage(
                term = term,
                source = filter.source,
                emotion = filter.emotion,
                anchor = filter.anchor,
                speaker = filter.speaker,
                cell = filter.cell,
                inspirationOnly = filter.inspirationOnly,
                pinnedOnly = filter.pinnedOnly,
                minTokens = filter.minTokens,
                rawOffset = 0,
                pageSize = pageSize
            )
            val results = if (filter.related) {
                val models = ModelManager(storage)
                val query = if (models.installed(ModelManager.bge) && models.installed(ModelManager.vocab)) {
                    runCatching {
                        com.melonhu.echovault.core.ai.SenseVoiceAsrEngine(app, storage).embedQuery(term)
                    }.getOrNull()
                } else null
                currentCoroutineContext().ensureActive()
                runCatching { store.related(page.items, query, minTokens = filter.minTokens) }.getOrDefault(page.items)
            } else page.items
            val elapsed = VerificationMetrics.now() - start
            if (term.codePointCount(0, term.length) >= 3) {
                VerificationMetrics.record(app, "search_ms", elapsed)
            }
            val anchors = store.anchors()
            val speakers = store.facets(true)
            val cells = store.facets(false) + store.wifiPlaces()
            val conflicts = store.conflictUuids()
            val totalSegments = runCatching { store.visibleSegmentCount() }.getOrDefault(results.size.toLong())
            val openSelected = state.value.selected
            val refreshedTurns = openSelected?.let { sel ->
                runCatching { store.transcripts.utterancesForSegment(sel.segmentUuid) }.getOrNull()
            }
            val hasMore = !filter.related && page.hasMore
            if (state.value.filters == filter) {
                pagedFilter = filter
                nextRawOffset = if (filter.related) 0 else page.nextRawOffset
                loadedItemTarget = maxOf(HOME_PAGE_SIZE, results.size)
            }
            mutable.update {
                if (it.filters == filter) {
                    val clearedStatus = if (it.status == "暂时无法读取加密索引") "" else it.status
                    val nextFilters = if (it.filters.speaker != null && it.filters.speaker !in speakers) {
                        it.filters.copy(speaker = null)
                    } else {
                        it.filters
                    }
                    val nextSelected = it.selected?.let { sel ->
                        results.firstOrNull { (r, _, _) -> r.id == sel.id }?.first ?: sel
                    }
                    it.copy(
                        filters = nextFilters,
                        hits = results,
                        initialLoaded = true,
                        totalSegments = totalSegments,
                        hasMore = hasMore,
                        loadingMore = false,
                        conflicts = conflicts,
                        anchors = anchors,
                        speakers = speakers,
                        cells = cells,
                        turns = if (it.selected != null && refreshedTurns != null) refreshedTurns else it.turns,
                        selected = nextSelected,
                        status = clearedStatus
                    )
                } else it
            }
            if (ManualAiCoordinator.state.value.stages.isEmpty()) {
                try {
                    ManualAiCoordinator.refresh(app)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            mutable.update { it.copy(initialLoaded = true, loadingMore = false, status = "暂时无法读取加密索引") }
        }
    }

    fun loadMore() {
        if (duressClosed || com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
        val snapshot = state.value
        if (snapshot.loadingMore || !snapshot.hasMore || snapshot.filters.related) return
        if (loadMoreJob?.isActive == true) return
        val filter = snapshot.filters
        loadMoreJob = viewModelScope.launch(Dispatchers.IO) {
            loadMoreLock.withLock {
                if (state.value.filters != filter || !state.value.hasMore) return@withLock
                mutable.update { if (it.filters == filter) it.copy(loadingMore = true) else it }
                try {
                    val page = store.timelinePage(
                        term = filter.term.trim(),
                        source = filter.source,
                        emotion = filter.emotion,
                        anchor = filter.anchor,
                        speaker = filter.speaker,
                        cell = filter.cell,
                        inspirationOnly = filter.inspirationOnly,
                        pinnedOnly = filter.pinnedOnly,
                        minTokens = filter.minTokens,
                        rawOffset = nextRawOffset,
                        pageSize = HOME_PAGE_SIZE
                    )
                    currentCoroutineContext().ensureActive()
                    mutable.update { cur ->
                        if (cur.filters != filter) return@update cur.copy(loadingMore = false)
                        val seen = HashSet<Pair<String, Long>>(cur.hits.size + page.items.size)
                        val merged = ArrayList<Triple<SegmentRecord, String, Long>>(cur.hits.size + page.items.size)
                        for (hit in cur.hits) {
                            if (seen.add(hit.first.segmentUuid to hit.third)) merged.add(hit)
                        }
                        for (hit in page.items) {
                            if (seen.add(hit.first.segmentUuid to hit.third)) merged.add(hit)
                        }
                        pagedFilter = filter
                        nextRawOffset = page.nextRawOffset
                        loadedItemTarget = maxOf(HOME_PAGE_SIZE, merged.size)
                        cur.copy(
                            hits = merged,
                            hasMore = page.hasMore,
                            loadingMore = false
                        )
                    }
                } catch (cancel: CancellationException) {
                    mutable.update { it.copy(loadingMore = false) }
                    throw cancel
                } catch (_: Exception) {
                    mutable.update { it.copy(loadingMore = false) }
                }
            }
        }
    }

    fun refresh(userInitiated: Boolean = true) {
        if (duressClosed || com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
        viewModelScope.launch(Dispatchers.IO) {
            if (userInitiated) mutable.update { it.copy(refreshing = true) }
            try {
                load(state.value.filters)
                ManualAiCoordinator.refresh(app)
            } finally {
                if (userInitiated) mutable.update { it.copy(refreshing = false) }
            }
        }
    }

    fun refreshAiPipeline() {
        viewModelScope.launch(Dispatchers.IO) {
            ManualAiCoordinator.refresh(app)
        }
    }

    fun startManualAi(stage: AiTaskStage? = null) {
        ManualAiCoordinator.resetAutoSessionPause()
        ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
        ManualAiBatchService.start(app, stage)
    }

    fun pauseAi() {
        cancelForegroundWatcher()
        val current = ManualAiCoordinator.state.value
        if (current.manualBackground) {
            ManualAiBatchService.pause(app)
        } else {
            ManualAiCoordinator.pauseAutoForeground(userInitiated = true)
        }
    }

    private fun cancelForegroundWatcher() {
        val job = synchronized(watcherLock) {
            foregroundWatcherJob.also { foregroundWatcherJob = null }
        }
        job?.cancel()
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
            it.copy(
                selected = row,
                detailLoading = true,
                bins = null,
                selectedNeedsColdUnlock = false,
                positionMs = offset,
                turns = emptyList(),
                status = ""
            )
        }
        detail = viewModelScope.launch(Dispatchers.IO) {
            val turns = runCatching { store.transcripts.utterancesForSegment(row.segmentUuid) }.getOrDefault(emptyList())
            val needsCold = !File(storage.ceAudioRoot(), row.relativePath).exists() && row.coldArchiveKey != null
            ensureActive()
            mutable.update {
                if (it.selected?.id == row.id) it.copy(turns = turns, detailLoading = false, selectedNeedsColdUnlock = needsCold) else it
            }
            try {
                val bins = waves.load(storage, row)
                ensureActive()
                showBins(row, bins)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep uniform bars until the remote record is recovered.
            }
        }
        seekTo(offset)
    }

    fun pause() {
        playback?.cancel()
        mutable.update { it.copy(playing = false) }
    }

    fun pauseOnBackground() {
        pause()
        cancelForegroundWatcher()
        // Pause auto-foreground pipeline when leaving app; manual background service keeps running!
        ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
    }

    fun updateTranscriptionSettings(updated: TranscriptionSettings) {
        viewModelScope.launch(Dispatchers.IO) {
            TranscriptionPrefs.save(app, updated)
            ManualAiCoordinator.clearBlockedAutoStages()
            mutable.update { it.copy(transcriptionSettings = updated) }
            runCatching { NightlyAiBatchWorker.schedule(app, storage, forceUpdate = true) }
            if (!updated.autoTranscribeOnOpen) {
                cancelForegroundWatcher()
                ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
            } else {
                ManualAiCoordinator.resetAutoSessionPause()
                maybeStartForegroundAsr()
            }
        }
    }

    fun maybeStartForegroundAsr() {
        if (duressClosed || com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()) return
        val alreadyRunning = synchronized(watcherLock) {
            if (foregroundWatcherJob?.isActive == true) {
                true
            } else {
                foregroundWatcherJob = viewModelScope.launch(Dispatchers.IO) {
                    val selfJob = currentCoroutineContext()[Job]
                    try {
                        val settings = TranscriptionPrefs.load(app)
                        mutable.update { it.copy(transcriptionSettings = settings) }
                        ManualAiCoordinator.refresh(app)
                        if (!shouldPollForegroundAi(
                                autoTranscribeOnOpen = settings.autoTranscribeOnOpen,
                                userPausedThisSession = ManualAiCoordinator.isUserPausedThisSession(),
                                duressClosed = duressClosed ||
                                    com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()
                            )
                        ) {
                            return@launch
                        }
                        ManualAiCoordinator.startAutoForeground(app)
                        var lastSegmentId = ManualAiCoordinator.state.value.latestSegmentId
                        var lastAsrTotal = ManualAiCoordinator.state.value.stages
                            .firstOrNull { it.stage == AiTaskStage.ASR }?.total ?: 0
                        while (isActive) {
                            delay(5000)
                            val liveSettings = TranscriptionPrefs.load(app)
                            if (!shouldPollForegroundAi(
                                    autoTranscribeOnOpen = liveSettings.autoTranscribeOnOpen,
                                    userPausedThisSession = ManualAiCoordinator.isUserPausedThisSession(),
                                    duressClosed = duressClosed ||
                                        com.melonhu.echovault.crypto.DuressWipeManager.isDuressTripped()
                                )
                            ) {
                                break
                            }
                            val counts = try {
                                ManualAiCoordinator.refresh(app)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) {
                                null
                            } ?: continue
                            val changed = counts.latestSegmentId != lastSegmentId || counts.asrTotal != lastAsrTotal
                            if (changed) {
                                lastSegmentId = counts.latestSegmentId
                                lastAsrTotal = counts.asrTotal
                                load(state.value.filters)
                            }
                            val snap = ManualAiCoordinator.state.value
                            if (!snap.running &&
                                ManualAiCoordinator.hasUnblockedAutoWork() &&
                                AiBatchPolicy.foregroundAsrEligible(app, liveSettings)
                            ) {
                                ManualAiCoordinator.startAutoForeground(app)
                            }
                        }
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) {
                        // Keep foreground pipeline observer non-disruptive.
                    } finally {
                        synchronized(watcherLock) {
                            if (foregroundWatcherJob === selfJob) {
                                foregroundWatcherJob = null
                            }
                        }
                    }
                }
                false
            }
        }
        if (alreadyRunning) {
            ManualAiCoordinator.startAutoForeground(app)
        }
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
                EncryptedOpusPlayer.play(storage, current, start, cold, { showBins(current, it) }) { ms ->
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

    fun notifyStatus(message: String) {
        mutable.update { it.copy(status = message) }
    }

    fun enroll(label: String, self: Boolean, startMs: Long = 0L, endMs: Long = 0L) {
        val row = state.value.selected ?: return
        val clean = label.trim()
        if (clean.isEmpty()) return
        if (endMs > 0L && endMs - startMs < 1000L) {
            mutable.update { it.copy(status = "该时段不足 1 秒，请长按至少 1 秒的清晰人声时段") }
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                require(row.durationMs >= 1000)
                if (row.flags and SegmentRecord.FLAG_PINNED == 0) {
                    storage.withPublicationLock {
                        val current = store.findById(row.id) ?: return@withPublicationLock
                        val pinnedFlags = current.flags or SegmentRecord.FLAG_PINNED
                        if (store.setFlags(row.id, pinnedFlags)) {
                            mutable.update { it.withFlags(row.id, pinnedFlags) }
                        }
                    }
                }
                val models = ModelManager(storage)
                val file = File(storage.ceAudioRoot(), row.relativePath)
                val canRunNow = models.installed(ModelManager.camp) &&
                    file.isFile && file.name.endsWith(".opus.enc") &&
                    AiBatchPolicy.foregroundAsrEligible(app)
                if (!canRunNow) {
                    store.speakers.queue(row.segmentUuid, clean, self)
                    val windowPrefs = app.getSharedPreferences("enroll_windows", 0)
                    if (endMs > startMs) {
                        windowPrefs.edit().putString(row.segmentUuid, "$startMs:$endMs").apply()
                    } else {
                        windowPrefs.edit().remove(row.segmentUuid).apply()
                    }
                    mutable.update {
                        it.copy(
                            status = if (!models.installed(ModelManager.camp)) {
                                "已加入队列：请先下载 CAM++ 声纹模型后自动提取"
                            } else {
                                "当前电量或温度受限，已加入充电声纹登记队列"
                            }
                        )
                    }
                    return@launch
                }
                mutable.update { it.copy(status = "正在提取声纹…") }
                val engine = SenseVoiceAsrEngine(app, storage)
                val sample = engine.enroll(
                    file = file,
                    startMs = startMs,
                    endMs = endMs,
                    foreground = true,
                    requestId = ManualAiCoordinator.nextRequestId()
                )
                try {
                    store.speakers.enroll(clean, self, sample)
                    store.speakers.dropQueued(row.segmentUuid)
                    app.getSharedPreferences("enroll_windows", 0).edit().remove(row.segmentUuid).apply()
                } finally {
                    sample.fill(0f)
                }
                val hasTurns = store.transcripts.utterancesForSegment(row.segmentUuid).isNotEmpty()
                if (hasTurns) {
                    val relabeled = engine.relabelSegment(
                        uuid = row.segmentUuid,
                        foreground = true,
                        requestId = ManualAiCoordinator.nextRequestId()
                    )
                    relabeled.onSuccess { updatedTurns ->
                        mutable.update {
                            if (it.selected?.segmentUuid == row.segmentUuid) {
                                it.copy(
                                    turns = updatedTurns,
                                    status = if (self) "已登记「本人 · $clean」，已更新本片段说话人"
                                    else "已登记「已授权 · $clean」，已更新本片段说话人（他人气泡保持靠左）"
                                )
                            } else it
                        }
                        load(state.value.filters)
                        runCatching { ManualAiCoordinator.refresh(app) }
                        return@launch
                    }
                }
                load(state.value.filters)
                runCatching { ManualAiCoordinator.refresh(app) }
                mutable.update {
                    it.copy(
                        status = if (self) "已登记「本人 · $clean」，新转写将自动识别"
                        else "已登记「已授权 · $clean」，新转写将自动识别（他人气泡靠左）"
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: IllegalArgumentException) {
                mutable.update { it.copy(status = "无法登记：片段未收藏、同名身份冲突或已达上限") }
            } catch (_: Exception) {
                mutable.update { it.copy(status = "提取声纹失败：请确认所选时段含清晰人声（至少 1 秒）") }
            }
        }
    }

    fun relabelCurrentSegment() {
        val row = state.value.selected ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val models = ModelManager(storage)
            if (!models.installed(ModelManager.camp)) {
                mutable.update { it.copy(status = "请先在「AI 模型与同步」安装 CAM++ 声纹模型") }
                return@launch
            }
            if (!AiBatchPolicy.foregroundAsrEligible(app)) {
                mutable.update { it.copy(status = "当前电量或温度受限，请稍后重试") }
                return@launch
            }
            mutable.update { it.copy(status = "正在用最新声纹重新识别说话人…") }
            val result = SenseVoiceAsrEngine(app, storage).relabelSegment(
                uuid = row.segmentUuid,
                foreground = true,
                requestId = ManualAiCoordinator.nextRequestId()
            )
            result.onSuccess { updatedTurns ->
                mutable.update {
                    if (it.selected?.segmentUuid == row.segmentUuid) {
                        it.copy(turns = updatedTurns, status = "已更新本片段说话人识别")
                    } else it
                }
                load(state.value.filters)
            }.onFailure {
                mutable.update { it.copy(status = "重新识别失败，请检查模型与本地音频文件") }
            }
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
        waves.clear()
        pause()
        viewModelScope.launch(Dispatchers.IO) {
            val result = RecentAudioShredder.runDetailed(app)
            withContext(Dispatchers.Main) { back() }
            if (!result.success) {
                val msg = when {
                    !result.localPurgeOk && !result.guardianResetOk -> "删除未完成，请检查录音守护连接与存储状态"
                    !result.guardianResetOk -> "已清理本地录音与索引，但未能重置守护活动缓冲，请检查守护连接"
                    else -> "部分本地文件或索引删除失败，请重试"
                }
                mutable.update { it.copy(status = msg) }
            }
        }
    }

    fun setWifiOnlyDownload(enabled: Boolean) {
        mutable.update { it.copy(wifiOnlyDownload = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            val ok = app.getSharedPreferences("model_prefs", 0).edit().putBoolean("wifi_only", enabled).commit()
            if (!ok) {
                mutable.update { it.copy(status = "无法保存网络下载偏好") }
            }
        }
    }

    fun keyword(phrase: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val clean = phrase.trim()
            val synced = runCatching {
                com.melonhu.echovault.ipc.GuardianControlClient(app).call { it.setLiveKwsPhrase(clean) }
            }.getOrNull() == true
            if (!synced) {
                mutable.update { it.copy(status = "无法同步唤醒词至录音守护，请检查守护连接") }
                return@launch
            }
            val ok = app.getSharedPreferences("kws", 0).edit().putString("phrase", clean).commit()
            mutable.update {
                it.copy(
                    kwsPhrase = if (ok) clean else it.kwsPhrase,
                    status = when {
                        !ok -> "无法保存设置"
                        clean.isEmpty() -> "已关闭灵感唤醒词"
                        else -> "已启用灵感唤醒词：$clean"
                    }
                )
            }
        }
    }

    private class Pause : RuntimeException()
    private val downloadLock = Any()
    private val downloadJobs = mutableMapOf<String, Job>()
    private val pausedPayloads = mutableSetOf<String>()
    private val activeConnections = mutableMapOf<String, HttpURLConnection>()
    private val assetLocks = ConcurrentHashMap<String, Mutex>()
    private val initialModelsVerified = AtomicBoolean(false)

    private fun assetMutex(payloadName: String): Mutex =
        assetLocks.computeIfAbsent(payloadName) { Mutex() }

    fun pauseDownload() {
        val toDisconnect = synchronized(downloadLock) {
            pausedPayloads.addAll(downloadJobs.keys)
            downloadJobs.keys.mapNotNull { activeConnections[it] }
        }
        if (toDisconnect.isNotEmpty()) {
            viewModelScope.launch(Dispatchers.IO) {
                toDisconnect.forEach { conn -> runCatching { conn.disconnect() } }
            }
        }
    }

    fun cancelDownload(asset: ModelAsset) {
        val payloadName = Downloads.payload(asset).name
        val (running, conn) = synchronized(downloadLock) {
            pausedPayloads.remove(payloadName)
            downloadJobs.remove(payloadName) to activeConnections[payloadName]
        }
        running?.cancel()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { conn?.disconnect() }
            running?.join()
            assetMutex(payloadName).withLock {
                File(storage.ceModelsDir(), "$payloadName.part").delete()
            }
            mutable.update { it.copy(downloads = it.downloads - asset.name) }
        }
    }

    fun download(asset: ModelAsset, wifi: Boolean) {
        val target = Downloads.payload(asset)
        val payloadName = target.name
        val job = synchronized(downloadLock) {
            if (downloadJobs[payloadName]?.isActive == true) return
            pausedPayloads.remove(payloadName)
            viewModelScope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                var bytes = File(storage.ceModelsDir(), "$payloadName.part").takeIf(File::isFile)?.length() ?: 0L
                var checked = -1000L
                fun report(label: String, running: Boolean) {
                    val value = DownloadState(bytes.coerceAtMost(target.size), target.size, label, running)
                    mutable.update { it.copy(downloads = it.downloads + (asset.name to value)) }
                }
                report("连接中", true)
                try {
                    assetMutex(payloadName).withLock {
                        Downloads.fetch(
                            dir = storage.ceModelsDir(),
                            asset = asset,
                            active = {
                                ensureActive()
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (synchronized(downloadLock) { payloadName in pausedPayloads }) throw Pause()
                                if (wifi && now - checked >= 500) {
                                    checked = now
                                    if (!Downloads.unmetered(app)) throw Pause()
                                }
                            },
                            onConnectionChanged = { conn ->
                                synchronized(downloadLock) {
                                    if (conn != null) activeConnections[payloadName] = conn
                                    else activeConnections.remove(payloadName)
                                }
                            }
                        ) {
                            if (it - bytes >= 262144 || it == target.size) {
                                bytes = it
                                report(if (it == target.size) "正在校验" else "下载中", true)
                            }
                        }
                    }
                    ensureActive()
                    bytes = target.size
                    val installed = if (asset in ModelManager.kws) ModelManager.kws else listOf(asset)
                    mutable.update { it.copy(models = it.models + installed.associate { m -> m.name to true }) }
                    report("已验证", false)
                } catch (cancel: CancellationException) {
                    File(storage.ceModelsDir(), "$payloadName.part").delete()
                    throw cancel
                } catch (_: Pause) {
                    report("已暂停，请检查网络", false)
                } catch (_: Exception) {
                    val wasPaused = synchronized(downloadLock) { payloadName in pausedPayloads }
                    if (wasPaused) {
                        report("已暂停，可随时继续", false)
                    } else if (isActive) {
                        report("失败，请检查网络、空间或文件版本", false)
                    }
                } finally {
                    val selfJob = currentCoroutineContext()[Job]
                    synchronized(downloadLock) {
                        activeConnections.remove(payloadName)
                        if (downloadJobs[payloadName] === selfJob) {
                            downloadJobs.remove(payloadName)
                            pausedPayloads.remove(payloadName)
                        }
                    }
                }
            }
        }
        synchronized(downloadLock) { downloadJobs[payloadName] = job }
        job.start()
    }

    fun refreshModelPresence() {
        viewModelScope.launch(Dispatchers.IO) {
            val modelsDir = storage.ceModelsDir()
            val modelsMap = ModelManager.assets.associate { asset ->
                val f = File(modelsDir, asset.name)
                asset.name to (f.isFile && f.length() == asset.size)
            }
            val savedKws = runCatching {
                app.getSharedPreferences("kws", 0).getString("phrase", "").orEmpty()
            }.getOrDefault("")
            val savedWifiOnly = runCatching {
                app.getSharedPreferences("model_prefs", 0).getBoolean("wifi_only", true)
            }.getOrDefault(true)
            val savedTranscription = TranscriptionPrefs.load(app)
            mutable.update { current ->
                current.copy(
                    models = modelsMap,
                    kwsPhrase = savedKws,
                    wifiOnlyDownload = savedWifiOnly,
                    transcriptionSettings = savedTranscription
                )
            }
        }
    }

    fun verifyModelsOnFirstOpen() {
        if (initialModelsVerified.compareAndSet(false, true)) {
            models(verifyAllChecksums = true)
        } else {
            refreshModelPresence()
        }
    }

    fun models(
        asset: ModelAsset? = null,
        uri: Uri? = null,
        delete: Boolean = false,
        verifyAllChecksums: Boolean = true
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            if (verifyAllChecksums || asset != null) {
                mutable.update { it.copy(status = "正在校验本地模型…") }
            }
            try {
                val manager = ModelManager(storage)
                if (asset != null) {
                    val payloadName = Downloads.payload(asset).name
                    val (running, conn) = synchronized(downloadLock) {
                        pausedPayloads.remove(payloadName)
                        downloadJobs.remove(payloadName) to activeConnections[payloadName]
                    }
                    running?.cancel()
                    runCatching { conn?.disconnect() }
                    running?.join()
                    assetMutex(payloadName).withLock {
                        if (uri != null) {
                            manager.install(asset) { requireNotNull(app.contentResolver.openInputStream(uri)) }
                            if (asset == ModelManager.qwen) {
                                com.melonhu.echovault.core.ai.LocalLlmEngine.invalidateVerifyCache(app)
                            }
                            ModelManager.invalidateCache(storage.ceModelsDir(), asset)
                            if (asset in ModelManager.kws && !ModelManager.kws.all { manager.installed(it) }) {
                                app.getSharedPreferences("kws", 0).edit().remove("phrase").commit()
                                runCatching {
                                    com.melonhu.echovault.ipc.GuardianControlClient(app).call { it.setLiveKwsPhrase("") }
                                }
                            }
                            ManualAiCoordinator.clearBlockedAutoStages()
                        } else if (delete) {
                            java.nio.file.Files.deleteIfExists(File(storage.ceModelsDir(), asset.name).toPath())
                            java.nio.file.Files.deleteIfExists(
                                File(storage.ceModelsDir(), "$payloadName.part").toPath()
                            )
                            if (asset == ModelManager.qwen) {
                                com.melonhu.echovault.core.ai.LocalLlmEngine.invalidateVerifyCache(app)
                            }
                            ModelManager.invalidateCache(storage.ceModelsDir(), asset)
                            if (asset in ModelManager.kws && !ModelManager.kws.all { manager.installed(it) }) {
                                app.getSharedPreferences("kws", 0).edit().remove("phrase").commit()
                                runCatching {
                                    com.melonhu.echovault.ipc.GuardianControlClient(app).call { it.setLiveKwsPhrase("") }
                                }
                            }
                            ManualAiCoordinator.clearBlockedAutoStages()
                        }
                    }
                }
                if (verifyAllChecksums && asset == null) {
                    initialModelsVerified.set(true)
                }
                val modelsDir = storage.ceModelsDir()
                val models = ModelManager.assets.associate { item ->
                    val ok = when {
                        verifyAllChecksums -> runCatching { manager.verified(item, forceFull = true) }.isSuccess
                        item == asset && !delete -> runCatching { manager.verified(item, forceFull = true) }.isSuccess
                        else -> {
                            val f = File(modelsDir, item.name)
                            f.isFile && f.length() == item.size
                        }
                    }
                    item.name to ok
                }
                val savedKws = runCatching {
                    app.getSharedPreferences("kws", 0).getString("phrase", "").orEmpty()
                }.getOrDefault("")
                val savedWifiOnly = runCatching {
                    app.getSharedPreferences("model_prefs", 0).getBoolean("wifi_only", true)
                }.getOrDefault(true)
                val savedTranscription = TranscriptionPrefs.load(app)
                mutable.update { current ->
                    val clearedDownloads = when {
                        asset == null -> current.downloads
                        asset in ModelManager.kws && delete ->
                            current.downloads - ModelManager.kws.map { it.name }.toSet()
                        else -> current.downloads - asset.name
                    }
                    current.copy(
                        models = models,
                        downloads = clearedDownloads,
                        kwsPhrase = savedKws,
                        wifiOnlyDownload = savedWifiOnly,
                        transcriptionSettings = savedTranscription,
                        status = if (verifyAllChecksums || asset != null) "校验完成" else current.status
                    )
                }
            } catch (_: Exception) {
                mutable.update { it.copy(status = "操作失败，请检查文件版本、完整性和可用空间") }
            }
        }
    }

    fun closeStoreForDuress() {
        duressClosed = true
        synchronized(downloadLock) {
            downloadJobs.values.forEach { it.cancel() }
            downloadJobs.clear()
            pausedPayloads.clear()
        }
        playback?.cancel()
        detail?.cancel()
        loadMoreJob?.cancel()
        loadMoreJob = null
        cancelForegroundWatcher()
        viewModelScope.coroutineContext.cancelChildren()
        ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
        ManualAiCoordinator.resetAutoSessionPause()
        if (storeLazy.isInitialized()) {
            runCatching { store.close() }
        }
        synchronized(waves) {
            mutable.value = TimelineState()
            waves.clear()
        }
    }

    override fun onCleared() {
        val watcher = synchronized(watcherLock) { foregroundWatcherJob.also { foregroundWatcherJob = null } }
        val activeJobs = listOfNotNull(playback, detail, loadMoreJob, watcher)
        activeJobs.forEach { it.cancel() }
        val (runningDownloads, conns) = synchronized(downloadLock) {
            val jobs = downloadJobs.values.toList()
            val netConns = activeConnections.values.toList()
            downloadJobs.clear()
            activeConnections.clear()
            pausedPayloads.clear()
            jobs to netConns
        }
        runningDownloads.forEach { it.cancel() }
        ManualAiCoordinator.pauseAutoForeground(userInitiated = false)
        if (storeLazy.isInitialized() || conns.isNotEmpty() || activeJobs.isNotEmpty() || runningDownloads.isNotEmpty()) {
            val dbStore = if (storeLazy.isInitialized()) store else null
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                conns.forEach { runCatching { it.disconnect() } }
                activeJobs.forEach { runCatching { it.join() } }
                runningDownloads.forEach { runCatching { it.join() } }
                if (dbStore != null) {
                    runCatching { dbStore.close() }
                }
            }
        }
    }

    private companion object {
        const val HOME_PAGE_SIZE = 50
    }
}
