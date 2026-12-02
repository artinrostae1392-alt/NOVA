package com.nova.messenger

import android.os.Bundle
import android.graphics.BitmapFactory
import android.Manifest
import android.content.pm.PackageManager
import android.media.MediaRecorder
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import android.os.Build
import android.util.Base64
import java.io.File
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.delay
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow

private val Violet = Color(0xFF2AABEE)
private val Cyan = Color(0xFF66D9EF)
private var API = "http://127.0.0.1:8787"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { NovaApp() } }
}

private data class NovaGroup(val id:Long,val name:String,val owner:String,val members:Int)
private data class NovaChannel(val id:Long,val name:String,val description:String,val owner:String,val members:Int,val joined:Boolean)
private data class ChatMessage(val from: String, val text: String, val owner: Boolean = false, val tags: List<String> = emptyList(), val tagColors: Map<String,String> = emptyMap(), val ownerColor: String = "#5546A8", val mediaId: Long? = null, val sticker: String? = null)

private fun parseMessages(array: JSONArray): List<ChatMessage> = (0 until array.length()).map { i ->
    val o=array.getJSONObject(i)
    val tagArray=o.optJSONArray("tags") ?: JSONArray()
    val colorObject=o.optJSONObject("tagColors") ?: JSONObject()
    val colors=buildMap { for (j in 0 until colorObject.length()) { val key=colorObject.names()?.optString(j) ?: continue; put(key,colorObject.optString(key,"#4CC9D8")) } }
    val body=o.getString("text")
    val media=Regex("""\[\[media:(\d+)\]\]""").find(body)?.groupValues?.get(1)?.toLongOrNull()
    val sticker=Regex("""\[\[sticker:(.+?)\]\]""").find(body)?.groupValues?.get(1)
    ChatMessage(o.getString("from"),body,o.optBoolean("owner"),(0 until tagArray.length()).map { j -> tagArray.getString(j) },colors,o.optString("ownerColor","#5546A8"),media,sticker)
}

private class VoiceRecorder(private val context: android.content.Context) {
    private var recorder: MediaRecorder? = null
    private var output: File? = null
    fun start() {
        val file=File(context.cacheDir,"nova-voice-"+System.currentTimeMillis()+".m4a")
        val mediaRecorder=if(Build.VERSION.SDK_INT>=31) MediaRecorder(context) else MediaRecorder()
        mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        mediaRecorder.setOutputFile(file.absolutePath)
        mediaRecorder.prepare()
        mediaRecorder.start()
        recorder=mediaRecorder
        output=file
    }
    fun stop(): File {
        val file=output ?: throw IllegalStateException("No voice recording found")
        recorder?.stop()
        recorder?.release()
        recorder=null
        output=null
        return file
    }
    fun cancel() { try { recorder?.stop() } catch(_:Exception) { }; recorder?.release(); recorder=null; output?.delete(); output=null }
}

private suspend fun uploadMedia(context: android.content.Context, uri: Uri, targetType: String, targetId: String, recipient: String, token: String): String = withContext(Dispatchers.IO) {
    val mime=context.contentResolver.getType(uri) ?: "application/octet-stream"
    if(!(mime.startsWith("image/")||mime.startsWith("video/")||mime.startsWith("audio/"))) throw IllegalArgumentException("Only image, video and audio files are supported")
    val name=context.contentResolver.query(uri,arrayOf(OpenableColumns.DISPLAY_NAME),null,null,null)?.use { cur -> if(cur.moveToFirst())cur.getString(0) else "attachment" } ?: "attachment"
    val bytes=context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalStateException("Could not read selected file")
    if(bytes.isEmpty()||bytes.size>10*1024*1024) throw IllegalArgumentException("File must be smaller than 10 MB")
    val payload=JSONObject().put("targetType",targetType).put("targetId",targetId).put("recipient",recipient).put("name",name).put("mime",mime).put("data",Base64.encodeToString(bytes,Base64.NO_WRAP))
    api("/api/media","POST",payload,token)
}

@Composable
private fun MediaAttachmentButton(context: android.content.Context, id: Long, token: String, onError: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var preview by remember(id) { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var loading by remember(id) { mutableStateOf(false) }
    TextButton(enabled = !loading, onClick = {
        scope.launch {
            loading = true
            try {
                val result = withContext(Dispatchers.IO) {
                    val connection = (URL(API + "/api/media/$id").openConnection() as HttpURLConnection)
                    try {
                        connection.setRequestProperty("Authorization", "Bearer $token")
                        connection.connectTimeout = 10000
                        connection.readTimeout = 30000
                        if (connection.responseCode !in 200..299) throw IllegalStateException("Could not download attachment")
                        val mime = connection.contentType?.substringBefore(";") ?: "application/octet-stream"
                        val file = File(context.cacheDir, "nova-media-$id")
                        connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
                        file to mime
                    } finally { connection.disconnect() }
                }
                if (result.second.startsWith("image/")) {
                    val image = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(result.first.absolutePath)?.asImageBitmap() }
                    if (image == null) throw IllegalStateException("Image could not be displayed")
                    preview = image
                } else {
                    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", result.first)
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, result.second).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                }
            } catch (e: Exception) { onError(e.message ?: "Media could not be opened") }
            finally { loading = false }
        }
    }) {
        Text(if (loading) "Loading media…" else "📎 View / open attachment #$id")
    }
    if (preview != null) {
        Dialog(onDismissRequest = { preview = null }) {
            Surface(shape = RoundedCornerShape(18.dp), color = Color(0xFF17212B)) {
                Column(Modifier.padding(12.dp), horizontalAlignment = Alignment.End) {
                    Image(bitmap = preview!!, contentDescription = "Image attachment", modifier = Modifier.fillMaxWidth().heightIn(max = 520.dp), contentScale = ContentScale.Fit)
                    TextButton(onClick = { preview = null }) { Text("Close") }
                }
            }
        }
    }
}

private suspend fun downloadAndOpenMedia(context: android.content.Context, id: Long, token: String) = withContext(Dispatchers.IO) {
    val connection=URL(API+"/api/media/$id").openConnection() as HttpURLConnection
    try {
        connection.setRequestProperty("Authorization","Bearer $token")
        connection.connectTimeout=10000; connection.readTimeout=30000
        if(connection.responseCode !in 200..299) throw IllegalStateException("Could not download attachment")
        val mime=connection.contentType ?: "application/octet-stream"
        val file=File(context.cacheDir,"nova-media-$id")
        connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
        val uri=FileProvider.getUriForFile(context,context.packageName+".files",file)
        withContext(Dispatchers.Main) {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    } finally { connection.disconnect() }
}

private suspend fun installLatestUpdate(context: android.content.Context) = withContext(Dispatchers.IO) {
    if(Build.VERSION.SDK_INT>=26 && !context.packageManager.canRequestPackageInstalls()) {
        withContext(Dispatchers.Main) { context.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,Uri.parse("package:"+context.packageName))) }
        return@withContext
    }
    val connection=URL(API+"/api/app-update/download").openConnection() as HttpURLConnection
    try {
        connection.connectTimeout=10000; connection.readTimeout=120000
        if(connection.responseCode !in 200..299) throw IllegalStateException("Update download failed")
        val file=File(context.cacheDir,"nova-update.apk")
        connection.inputStream.use { input -> file.outputStream().use { output -> input.copyTo(output) } }
        val uri=FileProvider.getUriForFile(context,context.packageName+".files",file)
        withContext(Dispatchers.Main) {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    } finally { connection.disconnect() }
}

private fun liveEvents(token: String) = callbackFlow<Unit> {
    val socketUrl = API.replaceFirst("https://", "wss://").replaceFirst("http://", "ws://") + "/api/events"
    val client = OkHttpClient.Builder()
        .pingInterval(25, java.util.concurrent.TimeUnit.SECONDS)
        .build()
    val request = Request.Builder().url(socketUrl).header("Authorization", "Bearer $token").build()
    val socket = client.newWebSocket(request, object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) { trySend(Unit) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            close(IllegalStateException("Live connection closed: $code"))
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { close(t) }
    })
    awaitClose {
        socket.close(1000, "Leaving chat")
        client.dispatcher.executorService.shutdown()
    }
}

private suspend fun api(path: String, method: String = "GET", data: JSONObject? = null, token: String? = null): String = withContext(Dispatchers.IO) {
    val connection = URL(API + path).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.connectTimeout = 10000
        connection.readTimeout = 120000
        connection.setRequestProperty("Content-Type", "application/json")
        if (token != null) connection.setRequestProperty("Authorization", "Bearer $token")
        if (data != null) { connection.doOutput = true; connection.outputStream.use { it.write(data.toString().toByteArray()) } }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val response = stream?.bufferedReader()?.use { it.readText() } ?: "{}"
        if (code !in 200..299) throw IllegalStateException(JSONObject(response).optString("error", "Request failed ($code)"))
        response
    } finally { connection.disconnect() }
}

@Composable
private fun NovaApp() {
    var dark by remember { mutableStateOf(true) }
    var token by remember { mutableStateOf<String?>(null) }
    var liveRefresh by remember { mutableIntStateOf(0) }
    var unreadNotifications by remember { mutableIntStateOf(0) }
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var groupName by remember { mutableStateOf("") }
    var groupItems by remember { mutableStateOf(listOf<NovaGroup>()) }
    var activeGroupId by remember { mutableStateOf<Long?>(null) }
    var activeGroupName by remember { mutableStateOf("") }
    var activeGroupOwner by remember { mutableStateOf("") }
    var groupMessages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var groupText by remember { mutableStateOf("") }
    var memberToAdd by remember { mutableStateOf("") }
    var channelName by remember { mutableStateOf("") }
    var channelDescription by remember { mutableStateOf("") }
    var channelItems by remember { mutableStateOf(listOf<NovaChannel>()) }
    var activeChannelId by remember { mutableStateOf<Long?>(null) }
    var activeChannelName by remember { mutableStateOf("") }
    var activeChannelOwner by remember { mutableStateOf("") }
    var activeChannelJoined by remember { mutableStateOf(false) }
    var channelPosts by remember { mutableStateOf(listOf<ChatMessage>()) }
    var channelText by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("Start NOVA Server on this phone first.") }
    var serverUrl by remember { mutableStateOf("http://127.0.0.1:8787") }
    var updateInfo by remember { mutableStateOf("Check whether a newer NOVA version is available.") }
    var pendingMediaTarget by remember { mutableStateOf("") }
    var channelDiscussion by remember { mutableStateOf(false) }
    var discussionMessages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var discussionText by remember { mutableStateOf("") }
    var voiceRecording by remember { mutableStateOf(false) }
    var voiceTarget by remember { mutableStateOf("") }
    var voiceRecorder by remember { mutableStateOf<VoiceRecorder?>(null) }
    var registerMode by remember { mutableStateOf(true) }
    var selected by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        serverUrl=context.getSharedPreferences("nova_settings",0).getString("server_url","http://127.0.0.1:8787") ?: "http://127.0.0.1:8787"
        API=serverUrl.trimEnd('/')
    }
    val audioPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if(granted) try { voiceRecorder=VoiceRecorder(context).also { it.start() }; voiceRecording=true; notice="Recording voice message…" }
        catch(e:Exception) { notice=e.message ?: "Could not start recording" }
        else notice="Microphone permission is required for voice messages"
    }
    val mediaPicker=rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if(uri!=null && token!=null) scope.launch {
            busy=true
            try {
                val parts=pendingMediaTarget.split(":")
                val kind=parts.firstOrNull() ?: "direct"
                val id=parts.getOrNull(1) ?: ""
                val recipient=if(kind=="direct") id else ""
                uploadMedia(context,uri,kind,id,recipient,token!!)
                when(kind) {
                    "direct" -> messages=parseMessages(JSONArray(api("/api/messages?with=$recipient",token=token))).reversed()
                    "group" -> groupMessages=parseMessages(JSONArray(api("/api/groups/$id/messages",token=token))).reversed()
                    "channel" -> channelPosts=parseMessages(JSONArray(api("/api/channels/$id/posts",token=token))).reversed()
                    "discussion" -> discussionMessages=parseMessages(JSONArray(api("/api/channels/$id/discussion/messages",token=token))).reversed()
                }
                notice="Attachment sent"
            } catch(e:Exception) { notice=e.message ?: "Attachment failed" }
            busy=false
        }
    }
    val voiceControl: (String) -> Unit = { destination ->
        if(!voiceRecording) {
            voiceTarget=destination
            if(context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)==PackageManager.PERMISSION_GRANTED) {
                try { voiceRecorder=VoiceRecorder(context).also { it.start() }; voiceRecording=true; notice="Recording voice message…" }
                catch(e:Exception) { notice=e.message ?: "Could not start recording" }
            } else audioPermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            val file=try { voiceRecorder?.stop() } catch(e:Exception) { notice=e.message ?: "Recording failed"; null }
            voiceRecorder=null
            voiceRecording=false
            if(file!=null) scope.launch {
                busy=true
                try {
                    val parts=voiceTarget.split(":")
                    val kind=parts.firstOrNull() ?: "direct"
                    val id=parts.getOrNull(1) ?: ""
                    val recipient=if(kind=="direct") id else ""
                    val uri=FileProvider.getUriForFile(context,context.packageName+".files",file)
                    uploadMedia(context,uri,kind,id,recipient,token!!)
                    when(kind) {
                        "direct" -> messages=parseMessages(JSONArray(api("/api/messages?with=$recipient",token=token))).reversed()
                        "group" -> groupMessages=parseMessages(JSONArray(api("/api/groups/$id/messages",token=token))).reversed()
                        "channel" -> channelPosts=parseMessages(JSONArray(api("/api/channels/$id/posts",token=token))).reversed()
                        "discussion" -> discussionMessages=parseMessages(JSONArray(api("/api/channels/$id/discussion/messages",token=token))).reversed()
                    }
                    notice="Voice message sent"
                } catch(e:Exception) { notice=e.message ?: "Voice message failed" }
                busy=false
            }
        }
    }

    val bg = if (dark) Color(0xFF0E1621) else Color(0xFFF2F6FA)
    val panel = if (dark) Color(0xFF17212B) else Color.White
    val primaryText = if (dark) Color(0xFFEAF2F8) else Color(0xFF17212B)
    val secondary = if (dark) Color(0xFF8FA3B8) else Color(0xFF718096)

    LaunchedEffect(token) {
        val activeToken = token
        if (activeToken != null) {
            try { unreadNotifications = JSONArray(api("/api/notifications",token=activeToken)).length() } catch (_: Exception) { }
            while (true) {
                try {
                    liveEvents(activeToken).collect {
                        liveRefresh++
                        try { unreadNotifications = JSONArray(api("/api/notifications",token=activeToken)).length() } catch (_: Exception) { }
                        notice = "Live connection active"
                    }
                } catch (_: Exception) { }
                delay(2000)
            }
        }
    }

    LaunchedEffect(liveRefresh,selected,target,activeGroupId,activeChannelId,channelDiscussion) {
        if (liveRefresh > 0 && token != null) {
            try {
                when(selected) {
                    0 -> if(target.isNotBlank()) messages=parseMessages(JSONArray(api("/api/messages?with=${target.trim().lowercase()}",token=token))).reversed()
                    2 -> if(activeGroupId!=null) groupMessages=parseMessages(JSONArray(api("/api/groups/${activeGroupId}/messages",token=token))).reversed()
                    3 -> if(activeChannelId!=null && activeChannelJoined) {
                        if(channelDiscussion) discussionMessages=parseMessages(JSONArray(api("/api/channels/${activeChannelId}/discussion/messages",token=token))).reversed()
                        else channelPosts=parseMessages(JSONArray(api("/api/channels/${activeChannelId}/posts",token=token))).reversed()
                    }
                }
            } catch (_: Exception) { }
        }
    }

    LaunchedEffect(token,selected,target,activeGroupId,activeChannelId,channelDiscussion) {
        var retryDelay = 5000L
        while(token!=null) {
            delay(retryDelay)
            try {
                when(selected) {
                    0 -> if(target.isNotBlank()) messages=parseMessages(JSONArray(api("/api/messages?with=${target.trim().lowercase()}",token=token))).reversed()
                    2 -> if(activeGroupId!=null) groupMessages=parseMessages(JSONArray(api("/api/groups/${activeGroupId}/messages",token=token))).reversed()
                    3 -> if(activeChannelId!=null && activeChannelJoined) {
                        if(channelDiscussion) discussionMessages=parseMessages(JSONArray(api("/api/channels/${activeChannelId}/discussion/messages",token=token))).reversed()
                        else channelPosts=parseMessages(JSONArray(api("/api/channels/${activeChannelId}/posts",token=token))).reversed()
                    }
                }
                retryDelay = 5000L
            } catch(_:Exception) {
                retryDelay = (retryDelay * 2).coerceAtMost(15000L)
            }
        }
    }

    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Violet, background = bg, surface = panel) else lightColorScheme(primary = Violet, background = bg, surface = panel)) {
        Scaffold(containerColor = bg, bottomBar = {
            if (token != null) NavigationBar(containerColor = panel) {
                NavigationBarItem(selected == 0, { selected = 0 }, icon = { Icon(Icons.Outlined.ChatBubbleOutline, null) }, label = { Text("Chats") })
                NavigationBarItem(selected == 1, { selected = 1 }, icon = { Icon(Icons.Outlined.Group, null) }, label = { Text("New chat") })
                NavigationBarItem(selected == 2, { selected = 2; activeGroupId=null }, icon = { Text("G",fontWeight=FontWeight.Bold) }, label = { Text("Groups") })
                NavigationBarItem(selected == 3, { selected = 3; activeChannelId=null }, icon = { Text("C",fontWeight=FontWeight.Bold) }, label = { Text("Channels") })
                NavigationBarItem(selected == 4, { selected = 4 }, icon = { Icon(Icons.Outlined.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().background(bg).padding(padding).padding(horizontal = 16.dp)) {
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(Brush.linearGradient(listOf(Violet, Cyan)), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) { Text("N", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("NOVA", color = primaryText, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text("Connect beyond distance", color = secondary, fontSize = 12.sp)
                    }
                    TextButton(onClick = { dark = !dark }) { Text(if (dark) "Light" else "Dark") }
                }
                Spacer(Modifier.height(16.dp))
                if (token == null) {
                    Text(if (registerMode) "Create account" else "Welcome back", color = primaryText, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                    Text("Connect to your NOVA server", color = secondary, fontSize = 13.sp)
                    OutlinedTextField(serverUrl,{serverUrl=it},label={Text("Server address")},singleLine=true,modifier=Modifier.fillMaxWidth())
                    Spacer(Modifier.height(18.dp))
                    OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(password, { password = it }, label = { Text("Password · 8+ characters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(16.dp))
                    Button(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            try {
                                API=serverUrl.trim().trimEnd('/')
                                context.getSharedPreferences("nova_settings",0).edit().putString("server_url",API).apply()
                                val response = api(if (registerMode) "/api/register" else "/api/login", "POST", JSONObject().put("username", username).put("password", password))
                                val result = JSONObject(response)
                                token = result.getString("token")
                                username = result.getString("username")
                                notice = "Signed in as @$username"
                            } catch (e: Exception) { notice = e.message ?: "Connection error" }
                            busy = false
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Please wait…" else if (registerMode) "Create account" else "Sign in") }
                    TextButton(onClick = { registerMode = !registerMode }) { Text(if (registerMode) "Already registered? Sign in" else "Create an account") }
                } else when (selected) {
                    0 -> {
                        Text("Messages", color = primaryText, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("Signed in as @$username", color = secondary, fontSize = 13.sp)
                        Spacer(Modifier.height(12.dp))
                        OutlinedTextField(target, { target = it }, label = { Text("Chat with username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(enabled = !busy && target.isNotBlank(), onClick = {
                            scope.launch {
                                busy = true
                                try {
                                    val array = JSONArray(api("/api/messages?with=${target.trim().lowercase()}", token = token))
                                    messages = parseMessages(array).reversed()
                                    notice = "Conversation loaded"
                                } catch (e: Exception) { notice = e.message ?: "Could not load messages" }
                                busy = false
                            }
                        }) { Text("Load conversation") }
                        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(messages) { item ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = if (item.from == username) Arrangement.End else Arrangement.Start) {
                                    Column(Modifier.widthIn(max = 300.dp).background(if (item.from == username) Brush.linearGradient(listOf(Color(0xFF245B83), Color(0xFF287CA5))) else Brush.linearGradient(listOf(panel, panel)), RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomStart = if (item.from == username) 18.dp else 5.dp, bottomEnd = if (item.from == username) 5.dp else 18.dp)).padding(13.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(if (item.from == username) "You" else "@${item.from}", color = Violet, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            if (item.owner) { Spacer(Modifier.width(5.dp)); Surface(color = runCatching { Color(android.graphics.Color.parseColor(item.ownerColor)) }.getOrDefault(Color(0xFF5546A8)), shape = RoundedCornerShape(6.dp)) { Text("OWNER", Modifier.padding(horizontal=5.dp, vertical=2.dp), color=Color.White, fontSize=8.sp, fontWeight=FontWeight.Bold) } }
                                        }
                                        if (item.tags.isNotEmpty()) Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { item.tags.forEach { tag -> Surface(color=runCatching { Color(android.graphics.Color.parseColor(item.tagColors[tag] ?: "#4CC9D8")) }.getOrDefault(Cyan).copy(alpha=0.18f),shape=RoundedCornerShape(6.dp)) { Text(tag,Modifier.padding(horizontal=6.dp,vertical=3.dp),color=runCatching { Color(android.graphics.Color.parseColor(item.tagColors[tag] ?: "#4CC9D8")) }.getOrDefault(Cyan),fontSize=10.sp,fontWeight=FontWeight.SemiBold) } } }
                                        if(item.mediaId!=null) MediaAttachmentButton(context,item.mediaId,token!!){notice=it}
                                        else if(item.sticker!=null) Surface(color=Color(0xFF252D4B),shape=RoundedCornerShape(22.dp),shadowElevation=12.dp){Text(item.sticker,Modifier.padding(14.dp),fontSize=54.sp)}
                                        else Text(item.text, color = primaryText)
                                    }
                                }
                            }
                        }
                        Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){ listOf("🔥","💎","🚀","🎉","❤️").forEach { sticker -> TextButton(enabled=target.isNotBlank()&&!busy,onClick={scope.launch{try{api("/api/messages","POST",JSONObject().put("to",target).put("text","[[sticker:$sticker]]"),token);messages=parseMessages(JSONArray(api("/api/messages?with=${target.trim().lowercase()}",token=token))).reversed()}catch(e:Exception){notice=e.message?:"Sticker failed"}}}){Text(sticker,fontSize=20.sp)} } }
                        TextButton(enabled=target.isNotBlank(),onClick={
                            scope.launch {
                                try {
                                    api("/api/reports","POST",JSONObject().put("username",target).put("reason","User report").put("details","Reported from NOVA chat"),token)
                                    notice="Report submitted to server owner"
                                } catch(e:Exception) { notice=e.message ?: "Report failed" }
                            }
                        }) { Text("Report user", color=secondary) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TextButton(onClick={pendingMediaTarget="direct:${target.trim().lowercase()}";mediaPicker.launch("*/*")},enabled=target.isNotBlank()&&!busy){Text("Attach")}
                            TextButton(onClick={voiceControl("direct:"+target.trim().lowercase())},enabled=target.isNotBlank()&&!busy){Text(if(voiceRecording&&voiceTarget.startsWith("direct:"))"Stop voice" else "Voice")}
                            OutlinedTextField(message, { message = it }, label = { Text("Message") }, modifier = Modifier.weight(1f))
                            Spacer(Modifier.width(8.dp))
                            Button(enabled = !busy && target.isNotBlank() && message.isNotBlank(), onClick = {
                                scope.launch {
                                    busy = true
                                    try {
                                        api("/api/messages", "POST", JSONObject().put("to", target).put("text", message), token)
                                        message = ""
                                        val array = JSONArray(api("/api/messages?with=${target.trim().lowercase()}", token = token))
                                        messages = parseMessages(array).reversed()
                                        notice = "Message sent"
                                    } catch (e: Exception) { notice = e.message ?: "Send failed" }
                                    busy = false
                                }
                            }) { Text("Send") }
                        }
                    }
                    1 -> {
                        Text("Start a chat", color = primaryText, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("Enter a registered username on this same test server.", color = secondary)
                        Spacer(Modifier.height(16.dp))
                        OutlinedTextField(target, { target = it }, label = { Text("Username") }, modifier = Modifier.fillMaxWidth())
                        Button(onClick = { selected = 0 }, modifier = Modifier.fillMaxWidth()) { Text("Open chat") }
                    }
                    2 -> {
                        Row(verticalAlignment=Alignment.CenterVertically) {
                            Text(if(activeGroupId==null) "Groups" else activeGroupName,color=primaryText,fontSize=27.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            if(activeGroupId!=null) TextButton(onClick={activeGroupId=null;groupMessages=emptyList()}){Text("Back")}
                            else TextButton(onClick={scope.launch {
                                try { val a=JSONArray(api("/api/groups",token=token)); groupItems=(0 until a.length()).map{i->val o=a.getJSONObject(i);NovaGroup(o.getLong("id"),o.getString("name"),o.getString("owner"),o.getInt("members"))} }
                                catch(e:Exception){notice=e.message?:"Could not load groups"}
                            }}){Text("Refresh")}
                        }
                        if(activeGroupId==null) {
                            Text("Create a group and invite registered users.",color=secondary,fontSize=13.sp)
                            Spacer(Modifier.height(10.dp))
                            OutlinedTextField(groupName,{groupName=it},label={Text("Group name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                            Button(enabled=groupName.trim().length>=2&&!busy,onClick={scope.launch{busy=true;try{api("/api/groups","POST",JSONObject().put("name",groupName),token);groupName="";val a=JSONArray(api("/api/groups",token=token));groupItems=(0 until a.length()).map{i->val o=a.getJSONObject(i);NovaGroup(o.getLong("id"),o.getString("name"),o.getString("owner"),o.getInt("members"))};notice="Group created"}catch(e:Exception){notice=e.message?:"Could not create group"};busy=false}},modifier=Modifier.fillMaxWidth()){Text("Create group")}
                            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                items(groupItems){g->Surface(Modifier.fillMaxWidth().clickable{activeGroupId=g.id;activeGroupName=g.name;activeGroupOwner=g.owner;scope.launch{try{val a=JSONArray(api("/api/groups/${g.id}/messages",token=token));groupMessages=parseMessages(a).reversed()}catch(e:Exception){notice=e.message?:"Could not open group"}}},color=panel,shape=RoundedCornerShape(16.dp)){Column(Modifier.padding(14.dp)){Text(g.name,color=primaryText,fontWeight=FontWeight.Bold);Text("${g.members} members · owner @${g.owner}",color=secondary,fontSize=12.sp)}}}
                            }
                        } else {
                            if(activeGroupOwner==username) {
                                OutlinedTextField(memberToAdd,{memberToAdd=it},label={Text("Add member username")},singleLine=true,modifier=Modifier.fillMaxWidth())
                                OutlinedButton(enabled=memberToAdd.isNotBlank()&&!busy,onClick={scope.launch{busy=true;try{api("/api/groups/${activeGroupId}/members","POST",JSONObject().put("username",memberToAdd),token);notice="Member added";memberToAdd=""}catch(e:Exception){notice=e.message?:"Could not add member"};busy=false}},modifier=Modifier.fillMaxWidth()){Text("Add member")}
                            } else {
                                Text("Group owner: @${activeGroupOwner}",color=secondary,fontSize=12.sp)
                            }
                            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                items(groupMessages){item->Row(Modifier.fillMaxWidth(),horizontalArrangement=if(item.from==username)Arrangement.End else Arrangement.Start){Column(Modifier.widthIn(max=300.dp).background(if(item.from==username) Brush.linearGradient(listOf(Color(0xFF245B83),Color(0xFF287CA5))) else Brush.linearGradient(listOf(panel,panel)),RoundedCornerShape(topStart=18.dp,topEnd=18.dp,bottomStart=if(item.from==username)18.dp else 5.dp,bottomEnd=if(item.from==username)5.dp else 18.dp)).padding(13.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text("@${item.from}",color=Violet,fontSize=11.sp,fontWeight=FontWeight.Bold);if(item.owner){Spacer(Modifier.width(4.dp));Surface(color=Color(0xFF5546A8),shape=RoundedCornerShape(5.dp)){Text("SERVER OWNER",Modifier.padding(horizontal=5.dp,vertical=2.dp),color=Color.White,fontSize=8.sp,fontWeight=FontWeight.Bold)}}};if(item.tags.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){item.tags.forEach{tag->val badgeColor=runCatching{Color(android.graphics.Color.parseColor(item.tagColors[tag]?:"#4CC9D8"))}.getOrDefault(Cyan);Surface(color=badgeColor.copy(alpha=0.18f),shape=RoundedCornerShape(6.dp)){Text(tag,Modifier.padding(horizontal=6.dp,vertical=3.dp),color=badgeColor,fontSize=9.sp,fontWeight=FontWeight.SemiBold)}}};if(item.mediaId!=null) MediaAttachmentButton(context,item.mediaId,token!!){notice=it}else if(item.sticker!=null) Surface(color=Color(0xFF252D4B),shape=RoundedCornerShape(22.dp),shadowElevation=12.dp){Text(item.sticker,Modifier.padding(14.dp),fontSize=54.sp)}else Text(item.text,color=primaryText)}}}
                            }
                            Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){listOf("🔥","💎","🚀","🎉","❤️").forEach{sticker->TextButton(enabled=!busy,onClick={scope.launch{try{api("/api/groups/${activeGroupId}/messages","POST",JSONObject().put("text","[[sticker:$sticker]]"),token);groupMessages=parseMessages(JSONArray(api("/api/groups/${activeGroupId}/messages",token=token))).reversed()}catch(e:Exception){notice=e.message?:"Sticker failed"}}}){Text(sticker,fontSize=20.sp)}}}
                            Row(verticalAlignment=Alignment.CenterVertically){
                                TextButton(onClick={pendingMediaTarget="group:${activeGroupId}";mediaPicker.launch("*/*")},enabled=!busy){Text("Attach")}
                                TextButton(onClick={voiceControl("group:"+activeGroupId)},enabled=!busy){Text(if(voiceRecording&&voiceTarget.startsWith("group:"))"Stop voice" else "Voice")}
                                OutlinedTextField(groupText,{groupText=it},label={Text("Group message")},modifier=Modifier.weight(1f))
                                Spacer(Modifier.width(6.dp))
                                Button(enabled=groupText.isNotBlank()&&!busy,onClick={scope.launch{busy=true;try{api("/api/groups/${activeGroupId}/messages","POST",JSONObject().put("text",groupText),token);groupText="";val a=JSONArray(api("/api/groups/${activeGroupId}/messages",token=token));groupMessages=parseMessages(a).reversed()}catch(e:Exception){notice=e.message?:"Send failed"};busy=false}}){Text("Send")}
                            }
                        }
                    }
                    3 -> {
                        Row(verticalAlignment=Alignment.CenterVertically){
                            Text(if(activeChannelId==null)"Channels" else activeChannelName,color=primaryText,fontSize=27.sp,fontWeight=FontWeight.Bold,modifier=Modifier.weight(1f))
                            if(activeChannelId!=null && activeChannelJoined) TextButton(onClick={channelDiscussion=!channelDiscussion;scope.launch{try{discussionMessages=parseMessages(JSONArray(api("/api/channels/${activeChannelId}/discussion/messages",token=token))).reversed()}catch(e:Exception){notice=e.message?:"Join the channel first"}}}){Text(if(channelDiscussion)"Posts" else "Discussion")}
                            if(activeChannelId!=null) TextButton(onClick={activeChannelId=null;channelPosts=emptyList()}){Text("Back")}
                            else TextButton(onClick={scope.launch{try{val a=JSONArray(api("/api/channels",token=token));channelItems=(0 until a.length()).map{i->val o=a.getJSONObject(i);NovaChannel(o.getLong("id"),o.getString("name"),o.optString("description"),o.getString("owner"),o.getInt("members"),o.optBoolean("joined"))}}catch(e:Exception){notice=e.message?:"Could not load channels"}}}){Text("Refresh")}
                        }
                        if(activeChannelId==null){
                            Text("Public channels · only channel owners can publish.",color=secondary,fontSize=13.sp)
                            Spacer(Modifier.height(8.dp))
                            OutlinedTextField(channelName,{channelName=it},label={Text("Channel name")},singleLine=true,modifier=Modifier.fillMaxWidth())
                            OutlinedTextField(channelDescription,{channelDescription=it},label={Text("Description (optional)")},modifier=Modifier.fillMaxWidth())
                            Button(enabled=channelName.trim().length>=2&&!busy,onClick={scope.launch{busy=true;try{api("/api/channels","POST",JSONObject().put("name",channelName).put("description",channelDescription),token);channelName="";channelDescription="";val a=JSONArray(api("/api/channels",token=token));channelItems=(0 until a.length()).map{i->val o=a.getJSONObject(i);NovaChannel(o.getLong("id"),o.getString("name"),o.optString("description"),o.getString("owner"),o.getInt("members"),o.optBoolean("joined"))};notice="Channel created"}catch(e:Exception){notice=e.message?:"Could not create channel"};busy=false}},modifier=Modifier.fillMaxWidth()){Text("Create channel")}
                            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                items(channelItems){ch->Surface(Modifier.fillMaxWidth().clickable{activeChannelId=ch.id;activeChannelName=ch.name;activeChannelOwner=ch.owner;activeChannelJoined=ch.joined;scope.launch{try{val a=JSONArray(api("/api/channels/${ch.id}/posts",token=token));channelPosts=parseMessages(a).reversed()}catch(e:Exception){notice=e.message?:"Could not load channel"}}},color=panel,shape=RoundedCornerShape(16.dp)){Column(Modifier.padding(14.dp)){Text(ch.name,color=primaryText,fontWeight=FontWeight.Bold);Text(ch.description,color=secondary,fontSize=12.sp);Text("@${ch.owner} · ${ch.members} subscribers"+if(ch.joined)" · Joined" else "",color=secondary,fontSize=11.sp)}}}
                            }
                        } else {
                            if(!activeChannelJoined) Button(enabled=!busy,onClick={scope.launch{busy=true;try{api("/api/channels/${activeChannelId}/join","POST",JSONObject(),token);activeChannelJoined=true;notice="Channel joined"}catch(e:Exception){notice=e.message?:"Could not join"};busy=false}},modifier=Modifier.fillMaxWidth()){Text("Join channel")}
                            if(channelDiscussion && activeChannelJoined) {
                                LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                    items(discussionMessages){post->Column(Modifier.fillMaxWidth().background(panel,RoundedCornerShape(14.dp)).padding(12.dp)){
                                        Text("@${post.from}",color=Violet,fontWeight=FontWeight.Bold,fontSize=11.sp)
                                        if(post.mediaId!=null) MediaAttachmentButton(context,post.mediaId,token!!){notice=it}
                                        else Text(post.text,color=primaryText)
                                    }}
                                }
                                Row(verticalAlignment=Alignment.CenterVertically){
                                    TextButton(onClick={pendingMediaTarget="discussion:${activeChannelId}";mediaPicker.launch("*/*")},enabled=!busy){Text("Attach")}
                                    TextButton(onClick={voiceControl("discussion:"+activeChannelId)},enabled=!busy){Text(if(voiceRecording&&voiceTarget.startsWith("discussion:"))"Stop voice" else "Voice")}
                                    OutlinedTextField(discussionText,{discussionText=it},label={Text("Discussion message")},modifier=Modifier.weight(1f))
                                    Button(enabled=discussionText.isNotBlank()&&!busy,onClick={scope.launch{busy=true;try{api("/api/channels/${activeChannelId}/discussion/messages","POST",JSONObject().put("text",discussionText),token);discussionText="";discussionMessages=parseMessages(JSONArray(api("/api/channels/${activeChannelId}/discussion/messages",token=token))).reversed()}catch(e:Exception){notice=e.message?:"Send failed"};busy=false}}){Text("Send")}
                                }
                            } else {
                            LazyColumn(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(8.dp)){
                                items(channelPosts){post->Column(Modifier.fillMaxWidth().background(panel,RoundedCornerShape(15.dp)).padding(12.dp)){Row(verticalAlignment=Alignment.CenterVertically){Text("@${post.from}",color=Violet,fontWeight=FontWeight.Bold,fontSize=11.sp);if(post.owner){Spacer(Modifier.width(4.dp));Surface(color=Color(0xFF5546A8),shape=RoundedCornerShape(5.dp)){Text("SERVER OWNER",Modifier.padding(horizontal=5.dp,vertical=2.dp),color=Color.White,fontSize=8.sp,fontWeight=FontWeight.Bold)}}};if(post.tags.isNotEmpty())Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){post.tags.forEach{tag->val badgeColor=runCatching{Color(android.graphics.Color.parseColor(post.tagColors[tag]?:"#4CC9D8"))}.getOrDefault(Cyan);Surface(color=badgeColor.copy(alpha=0.18f),shape=RoundedCornerShape(6.dp)){Text(tag,Modifier.padding(horizontal=6.dp,vertical=3.dp),color=badgeColor,fontSize=9.sp,fontWeight=FontWeight.SemiBold)}}};if(post.mediaId!=null) MediaAttachmentButton(context,post.mediaId,token!!){notice=it}else Text(post.text,color=primaryText)}}
                            }
                            if(activeChannelOwner==username && !channelDiscussion){
                                Row(verticalAlignment=Alignment.CenterVertically){TextButton(onClick={pendingMediaTarget="channel:${activeChannelId}";mediaPicker.launch("*/*")},enabled=!busy){Text("Attach")}
                                    TextButton(onClick={voiceControl("channel:"+activeChannelId)},enabled=!busy){Text(if(voiceRecording&&voiceTarget.startsWith("channel:"))"Stop voice" else "Voice")};OutlinedTextField(channelText,{channelText=it},label={Text("Publish update")},modifier=Modifier.weight(1f));Spacer(Modifier.width(6.dp));Button(enabled=channelText.isNotBlank()&&!busy,onClick={scope.launch{busy=true;try{api("/api/channels/${activeChannelId}/posts","POST",JSONObject().put("text",channelText),token);channelText="";val a=JSONArray(api("/api/channels/${activeChannelId}/posts",token=token));channelPosts=parseMessages(a).reversed()}catch(e:Exception){notice=e.message?:"Publish failed"};busy=false}}){Text("Post")}}
                            }
                            }
                        }
                    }
                    else -> {
                        Text("Settings", color = primaryText, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("Account: @$username", color = secondary)
                        Spacer(Modifier.height(12.dp))
                        Card(colors=CardDefaults.cardColors(containerColor=panel),modifier=Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp)) {
                                Text("Notifications",color=primaryText,fontWeight=FontWeight.Bold)
                                Text("$unreadNotifications unread notifications saved on the server",color=secondary,fontSize=13.sp)
                                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(enabled=!busy,onClick={scope.launch{try{unreadNotifications=JSONArray(api("/api/notifications",token=token)).length();notice="Notifications refreshed"}catch(e:Exception){notice=e.message?:"Could not load notifications"}}}) { Text("Refresh") }
                                    OutlinedButton(enabled=!busy&&unreadNotifications>0,onClick={scope.launch{busy=true;try{val result=JSONObject(api("/api/notifications/read","POST",JSONObject(),token));unreadNotifications=0;notice="Marked ${result.optInt("markedRead")} notifications as read"}catch(e:Exception){notice=e.message?:"Could not mark notifications read"};busy=false}}) { Text("Mark all read") }
                                }
                            }
                        }
                        OutlinedTextField(serverUrl,{serverUrl=it},label={Text("Server URL (public domain or IP)")},singleLine=true,modifier=Modifier.fillMaxWidth())
                        OutlinedButton(onClick={API=serverUrl.trim().trimEnd('/');context.getSharedPreferences("nova_settings",0).edit().putString("server_url",API).apply();notice="Server address saved"}){Text("Save server address")}
                        OutlinedButton(enabled=!busy,onClick={scope.launch{busy=true;try{val packageInfo=context.packageManager.getPackageInfo(context.packageName,0);val currentVersionCode=if(Build.VERSION.SDK_INT>=28)packageInfo.longVersionCode else packageInfo.versionCode.toLong();val info=JSONObject(api("/api/app-update?versionCode=$currentVersionCode"));updateInfo=if(info.optBoolean("available"))"Update available: ${info.optString("versionName")}\n${info.optString("notes")}" else "NOVA is up to date";notice=updateInfo}catch(e:Exception){updateInfo=e.message?:"Update check failed";notice=updateInfo};busy=false}}){Text("Check for updates")}
                        Text(updateInfo,color=secondary,fontSize=12.sp)
                        OutlinedButton(enabled=!busy&&updateInfo.startsWith("Update available"),onClick={scope.launch{busy=true;try{installLatestUpdate(context);notice="Opening Android installer"}catch(e:Exception){notice=e.message?:"Update install failed"};busy=false}}){Text("Download and install update")}
                        Spacer(Modifier.height(12.dp))
                        Text(notice, color = secondary, fontSize = 12.sp)
                        Spacer(Modifier.height(18.dp))
                        OutlinedButton(onClick = { token = null; password = ""; messages = emptyList(); notice = "Signed out" }) { Text("Sign out") }
                    }
                }
                if (notice.isNotBlank() && token == null) { Spacer(Modifier.height(12.dp)); Text(notice, color = secondary, fontSize = 12.sp) }
                Spacer(Modifier.height(12.dp))
                Text(if (token == null) "NOVA · Preview 0.2.0" else notice, color = secondary, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp))
            }
        }
    }
}
