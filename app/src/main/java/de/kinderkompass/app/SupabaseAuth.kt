package de.kinderkompass.app

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FamilyRestroom
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

private val Navy = Color(0xFF142B45)
private val Turquoise = Color(0xFF20B8AD)
private val Muted = Color(0xFF627384)

internal data class AuthResult(val email: String, val accessToken: String?, val refreshToken: String?, val userId: String?, val message: String)

internal object SupabaseAuth {
    private val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    private fun requireUuid(value: String, field: String): String {
        require(uuidPattern.matches(value)) { "Ungültige Kennung für $field." }
        return value
    }

    private fun requireInviteCode(value: String): String {
        require(Regex("^[A-Z0-9]{10}$").matches(value)) { "Ungültiger Einladungscode." }
        return value
    }

    private fun requireFamilyName(value: String): String {
        val normalized = value.trim()
        require(normalized.isNotEmpty() && normalized.length <= 100) {
            "Der Familienname muss zwischen 1 und 100 Zeichen enthalten."
        }
        return normalized
    }

    // Zugangsdaten und Sitzungstoken duerfen ausschliesslich ueber TLS uebertragen werden.
    private fun endpoint(path: String): URL {
        val base = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/")
        require(base.protocol.equals("https", ignoreCase = true) && base.host.isNotBlank()) {
            "Die sichere Serververbindung ist nicht korrekt konfiguriert."
        }
        return URL(base, path.trimStart('/'))
    }

    private fun requireEmail(value: String): String {
        val normalized = value.trim()
        require(normalized.isNotEmpty() && normalized.length <= 254 && normalized.contains("@") &&
            normalized.none { it.isISOControl() }) {
            "Bitte gib eine gültige E-Mail-Adresse ein."
        }
        return normalized
    }

    private fun requirePassword(value: String): String {
        require(value.length in 6..1024 && value.none { it.isISOControl() }) {
            "Das Passwort muss zwischen 6 und 1024 Zeichen enthalten."
        }
        return value
    }

    suspend fun signUp(email: String, password: String): AuthResult {
        val normalizedEmail = requireEmail(email)
        val redirect = java.net.URLEncoder.encode("https://etzo00190-crypto.github.io/KinderKompass/bestaetigt.html", "UTF-8")
        return request("auth/v1/signup?redirect_to=$redirect", JSONObject().put("email", normalizedEmail).put("password", requirePassword(password)), normalizedEmail, null)
    }

    suspend fun signIn(email: String, password: String): AuthResult {
        val normalizedEmail = requireEmail(email)
        return request("auth/v1/token?grant_type=password", JSONObject().put("email", normalizedEmail).put("password", requirePassword(password)), normalizedEmail, null)
    }

    suspend fun requestPasswordReset(email: String) = withContext(Dispatchers.IO) {
        val normalizedEmail = requireEmail(email)
        val redirect = java.net.URLEncoder.encode("kinderkompass://auth/reset", "UTF-8")
        val connection = (endpoint("auth/v1/recover?redirect_to=$redirect").openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.instanceFollowRedirects = false
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(JSONObject().put("email", normalizedEmail).toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                // Keine Serverdetails ausgeben: Die Antwort darf nicht verraten,
                // ob eine E-Mail-Adresse zu einem bestehenden Konto gehört.
                throw IllegalStateException("Die Anfrage konnte nicht verarbeitet werden. Bitte versuche es später erneut.")
            }
        } finally { connection.disconnect() }
    }

    suspend fun refreshSession(refreshToken: String, fallbackEmail: String, fallbackUserId: String): AuthResult =
        request("auth/v1/token?grant_type=refresh_token", JSONObject().put("refresh_token", refreshToken), fallbackEmail, fallbackUserId)

    suspend fun updatePassword(accessToken: String, newPassword: String): AuthResult = withContext(Dispatchers.IO) {
        require(accessToken.isNotBlank()) { "Der Wiederherstellungslink ist ungültig oder abgelaufen." }
        val safePassword = requirePassword(newPassword)
        val connection = (endpoint("auth/v1/user").openConnection() as HttpURLConnection)
        val email: String
        try {
            connection.requestMethod = "PUT"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $accessToken")
            connection.outputStream.use { it.write(JSONObject().put("password", safePassword).toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) throw IllegalStateException("Der Link ist ungültig oder abgelaufen. Fordere bitte einen neuen an.")
            email = JSONObject(body).optString("email").takeIf { it.isNotBlank() }
                ?: throw IllegalStateException("Das Elternkonto konnte nicht bestätigt werden.")
        } finally { connection.disconnect() }
        signIn(email, safePassword).copy(message = "Passwort geändert. Du bist wieder angemeldet.")
    }

    suspend fun createFamily(token: String, name: String): String = rpc(
        token, "create_family_with_invite", JSONObject().put("p_name", requireFamilyName(name))
    ).let { raw ->
        val rows = JSONArray(raw)
        rows.optJSONObject(0)?.optString("invite_code")
            ?.takeIf { it.isNotBlank() }?.let { requireInviteCode(it) }
            ?: throw IllegalStateException("Der Einladungscode konnte nicht erstellt werden.")
    }

    suspend fun joinFamily(token: String, code: String): String = requireUuid(
        rpc(token, "join_family_with_invite", JSONObject().put("p_code", requireInviteCode(code))).trim().trim('"'),
        "Familie"
    )

    suspend fun leaveFamily(token: String) {
        rpc(token, "leave_family", JSONObject())
    }

    suspend fun createFamilyInvite(token: String): String {
        val rows = JSONArray(rpc(token, "create_family_invite", JSONObject()))
        return rows.optJSONObject(0)?.optString("invite_code")
            ?.takeIf { it.isNotBlank() }?.let { requireInviteCode(it) }
            ?: throw IllegalStateException("Der neue Einladungscode konnte nicht erstellt werden.")
    }

    private suspend fun rpc(token: String, function: String, body: JSONObject): String = withContext(Dispatchers.IO) {
        val connection = (endpoint("rest/v1/rpc/" + function).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            // Authentifizierte Anfragen dürfen Zugangstoken nicht über Weiterleitungen weitergeben.
            connection.instanceFollowRedirects = false
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) {
                // Keine internen Datenbank- oder Serverdetails an die App-Oberflaeche geben.
                throw IllegalStateException("Die Familienaktion konnte nicht abgeschlossen werden. Bitte versuche es erneut.")
            }
            val raw = connection.inputStream.bufferedReader().use { it.readText() }
            raw
        } finally { connection.disconnect() }
    }

    private suspend fun request(path: String, body: JSONObject, fallbackEmail: String, fallbackUserId: String?): AuthResult = withContext(Dispatchers.IO) {
        val connection = (endpoint(path).openConnection() as HttpURLConnection)
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.instanceFollowRedirects = false
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Accept", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = try { JSONObject(raw) } catch (_: Exception) { JSONObject() }
            if (code !in 200..299) {
                // Keine konto- oder serverbezogenen Auth-Details an die Oberfläche geben.
                // So verrät die Fehlermeldung auch nicht, ob eine E-Mail registriert ist.
                throw IllegalStateException("Anmeldung oder Registrierung konnte nicht abgeschlossen werden. Bitte prüfe deine Eingaben und versuche es erneut.")
            }
            val token = json.optString("access_token").takeIf { it.isNotBlank() }
            val refresh = json.optString("refresh_token").takeIf { it.isNotBlank() }
            val user = json.optJSONObject("user")
            val returnedEmail = user?.optString("email")?.takeIf { it.isNotBlank() } ?: fallbackEmail
            val returnedUserId = user?.optString("id")?.takeIf { it.isNotBlank() } ?: fallbackUserId
            val confirmationNeeded = token == null
            AuthResult(
                returnedEmail,
                token,
                refresh,
                returnedUserId,
                if (confirmationNeeded) "Registrierung erfolgreich. Bitte bestätige zuerst deine E-Mail-Adresse und melde dich danach an." else "Du bist angemeldet."
            )
        } finally { connection.disconnect() }
    }
}

@Composable
internal fun RecoveryPasswordScreen(uri: Uri, onComplete: (AuthResult) -> Unit) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val params = uri.fragment.orEmpty().split("&").mapNotNull { item ->
        val pair = item.split("=", limit = 2)
        if (pair.size == 2) pair[0] to java.net.URLDecoder.decode(pair[1], "UTF-8") else null
    }.toMap()
    val token = params["access_token"] ?: uri.getQueryParameter("access_token")
    val recoveryType = params["type"] ?: uri.getQueryParameter("type")
    val valid = !token.isNullOrBlank() && recoveryType == "recovery"
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.Center) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(localizedText(LocalAppLanguage.current, "Neues Passwort festlegen"), color = Navy, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                Text(localizedText(LocalAppLanguage.current, "Deine Familienmitgliedschaft und gemeinsamen Daten bleiben erhalten."), color = Muted)
                if (!valid) {
                    Text(localizedText(LocalAppLanguage.current, "Der Wiederherstellungslink ist ungültig oder abgelaufen. Fordere bitte einen neuen Link an."), color = Color(0xFFB3261E))
                } else {
                    OutlinedTextField(password, { password = it }, label = { Text(localizedText(LocalAppLanguage.current, "Neues Passwort")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(confirmation, { confirmation = it }, label = { Text(localizedText(LocalAppLanguage.current, "Passwort wiederholen")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            busy = true
                            message = null
                            scope.launch {
                                try { onComplete(SupabaseAuth.updatePassword(token!!, password)) }
                                catch (e: Exception) { message = e.message ?: "Passwortänderung fehlgeschlagen." }
                                finally { busy = false }
                            }
                        },
                        enabled = !busy && password.length >= 6 && password == confirmation,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Turquoise)
                    ) { Text(if (busy) localizedText(LocalAppLanguage.current, "Wird gespeichert …") else localizedText(LocalAppLanguage.current, "Passwort sicher ändern")) }
                }
                message?.let { Text(localizedText(LocalAppLanguage.current, it), color = Color(0xFFB3261E)) }
            }
        }
    }
}

@Composable
internal fun FamilyScreen(
    signedInEmail: String?,
    accessToken: String?,
    familyId: String?,
    familyMembers: List<ParentMember>,
    children: List<ChildProfile>,
    onAddChild: (String, String) -> Unit,
    onArchiveChild: (String) -> Unit,
    onSignedIn: (String, String?, String?, String) -> Unit,
    onFamilyChanged: () -> Unit,
    canLeaveFamily: Boolean,
    onSignOut: () -> Unit
) {
    var isRegistration by remember { mutableStateOf(false) }
    var email by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var familyName by remember { mutableStateOf(appText(LocalAppLanguage.current, "Meine Familie", "My family")) }
    var childName by remember { mutableStateOf("") }
    var childSchool by remember { mutableStateOf("") }
    var inviteCode by remember { mutableStateOf("") }
    var createdInviteCode by remember { mutableStateOf<String?>(null) }
    var familyConnected by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf(false) }
    var showLeaveConfirmation by remember { mutableStateOf(false) }
    var childToArchive by remember { mutableStateOf<ChildProfile?>(null) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val currentLanguage = LocalAppLanguage.current
    val shareInvite: (String) -> Unit = { code ->
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, appText(currentLanguage, "Du bist zu unserer KinderKomPass-Familie eingeladen. Öffne KinderKomPass und gib diesen Einladungscode ein: $code", "You are invited to our KinderKomPass family. Open KinderKomPass and enter this invitation code: $code"))
        }
        context.startActivity(Intent.createChooser(intent, localizedText(currentLanguage, "Einladung teilen")))
    }

    if (signedInEmail != null) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FamilyRestroom, null, tint = Turquoise, modifier = Modifier.size(36.dp))
                    Text(localizedText(LocalAppLanguage.current, "Konto verbunden"), color = Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(signedInEmail, color = Muted)
                    if (familyId != null || familyConnected) {
                        Text(localizedText(LocalAppLanguage.current, "Familie verbunden"), color = Turquoise, fontWeight = FontWeight.SemiBold)
                        Text(appText(LocalAppLanguage.current, "${familyMembers.size} von 2 Elternkonten verbunden", "${familyMembers.size} of 2 parent accounts connected"), color = Navy, fontWeight = FontWeight.SemiBold)
                        familyMembers.forEachIndexed { index, member ->
                            Text(appText(LocalAppLanguage.current, "${index + 1}. ${localizedText(LocalAppLanguage.current, member.label)} · Elternkonto", "${index + 1}. ${localizedText(LocalAppLanguage.current, member.label)} · Parent account"), color = Muted)
                        }
                        if (familyMembers.size < 2) {
                            Text(localizedText(LocalAppLanguage.current, "Der zweite Elternteil kann mit einem gültigen Einladungscode beitreten."), color = Muted)
                            Button(
                                onClick = {
                                    busy = true; message = null; error = false
                                    scope.launch {
                                        try {
                                            createdInviteCode = SupabaseAuth.createFamilyInvite(accessToken.orEmpty())
                                            message = "Neuer Einladungscode erstellt. Der vorherige Code ist jetzt ungültig. Dieser Code ist 7 Tage gültig und einmal verwendbar."
                                        } catch (e: Exception) { error = true; message = e.message ?: "Einladungscode konnte nicht erstellt werden." }
                                        finally { busy = false }
                                    }
                                },
                                enabled = !busy && !accessToken.isNullOrBlank(),
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Turquoise)
                            ) { Text(localizedText(LocalAppLanguage.current, "Neuen Einladungscode erstellen")) }
                            createdInviteCode?.let { code ->
                                Text(localizedText(LocalAppLanguage.current, "Einladungscode"), color = Muted, fontWeight = FontWeight.Medium)
                                Text(code, color = Navy, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                                OutlinedButton(
                                    onClick = { shareInvite(code) },
                                    modifier = Modifier.fillMaxWidth()
                                ) { Text(localizedText(LocalAppLanguage.current, "Einladung teilen")) }
                            }
                        } else {
                            Text(localizedText(LocalAppLanguage.current, "Beide Elternkonten sind verbunden. Beide haben dieselben Familienrechte."), color = Turquoise, fontWeight = FontWeight.SemiBold)
                        }
                        Divider()
                        Text(localizedText(LocalAppLanguage.current, "Gemeinsame Kinder"), color = Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Text(localizedText(LocalAppLanguage.current, "Kinderprofile werden für beide Elternkonten gemeinsam gespeichert."), color = Muted, fontSize = 12.sp)
                        val activeChildren = children.filterNot { it.archived }
                        if (activeChildren.isEmpty()) {
                            Text(localizedText(LocalAppLanguage.current, "Noch keine Kinderprofile angelegt."), color = Muted)
                        } else {
                            activeChildren.forEach { child ->
                                Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFF3F7F8)), modifier = Modifier.fillMaxWidth()) {
                                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(child.firstName, color = Navy, fontWeight = FontWeight.SemiBold)
                                            if (child.schoolOrDaycare.isNotBlank()) Text(child.schoolOrDaycare, color = Muted, fontSize = 12.sp)
                                        }
                                        TextButton(onClick = { childToArchive = child }) { Text(localizedText(LocalAppLanguage.current, "Archivieren"), color = Color(0xFF9A5A28)) }
                                    }
                                }
                            }
                        }
                        children.filter { it.archived }.takeIf { it.isNotEmpty() }?.let { archived ->
                            Text(appText(LocalAppLanguage.current, "Archiviert: " + archived.joinToString(", ") { it.firstName }, "Archived: " + archived.joinToString(", ") { it.firstName }), color = Muted, fontSize = 12.sp)
                        }
                        OutlinedTextField(
                            value = childName, onValueChange = { childName = it },
                            label = { Text(localizedText(LocalAppLanguage.current, "Vorname des Kindes")) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = childSchool, onValueChange = { childSchool = it },
                            label = { Text(localizedText(LocalAppLanguage.current, "Kita oder Schule (optional)")) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                onAddChild(childName.trim(), childSchool.trim())
                                childName = ""
                                childSchool = ""
                            },
                            enabled = childName.isNotBlank() && !busy,
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Turquoise)
                        ) { Text(localizedText(LocalAppLanguage.current, "Kind hinzufügen")) }
                    } else {
                        Text(localizedText(LocalAppLanguage.current, "Erstelle eine Familie und teile den Einladungscode mit dem zweiten Elternteil – oder tritt mit einem vorhandenen Code bei."), color = Muted)
                        OutlinedTextField(
                            value = familyName, onValueChange = { familyName = it },
                            label = { Text(localizedText(LocalAppLanguage.current, "Familienname")) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                busy = true; message = null; error = false
                                scope.launch {
                                    try {
                                        createdInviteCode = SupabaseAuth.createFamily(accessToken.orEmpty(), familyName)
                                        message = "Familie erstellt. Teile diesen Code mit dem zweiten Elternteil. Er ist 7 Tage gültig und einmal verwendbar."
                                        onFamilyChanged()
                                    } catch (e: Exception) { error = true; message = e.message ?: "Familie konnte nicht erstellt werden." }
                                    finally { busy = false }
                                }
                            },
                            enabled = !busy && !accessToken.isNullOrBlank() && familyName.isNotBlank(),
                            modifier = Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(containerColor = Turquoise)
                        ) { Text(localizedText(LocalAppLanguage.current, "Familie erstellen")) }
                        createdInviteCode?.let { code ->
                            Text(localizedText(LocalAppLanguage.current, "Einladungscode"), color = Muted, fontWeight = FontWeight.Medium)
                            Text(code, color = Navy, fontSize = 26.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                            OutlinedButton(
                                onClick = { shareInvite(code) },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(localizedText(LocalAppLanguage.current, "Einladung teilen")) }
                        }
                        Divider()
                        OutlinedTextField(
                            value = inviteCode, onValueChange = { inviteCode = it.uppercase().filter { ch -> ch in 'A'..'Z' || ch in '0'..'9' }.take(10) },
                            label = { Text(localizedText(LocalAppLanguage.current, "Einladungscode eingeben")) }, singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(
                            onClick = {
                                busy = true; message = null; error = false
                                scope.launch {
                                    try {
                                        SupabaseAuth.joinFamily(accessToken.orEmpty(), inviteCode)
                                        familyConnected = true
                                        message = "Beitritt erfolgreich."
                                        onFamilyChanged()
                                    } catch (e: Exception) { error = true; message = e.message ?: "Beitritt fehlgeschlagen." }
                                    finally { busy = false }
                                }
                            },
                            enabled = !busy && !accessToken.isNullOrBlank() && inviteCode.length == 10,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(localizedText(LocalAppLanguage.current, "Mit Familie verbinden")) }
                    }
                    if (busy) CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Turquoise)
                    message?.let { Text(localizedText(LocalAppLanguage.current, it), color = if (error) Color(0xFFB3261E) else Turquoise) }
                    if (familyId != null) {
                        Divider()
                        Text(localizedText(LocalAppLanguage.current, "Familienverbindung"), color = Navy, fontWeight = FontWeight.SemiBold)
                        Text(localizedText(LocalAppLanguage.current, "Du kannst die gemeinsame Familie verlassen. Wenn du der letzte Elternteil bist, werden die zugehörigen Familiendaten dabei endgültig gelöscht."), color = Muted, fontSize = 12.sp)
                        OutlinedButton(
                            onClick = { showLeaveConfirmation = true },
                            enabled = !busy && canLeaveFamily && !accessToken.isNullOrBlank(),
                            modifier = Modifier.fillMaxWidth()
                        ) { Text(localizedText(LocalAppLanguage.current, "Familie verlassen"), color = Color(0xFFB3261E)) }
                        if (!canLeaveFamily) {
                            Text(localizedText(LocalAppLanguage.current, "Bitte warte, bis alle Änderungen synchronisiert sind und kein Konflikt offen ist."), color = Muted, fontSize = 12.sp)
                        }
                    }
                    childToArchive?.let { child ->
                        AlertDialog(
                            onDismissRequest = { childToArchive = null },
                            title = { Text(localizedText(LocalAppLanguage.current, "Kinderprofil archivieren?")) },
                            text = { Text(appText(LocalAppLanguage.current, "„${child.firstName}“ wird aus der aktiven Kinderübersicht ausgeblendet. Zugehörige Aufgaben, Termine und Dokumente bleiben erhalten und werden nicht gelöscht.", "“${child.firstName}” will be hidden from the active children overview. Related tasks, appointments and documents will be kept and not deleted.")) },
                            confirmButton = {
                                TextButton(onClick = {
                                    childToArchive = null
                                    onArchiveChild(child.id)
                                }) { Text(localizedText(LocalAppLanguage.current, "Archivieren"), color = Color(0xFF9A5A28)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { childToArchive = null }) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) }
                            }
                        )
                    }
                    if (showLeaveConfirmation) {
                        AlertDialog(
                            onDismissRequest = { if (!busy) showLeaveConfirmation = false },
                            title = { Text(localizedText(LocalAppLanguage.current, "Familie wirklich verlassen?")) },
                            text = { Text(localizedText(LocalAppLanguage.current, "Dein Elternkonto wird aus der Familie entfernt. Bleibt der andere Elternteil verbunden, bleiben Familie und gemeinsame Daten erhalten. Bist du der letzte Elternteil, wird die Familie samt zugehöriger Daten gelöscht. Diese Aktion kann nicht rückgängig gemacht werden.")) },
                            confirmButton = {
                                TextButton(
                                    onClick = {
                                        showLeaveConfirmation = false
                                        busy = true; message = null; error = false
                                        scope.launch {
                                            try {
                                                SupabaseAuth.leaveFamily(accessToken.orEmpty())
                                                message = "Familienverbindung wurde beendet."
                                                familyConnected = false
                                                createdInviteCode = null
                                                onFamilyChanged()
                                            } catch (e: Exception) {
                                                error = true
                                                message = e.message ?: "Familie konnte nicht verlassen werden."
                                            } finally { busy = false }
                                        }
                                    },
                                    enabled = !busy && canLeaveFamily
                                ) { Text(localizedText(LocalAppLanguage.current, "Endgültig verlassen"), color = Color(0xFFB3261E)) }
                            },
                            dismissButton = {
                                TextButton(onClick = { showLeaveConfirmation = false }, enabled = !busy) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) }
                            }
                        )
                    }
                    Button(onClick = onSignOut, colors = ButtonDefaults.buttonColors(containerColor = Navy)) { Text(localizedText(LocalAppLanguage.current, "Abmelden")) }
                }
            }
        }
    } else {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.FamilyRestroom, null, tint = Turquoise, modifier = Modifier.size(36.dp))
                    Text(if (isRegistration) localizedText(LocalAppLanguage.current, "Elternkonto erstellen") else localizedText(LocalAppLanguage.current, "Bei Kinderkompass anmelden"), color = Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    Text(localizedText(LocalAppLanguage.current, "Ein eigenes Konto wird für jeden Elternteil benötigt. So können beide sicher mit derselben Familie verbunden werden."), color = Muted)
                    OutlinedTextField(value = email, onValueChange = { email = it.trim() }, label = { Text(localizedText(LocalAppLanguage.current, "E-Mail-Adresse")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(value = password, onValueChange = { password = it }, label = { Text(localizedText(LocalAppLanguage.current, "Passwort (mindestens 6 Zeichen)")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                    Button(
                        onClick = {
                            busy = true; message = null; error = false
                            scope.launch {
                                try {
                                    val result = if (isRegistration) SupabaseAuth.signUp(email.trim(), password) else SupabaseAuth.signIn(email.trim(), password)
                                    // Das Passwort nach jedem erfolgreichen Auth-Aufruf sofort aus dem UI-State entfernen.
                                    password = ""
                                    message = result.message
                                    if (result.accessToken != null && result.userId != null) onSignedIn(result.email, result.accessToken, result.refreshToken, result.userId)
                                } catch (e: Exception) { error = true; message = e.message ?: "Verbindung fehlgeschlagen." }
                                finally {
                                    // Passwort auch nach fehlgeschlagenen Versuchen aus dem UI-State entfernen.
                                    password = ""
                                    busy = false
                                }
                            }
                        },
                        enabled = !busy && email.contains("@") && password.length >= 6,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Turquoise)
                    ) {
                        if (busy) CircularProgressIndicator(modifier = Modifier.size(18.dp), color = Color.White, strokeWidth = 2.dp)
                        else Text(if (isRegistration) localizedText(LocalAppLanguage.current, "Kostenlos registrieren") else localizedText(LocalAppLanguage.current, "Anmelden"))
                    }
                    if (!isRegistration) {
                        TextButton(
                            onClick = {
                                password = ""
                                message = null
                                error = false
                                if (!email.contains("@")) {
                                    error = true
                                    message = "Bitte gib zuerst deine gültige E-Mail-Adresse ein."
                                } else {
                                    busy = true
                                    scope.launch {
                                        try {
                                            SupabaseAuth.requestPasswordReset(email.trim())
                                            message = "Falls ein Konto zu dieser Adresse besteht, erhältst du eine E-Mail zum Zurücksetzen des Passworts."
                                        } catch (e: Exception) {
                                            error = true
                                            message = e.message ?: "Die Anfrage konnte nicht gesendet werden."
                                        } finally { busy = false }
                                    }
                                }
                            },
                            enabled = !busy
                        ) { Text(localizedText(LocalAppLanguage.current, "Passwort vergessen?"), color = Turquoise) }
                    }
                    TextButton(onClick = { isRegistration = !isRegistration; password = ""; message = null; error = false }) {
                        Text(if (isRegistration) localizedText(LocalAppLanguage.current, "Ich habe bereits ein Konto – anmelden") else localizedText(LocalAppLanguage.current, "Neu bei KinderKomPass? Elternkonto erstellen"), color = Turquoise, fontWeight = FontWeight.SemiBold)
                    }
                    message?.let { Text(localizedText(LocalAppLanguage.current, it), color = if (error) Color(0xFFB3261E) else Turquoise) }
                }
            }
        }
    }
}
