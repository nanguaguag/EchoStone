package com.melonhu.echovault.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.melonhu.echovault.crypto.EvidenceAnchorManager
import com.melonhu.echovault.storage.SqlcipherSegmentStore
import com.melonhu.echovault.storage.StorageTierManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate

@Composable
internal fun EvidenceActions(id: Long) {
    var show by remember(id) { mutableStateOf(false) }
    TextButton({ show = true }) { Text("时间戳证据") }
    if (!show) return
    val context = LocalContext.current.applicationContext
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var request by remember { mutableStateOf<Uri?>(null) }
    var certificate by remember { mutableStateOf<Uri?>(null) }
    fun runTask(block: (EvidenceAnchorManager) -> Unit) {
        status = "处理中…"
        scope.launch {
            status = withContext(Dispatchers.IO) {
                runCatching {
                    val storage = StorageTierManager.create(context)
                    SqlcipherSegmentStore(context, storage).use { block(EvidenceAnchorManager(storage, it)) }
                }.fold({ "操作完成" }, { "操作失败，请核对本地文件、证书和响应" })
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
        if (uri != null) runTask { manager ->
            val bytes = manager.prepare(id)
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { it.write(bytes) }
        }
    }
    val chooseRequest = rememberLauncherForActivityResult(OpenDocument()) { request = it }
    val chooseCert = rememberLauncherForActivityResult(OpenDocument()) { certificate = it }
    val accept = rememberLauncherForActivityResult(OpenDocument()) { uri ->
        val req = request
        val cert = certificate
        if (uri != null && req != null && cert != null) runTask { manager ->
            val signer = CertificateFactory.getInstance("X.509")
                .generateCertificate(read(cert, 65536).inputStream()) as X509Certificate
            manager.accept(id, read(req, 4096), read(uri, 1048576), signer)
        }
    }
    val export = rememberLauncherForActivityResult(CreateDocument("application/zip")) { uri ->
        if (uri != null) runTask { manager ->
            checkNotNull(resolver.openOutputStream(uri, "wt")).use { manager.export(id, it) }
        }
    }
    AlertDialog(onDismissRequest = { show = false }, title = { Text("离线时间戳 · RFC 3161") },
        text = {
            Column {
                Text("将请求自行交给时间戳机构。请通过独立可信渠道核对签名证书，证据包含加密录音和摘要。")
                TextButton({ create.launch("record.tsq") }) { Text("生成并保存请求") }
                TextButton({ chooseRequest.launch(arrayOf("*/*")) }) {
                    Text(if (request == null) "选择原请求" else "已选请求，重新选择")
                }
                TextButton({ chooseCert.launch(arrayOf("*/*")) }) {
                    Text(if (certificate == null) "选择可信签名证书" else "已选证书，重新选择")
                }
                TextButton({ accept.launch(arrayOf("*/*")) }, enabled = request != null && certificate != null) {
                    Text("选择响应并验签")
                }
                TextButton({ export.launch("evidence.zip") }) { Text("导出已验证证据") }
                Text(status)
            }
        }, confirmButton = { TextButton({ show = false }) { Text("关闭") } })
}
