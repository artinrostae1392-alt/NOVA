package com.nova.messenger

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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

private val Violet = Color(0xFF7567F8)
private val Cyan = Color(0xFF4CC9D8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { NovaApp() }
    }
}

@Composable
private fun NovaApp() {
    var selected by remember { mutableIntStateOf(0) }
    var dark by remember { mutableStateOf(true) }
    val bg = if (dark) Color(0xFF0D1020) else Color(0xFFF5F6FC)
    val panel = if (dark) Color(0xFF171B30) else Color.White
    val primaryText = if (dark) Color.White else Color(0xFF171A2B)
    val secondary = if (dark) Color(0xFF9BA3BC) else Color(0xFF727991)

    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Violet, background = bg, surface = panel) else lightColorScheme(primary = Violet, background = bg, surface = panel)) {
        Scaffold(containerColor = bg, bottomBar = {
            NavigationBar(containerColor = panel) {
                NavigationBarItem(selected == 0, { selected = 0 }, icon = { Icon(Icons.Outlined.ChatBubbleOutline, null) }, label = { Text("Chats") })
                NavigationBarItem(selected == 1, { selected = 1 }, icon = { Icon(Icons.Outlined.Group, null) }, label = { Text("Contacts") })
                NavigationBarItem(selected == 2, { selected = 2 }, icon = { Icon(Icons.Outlined.Settings, null) }, label = { Text("Settings") })
            }
        }) { padding ->
            Column(Modifier.fillMaxSize().background(bg).padding(padding).padding(horizontal = 22.dp)) {
                Spacer(Modifier.height(22.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(46.dp).background(Brush.linearGradient(listOf(Violet, Cyan)), RoundedCornerShape(15.dp)), contentAlignment = Alignment.Center) {
                        Text("N", color = Color.White, fontSize = 26.sp, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text("NOVA", color = primaryText, fontSize = 25.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text("Your space to connect", color = secondary, fontSize = 12.sp)
                    }
                    TextButton(onClick = { dark = !dark }) { Text(if (dark) "Light" else "Dark") }
                }
                Spacer(Modifier.height(30.dp))
                when (selected) {
                    0 -> {
                        Text("Messages", color = primaryText, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text("Your conversations will appear here.", color = secondary)
                        Spacer(Modifier.height(22.dp))
                        Box(Modifier.fillMaxWidth().background(panel, RoundedCornerShape(22.dp)).padding(20.dp)) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                                Box(Modifier.size(68.dp).background(Violet.copy(alpha = .15f), CircleShape), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Outlined.ChatBubbleOutline, null, tint = Violet, modifier = Modifier.size(32.dp))
                                }
                                Spacer(Modifier.height(14.dp))
                                Text("Welcome to NOVA", color = primaryText, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
                                Spacer(Modifier.height(6.dp))
                                Text("The first version is being prepared. Real accounts and live messaging will be connected in the next development milestone.", color = secondary, fontSize = 13.sp)
                            }
                        }
                    }
                    1 -> {
                        Text("Contacts", color = primaryText, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(8.dp))
                        Text("Contact discovery will be available after account and API setup.", color = secondary)
                    }
                    else -> {
                        Text("Settings", color = primaryText, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(16.dp))
                        Text("Appearance", color = primaryText, fontWeight = FontWeight.SemiBold)
                        Text("Switch between light and dark themes using the control in the top bar.", color = secondary, fontSize = 13.sp)
                        Spacer(Modifier.height(18.dp))
                        Text("Language", color = primaryText, fontWeight = FontWeight.SemiBold)
                        Text("English now · Persian RTL support is planned for the next UI milestone.", color = secondary, fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.weight(1f))
                Text("NOVA • Early access 0.1.0", color = secondary, fontSize = 11.sp, modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 14.dp))
            }
        }
    }
}
