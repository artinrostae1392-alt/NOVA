package com.nova.messenger

import android.Manifest
import android.os.Bundle
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.os.Build
import android.media.MediaRecorder
import android.media.AudioManager
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Base64
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.compose.animation.animateContentSize
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.webrtc.SurfaceViewRenderer
import java.net.HttpURLConnection
import java.net.URL
import java.io.File
import java.security.MessageDigest

@Volatile private var NOVA_API = "http://127.0.0.1:8787"
private val Teal = Color(0xFF3390EC)
private val Ink = Color(0xFF182533)
private val Muted = Color(0xFF718096)
private val Canvas = Color(0xFFF4F7FB)
private val White = Color.White

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySharedServerAddress(intent)
        applyInviteIntent(intent)
        window.statusBarColor = android.graphics.Color.rgb(22, 143, 229)
        window.navigationBarColor = android.graphics.Color.rgb(255, 255, 255)
        createNovaNotificationChannel(this)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent { CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) { NovaRoot() } }
    }

    private fun applySharedServerAddress(source: Intent?) {
        if (source?.action != Intent.ACTION_SEND) return
        val shared = source.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
        val candidate = Regex("https?://[^\\s]+", RegexOption.IGNORE_CASE).find(shared)?.value?.trimEnd('.', ',', ')', ']') ?: return
        if (!candidate.startsWith("http://") && !candidate.startsWith("https://")) return
        getSharedPreferences("nova_session", Context.MODE_PRIVATE).edit().putString("server_url", candidate).apply()
        NOVA_API = candidate.trimEnd('/')
    }

    private fun applyInviteIntent(source: Intent?) {
        val data = source?.data ?: return
        if (source.action != Intent.ACTION_VIEW || data.scheme != "nova" || data.host != "join") return
        val token = data.pathSegments.lastOrNull()?.trim().orEmpty()
        if (token.matches(Regex("[A-Za-z0-9_-]{20,80}"))) {
            getSharedPreferences("nova_session", Context.MODE_PRIVATE).edit().putString("pending_invite_token", token).apply()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyInviteIntent(intent)
    }
}

private const val NOVA_NOTIFICATION_CHANNEL = "nova_messages"

private fun createNovaNotificationChannel(context: Context) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val channel = NotificationChannel(NOVA_NOTIFICATION_CHANNEL, "اعلان‌های NOVA", NotificationManager.IMPORTANCE_HIGH)
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
}

private fun showNovaLiveNotification(context: Context, type: String) {
    val message = when (type) {
        "message" -> "پیام خصوصی جدید دریافت شد"
        "group_message" -> "در یکی از گروه‌ها پیام جدیدی ارسال شد"
        "channel_post" -> "در یکی از کانال‌ها پست جدیدی منتشر شد"
        "discussion_message" -> "در گفت‌وگوی کانال پیام جدیدی وجود دارد"
        else -> return
    }
    val intent = Intent(context, MainActivity::class.java).apply {
        flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
    }
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
    val pending = PendingIntent.getActivity(context, type.hashCode(), intent, flags)
    val notification = NotificationCompat.Builder(context, NOVA_NOTIFICATION_CHANNEL)
        .setSmallIcon(android.R.drawable.sym_action_chat)
        .setContentTitle("NOVA")
        .setContentText(message)
        .setContentIntent(pending)
        .setAutoCancel(true)
        .setPriority(NotificationCompat.PRIORITY_HIGH)
        .build()
    try {
        NotificationManagerCompat.from(context).notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
    } catch (_: SecurityException) { }
}

private suspend fun novaRequest(path: String, method: String = "GET", body: JSONObject? = null, token: String? = null): String = withContext(Dispatchers.IO) {
    val connection = URL(NOVA_API + path).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.connectTimeout = 8000
        connection.readTimeout = 15000
        connection.setRequestProperty("Content-Type", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token)
        if (body != null) {
            connection.doOutput = true
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val result = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
        if (code !in 200..299) {
            val serverError = try {
                JSONObject(result).optString("error").takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                result.trim().take(240).takeIf { it.isNotBlank() }
            }
            throw IllegalStateException((serverError ?: "خطا در ارتباط با سرور") + " (HTTP " + code + ")")
        }
        result
    } finally { connection.disconnect() }
}

private data class NovaChat(val id: String, val name: String, val preview: String = "", val type: String = "direct", val members: Int = 0, val verified: Boolean = false, val avatarMediaId: String = "", val joined: Boolean = true, val owner: Boolean = false)
private data class NovaMessage(val id: Long, val sender: String, val text: String, val time: Long, val senderName: String = "", val verified: Boolean = false, val owner: Boolean = false, val replyToId: Long = 0L, val replyText: String = "", val replySender: String = "", val read: Boolean = false)

private suspend fun uploadNovaStream(
    context: Context,
    uri: Uri,
    name: String,
    mime: String,
    targetType: String,
    targetId: String,
    recipient: String,
    token: String,
    asSticker: Boolean = false
): JSONObject = withContext(Dispatchers.IO) {
    if (mime.isBlank()) throw IllegalStateException("نوع فایل مشخص نیست")
    if (asSticker && !mime.startsWith("image/")) throw IllegalStateException("استیکر باید تصویر باشد.")
    val query = listOf(
        "targetType" to targetType,
        "targetId" to targetId,
        "recipient" to recipient,
        "name" to name.take(80),
        "mime" to mime,
        "asSticker" to asSticker.toString()
    ).joinToString("&") { (key,value) ->
        java.net.URLEncoder.encode(key,"UTF-8") + "=" + java.net.URLEncoder.encode(value,"UTF-8")
    }
    val connection = URL(NOVA_API + "/api/media/stream?" + query).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.connectTimeout = 15000
        connection.readTimeout = 0
        connection.setRequestProperty("Content-Type", mime)
        connection.setRequestProperty("Authorization", "Bearer " + token)
        connection.doOutput = true
        connection.setChunkedStreamingMode(64 * 1024)
        val source = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("خواندن فایل ممکن نشد")
        source.use { input ->
            connection.outputStream.use { output ->
                input.copyTo(output, 64 * 1024)
            }
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "{}"
        if (code !in 200..299) {
            val error = JSONObject(response)
            throw IllegalStateException(error.optString("error","خطا در ارسال فایل"))
        }
        JSONObject(response)
    } finally {
        connection.disconnect()
    }
}

private suspend fun uploadNovaBytes(context: Context, bytes: ByteArray, name: String, mime: String, chat: NovaChat, token: String, asSticker: Boolean = false): String {
    if (bytes.isEmpty()) throw IllegalStateException("فایل خالی است")
    val temp = File.createTempFile("nova-upload-", ".tmp", context.cacheDir)
    try {
        withContext(Dispatchers.IO) { temp.outputStream().use { it.write(bytes) } }
        val result = uploadNovaStream(
            context, Uri.fromFile(temp), name, mime, chat.type,
            if (chat.type == "direct") "" else chat.id,
            if (chat.type == "direct") chat.id else "",
            token, asSticker
        )
        return result.optString("mediaId")
    } finally {
        temp.delete()
    }
}

private suspend fun uploadNovaAvatar(context: Context, uri: Uri, chat: NovaChat, token: String): String {
    if (chat.type != "group" && chat.type != "channel") throw IllegalStateException("تصویر فقط برای گروه یا کانال قابل تنظیم است")
    val mime = context.contentResolver.getType(uri) ?: ""
    if (!mime.startsWith("image/")) throw IllegalStateException("تصویر پروفایل باید عکس باشد")
    val name = "profile-image"
    val result = uploadNovaStream(context,uri,name,mime,chat.type + "_avatar",chat.id,"",token)
    return result.optString("mediaId")
}

private suspend fun uploadNovaMedia(context: Context, uri: Uri, chat: NovaChat, token: String, asSticker: Boolean = false): String {
    val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
    val name = uri.lastPathSegment?.substringAfterLast('/')?.take(80)?.ifBlank { "attachment" } ?: "attachment"
    val result = uploadNovaStream(
        context,uri,name,mime,chat.type,
        if (chat.type == "direct") "" else chat.id,
        if (chat.type == "direct") chat.id else "",
        token,asSticker
    )
    return result.optString("mediaId")
}


@Composable
private fun VoiceRoomsScreen(
    rooms: List<JSONObject>,
    token: String,
    currentUser: String,
    onRefresh: () -> Unit,
    onNotice: (String) -> Unit,
    onRoomsChanged: () -> Unit
) {
    var showCreate by remember { mutableStateOf(false) }
    var roomName by remember { mutableStateOf("") }
    var roomPassword by remember { mutableStateOf("") }
    var joining by remember { mutableStateOf<Long?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("گفت‌وگوی گروهی صوتی", fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ink)
                Text("اتاق‌های عمومی و رمزدار", fontSize = 11.sp, color = Muted)
            }
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, "تازه‌سازی") }
            IconButton(onClick = { showCreate = true }) { Icon(Icons.Filled.Add, "ساخت اتاق") }
        }
        Text("ساخت اتاق از داخل پیام‌رسان فقط برای حساب‌هایی فعال است که مدیر به آن‌ها تگ «ویسکال» داده باشد.", color = Muted, fontSize = 11.sp, modifier = Modifier.padding(vertical = 8.dp))
        if (rooms.isEmpty()) {
            EmptyState("هنوز اتاقی وجود ندارد", "با دکمه + یک اتاق بساز یا بعداً دوباره فهرست را تازه کن.")
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 20.dp)) {
                items(rooms) { room ->
                    Card(shape = RoundedCornerShape(18.dp), colors = CardDefaults.cardColors(containerColor = White)) {
                        Row(Modifier.fillMaxWidth().padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(42.dp).background(Color(0xFFE2F4F2), CircleShape), contentAlignment = Alignment.Center) {
                                Icon(if (room.optBoolean("locked")) Icons.Filled.Lock else Icons.Filled.HeadsetMic, null, tint = Teal)
                            }
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                Text(room.optString("name"), color = Ink, fontWeight = FontWeight.Bold)
                                Text("@" + room.optString("owner") + " · " + room.optInt("members") + " عضو" + if (room.optBoolean("locked")) " · رمزدار" else " · بدون رمز", color = Muted, fontSize = 10.sp)
                            }
                            if (room.optString("owner") == currentUser) {
                                IconButton(onClick = {
                                    scope.launch {
                                        try {
                                            novaRequest("/api/voice-rooms/" + room.optLong("id"), "DELETE", token = token)
                                            onRoomsChanged(); onNotice("اتاق حذف شد")
                                        } catch (e: Exception) { onNotice(e.message ?: "حذف اتاق ناموفق بود") }
                                    }
                                }) { Icon(Icons.Filled.Delete, "حذف اتاق", tint = Color(0xFFCC4D59)) }
                            } else {
                                Button(onClick = { joining = room.optLong("id") }) { Text("ورود") }
                            }
                        }
                    }
                }
            }
        }
    }
    if (showCreate) {
        AlertDialog(
            onDismissRequest = { showCreate = false },
            title = { Text("ساخت اتاق گفت‌وگوی صوتی") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    OutlinedTextField(roomName, { roomName = it.take(32) }, label = { Text("نام اتاق") }, singleLine = true)
                    OutlinedTextField(roomPassword, { roomPassword = it.take(64) }, label = { Text("رمز اتاق (اختیاری)") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        try {
                            novaRequest("/api/voice-rooms", "POST", JSONObject().put("name",roomName.trim()).put("password",roomPassword), token)
                            showCreate = false; roomName = ""; roomPassword = ""
                            onRoomsChanged(); onNotice("اتاق ساخته شد")
                        } catch (e: Exception) { onNotice(e.message ?: "ساخت اتاق ناموفق بود") }
                    }
                }) { Text("ساخت") }
            },
            dismissButton = { TextButton(onClick = { showCreate = false }) { Text("انصراف") } }
        )
    }
    if (joining != null) {
        var pass by remember(joining) { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { joining = null },
            title = { Text("ورود به اتاق") },
            text = { OutlinedTextField(pass, { pass = it }, label = { Text("رمز اتاق") }, singleLine = true, visualTransformation = PasswordVisualTransformation()) },
            confirmButton = {
                TextButton(onClick = {
                    val id = joining ?: return@TextButton
                    scope.launch {
                        try {
                            novaRequest("/api/voice-rooms/" + id + "/join", "POST", JSONObject().put("password",pass), token)
                            joining = null; onRoomsChanged()
                            onNotice("عضویت در اتاق انجام شد؛ تماس چندنفره هنوز به موتور صوتی چندکاربره نیاز دارد.")
                        } catch (e: Exception) { onNotice(e.message ?: "ورود به اتاق ناموفق بود") }
                    }
                }) { Text("ورود") }
            },
            dismissButton = { TextButton(onClick = { joining = null }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun NovaSticker(mediaId: String, token: String) {
    var bitmap by remember(mediaId) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var failed by remember(mediaId) { mutableStateOf(false) }
    LaunchedEffect(mediaId) {
        try {
            bitmap = withContext(Dispatchers.IO) {
                val connection = URL(NOVA_API + "/api/media/" + mediaId).openConnection() as HttpURLConnection
                try {
                    connection.setRequestProperty("Authorization", "Bearer " + token)
                    connection.connectTimeout = 8000
                    connection.readTimeout = 20000
                    if (connection.responseCode !in 200..299) throw IllegalStateException("Sticker unavailable")
                    connection.inputStream.use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                } finally { connection.disconnect() }
            }
            if (bitmap == null) failed = true
        } catch (_: Exception) { failed = true }
    }
    if (bitmap != null) {
        Image(bitmap = bitmap!!, contentDescription = "استیکر", modifier = Modifier.widthIn(max = 220.dp).heightIn(max = 220.dp), contentScale = ContentScale.Fit)
    } else {
        Text(if (failed) "استیکر در دسترس نیست" else "در حال بارگذاری استیکر…", color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun NovaAvatar(mediaId: String, token: String, name: String, size: androidx.compose.ui.unit.Dp, background: Color = avatarColor(name)) {
    var bitmap by remember(mediaId) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(mediaId, token) {
        bitmap = null
        if (mediaId.isNotBlank() && mediaId != "0") {
            try {
                bitmap = withContext(Dispatchers.IO) {
                    val connection = URL(NOVA_API + "/api/media/" + mediaId).openConnection() as HttpURLConnection
                    try {
                        connection.setRequestProperty("Authorization", "Bearer " + token)
                        connection.connectTimeout = 7000
                        connection.readTimeout = 12000
                        if (connection.responseCode !in 200..299) throw IllegalStateException("Avatar unavailable")
                        connection.inputStream.use { BitmapFactory.decodeStream(it)?.asImageBitmap() }
                    } finally { connection.disconnect() }
                }
            } catch (_: Exception) { bitmap = null }
        }
    }
    if (bitmap != null) Image(bitmap = bitmap!!, contentDescription = name, modifier = Modifier.size(size).clip(CircleShape), contentScale = ContentScale.Crop)
    else Box(Modifier.size(size).background(background, CircleShape), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase(), color = White, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.4f).sp)
    }
}

private suspend fun downloadNovaSticker(mediaId: String, token: String): Pair<ByteArray, String> = withContext(Dispatchers.IO) {
    val connection = URL(NOVA_API + "/api/media/" + mediaId).openConnection() as HttpURLConnection
    try {
        connection.setRequestProperty("Authorization", "Bearer " + token)
        connection.connectTimeout = 8000
        connection.readTimeout = 20000
        if (connection.responseCode !in 200..299) throw IllegalStateException("دریافت استیکر ناموفق بود")
        val mime = connection.contentType?.substringBefore(';')?.trim()?.takeIf { it.startsWith("image/") } ?: "image/png"
        val bytes = connection.inputStream.use { it.readBytes() }
        if (bytes.isEmpty() || bytes.size > 10 * 1024 * 1024) throw IllegalStateException("فایل استیکر معتبر نیست")
        Pair(bytes, mime)
    } finally { connection.disconnect() }
}

private suspend fun openNovaMedia(context: Context, mediaId: String, token: String) {
    val fileAndMime = withContext(Dispatchers.IO) {
        val connection = URL(NOVA_API + "/api/media/" + mediaId).openConnection() as HttpURLConnection
        val downloaded = try {
            connection.setRequestProperty("Authorization", "Bearer " + token)
            connection.connectTimeout = 8000
            connection.readTimeout = 30000
            if (connection.responseCode !in 200..299) throw IllegalStateException("دریافت فایل ناموفق بود")
            val mime = connection.contentType?.substringBefore(';') ?: "application/octet-stream"
            val ext = when {
                mime == "image/jpeg" -> "jpg"
                mime == "image/png" -> "png"
                mime == "image/webp" -> "webp"
                mime == "video/mp4" -> "mp4"
                mime == "audio/mp4" -> "m4a"
                mime == "audio/mpeg" -> "mp3"
                mime == "audio/ogg" -> "ogg"
                mime == "application/pdf" -> "pdf"
                mime == "application/zip" -> "zip"
                mime == "text/plain" -> "txt"
                else -> "bin"
            }
            val file = File(context.cacheDir, "nova_media_" + mediaId + "." + ext)
            connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
            Pair(file, mime)
        } finally { connection.disconnect() }

        // Record statistics only after the media response was downloaded successfully.
        for (event in listOf("view", "download")) {
            try {
                val eventConnection = URL(NOVA_API + "/api/media/" + mediaId + "/" + event).openConnection() as HttpURLConnection
                try {
                    eventConnection.requestMethod = "POST"
                    eventConnection.setRequestProperty("Authorization", "Bearer " + token)
                    eventConnection.connectTimeout = 8000
                    eventConnection.readTimeout = 8000
                    val code = eventConnection.responseCode
                    val stream = if (code in 200..299) eventConnection.inputStream else eventConnection.errorStream
                    stream?.use { it.readBytes() }
                } finally { eventConnection.disconnect() }
            } catch (_: Exception) { }
        }
        downloaded
    }
    withContext(Dispatchers.Main) {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".files", fileAndMime.first)
        val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, fileAndMime.second)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(intent)
    }
}

@Composable
private fun MediaStatsBar(mediaId: String, token: String, refreshKey: Int) {
    var stats by remember(mediaId) { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(mediaId, token, refreshKey) {
        try { stats = JSONObject(novaRequest("/api/media/" + mediaId + "/stats", token = token)) }
        catch (_: Exception) { stats = null }
    }
    val data = stats
    if (data != null) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Filled.Visibility, null, tint = Muted, modifier = Modifier.size(13.dp))
                Text(data.optInt("views").toString(), color = Muted, fontSize = 10.sp)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Icon(Icons.Filled.FileDownload, null, tint = Muted, modifier = Modifier.size(13.dp))
                Text(data.optInt("downloads").toString(), color = Muted, fontSize = 10.sp)
            }
            Text(formatMediaSize(data.optLong("size")), color = Muted, fontSize = 10.sp)
        }
    }
}

private fun formatMediaSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L -> String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
    else -> "$bytes B"
}

@Composable
private fun NovaRoot() {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("nova_session", Context.MODE_PRIVATE) }
    var serverUrl by remember { mutableStateOf("http://127.0.0.1:8787") }
    var serverOnline by remember { mutableStateOf(false) }
    var featureFlags by remember { mutableStateOf(JSONObject().put("text_messages",true).put("photo_sharing",true).put("file_sharing",true).put("voice_messages",true).put("audio_calls",true).put("video_calls",true).put("groups",true).put("channels",true)) }
    var syncing by remember { mutableStateOf(false) }
    var dark by remember { mutableStateOf(false) }
    var token by remember { mutableStateOf<String?>(null) }
    var me by remember { mutableStateOf("") }
    var displayName by remember { mutableStateOf("") }
    var phoneNumber by remember { mutableStateOf("") }
    var bio by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("fa") }
    var password by remember { mutableStateOf("") }
    var register by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var updateInfo by remember { mutableStateOf<JSONObject?>(null) }
    var showUpdateDialog by remember { mutableStateOf(false) }
    var updateDownloading by remember { mutableStateOf(false) }
    var tab by remember { mutableIntStateOf(0) }
    var voiceRooms by remember { mutableStateOf(listOf<JSONObject>()) }
    var showNewMessage by remember { mutableStateOf(false) }
    var filter by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    var searchedUsers by remember { mutableStateOf(listOf<NovaChat>()) }
    var chats by remember { mutableStateOf(listOf<NovaChat>()) }
    var pinnedChats by remember {
        mutableStateOf(
            prefs.getString("pinned_order", null)?.split("\n")?.filter { it.isNotBlank() }
                ?: prefs.getStringSet("pinned_chats", emptySet())?.toList()?.sorted().orEmpty()
        )
    }
    var mutedChats by remember { mutableStateOf(prefs.getStringSet("muted_chats", emptySet())?.toSet() ?: emptySet()) }
    var groups by remember { mutableStateOf(listOf<NovaChat>()) }
    var channels by remember { mutableStateOf(listOf<NovaChat>()) }
    var active by remember { mutableStateOf<NovaChat?>(null) }
    var callTarget by remember { mutableStateOf<NovaChat?>(null) }
    var callMode by remember { mutableStateOf("video") }
    var incomingCaller by remember { mutableStateOf("") }
    var incomingMode by remember { mutableStateOf("audio") }
    var isIncomingCall by remember { mutableStateOf(false) }
    var incomingCallClient by remember { mutableStateOf<CallSignalingClient?>(null) }
    LaunchedEffect(query, tab, token) {
        val term = query.trim().removePrefix("@")
        if (tab != 0 || token.isNullOrBlank() || term.length < 2) {
            searchedUsers = emptyList()
        } else {
            delay(350)
            if (query.trim().removePrefix("@") == term && tab == 0) {
                try {
                    val results = JSONArray(novaRequest("/api/users/search?q=" + Uri.encode(term), token = token))
                    searchedUsers = (0 until results.length()).map { index ->
                        val user = results.getJSONObject(index)
                        val username = user.optString("username")
                        NovaChat(username, user.optString("displayName").ifBlank { username }, "شروع گفت‌وگوی خصوصی · @" + username, "direct")
                    }.filterNot { user -> chats.any { it.type == "direct" && it.id.equals(user.id, true) } }
                } catch (_: Exception) { searchedUsers = emptyList() }
            }
        }
    }

    var messages by remember { mutableStateOf(listOf<NovaMessage>()) }
    var draft by remember { mutableStateOf("") }
    fun draftKey(chat: NovaChat) = "draft_" + me + "_" + chat.type + "_" + chat.id
    fun restoreDraft(chat: NovaChat) { draft = prefs.getString(draftKey(chat), "").orEmpty() }
    var forwardMessage by remember { mutableStateOf<NovaMessage?>(null) }
    var dialog by remember { mutableStateOf("") }
    var dialogName by remember { mutableStateOf("") }
    var dialogDescription by remember { mutableStateOf("") }
    var dialogMembers by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val scheme = if (dark) darkColorScheme(primary = Color(0xFF66B8FF), secondary = Color(0xFF8ACBFF), background = Color(0xFF101923), surface = Color(0xFF192635), onSurface = Color(0xFFEAF2FA), onBackground = Color(0xFFEAF2FA)) else lightColorScheme(primary = Teal, secondary = Color(0xFF5BA9F4), background = Canvas, surface = White, onSurface = Ink, onBackground = Ink)

    fun loadVoiceRooms() {
        val auth = token ?: return
        scope.launch {
            try {
                val rows = JSONArray(novaRequest("/api/voice-rooms", token = auth))
                voiceRooms = (0 until rows.length()).map { rows.getJSONObject(it) }
            } catch (e: Exception) { notice = e.message ?: "دریافت اتاق‌ها ناموفق بود" }
        }
    }

    fun loadHome() {
        val auth = token ?: return
        scope.launch {
            syncing = true
            try {
                novaRequest("/health")
                try { featureFlags = JSONObject(novaRequest("/api/features")) } catch (_: Exception) { }
                serverOnline = true
                try {
                    @Suppress("DEPRECATION")
                    val installedVersion = context.packageManager.getPackageInfo(context.packageName, 0).versionCode
                    val release = JSONObject(novaRequest("/api/app-update?versionCode=" + installedVersion))
                    if (release.optBoolean("available")) { updateInfo = release; showUpdateDialog = true }
                } catch (_: Exception) { }
                val direct = JSONArray(novaRequest("/api/chats", token = auth))
                chats = (0 until direct.length()).map { i ->
                    val o = direct.getJSONObject(i)
                    NovaChat(o.optString("username"), o.optString("displayName").ifBlank { o.optString("username") }, o.optString("lastMessage"), verified = o.optBoolean("verified"), owner = o.optBoolean("owner"))
                }
                chats = listOf(NovaChat("official_support", "پشتیبانی رسمی", "پیام‌های رسمی NOVA", "support", verified = true), NovaChat("saved", "پیام‌های ذخیره‌شده", "فضای شخصی", "saved")) + chats
                prefs.edit().putString("cache_chats", direct.toString()).apply()
                val ga = JSONArray(novaRequest("/api/groups", token = auth))
                groups = (0 until ga.length()).map { i -> val o = ga.getJSONObject(i); NovaChat(o.optString("id"), o.optString("name"), "گروه · " + o.optString("owner"), "group", o.optInt("members"), avatarMediaId = o.optString("avatarMediaId"), joined = o.optBoolean("joined", true), owner = o.optString("owner") == me) }
                prefs.edit().putString("cache_groups", ga.toString()).apply()
                val ca = JSONArray(novaRequest("/api/channels", token = auth))
                channels = (0 until ca.length()).map { i -> val o = ca.getJSONObject(i); NovaChat(o.optString("id"), o.optString("name"), o.optString("description"), "channel", o.optInt("members"), avatarMediaId = o.optString("avatarMediaId"), joined = o.optBoolean("joined", true), owner = o.optString("owner") == me) }
                prefs.edit().putString("cache_channels", ca.toString()).apply()
                notice = ""
            } catch (e: Exception) {
                serverOnline = false
                notice = "اتصال به سرور برقرار نیست: " + (e.message ?: "خطای ناشناخته") + " — وضعیت سرور و نشانی آن را بررسی کن."
                try {
                    val d = JSONArray(prefs.getString("cache_chats", "[]"))
                    chats = (0 until d.length()).map { i -> val o=d.getJSONObject(i); NovaChat(o.optString("username"),o.optString("displayName").ifBlank { o.optString("username") },o.optString("lastMessage"), verified = o.optBoolean("verified"), owner = o.optBoolean("owner")) }
                    chats = listOf(NovaChat("official_support", "پشتیبانی رسمی", "پیام‌های رسمی NOVA", "support"), NovaChat("saved", "پیام‌های ذخیره‌شده", "فضای شخصی", "saved")) + chats
                    val g = JSONArray(prefs.getString("cache_groups", "[]"))
                    groups = (0 until g.length()).map { i -> val o=g.getJSONObject(i); NovaChat(o.optString("id"),o.optString("name"),"گروه · "+o.optString("owner"),"group",o.optInt("members"), avatarMediaId = o.optString("avatarMediaId"), joined = o.optBoolean("joined", true), owner = o.optString("owner") == me) }
                    val ch = JSONArray(prefs.getString("cache_channels", "[]"))
                    channels = (0 until ch.length()).map { i -> val o=ch.getJSONObject(i); NovaChat(o.optString("id"),o.optString("name"),o.optString("description"),"channel",o.optInt("members"), avatarMediaId = o.optString("avatarMediaId"), joined = o.optBoolean("joined", true), owner = o.optString("owner") == me) }
                } catch (_: Exception) { }
            } finally { syncing = false }
        }
    }

    fun loadMessages(chat: NovaChat) {
        val auth = token ?: return
        scope.launch {
            try {
                val route = when (chat.type) {
                    "group" -> "/api/groups/" + chat.id + "/messages"
                    "channel" -> "/api/channels/" + chat.id + "/posts"
                    "saved" -> "/api/saved-messages"
                    "support" -> "/api/support/messages"
                    else -> "/api/messages?with=" + chat.id
                }
                val a = JSONArray(novaRequest(route, token = auth))
                messages = (0 until a.length()).map { i -> val o = a.getJSONObject(i); NovaMessage(o.optLong("id"), o.optString("from"), o.optString("text"), o.optLong("time"), o.optString("fromName"), o.optBoolean("verified"), o.optBoolean("owner"), o.optLong("replyToId"), o.optString("replyText"), o.optString("replySender"), o.optBoolean("read")) }.reversed()
                if (chat.type == "direct") {
                    try {
                        novaRequest("/api/messages/read", "POST", JSONObject().put("with", chat.id), auth)
                    } catch (_: Exception) { }
                }
                val cacheKey = "cache_messages_" + chat.type + "_" + chat.id
                prefs.edit().putString(cacheKey, JSONArray(messages.map { JSONObject().put("id",it.id).put("from",it.sender).put("text",it.text).put("time",it.time).put("fromName",it.senderName).put("verified",it.verified).put("owner",it.owner).put("replyToId",it.replyToId).put("replyText",it.replyText).put("replySender",it.replySender).put("read",it.read) }).toString()).apply()
                serverOnline = true
            } catch (e: Exception) {
                serverOnline = false
                val cached = prefs.getString("cache_messages_" + chat.type + "_" + chat.id, "[]") ?: "[]"
                try { val a = JSONArray(cached); messages = (0 until a.length()).map { i -> val o=a.getJSONObject(i); NovaMessage(o.optLong("id"),o.optString("from"),o.optString("text"),o.optLong("time"),o.optString("fromName"),o.optBoolean("verified"),o.optBoolean("owner"),o.optLong("replyToId"),o.optString("replyText"),o.optString("replySender"),o.optBoolean("read")) } }
                catch (_: Exception) { messages = emptyList() }
                notice = "دریافت پیام‌ها ناموفق بود: " + (e.message ?: "خطای نامشخص")
            }
        }
    }

    LaunchedEffect(token, serverUrl) {
        val auth = token ?: return@LaunchedEffect
        while (true) {
            try { featureFlags = JSONObject(novaRequest("/api/features", token = auth)) } catch (_: Exception) { }
            delay(15000)
        }
    }

    LaunchedEffect(Unit) {
        if (!prefs.getBoolean("fresh_reset_v1", false)) {
            val preservedServerUrl = prefs.getString("server_url", "http://127.0.0.1:8787") ?: "http://127.0.0.1:8787"
            prefs.edit().clear().putString("server_url", preservedServerUrl).putBoolean("fresh_reset_v1", true).apply()
        }
        serverUrl = prefs.getString("server_url", "http://127.0.0.1:8787") ?: "http://127.0.0.1:8787"
        NOVA_API = serverUrl.trim().trimEnd('/')
        token = prefs.getString("auth_token", null)
        me = prefs.getString("username", "") ?: ""
        displayName = prefs.getString("display_name", "") ?: ""
        phoneNumber = prefs.getString("phone_number", "") ?: ""
        bio = prefs.getString("bio", "") ?: ""
        language = prefs.getString("language", "fa") ?: "fa"
        dark = prefs.getBoolean("dark_mode", false)
        if (token != null) register = false
    }
    LaunchedEffect(token) {
        if (token != null) {
            val pendingInvite = prefs.getString("pending_invite_token", null)
            if (!pendingInvite.isNullOrBlank()) {
                try {
                    val result = JSONObject(novaRequest("/api/invites/" + pendingInvite + "/join", "POST", JSONObject(), token))
                    val joined = result.optBoolean("joined")
                    val kind = result.optString("type")
                    notice = if (joined) "با موفقیت به " + (if (kind == "group") "گروه" else "کانال") + " پیوستی" else "از قبل عضو این گفتگو بودی"
                } catch (e: Exception) {
                    notice = e.message ?: "پیوستن با لینک دعوت ناموفق بود"
                } finally {
                    prefs.edit().remove("pending_invite_token").apply()
                }
            }
            loadHome()
        }
    }

    fun installLatestUpdate() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            try {
                context.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + context.packageName)))
                notice = "اجازه نصب برنامه از این منبع را فعال کن و دوباره روی نصب آپدیت بزن."
            } catch (e: Exception) { notice = e.message ?: "بازکردن تنظیمات نصب ممکن نشد" }
            return
        }
        updateDownloading = true
        scope.launch {
            try {
                val apkFile = withContext(Dispatchers.IO) {
                    val connection = (URL(NOVA_API.trimEnd('/') + "/api/app-update/download").openConnection() as HttpURLConnection)
                    try {
                        connection.connectTimeout = 12000
                        connection.readTimeout = 90000
                        connection.requestMethod = "GET"
                        if (connection.responseCode !in 200..299) throw IllegalStateException("دریافت فایل آپدیت از سرور ناموفق بود")
                        val file = File(context.cacheDir, "nova-update.apk")
                        connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
                        if (!file.exists() || file.length() < 1000L) throw IllegalStateException("فایل آپدیت ناقص است")
                        val signature = file.inputStream().use { input -> byteArrayOf(input.read().toByte(), input.read().toByte()) }
                        if (signature[0] != 0x50.toByte() || signature[1] != 0x4b.toByte()) throw IllegalStateException("فایل دریافتی APK معتبر نیست")
                        val expectedHash = updateInfo?.optString("sha256").orEmpty().lowercase()
                        if (!expectedHash.matches(Regex("[0-9a-f]{64}"))) throw IllegalStateException("اطلاعات امنیتی نسخه در سرور معتبر نیست")
                        val actualHash = file.inputStream().use { input ->
                            val digest = MessageDigest.getInstance("SHA-256")
                            val buffer = ByteArray(8192)
                            while (true) { val count = input.read(buffer); if (count < 0) break; digest.update(buffer, 0, count) }
                            digest.digest().joinToString("") { "%02x".format(it) }
                        }
                        if (actualHash != expectedHash) throw IllegalStateException("فایل آپدیت با اطلاعات سرور مطابقت ندارد؛ نصب متوقف شد")
                        @Suppress("DEPRECATION")
                        val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                            ?: throw IllegalStateException("ساختار APK قابل شناسایی نیست")
                        if (archive.packageName != context.packageName || archive.versionCode <= context.packageManager.getPackageInfo(context.packageName, 0).versionCode) {
                            throw IllegalStateException("این فایل برای به‌روزرسانی همین برنامه و نسخه فعلی نیست")
                        }
                        file
                    } finally { connection.disconnect() }
                }
                val uri = FileProvider.getUriForFile(context, context.packageName + ".files", apkFile)
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                showUpdateDialog = false
            } catch (e: Exception) {
                notice = e.message ?: "نصب به‌روزرسانی انجام نشد"
            } finally { updateDownloading = false }
        }
    }

    DisposableEffect(token, serverUrl) {
        val auth = token
        if (auth == null) {
            onDispose { }
        } else {
            val socket = CallSignalingClient(serverUrl, auth, onEvent = { event ->
                val eventType = event.optString("type")
                if (eventType == "read_receipt") {
                    active?.takeIf { it.type == "direct" }?.let { loadMessages(it) }
                }
                if (eventType in setOf("message", "group_message", "channel_post", "discussion_message")) {
                    showNovaLiveNotification(context.applicationContext, eventType)
                    active?.let { current ->
                        if ((eventType == "message" && current.type == "direct") ||
                            (eventType == "group_message" && current.type == "group") ||
                            (eventType == "channel_post" && current.type == "channel") ||
                            (eventType == "discussion_message" && current.type == "channel")) loadMessages(current)
                    }
                }
                if (eventType == "call.invite") {
                    val caller = event.optString("from").trim()
                    val data = event.optJSONObject("data") ?: JSONObject()
                    if (caller.isNotBlank()) {
                        incomingCaller = caller
                        incomingMode = if (data.optString("mode") == "video") "video" else "audio"
                    }
                }
            }, onState = { })
            incomingCallClient = socket
            onDispose {
                socket.close()
                incomingCallClient = null
            }
        }
    }

    MaterialTheme(colorScheme = scheme) {
        if (token == null) {
            AuthScreen(me, { me = it }, displayName, { displayName = it }, phoneNumber, { phoneNumber = it }, password, { password = it }, register, { register = it }, busy, notice, serverUrl, onSaveServerUrl = { raw ->
                val normalized = raw.trim().trimEnd('/')
                if (!(normalized.startsWith("http://") || normalized.startsWith("https://"))) notice = "نشانی سرور باید با http:// یا https:// شروع شود"
                else { serverUrl = normalized; NOVA_API = normalized; prefs.edit().putString("server_url", normalized).apply(); serverOnline = false }
            }, english = language == "en", onSubmit = {
                if (me.isBlank() || password.isBlank() || (register && displayName.isBlank())) { notice = "نام کاربری، نام نمایشی و گذرواژه را وارد کن"; return@AuthScreen }
                busy = true
                scope.launch {
                    try {
                        val route = if (register) "/api/register" else "/api/login"
                        val result = JSONObject(novaRequest(route, "POST", JSONObject().put("username", me.trim().lowercase()).put("password", password).put("displayName", displayName.trim()).put("phoneNumber", phoneNumber.trim())))
                        token = result.getString("token")
                        prefs.edit().putString("auth_token", token).putString("username", result.optString("username", me.trim().lowercase())).apply()
                        me = result.optString("username", me.trim().lowercase())
                        displayName = result.optString("displayName", displayName.ifBlank { me })
                        phoneNumber = result.optString("phoneNumber", phoneNumber)
                        bio = result.optString("bio", bio)
                        prefs.edit().putString("display_name", displayName).putString("phone_number", phoneNumber).putString("bio", bio).apply()
                        password = ""
                        notice = ""
                        loadHome()
                    } catch (e: Exception) { notice = e.message ?: "اتصال به NOVA Server برقرار نشد" }
                    busy = false
                }
            })
        } else if (callTarget != null) {
            CallPreviewScreen(chat = callTarget!!, mode = callMode, serverUrl = serverUrl, token = token.orEmpty(), isIncoming = isIncomingCall, onBack = { callTarget = null; isIncomingCall = false }, onNotice = { notice = it })
        } else if (showNewMessage) {
            NewMessageScreen(chats = (chats + groups + channels).distinctBy { it.type + ":" + it.id }, token = token.orEmpty(), english = language == "en", featureFlags = featureFlags, onNotice = { notice = it }, onBack = { showNewMessage = false; forwardMessage = null }, onCreateGroup = { dialog = "group"; dialogName = ""; dialogDescription = ""; dialogMembers = "" }, onCreateChannel = { dialog = "channel"; dialogName = ""; dialogDescription = ""; dialogMembers = "" }, onOpenChat = { chat ->
                showNewMessage = false
                val forwarded = forwardMessage
                forwardMessage = null
                if (forwarded != null) {
                    if (chat.type == "support" || chat.type == "saved" || forwarded.text.startsWith("[[media:") || forwarded.text.startsWith("[[sticker:")) {
                        notice = "فوروارد این نوع پیام در این نسخه پشتیبانی نمی‌شود"
                    } else {
                        scope.launch {
                            try {
                                val forwardedText = "[[forwarded:" + forwarded.sender + "]]\n" + forwarded.text
                                val route = when (chat.type) {
                                    "group" -> "/api/groups/" + chat.id + "/messages"
                                    "channel" -> "/api/channels/" + chat.id + "/posts"
                                    else -> "/api/messages"
                                }
                                val body = if (chat.type == "direct") JSONObject().put("to", chat.id).put("text", forwardedText) else JSONObject().put("text", forwardedText)
                                novaRequest(route, "POST", body, token)
                                notice = "پیام فوروارد شد"
                                restoreDraft(chat)
                                active = chat
                                loadMessages(chat)
                            } catch (e: Exception) { notice = e.message ?: "فوروارد پیام ناموفق بود" }
                        }
                    }
                } else { restoreDraft(chat); active = chat; notice = "" }
            })
        } else if (active != null) {
            ConversationScreen(active!!, me, token!!, messages, draft, { value ->
                draft = value
                prefs.edit().putString(draftKey(active!!), value).apply()
            }, notice, busy, english = language == "en",
                onBack = { active = null; loadHome() },
                onAvatarChanged = { mediaId -> active = active?.copy(avatarMediaId = mediaId); loadHome() },
                featureFlags = featureFlags,
                onStartCall = { mode ->
                    val key = if (mode == "video") "video_calls" else "audio_calls"
                    if (featureFlags.optBoolean(key, true)) { callMode = mode; callTarget = active }
                    else notice = if (mode == "video") "تماس تصویری توسط مدیر غیرفعال شده است" else "تماس صوتی توسط مدیر غیرفعال شده است"
                },
                onSend = { outgoingText, replyToId ->
                    val chat = active!!
                    val text = outgoingText.trim()
                    if (text.isNotEmpty()) {
                        busy = true
                        scope.launch {
                            try {
                                val route = when (chat.type) {
                                    "group" -> "/api/groups/" + chat.id + "/messages"
                                    "channel" -> "/api/channels/" + chat.id + "/posts"
                                    "saved" -> "/api/saved-messages"
                                    else -> "/api/messages"
                                }
                                val body = when (chat.type) {
                                    "direct" -> JSONObject().put("to", chat.id).put("text", text)
                                    "saved" -> JSONObject().put("text", text).put("sender", me).put("sourceType", "saved").put("sourceId", "")
                                    else -> JSONObject().put("text", text)
                                }
                                if (replyToId != null && chat.type != "saved") body.put("replyToId", replyToId)
                                val response = JSONObject(novaRequest(route, "POST", body, token))
                                val accepted = when (chat.type) {
                                    "channel" -> response.optBoolean("published")
                                    "saved" -> response.optBoolean("saved")
                                    else -> response.optBoolean("sent")
                                }
                                if (!accepted) throw IllegalStateException(response.optString("error").ifBlank { "سرور ارسال پیام را تأیید نکرد" })
                                draft = ""
                                prefs.edit().remove(draftKey(chat)).apply()
                                notice = "پیام با موفقیت به سرور رسید؛ در حال به‌روزرسانی گفتگو…"
                                loadMessages(chat)
                            } catch (e: Exception) { notice = e.message ?: "ارسال پیام ناموفق بود" }
                            busy = false
                        }
                    }
                }, onRefresh = { loadMessages(active!!) }, onForward = { msg -> forwardMessage = msg; showNewMessage = true })
            LaunchedEffect(active?.id, active?.type) { active?.let { loadMessages(it) } }
        } else {
            Scaffold(
                containerColor = scheme.background,
                bottomBar = {
                    NavigationBar(containerColor = scheme.surface, tonalElevation = 3.dp) {
                        NavigationBarItem(selected = tab == 0, onClick = { tab = 0; loadHome() }, icon = { Icon(Icons.Filled.Chat, null) }, label = { Text(if (language == "en") "Chats" else "گفت‌وگوها") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF1687E8), selectedTextColor = Color(0xFF1687E8), indicatorColor = Color(0xFFE5F1FF), unselectedIconColor = Muted, unselectedTextColor = Muted))
                        NavigationBarItem(selected = tab == 1, onClick = { tab = 1; loadHome() }, icon = { Icon(Icons.Filled.People, null) }, label = { Text(if (language == "en") "Groups" else "گروه‌ها") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF1687E8), selectedTextColor = Color(0xFF1687E8), indicatorColor = Color(0xFFE5F1FF), unselectedIconColor = Muted, unselectedTextColor = Muted))
                        NavigationBarItem(selected = tab == 2, onClick = { tab = 2; loadHome() }, icon = { Icon(Icons.Filled.Campaign, null) }, label = { Text(if (language == "en") "Channels" else "کانال‌ها") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF1687E8), selectedTextColor = Color(0xFF1687E8), indicatorColor = Color(0xFFE5F1FF), unselectedIconColor = Muted, unselectedTextColor = Muted))
                        NavigationBarItem(selected = tab == 3, onClick = { tab = 3 }, icon = { Icon(Icons.Filled.Settings, null) }, label = { Text(if (language == "en") "Settings" else "تنظیمات") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF1687E8), selectedTextColor = Color(0xFF1687E8), indicatorColor = Color(0xFFE5F1FF), unselectedIconColor = Muted, unselectedTextColor = Muted))
                        NavigationBarItem(selected = tab == 4, onClick = { tab = 4; loadVoiceRooms() }, icon = { Icon(Icons.Filled.HeadsetMic, null) }, label = { Text("اتاق صوتی") }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Color(0xFF1687E8), selectedTextColor = Color(0xFF1687E8), indicatorColor = Color(0xFFE5F1FF), unselectedIconColor = Muted, unselectedTextColor = Muted))
                    }
                },
                floatingActionButton = {
                    if (tab != 3 && tab != 4) FloatingActionButton(onClick = { showNewMessage = true }, containerColor = Color(0xFF3390EC), contentColor = White, shape = CircleShape) { Icon(Icons.Filled.AddComment, "پیام جدید") }
                }
            ) { padding ->
                Column(Modifier.fillMaxSize().padding(padding)) {
                    if (tab == 4) {
                        VoiceRoomsScreen(rooms = voiceRooms, token = token.orEmpty(), currentUser = me, onRefresh = { loadVoiceRooms() }, onNotice = { notice = it }, onRoomsChanged = { loadVoiceRooms() })
                    } else {
                    Box(
                        Modifier.fillMaxWidth()
                            .background(
                                Brush.linearGradient(listOf(Color(0xFF0756A8), Color(0xFF1687E8), Color(0xFF48B5F5))),
                                RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp)
                            )
                            .padding(start = 18.dp, end = 10.dp, top = 18.dp, bottom = 22.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                Modifier.size(48.dp)
                                    .background(Color.White.copy(alpha = 0.18f), RoundedCornerShape(16.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                Text("N", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Black)
                            }
                            Spacer(Modifier.width(13.dp))
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                Text(
                                    when (tab) { 1 -> "گروه‌های NOVA"; 2 -> "کانال‌های NOVA"; else -> "NOVA Messenger" },
                                    color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(7.dp).background(if (serverOnline) Color(0xFF8AF0BD) else Color(0xFFFFD18B), CircleShape))
                                    Spacer(Modifier.width(6.dp))
                                    Text(
                                        when {
                                            syncing -> "در حال همگام‌سازی"
                                            !serverOnline -> "سرور در دسترس نیست"
                                            else -> "پیام‌رسان امن و سریع"
                                        },
                                        color = Color.White.copy(alpha = 0.92f), fontSize = 11.sp
                                    )
                                }
                            }
                            IconButton(onClick = { loadHome() }) {
                                Icon(Icons.Filled.Refresh, "تازه‌سازی", tint = Color.White)
                            }
                            IconButton(onClick = { tab = 3 }) {
                                Icon(Icons.Filled.AccountCircle, "پروفایل و تنظیمات", tint = Color.White)
                            }
                        }
                    }
                    if (tab != 3) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                            placeholder = { Text("جست‌وجوی گفت‌وگو، شخص یا گروه", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Muted) },
                            trailingIcon = {
                                if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Filled.Close, "پاک کردن جست‌وجو", tint = Muted)
                                }
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(24.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                unfocusedContainerColor = if (dark) Color(0xFF22313B) else Color(0xFFF0F3F5),
                                focusedContainerColor = if (dark) Color(0xFF22313B) else Color(0xFFF0F3F5),
                                unfocusedBorderColor = Color.Transparent,
                                focusedBorderColor = Teal
                            )
                        )
                        if (tab == 0) {
                            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                                listOf("همه", "شخصی", "گروه‌ها", "کانال‌ها").forEachIndexed { index, label ->
                                    FilterChip(
                                        selected = filter == index,
                                        onClick = { filter = index },
                                        label = { Text(label, fontWeight = if (filter == index) FontWeight.Bold else FontWeight.Medium) },
                                        shape = RoundedCornerShape(18.dp),
                                        colors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = Color(0xFFDCEEFF),
                                            selectedLabelColor = Color(0xFF1674C5),
                                            containerColor = scheme.surface,
                                            labelColor = Muted
                                        ),
                                        border = FilterChipDefaults.filterChipBorder(
                                            enabled = true, selected = filter == index,
                                            borderColor = Color.Transparent, selectedBorderColor = Color.Transparent
                                        )
                                    )
                                }
                            }
                        }
                        val list = when (tab) { 1 -> groups; 2 -> channels; else -> chats + groups + channels }
                        val filteredList = if (tab == 0) {
                            when (filter) {
                                1 -> chats.filter { it.type == "direct" || it.type == "support" || it.type == "saved" }
                                2 -> groups
                                3 -> channels
                                else -> list
                            }
                        } else list
                        val shown = (filteredList.filter { it.name.contains(query, true) || it.id.contains(query.trim().removePrefix("@"), true) || it.preview.contains(query, true) } + if (tab == 0 && filter <= 1) searchedUsers else emptyList()).distinctBy { it.type + ":" + it.id }.sortedWith(compareBy<NovaChat> { val pinIndex = pinnedChats.indexOf(it.type + ":" + it.id); if (pinIndex >= 0) pinIndex else Int.MAX_VALUE }.thenBy { it.name.lowercase() })
                        if (shown.isEmpty()) {
                            EmptyState(if (query.isNotBlank()) "نتیجه‌ای پیدا نشد" else if (tab == 0) "هنوز گفت‌وگویی نداری" else "هنوز موردی ساخته نشده", "برای شروع، دکمه پایین صفحه را بزن.")
                        } else {
                            LazyColumn(contentPadding = PaddingValues(bottom = 90.dp)) {
                                items(shown, key = { "chat_" + it.type + "_" + it.id }) { chat ->
                                    val isPinned = pinnedChats.contains(chat.type + ":" + chat.id)
                                    val chatKey = chat.type + ":" + chat.id
                                    val isMuted = mutedChats.contains(chatKey)
                                    ChatRowItem(chat, scheme.surface, scheme.onSurface, token.orEmpty(), isPinned, isMuted, {
                                        pinnedChats = if (isPinned) pinnedChats - chatKey else pinnedChats + chatKey
                                        prefs.edit().putString("pinned_order", pinnedChats.joinToString("\n")).remove("pinned_chats").apply()
                                    }, {
                                        mutedChats = if (isMuted) mutedChats - chatKey else mutedChats + chatKey
                                        prefs.edit().putStringSet("muted_chats", mutedChats).apply()
                                    }) {
                                        if ((chat.type == "group" || chat.type == "channel") && !chat.joined) {
                                            scope.launch {
                                                try {
                                                    val joinPath = if (chat.type == "group") "/api/groups/" + chat.id + "/join" else "/api/channels/" + chat.id + "/join"
                                                    novaRequest(joinPath, "POST", JSONObject(), token)
                                                    loadHome()
                                                    restoreDraft(chat)
                                                    active = chat.copy(joined = true)
                                                    notice = ""
                                                } catch (e: Exception) { notice = e.message ?: "عضویت ناموفق بود" }
                                            }
                                        } else {
                                            restoreDraft(chat)
                                            active = chat
                                            notice = ""
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        SettingsScreen(me, displayName, phoneNumber, bio, dark, language, onLanguage = { language = it; prefs.edit().putString("language", it).apply() }, onDark = { dark = it; prefs.edit().putBoolean("dark_mode", it).apply() }, onSaveProfile = { newName, newPhone, newBio ->
                            busy = true
                            scope.launch {
                                try {
                                    val profile = JSONObject(novaRequest("/api/profile/update", "POST", JSONObject().put("displayName", newName).put("phoneNumber", newPhone).put("bio", newBio), token))
                                    displayName = profile.optString("displayName", newName)
                                    phoneNumber = profile.optString("phoneNumber", newPhone)
                                    bio = profile.optString("bio", newBio)
                                    prefs.edit().putString("display_name", displayName).putString("phone_number", phoneNumber).putString("bio", bio).apply()
                                    notice = "اطلاعات حساب ذخیره شد"
                                } catch (e: Exception) { notice = e.message ?: "ذخیره اطلاعات ناموفق بود" }
                                busy = false
                            }
                        }, busy = busy, serverUrl = serverUrl, token = token, onPrivacyStatus = { notice = it }, onSaveServerUrl = { raw ->
                            val normalized = raw.trim().trimEnd('/')
                            if (!(normalized.startsWith("http://") || normalized.startsWith("https://"))) notice = "نشانی سرور باید با http:// یا https:// شروع شود"
                            else { serverUrl = normalized; NOVA_API = normalized; prefs.edit().putString("server_url", normalized).apply(); serverOnline = false; loadHome() }
                        }, onLogout = {
                            val oldToken = token
                            if (oldToken != null) scope.launch { try { novaRequest("/api/logout", "POST", JSONObject(), oldToken) } catch (_: Exception) {} }
                            prefs.edit().remove("auth_token").apply()
                            token = null; active = null; chats = emptyList(); groups = emptyList(); channels = emptyList()
                        })
                    }
                    }
                }
            }
        }

        if (incomingCaller.isNotBlank() && token != null && callTarget == null) {
            AlertDialog(
                onDismissRequest = {
                    incomingCallClient?.send("call.reject", incomingCaller)
                    incomingCaller = ""
                },
                title = { Text("تماس ورودی") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(incomingCaller + " با شما تماس " + if (incomingMode == "video") "تصویری" else "صوتی" + " گرفته است.")
                        Text("برای پاسخ، مجوزهای لازم را تأیید کنید.", color = Muted, fontSize = 12.sp)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val caller = incomingCaller
                        val mode = incomingMode
                        callTarget = NovaChat(caller, caller)
                        callMode = mode
                        isIncomingCall = true
                        incomingCaller = ""
                    }) { Text("پاسخ") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        incomingCallClient?.send("call.reject", incomingCaller)
                        incomingCaller = ""
                    }) { Text("رد تماس") }
                }
            )
        }

        if (showUpdateDialog && updateInfo != null) {
            val release = updateInfo!!
            AlertDialog(
                onDismissRequest = { if (!updateDownloading) showUpdateDialog = false },
                title = { Text("نسخه جدید NOVA آماده است") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("نسخه " + release.optString("versionName"))
                        Text(release.optString("notes", "بهبود عملکرد و رفع اشکال‌ها"))
                        Text("اندروید برنامه را روی نسخه فعلی به‌روزرسانی می‌کند؛ در صورت یکسان بودن امضای APK، حساب و اطلاعات برنامه باقی می‌مانند.", color = Muted, fontSize = 12.sp)
                        if (updateDownloading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                },
                confirmButton = {
                    TextButton(onClick = { installLatestUpdate() }, enabled = !updateDownloading) {
                        Text(if (updateDownloading) "در حال دریافت…" else "دانلود و نصب")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showUpdateDialog = false }, enabled = !updateDownloading) { Text("بعداً") }
                }
            )
        }

        if (dialog.isNotBlank()) {
            AlertDialog(
                onDismissRequest = { dialog = "" },
                title = { Text(when (dialog) { "group" -> "ساخت گروه"; "channel" -> "ساخت کانال"; else -> "گفت‌وگوی جدید" }) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(dialogName, { dialogName = it }, label = { Text(if (dialog == "chat") "نام کاربری مخاطب" else "نام") }, singleLine = true)
                        if (dialog == "group") OutlinedTextField(dialogMembers, { dialogMembers = it }, label = { Text("نام کاربری اعضا (با ویرگول جدا کن؛ اختیاری)") }, minLines = 2)
                        if (dialog == "channel") OutlinedTextField(dialogDescription, { dialogDescription = it }, label = { Text("توضیحات کانال") })
                    }
                },
                confirmButton = {
                    TextButton(enabled = dialogName.isNotBlank() && !busy, onClick = {
                        val kind = dialog
                        val name = dialogName.trim()
                        busy = true
                        scope.launch {
                            try {
                                if (kind == "chat") {
                                    novaRequest("/api/profile?username=" + name.lowercase(), token = token)
                                    active = NovaChat(name.lowercase(), name.lowercase())
                                } else if (kind == "group") {
                                    val o = JSONObject(novaRequest("/api/groups", "POST", JSONObject().put("name", name), token))
                                    val groupId = o.optString("id")
                                    val membersToAdd = dialogMembers.split(',', '،', ';').map { it.trim().removePrefix("@").lowercase() }.filter { it.isNotBlank() }.distinct()
                                    membersToAdd.forEach { member -> novaRequest("/api/groups/$groupId/members", "POST", JSONObject().put("username", member), token) }
                                    active = NovaChat(groupId, name, "گروه", "group", members = membersToAdd.size + 1)
                                } else {
                                    val o = JSONObject(novaRequest("/api/channels", "POST", JSONObject().put("name", name).put("description", dialogDescription), token))
                                    active = NovaChat(o.optString("id"), name, dialogDescription, "channel")
                                }
                                dialog = ""
                                dialogMembers = ""
                                loadHome()
                            } catch (e: Exception) { notice = e.message ?: "عملیات ناموفق بود" }
                            busy = false
                        }
                    }) { Text("ادامه") }
                },
                dismissButton = { TextButton(onClick = { dialog = "" }) { Text("انصراف") } }
            )
        }
    }
}

@Composable
private fun AuthScreen(username: String, onUsername: (String) -> Unit, displayName: String, onDisplayName: (String) -> Unit, phoneNumber: String, onPhoneNumber: (String) -> Unit, password: String, onPassword: (String) -> Unit, register: Boolean, onRegister: (Boolean) -> Unit, busy: Boolean, notice: String, serverUrl: String, onSaveServerUrl: (String) -> Unit, english: Boolean, onSubmit: () -> Unit) {
    var showServerDialog by remember { mutableStateOf(false) }
    var editedServerUrl by remember(serverUrl) { mutableStateOf(serverUrl) }
    Box(Modifier.fillMaxSize().background(Canvas).imePadding(), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(26.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(86.dp).background(Teal, RoundedCornerShape(28.dp)), contentAlignment = Alignment.Center) {
                Text("N", color = White, fontSize = 48.sp, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.height(18.dp))
            Text("NOVA", fontSize = 32.sp, fontWeight = FontWeight.ExtraBold, color = Ink, letterSpacing = 2.sp)
            Text(if (english) "Simple connection, better conversations" else "ارتباط ساده‌تر، گفت‌وگوی بهتر", color = Muted, fontSize = 14.sp)
            TextButton(onClick = { showServerDialog = true }) { Text(if (english) "Server address" else "تنظیم نشانی سرور", fontSize = 11.sp) }
            Spacer(Modifier.height(20.dp))
            Card(shape = RoundedCornerShape(26.dp), colors = CardDefaults.cardColors(containerColor = White)) {
                Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Text(if (register) { if (english) "Create account" else "ساخت حساب جدید" } else { if (english) "Welcome back" else "خوش برگشتی" }, fontSize = 21.sp, fontWeight = FontWeight.Bold, color = Ink)
                    Text(if (english) "The server address is configured by the host." else "نشانی سرور را میزبان در اختیار کاربران می‌گذارد.", color = Muted, fontSize = 11.sp)
                    OutlinedTextField(username, onUsername, Modifier.fillMaxWidth(), label = { Text(if (english) "Username" else "نام کاربری") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                    if (register) {
                        OutlinedTextField(displayName, onDisplayName, Modifier.fillMaxWidth(), label = { Text(if (english) "Display name" else "اسم نمایشی شما") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                        OutlinedTextField(phoneNumber, onPhoneNumber, Modifier.fillMaxWidth(), label = { Text(if (english) "Phone (optional)" else "شماره تلفن (اختیاری)") }, singleLine = true, shape = RoundedCornerShape(14.dp))
                    }
                    OutlinedTextField(password, onPassword, Modifier.fillMaxWidth(), label = { Text(if (english) "Password" else "گذرواژه") }, singleLine = true, visualTransformation = PasswordVisualTransformation(), shape = RoundedCornerShape(14.dp))
                    if (register) Text(if (english) "Username: 3–20 letters, numbers or underscores. Password: at least 8 characters." else "نام کاربری: ۳ تا ۲۰ حرف انگلیسی، عدد یا زیرخط. گذرواژه حداقل ۸ نویسه.", color = Muted, fontSize = 11.sp)
                    if (notice.isNotBlank()) Text(notice, color = Color(0xFFB54747), fontSize = 12.sp)
                    Button(onClick = onSubmit, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(15.dp)) { Text(if (busy) { if (english) "Please wait…" else "لطفاً صبر کن…" } else if (register) { if (english) "Create account" else "ساخت حساب" } else { if (english) "Sign in to NOVA" else "ورود به NOVA" }) }
                    TextButton(onClick = { onRegister(!register) }, modifier = Modifier.align(Alignment.CenterHorizontally)) { Text(if (register) { if (english) "Already have an account? Sign in" else "حساب داری؟ وارد شو" } else { if (english) "New to NOVA? Sign up" else "حساب نداری؟ ثبت‌نام کن" }) }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(if (english) "NOVA Server must be online to sign in." else "برای ورود، NOVA Server باید در دسترس باشد.", color = Muted, fontSize = 11.sp)
        }
    }
    if (showServerDialog) {
        AlertDialog(
            onDismissRequest = { showServerDialog = false },
            title = { Text(if (english) "Server address" else "نشانی سرور") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(editedServerUrl, { editedServerUrl = it }, Modifier.fillMaxWidth(), label = { Text("http://IP:8787") }, singleLine = true)
                    Text(if (english) "Only change this if the host gave you a different address." else "فقط وقتی این مقدار را تغییر بده که میزبان، نشانی دیگری به تو داده باشد.", color = Muted, fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(onClick = { onSaveServerUrl(editedServerUrl); showServerDialog = false }) { Text(if (english) "Save" else "ذخیره") } },
            dismissButton = { TextButton(onClick = { showServerDialog = false }) { Text(if (english) "Cancel" else "انصراف") } }
        )
    }
}

@Composable
private fun NewMessageScreen(
    chats: List<NovaChat>,
    token: String,
    english: Boolean,
    featureFlags: JSONObject,
    onNotice: (String) -> Unit,
    onBack: () -> Unit,
    onCreateGroup: () -> Unit,
    onCreateChannel: () -> Unit,
    onOpenChat: (NovaChat) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var foundUsers by remember { mutableStateOf(listOf<NovaChat>()) }
    var searchBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun searchUsers() {
        val q = search.trim().removePrefix("@")
        if (q.isBlank()) { foundUsers = emptyList(); return }
        searchBusy = true
        scope.launch {
            try {
                val a = JSONArray(novaRequest("/api/users/search?q=" + Uri.encode(q), token = token))
                foundUsers = (0 until a.length()).map { i ->
                    val username = a.getJSONObject(i).optString("username")
                    NovaChat(username, a.getJSONObject(i).optString("displayName").ifBlank { username } + " · @" + username, "شروع گفت‌وگوی خصوصی", "direct")
                }
            } catch (e: Exception) {
                foundUsers = emptyList()
                onNotice(e.message ?: "جست‌وجوی کاربران ناموفق بود؛ اتصال سرور را بررسی کن.")
            }
            searchBusy = false
        }
    }
    Column(Modifier.fillMaxSize().background(Color(0xFFF3F4F8))) {
        Row(
            Modifier.fillMaxWidth().background(Color.White).padding(horizontal = 10.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, "بازگشت", tint = Ink) }
            Text(if (english) "New message" else "پیام جدید", Modifier.weight(1f), color = Ink, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = { searchUsers() }, enabled = !searchBusy) { if (searchBusy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Icon(Icons.Filled.Search, "جست‌وجوی کاربران", tint = Ink) }
            IconButton(onClick = { search = ""; foundUsers = emptyList() }) { Icon(Icons.Filled.Close, "پاک کردن جست‌وجو", tint = Ink) }
        }
        Spacer(Modifier.height(12.dp))
        Card(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = Color.White)
        ) {
            Column {
                Row(Modifier.fillMaxWidth().clickable(onClick = onCreateGroup).padding(horizontal = 18.dp, vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(Color(0xFFE5F3FF), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.GroupAdd, null, tint = Color(0xFF168FE5), modifier = Modifier.size(24.dp)) }
                    Spacer(Modifier.width(14.dp))
                    Text(if (english) "New group" else "گروه جدید", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
                HorizontalDivider(color = Color(0xFFF0F1F5), modifier = Modifier.padding(start = 72.dp))
                Row(Modifier.fillMaxWidth().clickable(onClick = onCreateChannel).padding(horizontal = 18.dp, vertical = 17.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(42.dp).background(Color(0xFFE8F8EE), RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Campaign, null, tint = Color(0xFF28B85A), modifier = Modifier.size(24.dp)) }
                    Spacer(Modifier.width(14.dp))
                    Text(if (english) "New channel" else "کانال جدید", color = Ink, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Text(if (english) "Contacts" else "مخاطبان اخیر", color = Color(0xFF278CB9), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        OutlinedTextField(
            value = search, onValueChange = { value ->
                search = value
                foundUsers = emptyList()
                val term = value.trim()
                if (term.length >= 2) scope.launch {
                    delay(350)
                    if (search.trim() == term) searchUsers()
                }
            },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
            placeholder = { Text(if (english) "Search by username" else "جست‌وجوی مخاطب") },
            leadingIcon = { Icon(Icons.Filled.Search, null, tint = Muted) },
            singleLine = true, shape = RoundedCornerShape(24.dp),
            colors = OutlinedTextFieldDefaults.colors(unfocusedContainerColor = Color.White, focusedContainerColor = Color.White)
        )
        val recent = (chats.filter { it.name.contains(search, true) || it.preview.contains(search, true) } + foundUsers)
            .distinctBy { it.type + ":" + it.id }
        if (recent.isEmpty()) {
            EmptyState(if (search.isBlank()) { if (english) "No contacts yet" else "مخاطبی پیدا نشد" } else { if (english) "No users found. Tap search." else "کاربری پیدا نشد؛ برای جست‌وجو روی ذره‌بین بزن." }, if (english) "Search a username to start a private chat." else "با نام کاربری می‌توانی گفت‌وگوی خصوصی جدید شروع کنی.")
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)) {
                items(recent) { chat ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenChat(chat) }.padding(horizontal = 6.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.size(50.dp).background(avatarColor(chat.name), CircleShape), contentAlignment = Alignment.Center) {
                            Text(chat.name.take(1).uppercase(), color = Color.White, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(chat.name, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(chat.preview.ifBlank { if (english) "Start a chat" else "شروع گفت‌وگو" }, color = Muted, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    HorizontalDivider(color = Color(0xFFE9EAF0), thickness = 0.6.dp)
                }
            }
        }
    }
}

@Composable
private fun ChatRowItem(chat: NovaChat, surface: Color, text: Color, token: String, pinned: Boolean, muted: Boolean, onTogglePin: () -> Unit, onToggleMute: () -> Unit, onClick: () -> Unit) {
    var menuExpanded by remember { mutableStateOf(false) }
    val isDark = surface == Color(0xFF192635)
    val badgeColor = when (chat.type) {
        "group" -> Color(0xFF26A69A)
        "channel" -> Color(0xFF8B70D6)
        "saved" -> Color(0xFFE0A23D)
        "support" -> Color(0xFF3390EC)
        else -> Color.Transparent
    }
    val badgeIcon = when (chat.type) {
        "group" -> Icons.Filled.Group
        "channel" -> Icons.Filled.Campaign
        "saved" -> Icons.Filled.Bookmark
        "support" -> Icons.Filled.Verified
        else -> null
    }
    Column(
        Modifier.fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(surface)
            .clickable(onClick = onClick)
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 78.dp).padding(horizontal = 13.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.size(56.dp)) {
                NovaAvatar(chat.avatarMediaId, token, chat.name, 54.dp)
                if (badgeIcon != null) {
                    Box(
                        Modifier.align(Alignment.BottomEnd).size(21.dp)
                            .background(surface, CircleShape).padding(2.dp)
                            .background(badgeColor, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(badgeIcon, null, tint = White, modifier = Modifier.size(12.dp))
                    }
                }
            }
            Spacer(Modifier.width(13.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(chat.name, color = text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
                    if (chat.verified || chat.type == "support") {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Filled.Verified, "تأییدشده", tint = Color(0xFF3390EC), modifier = Modifier.size(15.dp))
                    }
                    if (chat.owner) {
                        Spacer(Modifier.width(5.dp))
                        Surface(color = Color(0xFFE9E4FF), shape = RoundedCornerShape(6.dp)) {
                            Text("مالک", color = Color(0xFF6549B8), fontSize = 9.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                        }
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        chat.preview.ifBlank {
                            when (chat.type) {
                                "group" -> "گروه"
                                "channel" -> "کانال"
                                "saved" -> "فضای شخصی"
                                "support" -> "پیام‌های رسمی NOVA"
                                else -> "شروع گفت‌وگو"
                            }
                        },
                        color = Muted, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f)
                    )
                    if ((chat.type == "group" || chat.type == "channel") && chat.members > 0) {
                        Text("${chat.members} عضو", color = Muted, fontSize = 10.sp)
                    }
                }
            }
            if (muted) {
                Icon(Icons.Filled.NotificationsOff, "بی‌صدا", tint = Muted, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(3.dp))
            }
            if (pinned) {
                Icon(Icons.Filled.PushPin, "سنجاق‌شده", tint = Color(0xFF3390EC), modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(3.dp))
            }
            Box {
                IconButton(onClick = { menuExpanded = true }, modifier = Modifier.size(34.dp)) {
                    Icon(Icons.Filled.MoreVert, "گزینه‌های گفتگو", tint = Muted, modifier = Modifier.size(19.dp))
                }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(
                        text = { Text(if (pinned) "برداشتن سنجاق" else "سنجاق گفتگو") },
                        leadingIcon = { Icon(Icons.Filled.PushPin, null) },
                        onClick = { menuExpanded = false; onTogglePin() }
                    )
                    DropdownMenuItem(
                        text = { Text(if (muted) "فعال‌کردن اعلان‌ها" else "بی‌صدا کردن گفتگو") },
                        leadingIcon = { Icon(if (muted) Icons.Filled.Notifications else Icons.Filled.NotificationsOff, null) },
                        onClick = { menuExpanded = false; onToggleMute() }
                    )
                }
            }
            Spacer(Modifier.width(1.dp))
            Icon(Icons.Filled.ChevronLeft, null, tint = if (isDark) Color(0xFF8293A3) else Color(0xFFB0BAC4), modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.height(2.dp))
    }
}

@Composable
private fun ConversationScreen(chat: NovaChat, me: String, token: String, messages: List<NovaMessage>, draft: String, onDraft: (String) -> Unit, notice: String, busy: Boolean, english: Boolean, onBack: () -> Unit, onAvatarChanged: (String) -> Unit, featureFlags: JSONObject, onStartCall: (String) -> Unit, onSend: (String, Long?) -> Unit, onRefresh: () -> Unit, onForward: (NovaMessage) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val messageListState = androidx.compose.foundation.lazy.rememberLazyListState()
    var mediaNotice by remember { mutableStateOf("") }
    var showChatMenu by remember { mutableStateOf(false) }
    var confirmChatDelete by remember { mutableStateOf(false) }
    var pendingChatDelete by remember { mutableStateOf("") }
    var messageMenuId by remember { mutableStateOf<Long?>(null) }
    var mentionSuggestions by remember { mutableStateOf(listOf<NovaChat>()) }
    var mentionQuery by remember { mutableStateOf("") }
    var replyTarget by remember { mutableStateOf<NovaMessage?>(null) }
    var showProfile by remember { mutableStateOf(false) }
    var inviteDialog by remember { mutableStateOf(false) }
    var inviteUrl by remember { mutableStateOf("") }
    var inviteExpiresSeconds by remember { mutableStateOf("0") }
    var inviteMaxUses by remember { mutableStateOf("0") }
    var inviteBusy by remember { mutableStateOf(false) }
    var inviteError by remember { mutableStateOf("") }
    var channelSettingsDialog by remember { mutableStateOf(false) }
    var channelVisibility by remember { mutableStateOf("private") }
    var channelPublicUsername by remember { mutableStateOf("") }
    var channelSettingsBusy by remember { mutableStateOf(false) }
    var channelSettingsError by remember { mutableStateOf("") }
    var channelStats by remember { mutableStateOf<JSONObject?>(null) }
    var reactionState by remember { mutableStateOf(JSONObject()) }
    var pinnedMessageId by remember { mutableStateOf(0L) }
    var editTarget by remember { mutableStateOf<NovaMessage?>(null) }
    var editText by remember { mutableStateOf("") }
    var editBusy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf("") }
    var profileLoading by remember { mutableStateOf(false) }
    var profileData by remember { mutableStateOf<JSONObject?>(null) }
    LaunchedEffect(draft, chat.id, chat.type) {
        val match = Regex("(?:^|\\s)@([A-Za-z0-9_]{2,32})$").find(draft)
        if (match == null || chat.type !in setOf("group", "channel")) {
            mentionSuggestions = emptyList()
            mentionQuery = ""
        } else {
            val query = match.groupValues[1]
            mentionQuery = query
            delay(250)
            if (mentionQuery == query) {
                try {
                    val users = JSONArray(novaRequest("/api/users/search?q=" + Uri.encode(query), token = token))
                    mentionSuggestions = (0 until users.length()).map { i ->
                        val user = users.getJSONObject(i)
                        val username = user.optString("username")
                        NovaChat(username, user.optString("displayName").ifBlank { username }, "@" + username, "direct")
                    }
                } catch (_: Exception) { mentionSuggestions = emptyList() }
            }
        }
    }
    LaunchedEffect(chat.id, chat.type, messages.size) {
        if (chat.type in setOf("direct","group","channel")) {
            try {
                reactionState = JSONObject(novaRequest("/api/reactions?type=" + chat.type + "&chatId=" + chat.id, token = token))
                val pin = JSONObject(novaRequest("/api/pins?type=" + chat.type + "&chatId=" + chat.id, token = token))
                pinnedMessageId = if (pin.optBoolean("pinned")) pin.optLong("messageId") else 0L
            } catch (_: Exception) { reactionState = JSONObject(); pinnedMessageId = 0L }
        }
    }
    LaunchedEffect(chat.id, messages.size) {
        if (messages.isNotEmpty()) {
            val lastVisible = messageListState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            val wasNearBottom = lastVisible < 0 || lastVisible >= messages.lastIndex - 2
            if (wasNearBottom) messageListState.animateScrollToItem(messages.lastIndex)
        }
    }
    suspend fun reactToMessage(message: NovaMessage, emoji: String) {
        try {
            novaRequest("/api/reactions", "POST", JSONObject().put("type",chat.type).put("chatId",chat.id).put("messageId",message.id).put("emoji",emoji), token)
            reactionState = JSONObject(novaRequest("/api/reactions?type=" + chat.type + "&chatId=" + chat.id, token = token))
            messageMenuId = null
        } catch (e: Exception) { mediaNotice = e.message ?: "ثبت واکنش ناموفق بود" }
    }
    suspend fun pinMessage(message: NovaMessage) {
        try {
            novaRequest("/api/pins", "POST", JSONObject().put("type",chat.type).put("chatId",chat.id).put("messageId",message.id), token)
            pinnedMessageId = message.id
            mediaNotice = "پیام سنجاق شد"
            messageMenuId = null
        } catch (e: Exception) { mediaNotice = e.message ?: "سنجاق پیام ناموفق بود" }
    }
    suspend fun unpinMessage() {
        try {
            novaRequest("/api/pins?type=" + chat.type + "&chatId=" + chat.id, "DELETE", token = token)
            pinnedMessageId = 0L
            mediaNotice = "پیام از سنجاق برداشته شد"
        } catch (e: Exception) { mediaNotice = e.message ?: "برداشتن سنجاق ناموفق بود" }
    }
    suspend fun saveEditedMessage(message: NovaMessage) {
        try {
            editBusy = true
            novaRequest("/api/message-edit", "PUT", JSONObject().put("type",chat.type).put("chatId",chat.id).put("messageId",message.id).put("text",editText), token)
            editTarget = null
            mediaNotice = "پیام ویرایش شد"
            onRefresh()
        } catch (e: Exception) { editError = e.message ?: "ویرایش پیام ناموفق بود" }
        finally { editBusy = false }
    }
    LaunchedEffect(showProfile, chat.id) {
        if (showProfile && chat.type == "direct") {
            profileLoading = true
            profileData = null
            try { profileData = JSONObject(novaRequest("/api/profile?username=" + chat.id, token = token)) }
            catch (e: Exception) { mediaNotice = e.message ?: "دریافت پروفایل ناموفق بود" }
            profileLoading = false
        }
    }
    suspend fun deleteMessage(messageId: Long, scopeName: String) {
        try {
            val route = when (chat.type) {
                "group" -> "/api/groups/" + chat.id + "/messages/" + messageId + "?scope=" + scopeName
                "channel" -> "/api/channels/" + chat.id + "/posts/" + messageId + "?scope=" + scopeName
                "saved" -> "/api/saved-messages/" + messageId
                else -> "/api/messages/" + messageId + "?scope=" + scopeName
            }
            novaRequest(route, "DELETE", token = token)
            mediaNotice = if (chat.type == "saved") "پیام از ذخیره‌شده‌ها حذف شد" else if (scopeName == "everyone") "پیام برای همه حذف شد" else "پیام از گفت‌وگوی تو حذف شد"
            messageMenuId = null
            onRefresh()
        } catch (e: Exception) {
            mediaNotice = e.message ?: "حذف پیام انجام نشد"
        }
    }

    suspend fun saveMessage(message: NovaMessage) {
        try {
            novaRequest("/api/saved-messages", "POST",
                JSONObject().put("text",message.text).put("sender",message.sender)
                    .put("originalTime",message.time).put("sourceType",chat.type).put("sourceId",chat.id), token)
            mediaNotice = "پیام در پیام‌های ذخیره‌شده ثبت شد"
            messageMenuId = null
        } catch (e: Exception) { mediaNotice = e.message ?: "ذخیره پیام ناموفق بود" }
    }

    var sendingMedia by remember { mutableStateOf(false) }
    var showEmoji by remember { mutableStateOf(false) }
    var showStickerPack by remember { mutableStateOf(false) }
    val favoriteStickers = remember {
        mutableStateListOf<String>().apply {
            val raw = context.getSharedPreferences("nova_stickers", Context.MODE_PRIVATE).getString("favorites", "[]") ?: "[]"
            try { val saved = JSONArray(raw); for (i in 0 until saved.length()) { val id = saved.optString(i); if (id.matches(Regex("\\d+")) && !contains(id)) add(id) } } catch (_: Exception) {}
        }
    }
    fun persistStickerFavorites() {
        context.getSharedPreferences("nova_stickers", Context.MODE_PRIVATE).edit().putString("favorites", JSONArray(favoriteStickers).toString()).apply()
    }
    var recording by remember { mutableStateOf(false) }
    var recorder by remember { mutableStateOf<MediaRecorder?>(null) }
    var voiceFile by remember { mutableStateOf<File?>(null) }
    fun startVoiceRecording() {
        try {
            val file = File(context.cacheDir, "nova_voice_" + System.currentTimeMillis() + ".m4a")
            val activeRecorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            activeRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
            activeRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            activeRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            activeRecorder.setAudioSamplingRate(44100)
            activeRecorder.setOutputFile(file.absolutePath)
            activeRecorder.prepare()
            activeRecorder.start()
            recorder = activeRecorder
            voiceFile = file
            recording = true
            mediaNotice = "در حال ضبط ویس… برای پایان دوباره روی میکروفون بزن."
        } catch (e: Exception) {
            recorder?.release()
            recorder = null
            recording = false
            mediaNotice = e.message ?: "شروع ضبط صدا ناموفق بود"
        }
    }
    fun finishVoiceRecording() {
        val activeRecorder = recorder
        val file = voiceFile
        try { activeRecorder?.stop() } catch (_: Exception) { mediaNotice = "ضبط خیلی کوتاه بود؛ دوباره امتحان کن." }
        try { activeRecorder?.release() } catch (_: Exception) {}
        recorder = null
        recording = false
        if (file != null && file.exists() && file.length() > 0L) {
            sendingMedia = true
            scope.launch {
                try {
                    uploadNovaStream(context, Uri.fromFile(file), file.name, "audio/mp4", chat.type, if (chat.type == "direct") "" else chat.id, if (chat.type == "direct") chat.id else "", token).optString("mediaId")
                    mediaNotice = "ویس ارسال شد"
                    onRefresh()
                } catch (e: Exception) { mediaNotice = e.message ?: "ارسال ویس ناموفق بود" }
                sendingMedia = false
            }
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoiceRecording() else mediaNotice = "برای ضبط ویس باید اجازه میکروفون را بدهی."
    }
    DisposableEffect(Unit) {
        onDispose {
            try { recorder?.stop() } catch (_: Exception) {}
            try { recorder?.release() } catch (_: Exception) {}
            recorder = null
        }
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            sendingMedia = true
            scope.launch {
                try { uploadNovaMedia(context, uri, chat, token); mediaNotice = "فایل ارسال شد"; onRefresh() }
                catch (e: Exception) { mediaNotice = e.message ?: "ارسال فایل ناموفق بود" }
                sendingMedia = false
            }
        }
    }
    val mediaPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            sendingMedia = true
            scope.launch {
                try {
                    uploadNovaMedia(context, uri, chat, token)
                    mediaNotice = "فایل ارسال شد"
                    onRefresh()
                } catch (e: Exception) { mediaNotice = e.message ?: "ارسال فایل ناموفق بود" }
                sendingMedia = false
            }
        }
    }
    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            sendingMedia = true
            scope.launch {
                try { val mediaId = uploadNovaAvatar(context, uri, chat, token); mediaNotice = "تصویر پروفایل به‌روزرسانی شد"; onAvatarChanged(mediaId) }
                catch (e: Exception) { mediaNotice = e.message ?: "تغییر تصویر پروفایل ناموفق بود" }
                sendingMedia = false
            }
        }
    }
    val stickerPicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            sendingMedia = true
            scope.launch {
                try {
                    uploadNovaMedia(context, uri, chat, token, asSticker = true)
                    mediaNotice = "استیکر ارسال شد"
                    onRefresh()
                } catch (e: Exception) { mediaNotice = e.message ?: "ارسال استیکر ناموفق بود" }
                sendingMedia = false
            }
        }
    }
    Column(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0xFFE8F1F8), Color(0xFFDDEAF4), Color(0xFFEAF1F8))))) {
        Row(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF2676D2), Color(0xFF3390EC), Color(0xFF43A5E8))), RoundedCornerShape(bottomStart = 20.dp, bottomEnd = 20.dp)).padding(horizontal = 7.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, null, tint = White) }
            NovaAvatar(chat.avatarMediaId, token, chat.name, 42.dp, Color.White.copy(alpha = 0.2f))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f).clickable(enabled = chat.type == "direct") { showProfile = true }) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (chat.type == "support" || chat.verified) Icon(Icons.Filled.Verified, "حساب تأییدشده", tint = Color.White, modifier = Modifier.size(16.dp))
                    Text(chat.name, color = White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                }
                Text(if (english) when (chat.type) { "direct" -> "Private chat · View profile"; "group" -> "NOVA group"; "saved" -> "Your personal space"; "support" -> "Verified official account"; else -> "NOVA channel" } else when (chat.type) { "direct" -> "گفت‌وگوی خصوصی · مشاهده پروفایل"; "group" -> "گروه NOVA"; "saved" -> "فضای شخصی تو"; "support" -> "حساب رسمی تأییدشده"; else -> "کانال NOVA" }, color = Color(0xFFD9F2EF), fontSize = 11.sp)
            }
            if (chat.type == "direct" && featureFlags.optBoolean("audio_calls", true)) {
                IconButton(onClick = { onStartCall("audio") }) { Icon(Icons.Filled.Call, if (english) "Audio call" else "تماس صوتی", tint = White) }
            }
            if (chat.type == "direct" && featureFlags.optBoolean("video_calls", true)) {
                IconButton(onClick = { onStartCall("video") }) { Icon(Icons.Filled.Videocam, if (english) "Video call" else "تماس تصویری", tint = White) }
            }
            IconButton(onClick = onRefresh) { Icon(Icons.Filled.Refresh, null, tint = White) }
            Box {
                IconButton(onClick = { showChatMenu = true }) { Icon(Icons.Filled.MoreVert, null, tint = White) }
                DropdownMenu(expanded = showChatMenu, onDismissRequest = { showChatMenu = false }) {
                    if (chat.type == "direct") {
                        DropdownMenuItem(text = { Text(if (english) "Delete chat for me" else "حذف گفتگو برای من") }, onClick = { showChatMenu = false; pendingChatDelete = "direct_me"; confirmChatDelete = true })
                        DropdownMenuItem(text = { Text(if (english) "Delete for both sides" else "حذف گفتگو برای هر دو طرف", color = Color(0xFFB54747)) }, onClick = { showChatMenu = false; pendingChatDelete = "direct_all"; confirmChatDelete = true })
                    } else if (chat.type != "saved" && chat.type != "support") {
                        DropdownMenuItem(text = { Text("ساخت لینک دعوت") }, onClick = {
                            showChatMenu = false
                            inviteUrl = ""
                            inviteError = ""
                            inviteExpiresSeconds = "0"
                            inviteMaxUses = "0"
                            inviteDialog = true
                        })
                        if (chat.type == "channel" && chat.owner) DropdownMenuItem(text = { Text("آمار کانال") }, onClick = {
                            showChatMenu = false
                            scope.launch {
                                try { channelStats = JSONObject(novaRequest("/api/channels/" + chat.id + "/stats", token = token)) }
                                catch (e: Exception) { mediaNotice = e.message ?: "دریافت آمار کانال ناموفق بود" }
                            }
                        })
                        if (chat.type == "channel" && chat.owner) DropdownMenuItem(text = { Text("تنظیمات کانال") }, onClick = {
                            showChatMenu = false
                            channelSettingsError = ""
                            channelSettingsBusy = true
                            scope.launch {
                                try {
                                    val settings = JSONObject(novaRequest("/api/channels/" + chat.id + "/settings", token = token))
                                    channelVisibility = settings.optString("visibility", "private")
                                    channelPublicUsername = settings.optString("publicUsername")
                                    channelSettingsDialog = true
                                } catch (e: Exception) { mediaNotice = e.message ?: "دریافت تنظیمات کانال ناموفق بود" }
                                finally { channelSettingsBusy = false }
                            }
                        })
                        DropdownMenuItem(text = { Text(if (chat.type == "group") "تغییر تصویر گروه" else "تغییر تصویر کانال") }, onClick = { showChatMenu = false; avatarPicker.launch("image/*") })
                        DropdownMenuItem(text = { Text(if (chat.type == "group") "حذف گروه" else "حذف کانال") }, onClick = {
                            showChatMenu = false
                            pendingChatDelete = if (chat.type == "group") "group" else "channel"
                            confirmChatDelete = true
                        })
                    }
                }
            }
        }
        if (pinnedMessageId > 0L) {
            val pinned = messages.firstOrNull { it.id == pinnedMessageId }
            Surface(color = Color(0xFFF0F7FF), shape = RoundedCornerShape(14.dp), tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).clickable {
                val index = messages.indexOfFirst { it.id == pinnedMessageId }
                if (index >= 0) scope.launch { messageListState.animateScrollToItem(index) }
            }) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.PushPin, null, tint = Teal, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text("پیام سنجاق‌شده", color = Teal, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                        Text(pinned?.text?.take(90) ?: "برای مشاهده پیام سنجاق‌شده بزن", color = Ink, fontSize = 12.sp, maxLines = 1)
                    }
                    if (chat.type == "direct" || chat.owner) IconButton(onClick = { scope.launch { unpinMessage() } }) { Icon(Icons.Filled.Close, "برداشتن سنجاق", tint = Muted) }
                }
            }
        }
        LazyColumn(state = messageListState, modifier = Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(messages) { messageIndex, msg ->
                val mine = msg.sender == me
                val previousMessage = messages.getOrNull(messageIndex - 1)
                val nextMessage = messages.getOrNull(messageIndex + 1)
                val messageDay = if (msg.time > 0L) java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault()).format(java.util.Date(msg.time)) else ""
                val previousDay = if ((previousMessage?.time ?: 0L) > 0L) java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault()).format(java.util.Date(previousMessage!!.time)) else ""
                val nextDay = if ((nextMessage?.time ?: 0L) > 0L) java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault()).format(java.util.Date(nextMessage!!.time)) else ""
                val sameSenderBefore = previousMessage?.sender == msg.sender && previousDay == messageDay
                val sameSenderAfter = nextMessage?.sender == msg.sender && nextDay == messageDay
                val bubbleShape = RoundedCornerShape(
                    topStart = if (mine && sameSenderBefore) 6.dp else 18.dp,
                    topEnd = if (!mine && sameSenderBefore) 6.dp else 18.dp,
                    bottomStart = if (mine && sameSenderAfter) 6.dp else 18.dp,
                    bottomEnd = if (!mine && sameSenderAfter) 6.dp else 18.dp
                )
                val showDateDivider = messageDay.isNotBlank() && messageDay != previousDay
                val todayKey = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault()).format(java.util.Date())
                val yesterdayKey = java.text.SimpleDateFormat("yyyyMMdd", java.util.Locale.getDefault()).format(java.util.Date(System.currentTimeMillis() - 24L * 60L * 60L * 1000L))
                val dateDividerLabel = when (messageDay) {
                    todayKey -> if (english) "Today" else "امروز"
                    yesterdayKey -> if (english) "Yesterday" else "دیروز"
                    else -> java.text.SimpleDateFormat(if (english) "EEE, dd MMM yyyy" else "yyyy/MM/dd", java.util.Locale(if (english) "en" else "fa")).format(java.util.Date(msg.time))
                }
                val stickerId = Regex("^\\[\\[sticker:(\\d+)]]$").find(msg.text)?.groupValues?.getOrNull(1)
                val mediaId = Regex("^\\[\\[media:(\\d+)]]$").find(msg.text)?.groupValues?.getOrNull(1)
                Column(Modifier.fillMaxWidth(), horizontalAlignment = if (mine) Alignment.End else Alignment.Start, verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    if (showDateDivider) {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                            Surface(color = Color(0xCC657786), shape = RoundedCornerShape(14.dp)) {
                                Text(dateDividerLabel, color = White, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp))
                            }
                        }
                    }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (mine) Arrangement.Start else Arrangement.End) {
                    Surface(color = if (mine) Color(0xFFD7EAFB) else Color(0xFFFFFFFF), shape = bubbleShape, shadowElevation = 1.dp, modifier = Modifier.widthIn(max = 320.dp).animateContentSize().pointerInput(msg.id) { detectTapGestures(onLongPress = { messageMenuId = msg.id }) }) {
                        Column(Modifier.padding(horizontal = 13.dp, vertical = 9.dp)) {
                            if (!mine && chat.type != "direct" && (previousMessage == null || previousMessage.sender != msg.sender)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (msg.verified || msg.sender == "official_support") Icon(Icons.Filled.Verified, "حساب تأییدشده", tint = Color(0xFF2795E9), modifier = Modifier.size(14.dp))
                                Text(if (msg.sender == "official_support") "پشتیبانی رسمی" else msg.senderName.ifBlank { msg.sender }, color = if (msg.sender == "official_support") Color(0xFF2478D4) else Teal, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                                if (msg.owner) Surface(color = Color(0xFFE9E4FF), shape = RoundedCornerShape(5.dp)) { Text("مالک برنامه", color = Color(0xFF6549B8), fontSize = 8.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp)) }
                            }
                            if (stickerId != null) {
                                NovaSticker(stickerId, token)
                                TextButton(onClick = {
                                    if (!favoriteStickers.contains(stickerId)) {
                                        favoriteStickers.add(0, stickerId)
                                        while (favoriteStickers.size > 40) favoriteStickers.removeAt(favoriteStickers.lastIndex)
                                        persistStickerFavorites()
                                        mediaNotice = "به استیکرهای ذخیره‌شده اضافه شد"
                                    } else mediaNotice = "این استیکر قبلاً ذخیره شده است"
                                }) { Icon(Icons.Filled.BookmarkAdd, null, tint = Teal); Text("ذخیره در استیکرهای من", color = Teal, fontSize = 11.sp) }
                            } else if (mediaId != null) {
                                var mediaStatsRefresh by remember(mediaId) { mutableIntStateOf(0) }
                                TextButton(onClick = {
                                    scope.launch {
                                        try { openNovaMedia(context, mediaId, token); mediaStatsRefresh++ }
                                        catch (e: Exception) { mediaNotice = e.message ?: "بازکردن فایل ناموفق بود" }
                                    }
                                }) {
                                    Icon(Icons.Filled.AttachFile, null, tint = Teal)
                                    Spacer(Modifier.width(5.dp))
                                    Text("پیوست رسانه · برای بازکردن بزن", color = Teal, fontSize = 12.sp)
                                }
                                MediaStatsBar(mediaId, token, mediaStatsRefresh)
                            } else {
                                val forwardedMatch = Regex("^\\[\\[forwarded:([^]]+)]]\\n([\\s\\S]*)$").find(msg.text)
                                val messageBody = forwardedMatch?.groupValues?.getOrNull(2) ?: msg.text
                                if (forwardedMatch != null) Text("فورواردشده از " + forwardedMatch.groupValues[1], color = Teal, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                val replyMatch = Regex("^\\[\\[reply:([^]]+)]]\\n([\\s\\S]*?)\\n\\[\\[/reply]]\\n([\\s\\S]*)$").find(messageBody)
                                if (msg.replyToId > 0L) {
                                    Surface(color = Color(0xFFEAF2EF), shape = RoundedCornerShape(8.dp), modifier = Modifier.fillMaxWidth().clickable {
                                        val targetIndex = messages.indexOfFirst { it.id == msg.replyToId }
                                        if (targetIndex >= 0) scope.launch { messageListState.animateScrollToItem(targetIndex) } else mediaNotice = "پیام اصلی در فهرست فعلی نیست؛ پیام‌ها را تازه‌سازی کن."
                                    }) {
                                        Column(Modifier.fillMaxWidth().padding(7.dp)) {
                                            Text("پاسخ به " + msg.replySender.ifBlank { "پیام" }, color = Teal, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            Text(msg.replyText.take(140), color = Muted, fontSize = 11.sp, maxLines = 2)
                                        }
                                    }
                                    Text(replyMatch?.groupValues?.getOrNull(3) ?: messageBody, color = Ink, fontSize = 14.sp)
                                } else if (replyMatch != null) {
                                    Surface(color = Color(0xFFEAF2EF), shape = RoundedCornerShape(8.dp)) {
                                        Column(Modifier.fillMaxWidth().padding(7.dp)) {
                                            Text("پاسخ به " + replyMatch.groupValues[1], color = Teal, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                            Text(replyMatch.groupValues[2].take(140), color = Muted, fontSize = 11.sp, maxLines = 2)
                                        }
                                    }
                                    Text(replyMatch.groupValues[3], color = Ink, fontSize = 14.sp)
                                } else Text(messageBody, color = Ink, fontSize = 14.sp)
                            }
                            val reactionItems = reactionState.optJSONArray(msg.id.toString())
                            if (reactionItems != null && reactionItems.length() > 0) {
                                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), modifier = Modifier.padding(top = 4.dp)) {
                                    for (ri in 0 until reactionItems.length()) {
                                        val item = reactionItems.optJSONObject(ri) ?: continue
                                        Surface(color = if (item.optBoolean("mine")) Color(0xFFD8EAFE) else Color(0xFFF0F2F5), shape = RoundedCornerShape(12.dp), modifier = Modifier.clickable { scope.launch { reactToMessage(msg, item.optString("emoji")) } }) {
                                            Text(item.optString("emoji") + " " + item.optInt("count"), color = Ink, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp))
                                        }
                                    }
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (pinnedMessageId == msg.id) Icon(Icons.Filled.PushPin, "سنجاق‌شده", tint = Teal, modifier = Modifier.size(11.dp))
                                Text(if (msg.time > 0) java.text.SimpleDateFormat("HH:mm", java.util.Locale.getDefault()).format(java.util.Date(msg.time)) else "", color = Muted, fontSize = 9.sp)
                                if (mine && chat.type == "direct") Text(if (msg.read) "✓✓" else "✓", color = if (msg.read) Color(0xFF2795E9) else Muted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                Box {
                                    TextButton(onClick = { messageMenuId = msg.id }, contentPadding = PaddingValues(horizontal = 3.dp, vertical = 0.dp), modifier = Modifier.height(22.dp)) { Icon(Icons.Filled.MoreHoriz, null, tint = Muted, modifier = Modifier.size(16.dp)) }
                                    DropdownMenu(expanded = messageMenuId == msg.id, onDismissRequest = { messageMenuId = null }) {
                                        if (chat.type == "support") {
                                            DropdownMenuItem(text = { Text("پیام رسمی پشتیبانی") }, onClick = { messageMenuId = null })
                                        } else if (chat.type == "saved") {
                                            DropdownMenuItem(text = { Text("حذف از ذخیره‌شده‌ها") }, onClick = { scope.launch { deleteMessage(msg.id, "me") } })
                                        } else {
                                            DropdownMenuItem(text = { Text(if (english) "Reply" else "پاسخ") }, onClick = { replyTarget = msg; messageMenuId = null })
                                            listOf("❤️","👍","👎","🔥","🥰","👏","😁").forEach { emoji ->
                                                DropdownMenuItem(text = { Text("واکنش  " + emoji) }, onClick = { scope.launch { reactToMessage(msg, emoji) } })
                                            }
                                            if (mine) DropdownMenuItem(text = { Text("ویرایش پیام") }, onClick = { editTarget = msg; editText = msg.text; editError = ""; messageMenuId = null })
                                            if (chat.type == "direct" || chat.owner) DropdownMenuItem(text = { Text(if (pinnedMessageId == msg.id) "برداشتن سنجاق" else "سنجاق کردن") }, onClick = { scope.launch { if (pinnedMessageId == msg.id) unpinMessage() else pinMessage(msg) } })
                                            DropdownMenuItem(text = { Text(if (english) "Copy" else "کپی") }, onClick = {
                                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                                clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NOVA message", msg.text))
                                                mediaNotice = "متن پیام کپی شد"
                                                messageMenuId = null
                                            })
                                            DropdownMenuItem(text = { Text(if (english) "Forward" else "فوروارد") }, onClick = { messageMenuId = null; onForward(msg) })
                                            DropdownMenuItem(text = { Text(if (english) "Save message" else "ذخیره پیام") }, onClick = { scope.launch { saveMessage(msg) } })
                                            DropdownMenuItem(text = { Text("حذف برای من") }, onClick = { scope.launch { deleteMessage(msg.id, "me") } })
                                            if (mine) DropdownMenuItem(text = { Text("حذف برای همه") }, onClick = { scope.launch { deleteMessage(msg.id, "everyone") } })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                }
            }
        }
        val visibleNotice = mediaNotice.ifBlank { notice }
        if (visibleNotice.isNotBlank()) Text(visibleNotice, color = if (visibleNotice.contains("شد")) Teal else Color(0xFFB54747), fontSize = 11.sp, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))
        if (showStickerPack) {
            Column(Modifier.fillMaxWidth().background(Color(0xFFF8FAFA)).padding(horizontal = 10.dp, vertical = 8.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("استیکرهای من", color = Ink, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { stickerPicker.launch("image/*") }) { Icon(Icons.Filled.Add, null); Text("افزودن") }
                    TextButton(onClick = { showStickerPack = false }) { Text("بستن") }
                }
                if (favoriteStickers.isEmpty()) Text("هنوز استیکری ذخیره نکرده‌ای. از استیکرهای دریافتی ذخیره کن یا استیکر جدید اضافه کن.", color = Muted, fontSize = 11.sp)
                else LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(favoriteStickers.toList()) { savedId ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Surface(shape = RoundedCornerShape(12.dp), color = White, modifier = Modifier.size(82.dp).clickable(enabled = !sendingMedia) {
                                sendingMedia = true
                                scope.launch {
                                    try {
                                        val (bytes, mime) = downloadNovaSticker(savedId, token)
                                        uploadNovaBytes(context, bytes, "sticker-$savedId", mime, chat, token, asSticker = true)
                                        mediaNotice = "استیکر ارسال شد"
                                        onRefresh()
                                    } catch (e: Exception) { mediaNotice = e.message ?: "ارسال استیکر ناموفق بود" }
                                    sendingMedia = false
                                }
                            }, shadowElevation = 1.dp) { Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { NovaSticker(savedId, token) } }
                            TextButton(onClick = { favoriteStickers.remove(savedId); persistStickerFavorites() }, contentPadding = PaddingValues(0.dp)) { Text("حذف", color = Color(0xFFB54747), fontSize = 10.sp) }
                        }
                    }
                }
            }
        }
        if (showEmoji) {
            Row(Modifier.fillMaxWidth().background(Color(0xFFF8FAFA)).padding(horizontal = 12.dp, vertical = 5.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                listOf("😀","😂","😍","🥳","👍","❤️","🔥","👏","🎉","😎").forEach { emoji ->
                    TextButton(onClick = { onDraft(draft + emoji) }, contentPadding = PaddingValues(2.dp)) { Text(emoji, fontSize = 22.sp) }
                }
            }
        }
        if (chat.type != "support" && (chat.type != "channel" || chat.owner)) Column(Modifier.fillMaxWidth().background(White, RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)).imePadding().padding(horizontal = 10.dp, vertical = 9.dp)) {
            val submitDraft = {
                if (featureFlags.optBoolean("text_messages", true) && !busy && !sendingMedia) {
                    val content = draft.trim()
                    if (content.isNotEmpty()) {
                        val target = replyTarget
                        val outgoing = if (target != null) "[[reply:" + target.senderName.ifBlank { target.sender } + "]]\n" + target.text.take(300) + "\n[[/reply]]\n" + content else content
                        onSend(outgoing, target?.id)
                        replyTarget = null
                    }
                }
            }
            if (replyTarget != null && chat.type != "saved") {
                Row(Modifier.fillMaxWidth().background(Color(0xFFEAF2EF), RoundedCornerShape(10.dp)).padding(start = 10.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("پاسخ به " + replyTarget!!.senderName.ifBlank { replyTarget!!.sender }, color = Teal, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Text(replyTarget!!.text.take(100), color = Muted, fontSize = 10.sp, maxLines = 1)
                    }
                    IconButton(onClick = { replyTarget = null }) { Icon(Icons.Filled.Close, "لغو پاسخ", tint = Muted) }
                }
            }
            if (mentionSuggestions.isNotEmpty()) {
                Card(modifier = Modifier.fillMaxWidth().padding(bottom = 7.dp), shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFF7FAFE))) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Text("افراد", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 13.dp, vertical = 4.dp))
                        mentionSuggestions.take(5).forEach { user ->
                            Row(Modifier.fillMaxWidth().clickable {
                                val updated = Regex("@[A-Za-z0-9_]{2,32}$").replace(draft, "@" + user.id + " ")
                                onDraft(updated)
                                mentionSuggestions = emptyList()
                            }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(34.dp).background(avatarColor(user.name), CircleShape), contentAlignment = Alignment.Center) {
                                    Text(user.name.take(1).uppercase(), color = White, fontWeight = FontWeight.Bold)
                                }
                                Spacer(Modifier.width(9.dp))
                                Column {
                                    Text(user.name, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("@" + user.id, color = Muted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (chat.type != "saved") {
                if (featureFlags.optBoolean("photo_sharing", true)) IconButton(onClick = { mediaPicker.launch("image/*") }, enabled = !sendingMedia) { Icon(Icons.Filled.Image, "ارسال عکس", tint = Teal) }
                if (featureFlags.optBoolean("file_sharing", true)) {
                    IconButton(onClick = { mediaPicker.launch("video/*") }, enabled = !sendingMedia) { Icon(Icons.Filled.VideoLibrary, "ارسال ویدئو", tint = Teal) }
                    IconButton(onClick = { filePicker.launch("*/*") }, enabled = !sendingMedia) { Icon(Icons.Filled.AttachFile, "ارسال فایل", tint = Teal) }
                    IconButton(onClick = { mediaPicker.launch("audio/*") }, enabled = !sendingMedia && !recording) { Icon(Icons.Filled.AudioFile, "ارسال فایل صوتی", tint = Teal) }
                }
                if (featureFlags.optBoolean("voice_messages", true)) IconButton(onClick = {
                    if (recording) finishVoiceRecording()
                    else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startVoiceRecording()
                    else micPermission.launch(Manifest.permission.RECORD_AUDIO)
                }, enabled = !sendingMedia) { Icon(if (recording) Icons.Filled.StopCircle else Icons.Filled.Mic, if (recording) "پایان ضبط" else "ضبط ویس", tint = if (recording) Color(0xFFD04D58) else Teal) }
                if (featureFlags.optBoolean("photo_sharing", true)) {
                    IconButton(onClick = { showStickerPack = !showStickerPack; showEmoji = false }) { Icon(Icons.Filled.StickyNote2, "استیکرهای من", tint = Teal) }
                    IconButton(onClick = { stickerPicker.launch("image/*") }, enabled = !sendingMedia) { Icon(Icons.Filled.AddPhotoAlternate, "ارسال استیکر جدید", tint = Teal) }
                }
                IconButton(onClick = { showEmoji = !showEmoji }) { Icon(Icons.Filled.EmojiEmotions, "ایموجی", tint = Teal) }
                }
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraft,
                    modifier = Modifier.weight(1f),
                    enabled = featureFlags.optBoolean("text_messages", true),
                    placeholder = { Text(if (featureFlags.optBoolean("text_messages", true)) { if (english) "Message…" else "پیام…" } else "ارسال پیام متنی غیرفعال است") },
                    maxLines = 4,
                    shape = RoundedCornerShape(26.dp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitDraft() }),
                    colors = OutlinedTextFieldDefaults.colors(unfocusedBorderColor = Color.Transparent, focusedBorderColor = Color(0xFF3390EC), unfocusedContainerColor = White, focusedContainerColor = White, cursorColor = Color(0xFF3390EC))
                )
                Spacer(Modifier.width(7.dp))
                FloatingActionButton(
                    onClick = { submitDraft() },
                    containerColor = if (draft.isNotBlank() && !busy && !sendingMedia && featureFlags.optBoolean("text_messages", true)) Color(0xFF3390EC) else Color(0xFF9DB9D0),
                    contentColor = White,
                    modifier = Modifier.size(48.dp)
                ) { Icon(if (busy || sendingMedia) Icons.Filled.HourglassTop else Icons.Filled.Send, if (english) "Send message" else "ارسال پیام") }
            }
            if (sendingMedia) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 5.dp), color = Teal)
        } else if (chat.type == "channel" && !chat.owner) {
            Text("فقط مالک کانال می‌تواند پست منتشر کند.", color = Muted, fontSize = 12.sp, modifier = Modifier.fillMaxWidth().background(White).padding(14.dp))
        }
    }
    if (showProfile && chat.type == "direct") {
        AlertDialog(
            onDismissRequest = { showProfile = false },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text(profileData?.optString("displayName").orEmpty().ifBlank { chat.name }, fontWeight = FontWeight.Bold)
                    if (profileData?.optBoolean("verified") == true) Icon(Icons.Filled.Verified, "تیک آبی", tint = Color(0xFF2795E9), modifier = Modifier.size(19.dp))
                }
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (profileLoading) CircularProgressIndicator(modifier = Modifier.size(24.dp), color = Teal)
                    Text("@" + chat.id, color = Muted)
                    if (profileData?.has("online") == true) {
                        val isOnline = profileData?.optBoolean("online") == true
                        val lastAt = profileData?.optLong("lastSeenAt") ?: 0L
                        val statusText = if (isOnline) "آنلاین" else if (lastAt > 0L) "آخرین بازدید: " + java.text.SimpleDateFormat("yyyy/MM/dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(lastAt)) else "آخرین بازدید نامشخص"
                        Text(statusText, color = if (isOnline) Color(0xFF219653) else Muted, fontSize = 12.sp)
                    } else if (profileData != null) {
                        Text("وضعیت آنلاین و آخرین بازدید مخفی است.", color = Muted, fontSize = 12.sp)
                    }
                    val bioText = profileData?.optString("bio").orEmpty()
                    if (bioText.isNotBlank()) Text(bioText, color = Ink, fontSize = 14.sp)
                    if (profileData?.optBoolean("owner") == true) Surface(color = Color(0xFFE9E4FF), shape = RoundedCornerShape(7.dp)) { Text("مالک برنامه", color = Color(0xFF6549B8), fontWeight = FontWeight.Bold, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)) }
                    val tags = profileData?.optJSONArray("tags")
                    if (tags != null && tags.length() > 0) {
                        Text((0 until tags.length()).joinToString(" · ") { tags.optString(it) }, color = Muted, fontSize = 12.sp)
                    }
                    if (profileData?.optBoolean("verified") == true) Text("این حساب توسط مدیر NOVA تأیید شده است.", color = Color(0xFF2795E9), fontSize = 12.sp)
                    if (profileData == null && !profileLoading) Text("اطلاعات پروفایل در دسترس نیست.", color = Muted, fontSize = 12.sp)
                }
            },
            confirmButton = { TextButton(onClick = { showProfile = false }) { Text("بستن") } }
        )
    }
    if (editTarget != null) {
        AlertDialog(
            onDismissRequest = { if (!editBusy) editTarget = null },
            title = { Text("ویرایش پیام") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = editText, onValueChange = { editText = it.take(4000) }, modifier = Modifier.fillMaxWidth(), minLines = 2, maxLines = 6, enabled = !editBusy, label = { Text("متن پیام") })
                    if (editError.isNotBlank()) Text(editError, color = Color(0xFFB54747), fontSize = 11.sp)
                }
            },
            confirmButton = { TextButton(enabled = !editBusy && editText.isNotBlank(), onClick = { editTarget?.let { target -> scope.launch { saveEditedMessage(target) } } }) { Text(if (editBusy) "در حال ذخیره…" else "ذخیره") } },
            dismissButton = { TextButton(enabled = !editBusy, onClick = { editTarget = null }) { Text("انصراف") } }
        )
    }
    if (channelStats != null) {
        val stats = channelStats!!
        val top = stats.optJSONArray("topPosts") ?: JSONArray()
        val maxPostViews = (0 until top.length()).mapNotNull { top.optJSONObject(it)?.optInt("views") }.maxOrNull()?.coerceAtLeast(1) ?: 1
        AlertDialog(
            onDismissRequest = { channelStats = null },
            title = { Text("آمار کانال") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("اعضا", color = Muted, fontSize = 12.sp); Text(stats.optInt("members").toString(), fontSize = 21.sp, fontWeight = FontWeight.Bold) }
                        Column { Text("پست‌ها", color = Muted, fontSize = 12.sp); Text(stats.optInt("posts").toString(), fontSize = 21.sp, fontWeight = FontWeight.Bold) }
                        Column { Text("بازدیدها", color = Muted, fontSize = 12.sp); Text(stats.optInt("totalViews").toString(), fontSize = 21.sp, fontWeight = FontWeight.Bold) }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column { Text("فایل‌ها", color = Muted, fontSize = 11.sp); Text(stats.optInt("mediaFiles").toString(), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                        Column { Text("بازدید فایل", color = Muted, fontSize = 11.sp); Text(stats.optInt("mediaViews").toString(), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                        Column { Text("دانلود فایل", color = Muted, fontSize = 11.sp); Text(stats.optInt("mediaDownloads").toString(), fontSize = 18.sp, fontWeight = FontWeight.Bold) }
                    }
                    Text("بازدید پست‌های اخیر", fontWeight = FontWeight.Bold, color = Ink)
                    if (top.length() == 0) Text("هنوز پستی ثبت نشده است", color = Muted, fontSize = 12.sp)
                    for (i in 0 until top.length()) {
                        val item = top.optJSONObject(i) ?: continue
                        val postViews = item.optInt("views").coerceAtLeast(0)
                        val ratio = (postViews.toFloat() / maxPostViews.toFloat()).coerceIn(0f, 1f)
                        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(item.optString("preview").take(32), color = Ink, fontSize = 12.sp, maxLines = 1, modifier = Modifier.weight(1f))
                                Spacer(Modifier.width(8.dp))
                                Text(postViews.toString() + " بازدید", color = Teal, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                            Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Color(0xFFE7EEF5))) {
                                Box(Modifier.fillMaxWidth(ratio).fillMaxHeight().clip(CircleShape).background(Teal))
                            }
                        }
                    }
                    Text("بازدید هر کاربر برای هر پست یک‌بار شمرده می‌شود.", color = Muted, fontSize = 10.sp)
                }
            },
            confirmButton = { TextButton(onClick = { channelStats = null }) { Text("بستن") } }
        )
    }
    if (channelSettingsDialog) {
        AlertDialog(
            onDismissRequest = { if (!channelSettingsBusy) channelSettingsDialog = false },
            title = { Text("تنظیمات کانال") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("نوع کانال", fontWeight = FontWeight.Bold)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = channelVisibility == "public", onClick = { channelVisibility = "public" })
                        Text("عمومی")
                        Spacer(Modifier.width(16.dp))
                        RadioButton(selected = channelVisibility == "private", onClick = { channelVisibility = "private" })
                        Text("خصوصی")
                    }
                    if (channelVisibility == "public") {
                        OutlinedTextField(
                            value = channelPublicUsername,
                            onValueChange = { channelPublicUsername = it.lowercase().filter { ch -> ch in 'a'..'z' || ch in '0'..'9' || ch == '_' }.take(32) },
                            label = { Text("نام کاربری عمومی") },
                            placeholder = { Text("مثلاً nova_news") },
                            singleLine = true,
                            enabled = !channelSettingsBusy,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("حداقل ۵ نویسه؛ فقط حروف انگلیسی، عدد و زیرخط. این نام برای شناسایی کانال عمومی در NOVA استفاده می‌شود.", color = Muted, fontSize = 11.sp)
                    } else {
                        Text("کانال خصوصی در فهرست عمومی نمایش داده نمی‌شود و عضویت آن از طریق لینک دعوت انجام می‌شود.", color = Muted, fontSize = 11.sp)
                    }
                    if (channelSettingsError.isNotBlank()) Text(channelSettingsError, color = Color(0xFFB54747), fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = !channelSettingsBusy && (channelVisibility == "private" || channelPublicUsername.length >= 5), onClick = {
                    channelSettingsBusy = true
                    channelSettingsError = ""
                    scope.launch {
                        try {
                            novaRequest("/api/channels/" + chat.id + "/settings", "POST",
                                JSONObject().put("visibility", channelVisibility).put("publicUsername", channelPublicUsername), token)
                            mediaNotice = "تنظیمات کانال ذخیره شد"
                            channelSettingsDialog = false
                            onRefresh()
                        } catch (e: Exception) { channelSettingsError = e.message ?: "ذخیره تنظیمات ناموفق بود" }
                        finally { channelSettingsBusy = false }
                    }
                }) { Text(if (channelSettingsBusy) "در حال ذخیره…" else "ذخیره") }
            },
            dismissButton = { TextButton(onClick = { channelSettingsDialog = false }) { Text("انصراف") } }
        )
    }
    if (inviteDialog) {
        AlertDialog(
            onDismissRequest = { if (!inviteBusy) inviteDialog = false },
            title = { Text("لینک دعوت " + if (chat.type == "group") "گروه" else "کانال") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    Text("برای محدودیت زمانی و تعداد استفاده، عدد وارد کن. صفر یعنی بدون محدودیت.", color = Muted, fontSize = 12.sp)
                    OutlinedTextField(
                        value = inviteExpiresSeconds,
                        onValueChange = { inviteExpiresSeconds = it.filter(Char::isDigit).take(8) },
                        label = { Text("انقضا به ثانیه (۰ = بدون انقضا)") },
                        singleLine = true,
                        enabled = inviteUrl.isBlank() && !inviteBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = inviteMaxUses,
                        onValueChange = { inviteMaxUses = it.filter(Char::isDigit).take(5) },
                        label = { Text("حداکثر دفعات استفاده (۰ = نامحدود)") },
                        singleLine = true,
                        enabled = inviteUrl.isBlank() && !inviteBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (inviteUrl.isNotBlank()) {
                        Text("لینک دعوت ساخته شد:", color = Teal, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        Surface(color = Color(0xFFEAF2FF), shape = RoundedCornerShape(10.dp)) {
                            Text(inviteUrl, color = Ink, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(10.dp))
                        }
                        Text("این لینک فقط وقتی کار می‌کند که برنامهٔ گیرنده به همین سرور قابل‌دسترسی متصل باشد.", color = Muted, fontSize = 10.sp)
                    }
                    if (inviteError.isNotBlank()) Text(inviteError, color = Color(0xFFB54747), fontSize = 11.sp)
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !inviteBusy && (inviteUrl.isNotBlank() || inviteExpiresSeconds.isNotBlank() && inviteMaxUses.isNotBlank()),
                    onClick = {
                        if (inviteUrl.isNotBlank()) {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                            clipboard.setPrimaryClip(android.content.ClipData.newPlainText("NOVA invite link", inviteUrl))
                            mediaNotice = "لینک دعوت کپی شد"
                            inviteDialog = false
                        } else {
                            val expires = inviteExpiresSeconds.toLongOrNull() ?: 0L
                            val maxUses = inviteMaxUses.toIntOrNull() ?: 0
                            if (expires > 2592000L || maxUses > 10000) {
                                inviteError = "حداکثر انقضا ۳۰ روز و حداکثر استفاده ۱۰۰۰۰ بار است."
                            } else {
                                inviteBusy = true
                                inviteError = ""
                                scope.launch {
                                    try {
                                        val plural = if (chat.type == "group") "groups" else "channels"
                                        val response = JSONObject(novaRequest(
                                            "/api/" + plural + "/" + chat.id + "/invite-links",
                                            "POST",
                                            JSONObject().put("expiresInSeconds", expires).put("maxUses", maxUses),
                                            token
                                        ))
                                        inviteUrl = response.optString("inviteUrl")
                                        if (inviteUrl.isBlank()) throw IllegalStateException("سرور لینک دعوت معتبر برنگرداند")
                                    } catch (e: Exception) {
                                        inviteError = e.message ?: "ساخت لینک دعوت ناموفق بود"
                                    } finally { inviteBusy = false }
                                }
                            }
                        }
                    }
                ) { Text(if (inviteUrl.isNotBlank()) "کپی لینک" else if (inviteBusy) "در حال ساخت…" else "ساخت لینک") }
            },
            dismissButton = {
                TextButton(onClick = { if (!inviteBusy) inviteDialog = false }) { Text("بستن") }
            }
        )
    }

    if (confirmChatDelete) {
        val destructive = pendingChatDelete == "direct_all" || pendingChatDelete == "group" || pendingChatDelete == "channel"
        AlertDialog(
            onDismissRequest = { confirmChatDelete = false; pendingChatDelete = "" },
            title = { Text(when (pendingChatDelete) { "direct_me" -> "حذف گفتگو"; "direct_all" -> "حذف دوطرفه گفتگو"; "group" -> "حذف گروه"; else -> "حذف کانال" }) },
            text = { Text(when (pendingChatDelete) {
                "direct_me" -> "گفتگو فقط از فهرست و تاریخچه تو پنهان می‌شود؛ طرف مقابل همچنان پیام‌های قبلی را دارد."
                "direct_all" -> "تمام پیام‌های این گفتگوی خصوصی برای هر دو طرف حذف می‌شود. این کار قابل بازگشت نیست."
                "group" -> "گروه و پیام‌های آن برای همه اعضا حذف می‌شود. فقط مالک گروه اجازه این کار را دارد."
                else -> "کانال و پست‌های آن برای همه دنبال‌کنندگان حذف می‌شود. فقط مالک کانال اجازه این کار را دارد."
            }) },
            confirmButton = {
                TextButton(onClick = {
                    val mode = pendingChatDelete
                    confirmChatDelete = false
                    scope.launch {
                        try {
                            when (mode) {
                                "direct_me" -> novaRequest("/api/chats/" + chat.id + "/hide", "POST", JSONObject(), token)
                                "direct_all" -> novaRequest("/api/chats/" + chat.id, "DELETE", token = token)
                                "group" -> novaRequest("/api/groups/" + chat.id, "DELETE", token = token)
                                "channel" -> novaRequest("/api/channels/" + chat.id, "DELETE", token = token)
                            }
                            context.getSharedPreferences("nova_session", Context.MODE_PRIVATE).edit()
                                .remove("cache_messages_" + chat.type + "_" + chat.id).apply()
                            mediaNotice = "عملیات حذف انجام شد"
                            onBack()
                        } catch (e: Exception) { mediaNotice = e.message ?: "عملیات حذف انجام نشد" }
                        pendingChatDelete = ""
                    }
                }) { Text("حذف", color = if (destructive) Color(0xFFB54747) else Teal) }
            },
            dismissButton = { TextButton(onClick = { confirmChatDelete = false; pendingChatDelete = "" }) { Text("انصراف") } }
        )
    }
}

@Composable
private fun CallPreviewScreen(
    chat: NovaChat,
    mode: String,
    serverUrl: String,
    token: String,
    isIncoming: Boolean = false,
    onBack: () -> Unit,
    onNotice: (String) -> Unit
) {
    val context = LocalContext.current
    val isVideo = mode == "video"
    val reactions = listOf("❤️", "😂", "🔥", "👍", "👏", "😍", "🎉", "🥳", "🥰", "✨")
    var micEnabled by remember { mutableStateOf(true) }
    var cameraEnabled by remember { mutableStateOf(true) }
    var speakerEnabled by remember { mutableStateOf(true) }
    DisposableEffect(speakerEnabled) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val oldMode = audioManager.mode
        val oldSpeaker = audioManager.isSpeakerphoneOn
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = speakerEnabled
        onDispose {
            audioManager.isSpeakerphoneOn = oldSpeaker
            audioManager.mode = oldMode
        }
    }

    var connectionState by remember { mutableStateOf("در حال اتصال به سرور…") }
    var lastReaction by remember { mutableStateOf("") }
    var showReactions by remember { mutableStateOf(false) }
    var client by remember { mutableStateOf<CallSignalingClient?>(null) }
    var mediaSession by remember { mutableStateOf<WebRtcCallSession?>(null) }
    var localVideoTrack by remember { mutableStateOf<org.webrtc.VideoTrack?>(null) }
    var remoteVideoTrack by remember { mutableStateOf<org.webrtc.VideoTrack?>(null) }
    var localRenderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var remoteRenderer by remember { mutableStateOf<SurfaceViewRenderer?>(null) }
    var permissionsGranted by remember { mutableStateOf(false) }
    var inviteSent by remember { mutableStateOf(false) }
    var acceptSent by remember { mutableStateOf(false) }
    var offerStarted by remember { mutableStateOf(false) }
    var queuedRemoteOffer by remember { mutableStateOf<String?>(null) }
    var queuedRemoteAnswer by remember { mutableStateOf<String?>(null) }
    val queuedRemoteIce = remember { mutableStateListOf<JSONObject>() }

    val requiredPermissions = remember(isVideo) {
        if (isVideo) arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
        else arrayOf(Manifest.permission.RECORD_AUDIO)
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        permissionsGranted = requiredPermissions.all { result[it] == true ||
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
        if (!permissionsGranted) connectionState = "برای تماس باید مجوز میکروفون و دوربین داده شود"
    }
    LaunchedEffect(Unit) {
        val granted = requiredPermissions.all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        }
        if (granted) permissionsGranted = true else permissionLauncher.launch(requiredPermissions)
    }
    LaunchedEffect(permissionsGranted, isVideo) {
        if (!permissionsGranted || mediaSession != null) return@LaunchedEffect
        try {
            val callPrefs = context.getSharedPreferences("nova_session", Context.MODE_PRIVATE)
            val iceBuilder = mutableListOf(
                org.webrtc.PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer()
            )
            val turnUrls = callPrefs.getString("turn_urls", "").orEmpty()
                .split(',', ';', '\n').map { it.trim() }.filter { it.startsWith("turn:") || it.startsWith("turns:") }
            val turnUser = callPrefs.getString("turn_username", "").orEmpty().trim()
            val turnPassword = callPrefs.getString("turn_password", "").orEmpty()
            if (turnUrls.isNotEmpty() && turnUser.isNotBlank() && turnPassword.isNotBlank()) {
                turnUrls.forEach { url ->
                    iceBuilder.add(org.webrtc.PeerConnection.IceServer.builder(url)
                        .setUsername(turnUser)
                        .setPassword(turnPassword)
                        .createIceServer())
                }
            }
            val ice = iceBuilder
            val media = WebRtcCallSession(
                context = context,
                iceServers = ice,
                onLocalVideo = { localVideoTrack = it },
                onRemoteVideo = { remoteVideoTrack = it },
                onLocalAudio = { },
                onLocalOffer = { sdp -> client?.send("call.offer", chat.id, JSONObject().put("sdp", sdp)) },
                onLocalAnswer = { sdp -> client?.send("call.answer", chat.id, JSONObject().put("sdp", sdp)) },
                onLocalIce = { sdp, line, mid ->
                    client?.send("call.ice", chat.id, JSONObject()
                        .put("candidate", sdp).put("sdpMLineIndex", line).put("sdpMid", mid))
                },
                onState = { state ->
                    if (state == "ice:connected" || state == "ice:completed") connectionState = "تماس برقرار شد"
                    else if (state.startsWith("ice:")) connectionState = "وضعیت اتصال: " + state.substringAfter(':')
                }
            )
            mediaSession = media
            media.setMicrophoneEnabled(micEnabled)
            media.setCameraEnabled(cameraEnabled)
            if (isVideo && !media.startCamera()) connectionState = "دوربین شروع نشد"
        } catch (e: Exception) {
            connectionState = "راه‌اندازی رسانه ناموفق بود"
            onNotice(e.message ?: "خطا در راه‌اندازی WebRTC")
        }
    }


    DisposableEffect(serverUrl, token, chat.id) {
        val ws = CallSignalingClient(serverUrl, token, onEvent = { event ->
            val data = event.optJSONObject("data") ?: JSONObject()
            when (event.optString("type")) {
                "call.accept" -> {
                    connectionState = "تماس پذیرفته شد؛ در حال اتصال…"
                    if (!offerStarted) { offerStarted = true; mediaSession?.createOffer() }
                }
                "call.reject" -> connectionState = "مخاطب تماس را نپذیرفت"
                "call.end" -> connectionState = "تماس پایان یافت"
                "call.reaction" -> lastReaction = data.optString("emoji")
                "call.answer" -> data.optString("sdp").takeIf { it.isNotBlank() }?.let {
                    val activeSession = mediaSession
                    if (activeSession != null) activeSession.acceptAnswer(it) else queuedRemoteAnswer = it
                }
                "call.offer" -> data.optString("sdp").takeIf { it.isNotBlank() }?.let {
                    val activeSession = mediaSession
                    if (activeSession != null) activeSession.acceptOffer(it) else queuedRemoteOffer = it
                }
                "call.ice" -> data.optString("candidate").takeIf { it.isNotBlank() }?.let {
                    val activeSession = mediaSession
                    if (activeSession != null) activeSession.addRemoteIce(it, data.optInt("sdpMLineIndex"), data.optString("sdpMid", "0"))
                    else queuedRemoteIce.add(JSONObject(data.toString()))
                }
            }
        }, onState = { state ->
            connectionState = when (state) {
                "connected" -> {
                    if (isIncoming && !acceptSent) { acceptSent = true; client?.send("call.accept", chat.id) }
                    if (!isIncoming && !inviteSent) { inviteSent = true; client?.send("call.invite", chat.id, JSONObject().put("mode", mode)) }
                    "متصل به سرور · در انتظار پاسخ"
                }
                "closed" -> "ارتباط با سرور بسته شد"
                else -> if (state.startsWith("error")) "اتصال به سرور برقرار نشد" else state
            }
        })
        client = ws
        onDispose { ws.close(); client = null }
    }

    LaunchedEffect(mediaSession) {
        val activeSession = mediaSession ?: return@LaunchedEffect
        queuedRemoteOffer?.let { activeSession.acceptOffer(it); queuedRemoteOffer = null }
        queuedRemoteAnswer?.let { activeSession.acceptAnswer(it); queuedRemoteAnswer = null }
        if (queuedRemoteIce.isNotEmpty()) {
            val candidates = queuedRemoteIce.toList()
            queuedRemoteIce.clear()
            candidates.forEach {
                activeSession.addRemoteIce(it.optString("candidate"), it.optInt("sdpMLineIndex"), it.optString("sdpMid", "0"))
            }
        }
    }
    DisposableEffect(mediaSession) {
        onDispose { mediaSession?.close(); mediaSession = null }
    }
    DisposableEffect(localVideoTrack, localRenderer) {
        localVideoTrack?.let { track -> localRenderer?.let(track::addSink) }
        onDispose {
            localVideoTrack?.let { track -> localRenderer?.let(track::removeSink) }
            localRenderer?.release()
            localRenderer = null
        }
    }
    DisposableEffect(remoteVideoTrack, remoteRenderer) {
        remoteVideoTrack?.let { track -> remoteRenderer?.let(track::addSink) }
        onDispose {
            remoteVideoTrack?.let { track -> remoteRenderer?.let(track::removeSink) }
            remoteRenderer?.release()
            remoteRenderer = null
        }
    }



    fun sendReaction(emoji: String) {
        lastReaction = emoji
        showReactions = false
        if (client?.send("call.reaction", chat.id, JSONObject().put("emoji", emoji)) != true) {
            onNotice("واکنش روی صفحه نمایش داده شد؛ ارتباط با سرور برقرار نیست.")
        }
    }

    Box(Modifier.fillMaxSize().background(
        androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color(0xFF0B1420), Color(0xFF153344), Color(0xFF101A29)))
    )) {
        Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { client?.send("call.end", chat.id); onBack() }) {
                    Icon(Icons.Filled.Close, "بستن تماس", tint = White)
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(if (isVideo) "تماس تصویری" else "تماس صوتی", color = White, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                    Text("NOVA · ارتباط خصوصی", color = Color(0xFF9DB5C4), fontSize = 11.sp)
                }
                Icon(Icons.Filled.Lock, null, tint = Color(0xFF72D8C9))
            }
            Spacer(Modifier.height(22.dp))
            Box(Modifier.fillMaxWidth().weight(1f).background(Color(0xFF172B3B), RoundedCornerShape(30.dp)), contentAlignment = Alignment.Center) {
                if (isVideo && remoteVideoTrack != null) {
                    AndroidView(
                        factory = { view ->
                            SurfaceViewRenderer(view).also {
                                it.init(mediaSession!!.eglContext, null)
                                it.setEnableHardwareScaler(true)
                                it.setMirror(false)
                                remoteRenderer = it
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(142.dp).background(Color(0xFF25485A), CircleShape), contentAlignment = Alignment.Center) {
                            Box(Modifier.size(118.dp).background(Color(0xFF327080), CircleShape), contentAlignment = Alignment.Center) {
                                Text(chat.name.take(1).uppercase(), color = White, fontSize = 52.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                        Spacer(Modifier.height(20.dp))
                        Text(chat.name, color = White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text(connectionState, color = Color(0xFFB3C6D1), fontSize = 12.sp)
                        Spacer(Modifier.height(14.dp))
                        Surface(color = Color(0xFF203D4A), shape = RoundedCornerShape(24.dp)) {
                            Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(7.dp).background(if (connectionState.contains("متصل")) Color(0xFF58D6A5) else Color(0xFFE7B45E), CircleShape))
                                Spacer(Modifier.width(8.dp))
                                Text("وضعیت سیگنالینگ", color = Color(0xFFD5E4E9), fontSize = 11.sp)
                            }
                        }
                    }
                }
                if (isVideo && localVideoTrack != null) {
                    AndroidView(
                        factory = { view ->
                            SurfaceViewRenderer(view).also {
                                it.init(mediaSession!!.eglContext, null)
                                it.setEnableHardwareScaler(true)
                                it.setMirror(true)
                                localRenderer = it
                            }
                        },
                        modifier = Modifier.align(Alignment.TopEnd).padding(12.dp).size(width = 104.dp, height = 148.dp)
                    )
                }
                if (lastReaction.isNotBlank()) Text(lastReaction, fontSize = 54.sp, modifier = Modifier.align(Alignment.TopCenter).padding(top = 24.dp))
                if (isVideo && !cameraEnabled) {
                    Surface(color = Color(0xCC0B1420), shape = RoundedCornerShape(14.dp), modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)) {
                        Text("دوربین خاموش است", color = White, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            if (isVideo) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("واکنش سریع", color = Color(0xFFDDE9EE), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    TextButton(onClick = { showReactions = !showReactions }) {
                        Icon(Icons.Filled.EmojiEmotions, null, tint = Color(0xFF72D8C9))
                        Text(if (showReactions) "بستن" else "همه واکنش‌ها", color = Color(0xFF9FE4DA))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    reactions.take(5).forEach { emoji ->
                        Surface(color = if (lastReaction == emoji) Color(0xFF315A6A) else Color(0xFF203646), shape = CircleShape, modifier = Modifier.size(44.dp).clickable { sendReaction(emoji) }) {
                            Box(contentAlignment = Alignment.Center) { Text(emoji, fontSize = 21.sp) }
                        }
                    }
                }
                if (showReactions) {
                    Spacer(Modifier.height(8.dp))
                    Surface(color = Color(0xFF1B3040), shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.padding(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                reactions.take(5).forEach { emoji -> Text(emoji, fontSize = 25.sp, modifier = Modifier.clickable { sendReaction(emoji) }.padding(5.dp)) }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                reactions.drop(5).forEach { emoji -> Text(emoji, fontSize = 25.sp, modifier = Modifier.clickable { sendReaction(emoji) }.padding(5.dp)) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
                CallControl(Icons.Filled.Mic, "میکروفون", micEnabled) { micEnabled = !micEnabled; mediaSession?.setMicrophoneEnabled(micEnabled) }
                if (isVideo) CallControl(Icons.Filled.Videocam, "دوربین", cameraEnabled) { cameraEnabled = !cameraEnabled; mediaSession?.setCameraEnabled(cameraEnabled) }
                CallControl(Icons.Filled.VolumeUp, "بلندگو", speakerEnabled) { speakerEnabled = !speakerEnabled }
                Surface(color = Color(0xFFD94D61), shape = CircleShape, modifier = Modifier.size(58.dp).clickable { client?.send("call.end", chat.id); onBack() }) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.CallEnd, "پایان تماس", tint = White, modifier = Modifier.size(27.dp)) }
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("سیگنالینگ فعال است؛ تصویر و صدای زنده هنوز به اتصال کامل WebRTC و TURN نیاز دارد.", color = Color(0xFF91A8B8), fontSize = 10.sp, lineHeight = 15.sp)
        }
        Surface(
            color = if (micEnabled) Color(0xFF20B98C) else Color(0xFFD94D61),
            shape = CircleShape,
            shadowElevation = 10.dp,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 82.dp, end = 18.dp).size(54.dp).clickable {
                micEnabled = !micEnabled
                mediaSession?.setMicrophoneEnabled(micEnabled)
            }
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(if (micEnabled) Icons.Filled.Mic else Icons.Filled.MicOff, "قطع و وصل میکروفون", tint = White, modifier = Modifier.size(25.dp))
            }
        }
    }
}
@Composable
private fun CallControl(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.clickable(onClick = onClick)) {
        Surface(color = if (enabled) Color(0xFF263B4D) else Color(0xFF43505C), shape = CircleShape, modifier = Modifier.size(52.dp)) {
            Box(contentAlignment = Alignment.Center) { Icon(icon, null, tint = White, modifier = Modifier.size(23.dp)) }
        }
        Text(label, color = Color(0xFFB8C6D1), fontSize = 10.sp)
    }
}

@Composable
private fun EmptyState(title: String, subtitle: String) {
    Column(Modifier.fillMaxWidth().padding(top = 72.dp, start = 28.dp, end = 28.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(76.dp).background(Color(0xFFE0EFED), CircleShape), contentAlignment = Alignment.Center) { Icon(Icons.Filled.ChatBubbleOutline, null, tint = Teal, modifier = Modifier.size(34.dp)) }
        Spacer(Modifier.height(16.dp))
        Text(title, color = Ink, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Text(subtitle, color = Muted, fontSize = 12.sp)
    }
}

@Composable
private fun SettingsScreen(username: String, displayName: String, phoneNumber: String, bio: String, dark: Boolean, language: String, onLanguage: (String) -> Unit, onDark: (Boolean) -> Unit, onSaveProfile: (String, String, String) -> Unit, busy: Boolean, serverUrl: String, token: String?, onPrivacyStatus: (String) -> Unit, onSaveServerUrl: (String) -> Unit, onLogout: () -> Unit) {
    val english = language == "en"
    var page by remember { mutableStateOf("home") }
    var editedName by remember(displayName) { mutableStateOf(displayName) }
    var editedPhone by remember(phoneNumber) { mutableStateOf(phoneNumber) }
    var editedBio by remember(bio) { mutableStateOf(bio) }
    var editedServerUrl by remember(serverUrl) { mutableStateOf(serverUrl) }
    val scope = rememberCoroutineScope()
    var privacyLoading by remember { mutableStateOf(false) }
    var privacySaving by remember { mutableStateOf(false) }
    var lastSeenPrivacy by remember { mutableStateOf("everyone") }
    var phonePrivacy by remember { mutableStateOf("nobody") }
    var photoPrivacy by remember { mutableStateOf("everyone") }
    var readReceiptsPrivacy by remember { mutableStateOf(true) }
    var forwardProtectionPrivacy by remember { mutableStateOf(false) }
    LaunchedEffect(token, serverUrl) {
        if (!token.isNullOrBlank()) {
            privacyLoading = true
            try {
                NOVA_API = serverUrl.trimEnd('/')
                val data = JSONObject(novaRequest("/api/privacy", token = token))
                lastSeenPrivacy = data.optString("lastSeen", "everyone")
                phonePrivacy = data.optString("phoneVisibility", "nobody")
                photoPrivacy = data.optString("photoVisibility", "everyone")
                readReceiptsPrivacy = data.optBoolean("readReceipts", true)
                forwardProtectionPrivacy = data.optBoolean("forwardProtection", false)
            } catch (e: Exception) {
                onPrivacyStatus("بارگذاری حریم خصوصی ناموفق بود: ${e.message ?: "خطای سرور"}")
            } finally { privacyLoading = false }
        }
    }
    val title = when(page) {
        "profile" -> if (english) "Edit profile" else "ویرایش پروفایل"
        "privacy" -> if (english) "Privacy and security" else "حریم خصوصی و امنیت"
        "appearance" -> if (english) "Appearance" else "ظاهر برنامه"
        "language" -> if (english) "Language" else "زبان"
        "connection" -> if (english) "Connection" else "اتصال به سرور"
        "data" -> if (english) "Data and storage" else "داده و حافظه"
        else -> if (english) "Settings" else "تنظیمات"
    }
    @Composable fun Entry(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, detail: String, onClick: () -> Unit, tint: Color = Color(0xFF3390EC)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(tint.copy(alpha = 0.12f), RoundedCornerShape(13.dp)), contentAlignment = Alignment.Center) {
                Icon(icon, null, tint = tint, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, color = Ink, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(detail, color = Muted, fontSize = 11.sp, maxLines = 1)
            }
            Icon(Icons.Filled.ChevronLeft, null, tint = Muted)
        }
    }
    @Composable fun SectionCard(content: @Composable ColumnScope.() -> Unit) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = White), elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)) {
            Column(content = content)
        }
    }
    @Composable fun Choice(label: String, value: String, onChange: (String) -> Unit) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, color = Ink, fontWeight = FontWeight.Medium, fontSize = 13.sp)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                listOf("everyone" to (if (english) "Everybody" else "همه"), "contacts" to (if (english) "Contacts" else "مخاطبین"), "nobody" to (if (english) "Nobody" else "هیچ‌کس")).forEach { (key, text) ->
                    FilterChip(selected = value == key, onClick = { onChange(key) }, label = { Text(text, fontSize = 10.sp) }, modifier = Modifier.weight(1f))
                }
            }
        }
    }
    Column(Modifier.fillMaxSize().background(if (dark) Color(0xFF101923) else Color(0xFFF1F3F5)).verticalScroll(rememberScrollState())) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF3390EC)).padding(horizontal = 8.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
            if (page != "home") IconButton(onClick = { page = "home" }) { Icon(Icons.Filled.ArrowBack, null, tint = White) }
            Column(Modifier.weight(1f).padding(start = if (page == "home") 16.dp else 0.dp)) {
                Text(title, color = White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                if (page == "home") Text("حساب، حریم خصوصی و تنظیمات NOVA", color = White.copy(alpha = 0.86f), fontSize = 11.sp)
            }
            if (page == "home") {
                Box(Modifier.padding(end = 8.dp).size(34.dp).background(White.copy(alpha = 0.18f), CircleShape), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Settings, null, tint = White, modifier = Modifier.size(19.dp))
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        if (page == "home") {
            SectionCard {
                Column(Modifier.fillMaxWidth().background(Brush.horizontalGradient(listOf(Color(0xFF176FC1), Color(0xFF3390EC), Color(0xFF55B5F5)))).clickable { page = "profile" }.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(64.dp).background(Color.White.copy(alpha = 0.22f), CircleShape), contentAlignment = Alignment.Center) {
                            Text(displayName.ifBlank { username }.take(1).uppercase(), color = White, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(displayName.ifBlank { username }, color = White, fontWeight = FontWeight.Bold, fontSize = 19.sp)
                            Text("@$username", color = White.copy(alpha = 0.88f), fontSize = 13.sp)
                            Text(if (bio.isBlank()) "پروفایل NOVA" else bio, color = White.copy(alpha = 0.82f), fontSize = 11.sp, maxLines = 1)
                        }
                        Icon(Icons.Filled.ChevronLeft, null, tint = White)
                    }
                    Text("مشاهده و ویرایش پروفایل", color = White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            Spacer(Modifier.height(12.dp))
            SectionCard {
                Entry(Icons.Filled.Person, if (english) "Edit profile" else "ویرایش پروفایل", if (english) "Name, phone and bio" else "نام، شماره تلفن و بیوگرافی", { page = "profile" })
                HorizontalDivider(color = Color(0xFFE9EDF1), modifier = Modifier.padding(start = 68.dp))
                Entry(Icons.Filled.Lock, if (english) "Privacy and security" else "حریم خصوصی و امنیت", if (english) "Last seen, phone and read receipts" else "آخرین بازدید، شماره و تیک خواندن", { page = "privacy" }, Color(0xFF26A269))
                HorizontalDivider(color = Color(0xFFE9EDF1), modifier = Modifier.padding(start = 68.dp))
                Entry(Icons.Filled.Palette, if (english) "Appearance" else "ظاهر برنامه", if (english) "Theme and display" else "پوسته و نمایش", { page = "appearance" }, Color(0xFF9B70D6))
                HorizontalDivider(color = Color(0xFFE9EDF1), modifier = Modifier.padding(start = 68.dp))
                Entry(Icons.Filled.Language, if (english) "Language" else "زبان", if (english) "فارسی / English" else "فارسی / انگلیسی", { page = "language" }, Color(0xFFDA9842))
                HorizontalDivider(color = Color(0xFFE9EDF1), modifier = Modifier.padding(start = 68.dp))
                Entry(Icons.Filled.Storage, if (english) "Data and storage" else "داده و حافظه", if (english) "Storage preferences" else "تنظیمات دریافت و ذخیره رسانه", { page = "data" }, Color(0xFF2D9CA6))
                HorizontalDivider(color = Color(0xFFE9EDF1), modifier = Modifier.padding(start = 68.dp))
                Entry(Icons.Filled.Wifi, if (english) "Connection" else "اتصال به سرور", serverUrl, { page = "connection" }, Color(0xFF5C91D6))
            }
            Spacer(Modifier.height(12.dp))
            SectionCard {
                Row(Modifier.fillMaxWidth().clickable(onClick = onLogout).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Logout, null, tint = Color(0xFFD34F5C))
                    Spacer(Modifier.width(12.dp))
                    Text(if (english) "Log out" else "خروج از حساب", color = Color(0xFFD34F5C), fontWeight = FontWeight.Medium)
                }
            }
            Text("NOVA Messenger", color = Muted, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(18.dp))
        } else if (page == "profile") {
            SectionCard {
                Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                    Column(Modifier.fillMaxWidth().padding(bottom = 5.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Box(Modifier.size(78.dp).background(Brush.linearGradient(listOf(Color(0xFF176FC1), Color(0xFF55B5F5))), CircleShape), contentAlignment = Alignment.Center) {
                            Text(displayName.ifBlank { username }.take(1).uppercase(), color = White, fontSize = 30.sp, fontWeight = FontWeight.Bold)
                        }
                        Text("@$username", color = Muted, fontSize = 12.sp)
                        Text("اطلاعات نمایشی حساب NOVA", color = Muted, fontSize = 11.sp)
                    }
                    OutlinedTextField(editedName, { editedName = it.take(32) }, Modifier.fillMaxWidth(), label = { Text("نام نمایشی") }, leadingIcon = { Icon(Icons.Filled.Badge, null) }, singleLine = true)
                    OutlinedTextField(editedBio, { editedBio = it.take(160) }, Modifier.fillMaxWidth(), label = { Text("بیوگرافی") }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, minLines = 2, maxLines = 3)
                    OutlinedTextField(editedPhone, { editedPhone = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("شماره تلفن (اختیاری)") }, leadingIcon = { Icon(Icons.Filled.Phone, null) }, singleLine = true)
                    Text("نام کاربری: @$username  ·  برای تغییر نام کاربری باید قابلیت جداگانه‌ای در سرور پیاده‌سازی شود.", color = Muted, fontSize = 10.sp)
                    Button(onClick = { onSaveProfile(editedName.trim(), editedPhone.trim(), editedBio.trim()) }, enabled = !busy && editedName.isNotBlank(), modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp)) {
                        Icon(Icons.Filled.Check, null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(7.dp))
                        Text(if (busy) "در حال ذخیره…" else "ذخیره تغییرات")
                    }
                }
            }
        } else if (page == "privacy") {
            SectionCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (privacyLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Choice("آخرین بازدید و وضعیت آنلاین", lastSeenPrivacy) { lastSeenPrivacy = it }
                    Choice("نمایش شماره تلفن", phonePrivacy) { phonePrivacy = it }
                    Choice("نمایش عکس پروفایل", photoPrivacy) { photoPrivacy = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("تیک خوانده‌شدن پیام", Modifier.weight(1f), color = Ink)
                        Switch(readReceiptsPrivacy, { readReceiptsPrivacy = it })
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("محافظت از پیام‌های فورواردشده", Modifier.weight(1f), color = Ink)
                        Switch(forwardProtectionPrivacy, { forwardProtectionPrivacy = it })
                    }
                    Button(onClick = {
                        if (token.isNullOrBlank()) onPrivacyStatus("ابتدا وارد حساب شو.")
                        else {
                            privacySaving = true
                            scope.launch {
                                try {
                                    NOVA_API = serverUrl.trimEnd('/')
                                    novaRequest("/api/privacy", "POST", JSONObject().put("lastSeen", lastSeenPrivacy).put("phoneVisibility", phonePrivacy).put("photoVisibility", photoPrivacy).put("readReceipts", readReceiptsPrivacy).put("forwardProtection", forwardProtectionPrivacy), token)
                                    onPrivacyStatus("تنظیمات حریم خصوصی ذخیره شد.")
                                } catch (e: Exception) { onPrivacyStatus(e.message ?: "ذخیره تنظیمات ناموفق بود") }
                                finally { privacySaving = false }
                            }
                        }
                    }, enabled = !privacySaving && !privacyLoading, modifier = Modifier.fillMaxWidth()) { Text(if (privacySaving) "در حال ذخیره…" else "ذخیره تنظیمات") }
                    Text("نمایش شماره، آخرین بازدید و تیک خوانده‌شدن توسط سرور اعمال می‌شوند. بعضی گزینه‌ها هنوز کامل فعال نیستند.", color = Muted, fontSize = 11.sp)
                }
            }
        } else if (page == "appearance") {
            SectionCard {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) { Text("حالت تاریک", color = Ink); Text("تغییر پوسته برنامه", color = Muted, fontSize = 11.sp) }
                    Switch(dark, onDark)
                }
            }
        } else if (page == "language") {
            SectionCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = !english, onClick = { onLanguage("fa") }); Text("فارسی", color = Ink) }
                    Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = english, onClick = { onLanguage("en") }); Text("English", color = Ink) }
                }
            }
        } else if (page == "connection") {
            SectionCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(editedServerUrl, { editedServerUrl = it }, Modifier.fillMaxWidth(), label = { Text("نشانی سرور NOVA") }, placeholder = { Text("http://127.0.0.1:8787") }, singleLine = true)
                    Button(onClick = { onSaveServerUrl(editedServerUrl) }, modifier = Modifier.fillMaxWidth()) { Text("ذخیره و اتصال مجدد") }
                }
            }
        } else if (page == "data") {
            SectionCard {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("تنظیمات دریافت خودکار رسانه در این نسخه هنوز به موتور دانلود متصل نشده‌اند.", color = Muted, fontSize = 12.sp)
                    Text("برای جلوگیری از مصرف ناخواسته اینترنت، دریافت خودکار رسانه فعلاً خاموش است.", color = Ink, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(28.dp))
    }
}
