package de.kinderkompass.app

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Navy = Color(0xFF142B45)
private val Turquoise = Color(0xFF20B8AD)
private val Muted = Color(0xFF627384)

private data class AuthResult(val email: String, val accessToken: String?, val message: String)

private object SupabaseAuth {
    suspend fun signUp(email: String, password: String): AuthResult = request("auth/v1/signup", email, password)
    suspend fun signIn(email: String, password: String): AuthResult = request("auth/v1/token?grant_type=password", email, password)

    private suspend fun request(path: String, email: String, password: String): AuthResult = withContext(Dispatchers.IO) {
        val connection = (URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/" + path).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Accept", "application/json")
            val body = JSONObject().put("email", email).put("password", password).toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
            if (code !in 200..299) {
                val error = json.optString("msg").ifBlank { json.optString("message") }
                    .ifBlank { json.optString("error_description") }
                    .ifBlank { "Anmeldung fehlgeschlagen (HTTP $code)." }
                throw IllegalStateException(error)
            }
            val token = json.optString("access_token").takeIf { it.isNotBlank() }
            val returnedEmail = json.optJSONObject("user")?.optString("email")?.takeIf { it.isNotBlank() } ?: email
            val confirmationNeeded = token == null
            AuthResult(returnedEmail, token, if (confirmationNeeded) "Registrierung erfolgreich. Bitte bestätige zuerst deine E-Mail-Adresse und melde dich danach an." else "Du bist angemeldet.")
        } finally {
            connection.disconnect()
        }
    }
}

@Composable
internal fun FamilyScreen(
    signedInEmail: String?,
    onSignedIn: (String, String?) -> Unit,
    onSignOut: () -> Unit
) {
    var isRegistration by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    if (signedInEmail != null) {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FamilyRestroom, null, tint = Turquoise, modifier = Modifier.size(36.dp))
                    Text("Konto verbunden", color = Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(signedInEmail, color = Muted)
                    Text("Die Anmeldung bei Kinderkompass ist aktiv. Die gemeinsame Familienfreigabe und Datensynchronisierung richten wir als nächsten Schritt ein.", color = Muted)
                    Button(onClick = onSignOut, colors = ButtonDefaults.buttonColors(containerColor = Turquoise)) { Text("Abmelden") }
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FamilyRestroom, null, tint = Turquoise, modifier = Modifier.size(36.dp))
                    Text(if (isRegistration) "Elternkonto erstellen" else "Bei Kinderkompass anmelden", color = Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text("Ein eigenes Konto wird für jeden Elternteil benötigt. So können wir später beide sicher mit derselben Familie verbinden.", color = Muted)
                    OutlinedTextField(value = email, onValueChange = { email = it.trim() }, label = { Text("E-Mail-Adresse") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text("Passwort (mindestens 6 Zeichen)") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            busy = true
                            message = null
                            error = false
                            scope.launch {
                                try {
                                    val result = if (isRegistration) SupabaseAuth.signUp(email.trim(), password) else SupabaseAuth.signIn(email.trim(), password)
                                    message = result.message
                                    if (result.accessToken != null) onSignedIn(result.email, result.accessToken)
                                } catch (e: Exception) {
                                    error = true
                                    message = e.message ?: "Verbindung fehlgeschlagen."
                                } finally { busy = false }
                            }
                        },
                        enabled = !busy && email.contains("@") && password.length >= 6,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Turquoise)
                    ) {
                        if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text(if (isRegistration) "Kostenlos registrieren" else "Anmelden")
                    }
                    TextButton(onClick = { isRegistration = !isRegistration; message = null; error = false }) {
                        Text(if (isRegistration) "Ich habe bereits ein Konto – anmelden" else "Noch kein Konto? Jetzt registrieren", color = Turquoise)
                    }
                    message?.let { Text(it, color = if (error) Color(0xFFB3261E) else Turquoise) }
                }
            }
        }
    }
}
