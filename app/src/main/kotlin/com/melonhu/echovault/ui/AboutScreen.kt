package com.melonhu.echovault.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melonhu.echovault.BuildConfig
import com.melonhu.echovault.R
import com.melonhu.echovault.ui.components.BadgeTone
import com.melonhu.echovault.ui.components.StatusBadge
import com.melonhu.echovault.ui.components.TonalSectionCard
import com.melonhu.echovault.ui.components.VaultDivider
import com.melonhu.echovault.ui.theme.VaultDimens
import com.melonhu.echovault.ui.theme.tabular
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ThirdPartyLicenseEntry(
    val name: String,
    val version: String,
    val license: String,
    val url: String,
    val assetFile: String
)

internal object AboutLinks {
    const val REPOSITORY_URL = "https://github.com/nanguaguag/EchoStone"
    const val TELEGRAM_URL = "https://t.me/EchoStone"
    const val TELEGRAM_DISPLAY = "t.me/EchoStone"
    const val LICENSE_NAME = "Apache License 2.0"

    val thirdPartyLicenses: List<ThirdPartyLicenseEntry> = listOf(
        ThirdPartyLicenseEntry(
            name = "AndroidX & Jetpack Compose / Material 3",
            version = "Compose BOM 2025.12.00 · Core 1.17.0 · Lifecycle 2.10.0 · WorkManager 2.11.0 · Biometric 1.1.0 · Fragment 1.7.1 · SQLite 2.7.0",
            license = "Apache-2.0",
            url = "https://source.android.com",
            assetFile = "apache-2.0.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "Kotlin Standard Library & Kotlinx Coroutines",
            version = "Kotlin 2.3.0 · Coroutines 1.10.2",
            license = "Apache-2.0",
            url = "https://github.com/JetBrains/kotlin",
            assetFile = "apache-2.0.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "Xiph libopus",
            version = "1.6.1",
            license = "BSD 3-Clause",
            url = "https://opus-codec.org",
            assetFile = "opus-COPYING.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "libfvad (WebRTC VAD)",
            version = "532ab666",
            license = "BSD 3-Clause",
            url = "https://github.com/dpirch/libfvad",
            assetFile = "libfvad-LICENSE.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "SQLCipher for Android",
            version = "4.21.0",
            license = "BSD 3-Clause",
            url = "https://github.com/sqlcipher/sqlcipher-android",
            assetFile = "sqlcipher-LICENSE.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "sqlite-vec",
            version = "0.1.9",
            license = "Apache-2.0 / MIT",
            url = "https://github.com/asg017/sqlite-vec",
            assetFile = "apache-2.0.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "sherpa-onnx",
            version = "2.0.4",
            license = "Apache-2.0",
            url = "https://github.com/k2-fsa/sherpa-onnx",
            assetFile = "apache-2.0.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "ONNX Runtime (C API Headers)",
            version = "1.28.2",
            license = "MIT",
            url = "https://github.com/microsoft/onnxruntime",
            assetFile = "mit-LICENSE.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "llama.cpp",
            version = "b4514",
            license = "MIT",
            url = "https://github.com/ggml-org/llama.cpp",
            assetFile = "llama-LICENSE.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "Bouncy Castle (bcprov / bcpkix / bcutil)",
            version = "1.87",
            license = "MIT (Bouncy Castle)",
            url = "https://www.bouncycastle.org",
            assetFile = "bouncycastle-LICENSE.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "Apache Commons Compress",
            version = "1.27.1",
            license = "Apache-2.0",
            url = "https://commons.apache.org/proper/commons-compress/",
            assetFile = "apache-2.0.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "Xposed Framework API",
            version = "82",
            license = "Apache-2.0",
            url = "https://github.com/rovo89/XposedBridge",
            assetFile = "apache-2.0.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "BIP-39 English Wordlist",
            version = "BIP-0039",
            license = "MIT",
            url = "https://github.com/bitcoin/bips",
            assetFile = "mit-LICENSE.txt"
        ),
        ThirdPartyLicenseEntry(
            name = "离线开源模型权重（按需外部下载）",
            version = "SenseVoice-Small · CAM++ 3D-Speaker · Silero VAD · BGE-small-zh · CED AudioSet · WenetSpeech KWS · Qwen2.5-3B",
            license = "Apache-2.0 / MIT",
            url = "https://github.com/k2-fsa/sherpa-onnx",
            assetFile = "apache-2.0.txt"
        )
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AboutSubpage(onBack: () -> Unit) {
    val context = LocalContext.current
    val gate = (LocalActivity.current as? MainActivity)?.gate
    var viewingLicense by remember { mutableStateOf<Pair<String, String>?>(null) }
    var licenseText by remember { mutableStateOf("") }

    BackHandler(onBack = onBack)

    fun openExternal(url: String) {
        gate?.suppressNextStopLock()
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }.onFailure {
            gate?.clearSuppressedStopLock()
        }
    }

    LaunchedEffect(viewingLicense) {
        val target = viewingLicense ?: return@LaunchedEffect
        licenseText = withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open("licenses/${target.second}").bufferedReader().use { it.readText() }
            }.getOrDefault("无法读取许可协议原文")
        }
    }

    viewingLicense?.let { (title, _) ->
        AlertDialog(
            onDismissRequest = { viewingLicense = null },
            title = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    Text(
                        text = licenseText.ifEmpty { "正在加载许可原文…" },
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { viewingLicense = null }) { Text("关闭") }
            }
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                title = { Text("关于应用") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回设置")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .navigationBarsPadding()
                .padding(horizontal = VaultDimens.ScreenHorizontal),
            contentPadding = PaddingValues(top = 8.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(VaultDimens.SectionGap)
        ) {
            item {
                Surface(
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp, horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Image(
                            painter = painterResource(R.drawable.ic_app_logo),
                            contentDescription = stringResource(R.string.app_name),
                            modifier = Modifier
                                .size(76.dp)
                                .clip(RoundedCornerShape(20.dp))
                        )
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall
                        )
                        StatusBadge(
                            label = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            tone = BadgeTone.Primary
                        )
                        Text(
                            text = "EchoStone · 本地优先、零知识加密的个人声学记忆系统",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                TonalSectionCard(
                    title = "开源与社区",
                    icon = Icons.Outlined.Info
                ) {
                    AboutLinkRow(
                        icon = Icons.Outlined.Description,
                        title = "项目仓库",
                        subtitle = AboutLinks.REPOSITORY_URL,
                        onClick = { openExternal(AboutLinks.REPOSITORY_URL) }
                    )
                    VaultDivider()
                    AboutLinkRow(
                        icon = Icons.Outlined.Forum,
                        title = "Telegram 交流群",
                        subtitle = AboutLinks.TELEGRAM_DISPLAY,
                        onClick = { openExternal(AboutLinks.TELEGRAM_URL) }
                    )
                    VaultDivider()
                    AboutLinkRow(
                        icon = Icons.Outlined.Gavel,
                        title = "开源许可证",
                        subtitle = "${AboutLinks.LICENSE_NAME}（点击查看全文）",
                        showExternalIcon = false,
                        onClick = { viewingLicense = "EchoStone · ${AboutLinks.LICENSE_NAME}" to "apache-2.0.txt" }
                    )
                }
            }

            item {
                TonalSectionCard(
                    title = "第三方依赖与开源许可",
                    subtitle = "点击任一项目查看对应许可协议全文。",
                    icon = Icons.Outlined.Gavel
                ) {
                    AboutLinks.thirdPartyLicenses.forEachIndexed { idx, entry ->
                        if (idx > 0) VaultDivider()
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { viewingLicense = "${entry.name} (${entry.license})" to entry.assetFile }
                                .padding(vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = entry.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f)
                                )
                                Spacer(Modifier.size(8.dp))
                                StatusBadge(entry.license, tone = BadgeTone.Neutral)
                            }
                            Text(
                                text = entry.version,
                                style = MaterialTheme.typography.bodySmall.tabular(),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AboutLinkRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    showExternalIcon: Boolean = true,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (showExternalIcon) {
            Icon(
                Icons.AutoMirrored.Outlined.OpenInNew,
                contentDescription = "打开链接",
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
