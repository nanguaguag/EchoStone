package com.melonhu.echovault.ui

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.crypto.EvidenceAnchorManager
import com.melonhu.echovault.crypto.EvidenceStatus
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.InlineStatusBanner
import com.melonhu.echovault.ui.components.KeyValueRow
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.theme.VaultDimens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EvidenceSubpage(id: Long, onBack: () -> Unit) {
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val context = LocalContext.current.applicationContext
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Pair<String, BadgeTone>?>(null) }
    var info by remember { mutableStateOf<EvidenceStatus?>(null) }
    var request by remember { mutableStateOf<Uri?>(null) }
    var certificate by remember { mutableStateOf<Uri?>(null) }
    var tsaUrl by remember { mutableStateOf("") }
    var includePlainAudio by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun refreshStatus() {
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val storage = StorageTierManager.create(context)
                    SqlcipherSegmentStore(context, storage).use { EvidenceAnchorManager(storage, it).status(id) }
                }
            }
            loaded.onSuccess { info = it }
                .onFailure {
                    if (status == null || status?.second != BadgeTone.Error) {
                        status = "暂时无法读取本地时间戳证据状态" to BadgeTone.Error
                    }
                }
        }
    }
    LaunchedEffect(id) { refreshStatus() }

    fun runTask(block: (EvidenceAnchorManager) -> Unit) {
        if (busy) return
        busy = true
        status = "正在处理密码学证据…" to BadgeTone.Neutral
        scope.launch {
            try {
                status = withContext(Dispatchers.IO) {
                    runCatching {
                        val storage = StorageTierManager.create(context)
                        SqlcipherSegmentStore(context, storage).use { block(EvidenceAnchorManager(storage, it)) }
                    }.fold(
                        { "操作完成，证据状态已更新" to BadgeTone.Success },
                        { "操作失败，请核对本地文件、签名证书和 TSA 响应" to BadgeTone.Error }
                    )
                }
                refreshStatus()
            } finally {
                busy = false
            }
        }
    }
    fun read(uri: Uri, limit: Int): ByteArray = checkNotNull(resolver.openInputStream(uri)).use { stream ->
        val buffer = ByteArray(limit + 1)
        var length = 0
        while (length <= limit) {
            val count = stream.read(buffer, length, buffer.size - length)
            if (count < 0) break
            require(count > 0)
            length += count
        }
        require(length in 1..limit)
        buffer.copyOf(length)
    }
    val create = rememberLauncherForActivityResult(CreateDocument("application/timestamp-query")) { uri ->
        gate?.markSafCallback()
        if (uri != null) runTask { manager ->
            val bytes = manager.prepare(id)
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
        }
    }
    val chooseRequest = rememberLauncherForActivityResult(OpenDocument()) {
        gate?.markSafCallback()
        request = it
    }
    val chooseCert = rememberLauncherForActivityResult(OpenDocument()) {
        gate?.markSafCallback()
        certificate = it
    }
    val accept = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        gate?.markSafCallback()
        val cert = certificate
        if (uri != null && cert != null) runTask { manager ->
            val signer = CertificateFactory.getInstance("X.509")
                .generateCertificate(read(cert, 65536).inputStream()) as X509Certificate
            val reqBytes = request?.let { read(it, 4096) }
            manager.accept(id, reqBytes, read(uri, 1048576), signer)
        }
    }
    val export = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        gate?.markSafCallback()
        if (uri != null) runTask { manager ->
            checkNotNull(resolver.openOutputStream(uri, "wt")).use {
                manager.export(id, it, includeDecryptedAudio = includePlainAudio)
            }
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("时间戳证据 · RFC 3161") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = VaultDimens.ScreenHorizontal, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            Text(
                "支持离线导出 TSQ 或手动向指定 HTTPS TSA 提交，须由独立可信渠道核对签名证书。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            status?.let { (msg, tone) ->
                InlineStatusBanner(
                    message = msg,
                    icon = if (tone == BadgeTone.Success) Icons.Outlined.Check else Icons.Outlined.Info,
                    tone = tone,
                    onDismiss = { status = null }
                )
            }

            info?.let { current ->
                TonalSectionCard(
                    title = "当前证据状态",
                    badge = {
                        StatusBadge(
                            label = when {
                                current.hasResponse -> "已验签"
                                current.hasRequest -> "待验签"
                                else -> "未生成"
                            },
                            tone = when {
                                current.hasResponse -> BadgeTone.Success
                                current.hasRequest -> BadgeTone.Warning
                                else -> BadgeTone.Neutral
                            }
                        )
                    }
                ) {
                    KeyValueRow("密文 SHA-256", "${current.sealedSha256Hex.take(16)}…")
                    KeyValueRow(
                        "时间戳状态",
                        when {
                            current.hasResponse && current.genTimeMs != null ->
                                Instant.ofEpochMilli(current.genTimeMs).toString()
                            current.hasResponse -> "已保存已验证时间戳"
                            current.hasRequest -> "已生成本地请求，等待验签"
                            else -> "已计算摘要，尚未生成请求"
                        }
                    )
                }
            }

            TonalSectionCard(title = "1. 生成请求与选择证书") {
                FilledTonalButton(
                    onClick = {
                        gate?.suppressNextStopLockForSaf()
                        runCatching { create.launch("record.tsq") }
                            .onFailure { gate?.clearSuppressedStopLock() }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("生成并保存离线请求 (.tsq)") }
                OutlinedButton(
                    onClick = {
                        gate?.suppressNextStopLockForSaf()
                        runCatching { chooseCert.launch(arrayOf("*/*")) }
                            .onFailure { gate?.clearSuppressedStopLock() }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (certificate == null) "选择可信 TSA 签名证书" else "已选签名证书，点此重选") }
            }

            TonalSectionCard(title = "2. 在线提交或离线验签") {
                OutlinedTextField(
                    value = tsaUrl,
                    onValueChange = { tsaUrl = it },
                    label = { Text("HTTPS TSA 地址（可选手动提交）") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        val cert = certificate ?: return@Button
                        val target = tsaUrl.trim()
                        runTask { manager ->
                            val signer = CertificateFactory.getInstance("X.509")
                                .generateCertificate(read(cert, 65536).inputStream()) as X509Certificate
                            manager.submitOnline(id, target, signer)
                        }
                    },
                    enabled = !busy && info?.hasResponse != true && certificate != null &&
                        tsaUrl.trim().startsWith("https://"),
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (info?.hasResponse == true) "已完成 TSA 时间戳存证" else "手动向 TSA 提交并验签") }
                OutlinedButton(
                    onClick = {
                        gate?.suppressNextStopLockForSaf()
                        runCatching { chooseRequest.launch(arrayOf("*/*")) }
                            .onFailure { gate?.clearSuppressedStopLock() }
                    },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) { Text(if (request == null) "选择外部 .tsq（留空则用已存请求）" else "已选外部请求 (.tsq)") }
                FilledTonalButton(
                    onClick = {
                        gate?.suppressNextStopLockForSaf()
                        runCatching { accept.launch(arrayOf("*/*")) }
                            .onFailure { gate?.clearSuppressedStopLock() }
                    },
                    enabled = !busy && info?.hasResponse != true && certificate != null &&
                        (request != null || info?.hasRequest == true),
                    modifier = Modifier.fillMaxWidth()
                ) { Text("选择离线响应 (.tsr) 并验签") }
            }

            TonalSectionCard(title = "3. 导出完整证据包") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includePlainAudio, { includePlainAudio = it })
                    Text("导出时一并包含明文 .opus（需明确确认）", style = MaterialTheme.typography.bodySmall)
                }
                Button(
                    onClick = {
                        gate?.suppressNextStopLockForSaf()
                        runCatching { export.launch("evidence.zip") }
                            .onFailure { gate?.clearSuppressedStopLock() }
                    },
                    enabled = !busy && info?.hasResponse == true,
                    modifier = Modifier.fillMaxWidth()
                ) { Text("导出已验证证据包 (.zip)") }
            }
            Spacer(Modifier.height(4.dp))
        }
    }
}
