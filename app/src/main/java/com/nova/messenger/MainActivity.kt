package com.nova.messenger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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

private val Violet = Color(0xFF7567F8)
private val Cyan = Color(0xFF4CC9D8)
private const val API = "http://127.0.0.1:8787"

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) { super.onCreate(savedInstanceState); setContent { NovaApp() } }
}

private data class ChatMessage(val from: String, val text: String, val owner: Boolean = false, val tags: List<String> = emptyList(), val tagColors: Map<String,String> = emptyMap(), val ownerColor: String = "#5546A8")

private fun parseMessages(array: JSONArray): List<ChatMessage> = (0 until array.length()).map { i ->
    val o=array.getJSONObject(i)
    val tagArray=o.optJSONArray("tags") ?: JSONArray()
    val colorObject=o.optJSONObject("tagColors") ?: JSONObject()
    val colors=buildMap { for (j in 0 until colorObject.length()) { val key=colorObject.names()?.optString(j) ?: continue; put(key,colorObject.optString(key,"#4CC9D8")) } }
    ChatMessage(o.getString("from"),o.getString("text"),o.optBoolean("owner"),(0 until tagArray.length()).map { j -> tagArray.getString(j) },colors,o.optString("ownerColor","#5546A8"))
}

private suspend fun api(path: String, method: String = "GET", data: JSONObject? = null, token: String? = null): String = withContext(Dispatchers.IO) {
    val connection = URL(API + path).openConnection() as HttpURLConnection
    try {
        connection.requestMethod = method
        connection.connectTimeout = 4000
        connection.readTimeout = 5000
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
    var username by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var target by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var messages by remember { mutableStateOf(listOf<ChatMessage>()) }
    var busy by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("Start NOVA Server on this phone first.") }
    var registerMode by remember { mutableStateOf(true) }
    var selected by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val bg = if (dark) Color(0xFF0D1020) else Color(0xFFF5F6FC)
    val panel = if (dark) Color(0xFF171B30) else Color.White
    val primaryText = if (dark) Color.White else Color(0xFF171A2B)
    val secondary = if (dark) Color(0xFF9BA3BC) else Color(0xFF727991)

    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Violet, background = bg, surface = panel) else lightColorScheme(primary = Violet, background = bg, surface = panel)) {
        Scaffold(containerColor = bg, bottomBar = {
            if (token != null) NavigationBar(containerColor = panel) {
                NavigationBarItem(selected == 0, { selected = 0 }, icon = { Icon(Icons.Outlined.ChatBubbleOutline, null) }, label = { Text("Chats") })
                NavigationBarItem(selected == 1, { selected = 1 }, icon = { Icon(Icons.Outlined.Group, null) }, label = { Text("New chat") })
                NavigationBarItem(selected == 2, { selected = 2 }, icon = { Icon(Icons.Outlined.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().background(bg).padding(padding).padding(horizontal = 22.dp)) {
                Spacer(Modifier.height(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(Brush.linearGradient(listOf(Violet, Cyan)), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) { Text("N", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black) }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("NOVA", color = primaryText, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text("Connect beyond distance", color = secondary, fontSize = 12.sp)
                    }
                    TextButton(onClick = { dark = !dark }) { Text(if (dark) "Light" else "Dark") }
                }
                Spacer(Modifier.height(24.dp))
                if (token == null) {
                    Text(if (registerMode) "Create account" else "Welcome back", color = primaryText, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                    Text("Local test server · Android", color = secondary, fontSize = 13.sp)
                    Spacer(Modifier.height(18.dp))
                    OutlinedTextField(username, { username = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(password, { password = it }, label = { Text("Password · 8+ characters") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Spacer(Modifier.height(16.dp))
                    Button(enabled = !busy, onClick = {
                        scope.launch {
                            busy = true
                            try {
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
                                    Column(Modifier.widthIn(max = 280.dp).background(panel, RoundedCornerShape(16.dp)).padding(12.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Text(if (item.from == username) "You" else "@${item.from}", color = Violet, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            if (item.owner) { Spacer(Modifier.width(5.dp)); Surface(color = runCatching { Color(android.graphics.Color.parseColor(item.ownerColor)) }.getOrDefault(Color(0xFF5546A8)), shape = RoundedCornerShape(6.dp)) { Text("OWNER", Modifier.padding(horizontal=5.dp, vertical=2.dp), color=Color.White, fontSize=8.sp, fontWeight=FontWeight.Bold) } }
                                        }
                                        if (item.tags.isNotEmpty()) Row(horizontalArrangement=Arrangement.spacedBy(4.dp)) { item.tags.forEach { tag -> Surface(color=runCatching { Color(android.graphics.Color.parseColor(item.tagColors[tag] ?: "#4CC9D8")) }.getOrDefault(Cyan).copy(alpha=0.18f),shape=RoundedCornerShape(6.dp)) { Text(tag,Modifier.padding(horizontal=6.dp,vertical=3.dp),color=runCatching { Color(android.graphics.Color.parseColor(item.tagColors[tag] ?: "#4CC9D8")) }.getOrDefault(Cyan),fontSize=10.sp,fontWeight=FontWeight.SemiBold) } } }
                                        Text(item.text, color = primaryText)
                                    }
                                }
                            }
                        }
                        TextButton(enabled=target.isNotBlank(),onClick={
                            scope.launch {
                                try {
                                    api("/api/reports","POST",JSONObject().put("username",target).put("reason","User report").put("details","Reported from NOVA chat"),token)
                                    notice="Report submitted to server owner"
                                } catch(e:Exception) { notice=e.message ?: "Report failed" }
                            }
                        }) { Text("Report user", color=secondary) }
                        Row(verticalAlignment = Alignment.CenterVertically) {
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
                    else -> {
                        Text("Settings", color = primaryText, fontSize = 27.sp, fontWeight = FontWeight.Bold)
                        Text("Account: @$username", color = secondary)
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
