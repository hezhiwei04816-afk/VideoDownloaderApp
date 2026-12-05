package com.example.videodownloader

import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class VideoQuality(
    val formatId: String,
    val label: String,
    val detail: String,
    val height: Int,
    val isVideoOnly: Boolean
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    DownloaderScreen()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DownloaderScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var engineReady by remember { mutableStateOf(false) }
    var engineError by remember { mutableStateOf<String?>(null) }

    var inputText by remember { mutableStateOf("") }
    var videoTitle by remember { mutableStateOf<String?>(null) }
    var qualities by remember { mutableStateOf<List<VideoQuality>>(emptyList()) }
    var selectedQuality by remember { mutableStateOf<VideoQuality?>(null) }

    var isParsing by remember { mutableStateOf(false) }
    var isDownloading by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var statusText by remember { mutableStateOf("正在初始化下载引擎...") }

    var showCookieDialog by remember { mutableStateOf(false) }
    val cookieFile = remember { File(context.filesDir, "cookies.txt") }
    var cookieText by remember {
        mutableStateOf(if (cookieFile.exists()) cookieFile.readText() else "")
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            try {
                YoutubeDL.getInstance().init(context.applicationContext)
                FFmpeg.getInstance().init(context.applicationContext)
                engineReady = true
                statusText = "就绪：粘贴 B站 或 抖音 链接即可"
            } catch (e: Exception) {
                engineError = e.localizedMessage ?: "引擎初始化失败"
                statusText = "初始化失败: $engineError"
            }
        }
    }

    fun extractUrl(raw: String): String {
        val regex = Regex("""https?://[^\s"'<>]+""")
        return regex.find(raw)?.value ?: ""
    }

    fun pasteFromClipboard() {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
        if (clip.isNotBlank()) {
            inputText = extractUrl(clip).ifBlank { clip }
        }
    }

    fun parseVideo() {
        val url = extractUrl(inputText)
        if (url.isBlank()) {
            statusText = "请先输入有效的视频链接"
            return
        }
        inputText = url
        scope.launch {
            isParsing = true
            qualities = emptyList()
            selectedQuality = null
            videoTitle = null
            statusText = "正在解析视频信息与画质..."
            try {
                val (title, list) = withContext(Dispatchers.IO) {
                    val req = YoutubeDLRequest(url)
                    if (cookieFile.exists() && cookieFile.readText().isNotBlank()) {
                        req.addOption("--cookies", cookieFile.absolutePath)
                    }
                    val info = YoutubeDL.getInstance().getInfo(req)
                    val parsed = (info.formats ?: emptyList())
                        .filter { (it.height ?: 0) > 0 && !it.vcodec.isNullOrBlank() && it.vcodec != "none" }
                        .sortedByDescending { it.height ?: 0 }
                        .map { fmt ->
                            val h = fmt.height ?: 0
                            val w = fmt.width ?: 0
                            val fpsStr = if ((fmt.fps ?: 0) > 0) "${fmt.fps}帧" else ""
                            val codec = when {
                                fmt.vcodec?.contains("av01") == true -> "AV1"
                                fmt.vcodec?.contains("hev") == true || fmt.vcodec?.contains("h265") == true || fmt.vcodec?.contains("bytevc1") == true -> "H.265"
                                fmt.vcodec?.contains("avc") == true || fmt.vcodec?.contains("h264") == true -> "H.264"
                                else -> fmt.vcodec.orEmpty()
                            }
                            val sizeMb = (fmt.fileSize ?: 0L).takeIf { it > 0 }?.let {
                                String.format(Locale.US, "≈%.1fMB", it / (1024.0 * 1024.0))
                            } ?: ""
                            val videoOnly = fmt.acodec.isNullOrBlank() || fmt.acodec == "none"
                            VideoQuality(
                                formatId = fmt.formatId ?: "best",
                                label = if (w > 0) "${w}x${h}" else "${h}P",
                                detail = listOf(fpsStr, codec, sizeMb).filter { it.isNotBlank() }.joinToString(" · "),
                                height = h,
                                isVideoOnly = videoOnly
                            )
                        }
                    (info.title ?: "未命名视频") to parsed
                }
                videoTitle = title
                qualities = list
                selectedQuality = list.firstOrNull()
                statusText = if (list.isEmpty()) "解析完成，将使用默认最高画质" else "解析成功，请选择画质"
            } catch (e: Exception) {
                statusText = "解析失败: ${e.localizedMessage ?: "请检查链接或 Cookie"}"
            } finally {
                isParsing = false
            }
        }
    }

    fun startDownload(quality: VideoQuality?) {
        val url = extractUrl(inputText)
        if (url.isBlank()) {
            statusText = "请先输入有效链接"
            return
        }
        scope.launch {
            isDownloading = true
            progress = 0f
            statusText = "准备下载..."
            try {
                val savedName = withContext(Dispatchers.IO) {
                    val tempDir = File(context.cacheDir, "dl_tmp").apply {
                        deleteRecursively()
                        mkdirs()
                    }
                    val req = YoutubeDLRequest(url)
                    if (cookieFile.exists() && cookieFile.readText().isNotBlank()) {
                        req.addOption("--cookies", cookieFile.absolutePath)
                    }
                    val fmtArg = when {
                        quality == null -> "bv*+ba/b"
                        quality.isVideoOnly -> "${quality.formatId}+ba/b"
                        else -> quality.formatId
                    }
                    req.addOption("-f", fmtArg)
                    req.addOption("--merge-output-format", "mp4")
                    req.addOption("-o", "${tempDir.absolutePath}/%(title).60s.%(ext)s")

                    YoutubeDL.getInstance().execute(req) { p, _, _ ->
                        if (p >= 0) {
                            progress = (p / 100f).coerceIn(0f, 1f)
                            statusText = "下载中 ${p.toInt()}%"
                        }
                    }

                    val outFile = tempDir.listFiles()?.firstOrNull { it.isFile }
                        ?: throw IllegalStateException("未找到输出视频文件")

                    val finalName = saveToDownloads(context, outFile)
                    tempDir.deleteRecursively()
                    finalName
                }
                progress = 1f
                statusText = "下载完成！已保存到手机“下载”文件夹：$savedName"
            } catch (e: Exception) {
                statusText = "下载失败: ${e.localizedMessage ?: "未知错误"}"
            } finally {
                isDownloading = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("轻下视频", fontWeight = FontWeight.Bold) },
                actions = {
                    TextButton(onClick = { showCookieDialog = true }) {
                        Text(if (cookieText.isNotBlank()) "Cookie ✓" else "Cookie")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = inputText,
                onValueChange = { inputText = it },
                label = { Text("粘贴 B站 / 抖音 链接或分享口令") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                trailingIcon = {
                    TextButton(onClick = { pasteFromClipboard() }) {
                        Text("粘贴")
                    }
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = { parseVideo() },
                    enabled = engineReady && !isParsing && !isDownloading,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isParsing) "解析中..." else "解析画质")
                }

                FilledTonalButton(
                    onClick = { startDownload(selectedQuality) },
                    enabled = engineReady && !isParsing && !isDownloading && inputText.isNotBlank(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (isDownloading) "下载中..." else "直接下载")
                }
            }

            if (isDownloading || progress > 0f) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Text(
                text = statusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            videoTitle?.let { title ->
                Card(
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = title,
                        modifier = Modifier.padding(12.dp),
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (qualities.isNotEmpty()) {
                Text("选择画质：", style = MaterialTheme.typography.titleSmall)
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(qualities) { q ->
                        val isSelected = q == selectedQuality
                        Card(
                            shape = RoundedCornerShape(10.dp),
                            colors = CardDefaults.cardColors(
                                containerColor = if (isSelected)
                                    MaterialTheme.colorScheme.primaryContainer
                                else
                                    MaterialTheme.colorScheme.surfaceVariant
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isDownloading) { selectedQuality = q }
                        ) {
                            Row(
                                modifier = Modifier
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                                    .fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column {
                                    Text(q.label, fontWeight = FontWeight.Bold)
                                    if (q.detail.isNotBlank()) {
                                        Text(
                                            q.detail,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                RadioButton(
                                    selected = isSelected,
                                    onClick = { if (!isDownloading) selectedQuality = q }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCookieDialog) {
        AlertDialog(
            onDismissRequest = { showCookieDialog = false },
            title = { Text("设置 Cookies (可选)") },
            text = {
                OutlinedTextField(
                    value = cookieText,
                    onValueChange = { cookieText = it },
                    label = { Text("粘贴 Netscape 格式 cookies.txt 内容") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    cookieFile.writeText(cookieText)
                    showCookieDialog = false
                    statusText = if (cookieText.isBlank()) "已清除 Cookie" else "Cookie 已保存"
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showCookieDialog = false }) { Text("取消") }
            }
        )
    }
}

private fun saveToDownloads(context: Context, source: File): String {
    val fileName = source.name
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "video/mp4")
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/VideoDownloader")
        }
        val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("无法创建下载文件")
        context.contentResolver.openOutputStream(uri)?.use { out ->
            source.inputStream().use { input -> input.copyTo(out) }
        } ?: throw IllegalStateException("无法写入下载文件")
    } else {
        @Suppress("DEPRECATION")
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "VideoDownloader"
        ).apply { mkdirs() }
        source.copyTo(File(dir, fileName), overwrite = true)
    }
    return fileName
}
