package com.melonhu.echovault.ui

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.time.Instant

@Composable
internal fun EvidenceActions(id: Long) {
    var show by remember(id) { mutableStateOf(false) }
    TextButton({ show = true }) { Text("时间戳证据") }
    if (!show) return
    val gate = (LocalActivity.current as? MainActivity)?.gate
    val context = LocalContext.current.applicationContext
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<EvidenceStatus?>(null) }
    var request by remember { mutableStateOf<Uri?>(null) }
    var certificate by remember { mutableStateOf<Uri?>(null) }
    var tsaUrl by remember { mutableStateOf("") }
    var includePlainAudio by remember { mutableStateOf(false) }

    fun refreshStatus() {
        scope.launch {
            info = withContext(Dispatchers.IO) {
                runCatching {
                    val storage = StorageTierManager.create(context)
                    SqlcipherSegmentStore(context, storage).use { EvidenceAnchorManager(storage, it).status(id) }
                }.getOrNull()
            }
        }
    }
    LaunchedEffect(id, show) { refreshStatus() }

    fun runTask(block: (EvidenceAnchorManager) -> Unit) {
        status = "处理中…"
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    val storage = StorageTierManager.create(context)
                    SqlcipherSegmentStore(context, storage).use { block(EvidenceAnchorManager(storage, it)) }
                }.fold({ "操作完成" }, { "操作失败，请核对本地文件、证书和响应" })
            }
            refreshStatus()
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
        if (uri != null) runTask { manager ->
            val bytes = manager.prepare(id)
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
        }
    }
    val chooseRequest = rememberLauncherForActivityResult(OpenDocument()) { request = it }
    val chooseCert = rememberLauncherForActivityResult(OpenDocument()) { certificate = it }
    val accept = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        val cert = certificate
        if (uri != null && cert != null) runTask { manager ->
            val signer = CertificateFactory.getInstance("X.509")
                .generateCertificate(read(cert, 65536).inputStream()) as X509Certificate
            val reqBytes = request?.let { read(it, 4096) }
            manager.accept(id, reqBytes, read(uri, 1048576), signer)
        }
    }
    val export = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runTask { manager ->
            checkNotNull(resolver.openOutputStream(uri, "wt")).use {
                manager.export(id, it, includeDecryptedAudio = includePlainAudio)
            }
        }
    }
    AlertDialog(
        onDismissRequest = { show = false },
        title = { Text("时间戳证据 · RFC 3161") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                info?.let { current ->
                    Text(
                        "密文摘要：${current.sealedSha256Hex.take(16)}…",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        when {
                            current.hasResponse && current.genTimeMs != null ->
                                "已验证时间戳：${Instant.ofEpochMilli(current.genTimeMs)}"
                            current.hasResponse -> "已保存已验证时间戳"
                            current.hasRequest -> "已生成本地请求，等待验签"
                            else -> "已计算摘要，尚未生成请求"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text("支持离线导出 TSQ 或手动向指定 HTTPS TSA 提交，须由独立可信渠道核对签名证书。")
                TextButton({
                    gate?.suppressNextStopLock()
                    create.launch("record.tsq")
                }) { Text("生成并保存离线请求 (.tsq)") }
                TextButton({
                    gate?.suppressNextStopLock()
                    chooseCert.launch(arrayOf("*/*"))
                }) {
                    Text(if (certificate == null) "选择可信 TSA 签名证书" else "已选证书，重新选择")
                }
                OutlinedTextField(
                    value = tsaUrl,
                    onValueChange = { tsaUrl = it },
                    label = { Text("HTTPS TSA 地址（可选手动提交）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                TextButton(
                    onClick = {
                        val cert = certificate ?: return@TextButton
                        val target = tsaUrl.trim()
                        runTask { manager ->
                            val signer = CertificateFactory.getInstance("X.509")
                                .generateCertificate(read(cert, 65536).inputStream()) as X509Certificate
                            manager.submitOnline(id, target, signer)
                        }
                    },
                    enabled = certificate != null && tsaUrl.trim().startsWith("https://")
                ) { Text("手动向 TSA 提交并验签") }
                TextButton({
                    gate?.suppressNextStopLock()
                    chooseRequest.launch(arrayOf("*/*"))
                }) {
                    Text(if (request == null) "选择外部 .tsq（留空则用已存请求）" else "已选外部请求")
                }
                TextButton(
                    onClick = {
                        gate?.suppressNextStopLock()
                        accept.launch(arrayOf("*/*"))
                    },
                    enabled = certificate != null && (request != null || info?.hasRequest == true)
                ) { Text("选择离线响应 (.tsr) 并验签") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(includePlainAudio, { includePlainAudio = it })
                    Text("导出时一并包含明文 .opus（需明确确认）", style = MaterialTheme.typography.bodySmall)
                }
                TextButton(
                    onClick = {
                        gate?.suppressNextStopLock()
                        export.launch("evidence.zip")
                    },
                    enabled = info?.hasResponse == true
                ) { Text("导出已验证证据包 (.zip)") }
                if (status.isNotEmpty()) Text(status, style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ show = false }) { Text("关闭") } }
    )
}
