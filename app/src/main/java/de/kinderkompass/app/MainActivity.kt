package de.kinderkompass.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Navy = Color(0xFF142B45)
private val Turquoise = Color(0xFF20B8AD)
private val SoftBackground = Color(0xFFF3F7F8)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { KinderkompassApp() }
    }
}

private data class TabItem(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)

@Composable
private fun KinderkompassApp() {
    val tabs = listOf(
        TabItem("Start", Icons.Default.Home),
        TabItem("Dokumente", Icons.Default.Folder),
        TabItem("Kalender", Icons.Default.CalendarMonth),
        TabItem("Aufgaben", Icons.Default.CheckCircle),
        TabItem("Familie", Icons.Default.People)
    )
    var selected by remember { mutableIntStateOf(0) }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Navy,
            secondary = Turquoise,
            background = SoftBackground,
            surface = Color.White
        )
    ) {
        Scaffold(
            containerColor = SoftBackground,
            bottomBar = {
                NavigationBar(containerColor = Color.White) {
                    tabs.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selected == index,
                            onClick = { selected = index },
                            icon = { Icon(tab.icon, contentDescription = tab.title) },
                            label = { Text(tab.title, fontSize = 10.sp) }
                        )
                    }
                }
            }
        ) { padding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(padding)
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp)) {
                    Text("KINDERKOMPASS", color = Turquoise, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    Text(tabs[selected].title, color = Navy, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                }
                when (selected) {
                    0 -> HomeScreen()
                    1 -> PlaceholderScreen("Dokumente", "Briefe, Fotos und PDFs sammeln – wichtige Termine und Aufgaben später automatisch erkennen.", Icons.Default.Folder)
                    2 -> PlaceholderScreen("Kalender", "Kita-Feste, Elternabende und wichtige Fristen an einem Ort.", Icons.Default.CalendarMonth)
                    3 -> PlaceholderScreen("Aufgaben", "Aufgaben zwischen beiden Elternteilen aufteilen und den Überblick behalten.", Icons.Default.CheckCircle)
                    else -> PlaceholderScreen("Familie", "Kinder und beide Elternteile verbinden – auch mit zwei Haushalten.", Icons.Default.People)
                }
            }
        }
    }
}

@Composable
private fun HomeScreen() {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Navy), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(20.dp)) {
                    Text("Schön, dass du da bist!", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(6.dp))
                    Text("Hier läuft alles rund um Kita und Schule zusammen.", color = Color.White.copy(alpha = 0.86f))
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Explore, contentDescription = null, tint = Turquoise, modifier = Modifier.size(30.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Gemeinsam den Überblick behalten.", color = Color.White, fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
        item { Text("Dein Überblick", color = Navy, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        items(listOf(
            "Heute" to "Hier erscheinen die heutigen Termine.",
            "Nächste Termine" to "Wichtige Kita- und Schultermine auf einen Blick.",
            "Offene Aufgaben" to "Behalte im Blick, was noch erledigt werden muss."
        )) { (title, description) ->
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(title, color = Navy, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    Spacer(Modifier.height(4.dp))
                    Text(description, color = Color(0xFF627384), fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun PlaceholderScreen(title: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(
        modifier = Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = null, tint = Turquoise, modifier = Modifier.size(58.dp))
        Spacer(Modifier.height(18.dp))
        Text(title, color = Navy, fontSize = 23.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(8.dp))
        Text(description, color = Color(0xFF627384), fontSize = 15.sp)
        Spacer(Modifier.height(22.dp))
        Text("Dieser Bereich wird als Nächstes aufgebaut.", color = Navy, fontWeight = FontWeight.Medium)
    }
}
