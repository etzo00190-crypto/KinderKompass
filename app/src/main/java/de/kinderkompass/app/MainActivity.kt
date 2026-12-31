package de.kinderkompass.app

import android.os.Bundle
import android.os.Build
import android.Manifest
import androidx.activity.result.contract.ActivityResultContracts
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult

import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import androidx.fragment.app.FragmentActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.RoundedCornerShape
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import com.google.android.gms.tasks.Tasks

private var analyticsLaunchTrackedForUser: String? = null

private fun analyticsInstallationId(context: Context): String {
    val prefs = context.getSharedPreferences("kinderkompass_analytics", Context.MODE_PRIVATE)
    return prefs.getString("installation_id", null) ?: java.util.UUID.randomUUID().toString().also {
        prefs.edit().putString("installation_id", it).apply()
    }
}

private fun trackFeatureUsage(scope: CoroutineScope, context: Context, token: String?, eventType: String) {
    if (token.isNullOrBlank()) return
    scope.launch {
        try {
            SupabaseData.recordAppFeatureUsageEvent(token, eventType, analyticsInstallationId(context))
        } catch (_: Exception) {
            // Nutzungsstatistik darf die eigentliche Aktion niemals blockieren.
        }
    }
}

private val Navy = Color(0xFF53658F)
private val Turquoise = Color(0xFFD58ABC)
private val SoftBackground = Color(0xFFF7F6FA)
private val Muted = Color(0xFF817B91)
private val PaleGreen = Color(0xFFECEAF7)
private val Sand = Color(0xFFF3EEF7)

private fun hasValidatedInternet(context: Context): Boolean {
    val manager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val network = manager.activeNetwork ?: return false
    val capabilities = manager.getNetworkCapabilities(network) ?: return false
    return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private data class TabItem(val title: String, val icon: androidx.compose.ui.graphics.vector.ImageVector)
internal data class TaskItem(val id: String, val title: String, val due: String, val assignedTo: String, val done: Boolean = false, val assignedToId: String? = null, val childId: String? = null, val recurrence: String = "none")
internal data class CalendarEntry(val id: String, val title: String, val date: String, val note: String, val childId: String? = null, val recurrence: String = "none")
internal data class DocumentItem(val id: String, val title: String, val note: String, val previousNote: String = "", val changeSummary: String = "", val childId: String? = null, val storagePath: String? = null)
internal data class DeletedRecord(val type: String, val id: String)

private fun buildConflictDetails(
    localTasks: List<TaskItem>, cloudTasks: List<TaskItem>,
    localEvents: List<CalendarEntry>, cloudEvents: List<CalendarEntry>,
    localDocuments: List<DocumentItem>, cloudDocuments: List<DocumentItem>,
    localDeleted: List<DeletedRecord>, cloudDeleted: List<DeletedRecord>
): List<String> = buildList {
    fun field(label: String, localValue: String, cloudValue: String) {
        if (localValue != cloudValue) add("  $label\n  Lokal: $localValue\n  Cloud: $cloudValue")
    }
    val localTaskMap = localTasks.associateBy { it.id }
    val cloudTaskMap = cloudTasks.associateBy { it.id }
    (localTaskMap.keys + cloudTaskMap.keys).toSortedSet().forEach { id ->
        val local = localTaskMap[id]
        val cloud = cloudTaskMap[id]
        when {
            local != null && cloud == null -> add("AUFGABE · Nur lokal vorhanden\n${local.title}")
            local == null && cloud != null -> add("AUFGABE · Nur in der Cloud vorhanden\n${cloud.title}")
            local != null && cloud != null -> {
                val start = size
                field("Titel", local.title, cloud.title)
                field("Fällig am", local.due.ifBlank { "Kein Datum" }, cloud.due.ifBlank { "Kein Datum" })
                field("Zuständig", local.assignedTo, cloud.assignedTo)
                field("Erledigt", if (local.done) "Ja" else "Nein", if (cloud.done) "Ja" else "Nein")
                field("Kind-ID", local.childId.orEmpty(), cloud.childId.orEmpty())
                if (size > start) add(start, "AUFGABE · ${local.title}")
            }
        }
    }
    val localEventMap = localEvents.associateBy { it.id }
    val cloudEventMap = cloudEvents.associateBy { it.id }
    (localEventMap.keys + cloudEventMap.keys).toSortedSet().forEach { id ->
        val local = localEventMap[id]
        val cloud = cloudEventMap[id]
        when {
            local != null && cloud == null -> add("TERMIN · Nur lokal vorhanden\n${local.title}")
            local == null && cloud != null -> add("TERMIN · Nur in der Cloud vorhanden\n${cloud.title}")
            local != null && cloud != null -> {
                val start = size
                field("Titel", local.title, cloud.title)
                field("Datum", local.date, cloud.date)
                field("Notiz", local.note.ifBlank { "Keine Notiz" }, cloud.note.ifBlank { "Keine Notiz" })
                field("Kind-ID", local.childId.orEmpty(), cloud.childId.orEmpty())
                if (size > start) add(start, "TERMIN · ${local.title}")
            }
        }
    }
    val localDocumentMap = localDocuments.associateBy { it.id }
    val cloudDocumentMap = cloudDocuments.associateBy { it.id }
    (localDocumentMap.keys + cloudDocumentMap.keys).toSortedSet().forEach { id ->
        val local = localDocumentMap[id]
        val cloud = cloudDocumentMap[id]
        when {
            local != null && cloud == null -> add("DOKUMENT · Nur lokal vorhanden\n${local.title}\n${local.note.take(180)}")
            local == null && cloud != null -> add("DOKUMENT · Nur in der Cloud vorhanden\n${cloud.title}\n${cloud.note.take(180)}")
            local != null && cloud != null -> {
                val start = size
                field("Titel", local.title, cloud.title)
                field("Inhalt", local.note.take(240), cloud.note.take(240))
                field("Kind-ID", local.childId.orEmpty(), cloud.childId.orEmpty())
                if (size > start) add(start, "DOKUMENT · ${local.title}")
            }
        }
    }
    val localDeleteSet = localDeleted.map { "${it.type}:${it.id}" }.toSet()
    val cloudDeleteSet = cloudDeleted.map { "${it.type}:${it.id}" }.toSet()
    (localDeleteSet + cloudDeleteSet).sorted().forEach { key ->
        if ((key in localDeleteSet) != (key in cloudDeleteSet)) {
            add("LÖSCHUNG · $key\nLokal: ${if (key in localDeleteSet) "Löschung vorgemerkt" else "Aktiv"}\nCloud: ${if (key in cloudDeleteSet) "Gelöscht" else "Aktiv"}")
        }
    }
}

private object LocalStore {
    private const val PREFS = "kinderkompass_local_data"
    private const val TASKS = "tasks"
    private const val EVENTS = "events"
    private const val DOCUMENTS = "documents"
    private const val CHILDREN = "children"
    private const val DELETED = "deleted_records"
    private const val SYNC_CONFLICT = "sync_conflict_pending"
    private const val SYNC_PENDING = "sync_pending"
    private const val AUTH_SESSION = "auth_session"
    private const val KEY_ALIAS = "KinderKomPassLocalDataKeyV1"
    private const val MIGRATED = "__encrypted_v1"
    private const val ENCRYPTION_VERSION = "__encryption_version"
    private const val ENCRYPTED_PREFIX_V1 = "enc:v1:"
    private const val ENCRYPTED_PREFIX = "enc:v2:"
    private val migrationLock = Any()

    // AES-256-GCM mit einem nicht exportierbaren Schlüssel im Android Keystore.
    private fun existingEncryptionKey(): SecretKey? {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return keyStore.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun encryptionKeyForWriting(): SecretKey {
        existingEncryptionKey()?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }

    // Jeder Datensatz ist zusätzlich an seinen Prefs-Schlüssel gebunden (AEAD-AAD).
    private fun encryptValue(value: String, storageKey: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKeyForWriting())
        cipher.updateAAD(storageKey.toByteArray(Charsets.UTF_8))
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        return ENCRYPTED_PREFIX + Base64.encodeToString(cipher.iv + encrypted, Base64.NO_WRAP)
    }

    private fun decryptLegacyValue(value: String): String {
        val combined = Base64.decode(value.removePrefix(ENCRYPTED_PREFIX_V1), Base64.NO_WRAP)
        if (combined.size <= 12) throw IllegalStateException("Verschlüsselte lokale Daten sind beschädigt.")
        val key = existingEncryptionKey()
            ?: throw IllegalStateException("Der lokale Sicherheitsschlüssel fehlt. Die verschlüsselten Daten bleiben unverändert erhalten.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, combined.copyOfRange(0, 12)))
        return String(cipher.doFinal(combined.copyOfRange(12, combined.size)), Charsets.UTF_8)
    }

    private fun decryptValue(value: String, storageKey: String): String {
        if (!value.startsWith(ENCRYPTED_PREFIX)) throw IllegalStateException("Lokale Daten sind nicht im aktuellen Sicherheitsformat verschlüsselt.")
        val combined = Base64.decode(value.removePrefix(ENCRYPTED_PREFIX), Base64.NO_WRAP)
        if (combined.size <= 12) throw IllegalStateException("Verschlüsselte lokale Daten sind beschädigt.")
        val key = existingEncryptionKey()
            ?: throw IllegalStateException("Der lokale Sicherheitsschlüssel fehlt. Die verschlüsselten Daten bleiben unverändert erhalten.")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, combined.copyOfRange(0, 12)))
        cipher.updateAAD(storageKey.toByteArray(Charsets.UTF_8))
        return String(cipher.doFinal(combined.copyOfRange(12, combined.size)), Charsets.UTF_8)
    }

    // Bestehende Klartextdaten werden beim ersten Zugriff verschlüsselt übernommen.
    // Bei einem Fehler wird kein Klartext-Fallback verwendet.
    private fun prefs(context: Context): SharedPreferences {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        synchronized(migrationLock) {
            if (prefs.getInt(ENCRYPTION_VERSION, 1) < 2) {
                val editor = prefs.edit()
                prefs.all.forEach { (key, value) ->
                    if (key == MIGRATED || key == ENCRYPTION_VERSION) return@forEach
                    val plain = when (value) {
                        is String -> when {
                            value.startsWith(ENCRYPTED_PREFIX) -> null
                            value.startsWith(ENCRYPTED_PREFIX_V1) -> decryptLegacyValue(value)
                            else -> value
                        }
                        is Boolean -> value.toString()
                        else -> null
                    }
                    if (plain != null) editor.putString(key, encryptValue(plain, key))
                }
                editor.putBoolean(MIGRATED, true)
                editor.putInt(ENCRYPTION_VERSION, 2)
                if (!editor.commit()) throw IllegalStateException("Lokale Daten konnten nicht sicher gespeichert werden.")
            }
        }
        return prefs
    }

    private fun backupKey(key: String) = "__safe_backup_v1__:$key"
    private fun damagedKey(key: String) = "__damaged_value_v1__:$key"

    // Vor jedem Überschreiben wird der bisherige, erfolgreich geprüfte Ciphertext gesichert.
    // Bei Listen werden aus der Sicherung bereits gelöschte Einträge entfernt, damit
    // eine spätere Wiederherstellung keine bewusst gelöschten Familieninformationen zurückbringt.
    private fun putWithBackup(editor: SharedPreferences.Editor, prefs: SharedPreferences, key: String, value: String) {
        val previous = prefs.getString(key, null)
        if (previous != null) {
            val previousPlain = decryptValue(previous, key) // Niemals einen unlesbaren Datensatz überschreiben.
            val safeBackup = try {
                val oldArray = JSONArray(previousPlain)
                val newArray = JSONArray(value)
                val retainedIds = (0 until newArray.length())
                    .mapNotNull { newArray.optJSONObject(it)?.optString("id")?.takeIf(String::isNotBlank) }
                    .toSet()
                JSONArray().apply {
                    for (index in 0 until oldArray.length()) {
                        val item = oldArray.optJSONObject(index) ?: continue
                        if (item.optString("id") in retainedIds) put(item)
                    }
                }.toString()
            } catch (_: Exception) {
                previousPlain
            }
            editor.putString(backupKey(key), encryptValue(safeBackup, key))
        }
        editor.putString(key, encryptValue(value, key))
        editor.remove(damagedKey(key))
    }

    private fun readValue(context: Context, key: String): String? {
        val prefs = prefs(context)
        val current = prefs.getString(key, null) ?: return null
        try {
            return decryptValue(current, key)
        } catch (currentError: Exception) {
            val backup = prefs.getString(backupKey(key), null) ?: throw currentError
            val recovered = try {
                decryptValue(backup, key)
            } catch (_: Exception) {
                throw currentError
            }
            // Beschädigten Originalwert für eine spätere Diagnose erhalten und
            // ausschließlich nach erfolgreicher Prüfung den letzten Stand wiederherstellen.
            // Beschädigte Altwerte nicht als Diagnosekopie behalten: Sie könnten
            // bereits gelöschte Familieninformationen enthalten.
            if (!prefs.edit().remove(damagedKey(key)).putString(key, backup).commit()) {
                throw IllegalStateException("Der geprüfte Sicherungsstand konnte nicht wiederhergestellt werden.", currentError)
            }
            return recovered
        }
    }

    private fun writeValue(context: Context, key: String, value: String) {
        val prefs = prefs(context)
        val editor = prefs.edit()
        putWithBackup(editor, prefs, key, value)
        if (!editor.commit()) throw IllegalStateException("Lokale Daten konnten nicht sicher gespeichert werden.")
    }

    fun loadTasks(context: Context, scope: String = "guest"): List<TaskItem> = read(context, scopedKey(scope, TASKS)) { o ->
        TaskItem(o.optString("id"), o.optString("title"), o.optString("due"), o.optString("assignedTo"), o.optBoolean("done"), o.optString("assignedToId").takeIf { it.isNotBlank() }, o.optString("childId").takeIf { it.isNotBlank() }, o.optString("recurrence", "none"))
    }

    fun loadEvents(context: Context, scope: String = "guest"): List<CalendarEntry> = read(context, scopedKey(scope, EVENTS)) { o ->
        CalendarEntry(o.optString("id"), o.optString("title"), o.optString("date"), o.optString("note"), o.optString("childId").takeIf { it.isNotBlank() }, o.optString("recurrence", "none"))
    }

    fun loadDocuments(context: Context, scope: String = "guest"): List<DocumentItem> = read(context, scopedKey(scope, DOCUMENTS)) { o ->
        DocumentItem(o.optString("id"), o.optString("title"), o.optString("note"), o.optString("previousNote"), o.optString("changeSummary"), o.optString("childId").takeIf { it.isNotBlank() }, o.optString("storagePath").takeIf { it.isNotBlank() })
    }

    fun loadChildren(context: Context, scope: String = "guest"): List<ChildProfile> = read(context, scopedKey(scope, CHILDREN)) { o ->
        ChildProfile(o.optString("id"), o.optString("firstName"), o.optString("schoolOrDaycare"), o.optBoolean("archived"))
    }

    fun loadDeleted(context: Context, scope: String = "guest"): List<DeletedRecord> = read(context, scopedKey(scope, DELETED)) { o -> DeletedRecord(o.optString("type"), o.optString("id")) }

    fun loadSyncConflict(context: Context, scope: String): Boolean =
        readValue(context, scopedKey(scope, SYNC_CONFLICT))?.toBooleanStrictOrNull() ?: false

    fun saveSyncConflict(context: Context, scope: String, pending: Boolean) =
        writeValue(context, scopedKey(scope, SYNC_CONFLICT), pending.toString())

    fun loadSyncPending(context: Context, scope: String): Boolean =
        readValue(context, scopedKey(scope, SYNC_PENDING))?.toBooleanStrictOrNull() ?: false

    fun saveSyncPending(context: Context, scope: String, pending: Boolean) =
        writeValue(context, scopedKey(scope, SYNC_PENDING), pending.toString())

    fun saveSession(context: Context, email: String, accessToken: String, refreshToken: String, userId: String) {
        require(email.isNotBlank() && accessToken.isNotBlank() &&
            refreshToken.isNotBlank() && userId.isNotBlank()) {
            "Eine unvollständige Sitzung darf nicht gespeichert werden."
        }
        val session = JSONObject().put("email", email).put("accessToken", accessToken)
            .put("refreshToken", refreshToken).put("userId", userId).toString()
        // Refresh-Tokens werden rotiert und sind danach nicht mehr als Sicherungskopie
        // sinnvoll. Sitzung direkt verschlüsselt speichern und alte Token-Kopien entfernen.
        val editor = prefs(context).edit()
            .putString(AUTH_SESSION, encryptValue(session, AUTH_SESSION))
            .remove(backupKey(AUTH_SESSION))
            .remove(damagedKey(AUTH_SESSION))
        if (!editor.commit()) {
            throw IllegalStateException("Die verschlüsselte Sitzung konnte nicht sicher gespeichert werden.")
        }
    }

    fun loadSession(context: Context): JSONObject? =
        readValue(context, AUTH_SESSION)?.let { JSONObject(it) }

    fun clearSession(context: Context) {
        // Auch verschlüsselte Sicherungs- und Diagnosekopien enthalten Refresh-Tokens.
        // Beim Abmelden müssen deshalb alle drei Speicherorte entfernt werden.
        if (!prefs(context).edit()
                .remove(AUTH_SESSION)
                .remove(backupKey(AUTH_SESSION))
                .remove(damagedKey(AUTH_SESSION))
                .commit()) {
            throw IllegalStateException("Die lokale Sitzung konnte nicht sicher gelöscht werden.")
        }
    }

    fun save(context: Context, tasks: List<TaskItem>, events: List<CalendarEntry>, documents: List<DocumentItem>, deleted: List<DeletedRecord>, scope: String = "guest", children: List<ChildProfile> = emptyList()) {
        val prefs = prefs(context)
        val editor = prefs.edit()
        val taskKey = scopedKey(scope, TASKS)
        val eventKey = scopedKey(scope, EVENTS)
        val documentKey = scopedKey(scope, DOCUMENTS)
        val deletedKey = scopedKey(scope, DELETED)
        val childrenKey = scopedKey(scope, CHILDREN)
        val pendingKey = scopedKey(scope, SYNC_PENDING)
        putWithBackup(editor, prefs, taskKey, JSONArray().apply { tasks.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("due", it.due).put("assignedTo", it.assignedTo).put("done", it.done).put("assignedToId", it.assignedToId).put("childId", it.childId).put("recurrence", it.recurrence)) } }.toString())
        putWithBackup(editor, prefs, eventKey, JSONArray().apply { events.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("date", it.date).put("note", it.note).put("childId", it.childId).put("recurrence", it.recurrence)) } }.toString())
        putWithBackup(editor, prefs, documentKey, JSONArray().apply { documents.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("note", it.note).put("previousNote", it.previousNote) .put("changeSummary", it.changeSummary).put("childId", it.childId).put("storagePath", it.storagePath)) } }.toString())
        putWithBackup(editor, prefs, deletedKey, JSONArray().apply { deleted.forEach { put(JSONObject().put("type", it.type).put("id", it.id)) } }.toString())
        putWithBackup(editor, prefs, childrenKey, JSONArray().apply { children.forEach { put(JSONObject().put("id", it.id).put("firstName", it.firstName).put("schoolOrDaycare", it.schoolOrDaycare).put("archived", it.archived)) } }.toString())
        putWithBackup(editor, prefs, pendingKey, scope.startsWith("family:").toString())
        // Sicherungen und neue Werte werden gemeinsam atomar bestätigt.
        val saved = editor.commit()
        if (!saved) throw IllegalStateException("Lokale Daten konnten nicht gespeichert werden. Die Synchronisierung wurde angehalten.")
    }

    private fun scopedKey(scope: String, key: String): String = if (scope == "guest") key else "${scope}__$key"

    private fun <T> read(context: Context, key: String, mapper: (JSONObject) -> T): List<T> {
        val raw = readValue(context, key) ?: return emptyList()
        return try {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { index ->
                val item = array.optJSONObject(index) ?: return@mapNotNull null
                mapper(item)
            }
        } catch (error: Exception) {
            // Auch formal gültiger Ciphertext kann einen beschädigten JSON-Inhalt enthalten.
            // In diesem Fall den letzten Sicherungsstand unabhängig prüfen und wiederherstellen.
            val prefs = prefs(context)
            val backup = prefs.getString(backupKey(key), null)
            if (backup != null) {
                try {
                    val backupRaw = decryptValue(backup, key)
                    val backupArray = JSONArray(backupRaw)
                    val recovered = (0 until backupArray.length()).mapNotNull { index ->
                        val item = backupArray.optJSONObject(index) ?: return@mapNotNull null
                        mapper(item)
                    }
                    val editor = prefs.edit()
                    // Keine Diagnosekopie des beschädigten Werts behalten.
                    editor.remove(damagedKey(key))
                    editor.putString(key, backup)
                    if (!editor.commit()) throw IllegalStateException("Der geprüfte Sicherungsstand konnte nicht wiederhergestellt werden.")
                    return recovered
                } catch (recoveryError: Exception) {
                    throw IllegalStateException(
                        "Lokale Daten konnten nicht gelesen werden. Der Sicherungsstand war ebenfalls nicht vollständig lesbar; die gespeicherten Daten wurden nicht gelöscht.",
                        error
                    )
                }
            }
            throw IllegalStateException(
                "Lokale Daten konnten nicht gelesen werden. Sie wurden zum Schutz vor Datenverlust nicht zurückgesetzt.",
                error
            )
        }
    }
}

class MainActivity : FragmentActivity() {
    private var authenticationInProgress = false
    private val accessGranted = mutableStateOf(false)
    private val recoveryUri = mutableStateOf<Uri?>(null)
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        recoveryUri.value = intent.data?.takeIf { it.scheme == "kinderkompass" && it.host == "auth" && it.path == "/reset" }
    }
    override fun onResume() {
        super.onResume()
        val lockEnabled = getSharedPreferences("kinderkompass_security", Context.MODE_PRIVATE)
            .getBoolean("app_lock_enabled", false)
        if (!lockEnabled) {
            accessGranted.value = true
        } else if (!accessGranted.value) {
            authenticateAppAccess()
        }
    }

    override fun onStop() {
        super.onStop()
        if (getSharedPreferences("kinderkompass_security", Context.MODE_PRIVATE)
                .getBoolean("app_lock_enabled", false)) {
            accessGranted.value = false
        }
    }

    private fun authenticateAppAccess() {
        if (authenticationInProgress) return
        val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        val manager = BiometricManager.from(this)
        if (manager.canAuthenticate(authenticators) != BiometricManager.BIOMETRIC_SUCCESS) {
            // Keine Displaysperre eingerichtet: App nicht aussperren, sondern die App-Sperre
            // deaktivieren. Sie kann nach Einrichtung einer Geräte-PIN wieder aktiviert werden.
            authenticationInProgress = false
            getSharedPreferences("kinderkompass_security", Context.MODE_PRIVATE)
                .edit().putBoolean("app_lock_enabled", false).apply()
            accessGranted.value = true
            return
        }
        authenticationInProgress = true
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    authenticationInProgress = false
                    accessGranted.value = true
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    authenticationInProgress = false
                    finish()
                }
                override fun onAuthenticationFailed() {
                    // Fehlversuch: Die Systemabfrage bleibt für einen weiteren Versuch geöffnet.
                }
            })
        val english = AppLanguage.load(this) == AppLanguage.ENGLISH
        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle(if (english) "Unlock JADENORA Kids" else "JADENORA Kids entsperren")
            .setSubtitle(if (english) "Confirm your identity with fingerprint or device PIN." else "Bestätige deine Identität mit Fingerabdruck oder Geräte-PIN.")
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(info)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Schützt sensible Familieninhalte vor Screenshots, Bildschirmaufnahmen und Vorschauen im App-Wechsler.
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_SECURE,
            android.view.WindowManager.LayoutParams.FLAG_SECURE
        )
        recoveryUri.value = intent?.data?.takeIf { it.scheme == "kinderkompass" && it.host == "auth" && it.path == "/reset" }
        // Familieninhalte erst nach erfolgreicher Entsperrung überhaupt erstellen.
        setContent {
            if (accessGranted.value) {
                val recovery = recoveryUri.value
                if (recovery != null) {
                    RecoveryPasswordScreen(recovery) { result ->
                        val newAccess = result.accessToken ?: throw IllegalStateException("Anmeldung fehlgeschlagen.")
                        val newRefresh = result.refreshToken ?: throw IllegalStateException("Sitzung konnte nicht gespeichert werden.")
                        val newUserId = result.userId ?: throw IllegalStateException("Elternkonto konnte nicht bestätigt werden.")
                        LocalStore.saveSession(this, result.email, newAccess, newRefresh, newUserId)
                        recoveryUri.value = null
                    }
                } else {
                    KinderkompassApp()
                }
            } else {
                Surface(modifier = Modifier.fillMaxSize()) {}
            }
        }
    }
}

@Composable
private fun KinderkompassApp() {
    val context = LocalContext.current
    var appLanguage by remember { mutableStateOf(AppLanguage.load(context)) }
    CompositionLocalProvider(LocalAppLanguage provides appLanguage) {
    val tabs = listOf(
        TabItem(appText(appLanguage, "Start", "Home"), Icons.Default.Home),
        TabItem(appText(appLanguage, "Aufgaben", "Tasks"), Icons.Default.CheckCircle),
        TabItem(appText(appLanguage, "Kalender", "Calendar"), Icons.Default.CalendarMonth),
        TabItem(appText(appLanguage, "Familie", "Family"), Icons.Default.People),
        TabItem(appText(appLanguage, "Mehr", "More"), Icons.Default.Menu)
    )
    var selected by remember { mutableIntStateOf(0) }
    var moreSection by remember { mutableStateOf("Übersicht") }
    var pendingHomePhotoImport by remember { mutableStateOf(false) }
    var signedInEmail by remember { mutableStateOf<String?>(null) }
    var accessToken by remember { mutableStateOf<String?>(null) }
    var refreshToken by remember { mutableStateOf<String?>(null) }
    var userId by remember { mutableStateOf<String?>(null) }
    var familyId by remember { mutableStateOf<String?>(null) }
    var syncReady by remember { mutableStateOf(false) }
    var isOnline by remember { mutableStateOf(false) }
    var syncError by remember { mutableStateOf<String?>(null) }
    var syncFailureDiagnostic by remember { mutableStateOf<String?>(null) }
    var syncQuotaBlocked by remember { mutableStateOf(false) }
    var syncQuotaBlockedPeriod by remember { mutableStateOf<String?>(null) }
    var familyRefresh by remember { mutableIntStateOf(0) }
    var familyMembers by remember { mutableStateOf<List<ParentMember>>(emptyList()) }
    var localChangesPending by remember { mutableStateOf(false) }
    var syncConflictPending by remember { mutableStateOf(false) }
    var showConflictDialog by remember { mutableStateOf(false) }
    var conflictCloudTasks by remember { mutableStateOf<List<TaskItem>>(emptyList()) }
    var conflictCloudEvents by remember { mutableStateOf<List<CalendarEntry>>(emptyList()) }
    var conflictCloudDocuments by remember { mutableStateOf<List<DocumentItem>>(emptyList()) }
    var conflictCloudDeleted by remember { mutableStateOf<List<DeletedRecord>>(emptyList()) }
    var conflictCloudChildren by remember { mutableStateOf<List<ChildProfile>>(emptyList()) }
    var conflictCloudMembers by remember { mutableStateOf<List<ParentMember>>(emptyList()) }
    var syncRetry by remember { mutableIntStateOf(0) }
    var activeLocalScope by remember { mutableStateOf("guest") }
    var developerStatsAvailable by remember { mutableStateOf(false) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    fun requestNotificationPermissionForFirstReminder() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            val prefs = context.getSharedPreferences("kinderkompass_notifications", Context.MODE_PRIVATE)
            if (!prefs.getBoolean("permission_requested", false)) {
                prefs.edit().putBoolean("permission_requested", true).apply()
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    val latestLocalChangesPending by rememberUpdatedState(localChangesPending)
    val conflictScope = rememberCoroutineScope()
    val tasks = remember { mutableStateListOf<TaskItem>().apply { addAll(LocalStore.loadTasks(context, "guest")) } }
    val events = remember { mutableStateListOf<CalendarEntry>().apply { addAll(LocalStore.loadEvents(context, "guest")) } }
    val documents = remember { mutableStateListOf<DocumentItem>().apply { addAll(LocalStore.loadDocuments(context, "guest")) } }
    val deletedRecords = remember { mutableStateListOf<DeletedRecord>().apply { addAll(LocalStore.loadDeleted(context, "guest")) } }
    val children = remember { mutableStateListOf<ChildProfile>().apply { addAll(LocalStore.loadChildren(context, "guest")) } }

    // Gespeicherte Sitzung laden. Netzwerkfehler dürfen niemals zur Löschung
    // des lokal gespeicherten Refresh-Tokens führen: bei Fehlern wird später erneut versucht.
    LaunchedEffect(context) {
        while (true) {
            try {
                val saved = LocalStore.loadSession(context)
                if (saved == null) break
                val email = saved.optString("email")
                val oldRefresh = saved.optString("refreshToken")
                val id = saved.optString("userId")
                if (email.isBlank() || oldRefresh.isBlank() || id.isBlank()) {
                    // Unvollständige Daten nicht automatisch löschen; Anmeldung bleibt gesperrt.
                    break
                }
                val renewed = SupabaseAuth.refreshSession(oldRefresh, email, id)
                val newAccess = renewed.accessToken ?: throw IllegalStateException("Die Sitzung konnte nicht erneuert werden.")
                val newRefresh = renewed.refreshToken ?: throw IllegalStateException("Der neue Sitzungsschlüssel fehlt.")
                val renewedId = renewed.userId ?: id
                LocalStore.saveSession(context, renewed.email, newAccess, newRefresh, renewedId)
                signedInEmail = renewed.email
                accessToken = newAccess
                refreshToken = newRefresh
                userId = renewedId
                break
            } catch (_: Exception) {
                // Verbindung/Server vorübergehend nicht erreichbar: Sitzung sicher behalten.
                delay(30_000L)
            }
        }
    }

    // Supabase-Sitzungen regelmäßig erneuern. Bei Fehlern bleiben Anmeldung und
    // verschlüsselte Sitzung erhalten; der Vorgang wird nach kurzer Pause wiederholt.
    LaunchedEffect(refreshToken) {
        var currentRefresh = refreshToken ?: return@LaunchedEffect
        while (true) {
            delay(45 * 60 * 1000L)
            try {
                val email = signedInEmail ?: return@LaunchedEffect
                val id = userId ?: return@LaunchedEffect
                val renewed = SupabaseAuth.refreshSession(currentRefresh, email, id)
                val newAccess = renewed.accessToken ?: throw IllegalStateException("Die Sitzung konnte nicht erneuert werden.")
                val newRefresh = renewed.refreshToken ?: throw IllegalStateException("Der neue Sitzungsschlüssel fehlt.")
                val renewedId = renewed.userId ?: id
                LocalStore.saveSession(context, renewed.email, newAccess, newRefresh, renewedId)
                currentRefresh = newRefresh
                signedInEmail = renewed.email
                accessToken = newAccess
                refreshToken = newRefresh
                userId = renewedId
                return@LaunchedEffect
            } catch (_: Exception) {
                // Keinen möglicherweise noch gültigen Refresh-Token verwerfen.
                while (true) {
                    delay(30_000L)
                    try {
                        val email = signedInEmail ?: return@LaunchedEffect
                        val id = userId ?: return@LaunchedEffect
                        val renewed = SupabaseAuth.refreshSession(currentRefresh, email, id)
                        val newAccess = renewed.accessToken ?: throw IllegalStateException("Die Sitzung konnte nicht erneuert werden.")
                        val newRefresh = renewed.refreshToken ?: throw IllegalStateException("Der neue Sitzungsschlüssel fehlt.")
                        val renewedId = renewed.userId ?: id
                        LocalStore.saveSession(context, renewed.email, newAccess, newRefresh, renewedId)
                        currentRefresh = newRefresh
                        signedInEmail = renewed.email
                        accessToken = newAccess
                        refreshToken = newRefresh
                        userId = renewedId
                        return@LaunchedEffect
                    } catch (_: Exception) {
                        // Weiter versuchen; lokale Sitzung bleibt unverändert erhalten.
                    }
                }
            }
        }
    }
    // Referenzstand der letzten bestätigten Cloud-/Lokalsynchronisierung.
    // Nur Abweichungen davon werden hochgeladen.
    var syncedTasks by remember { mutableStateOf(tasks.toList()) }
    var syncedEvents by remember { mutableStateOf(events.toList()) }
    var syncedDocuments by remember { mutableStateOf(documents.toList()) }

    // Datenschutzarme Nutzungszählung: nur App-Start und erste Installation,
    // ohne Inhalte, Namen, Dokumentdaten oder Familienkennungen zu übertragen.
    LaunchedEffect(accessToken, userId) {
        developerStatsAvailable = false
        val token = accessToken
        if (!token.isNullOrBlank() && !userId.isNullOrBlank()) {
            try {
                SupabaseData.loadAppAnalyticsSummary(token)
                developerStatsAvailable = true
            } catch (_: Exception) {
                developerStatsAvailable = false
            }
        }
    }

    LaunchedEffect(context, accessToken, userId) {
        val token = accessToken
        val currentUserId = userId
        if (token.isNullOrBlank() || currentUserId.isNullOrBlank()) {
            analyticsLaunchTrackedForUser = null
        } else if (analyticsLaunchTrackedForUser != currentUserId) {
            val analyticsPrefs = context.getSharedPreferences("kinderkompass_analytics", Context.MODE_PRIVATE)
            val installationId = analyticsInstallationId(context)
            try {
                if (!analyticsPrefs.getBoolean("install_reported", false)) {
                    SupabaseData.recordAppAnalyticsEvent(token, "app_install", installationId)
                    analyticsPrefs.edit().putBoolean("install_reported", true).apply()
                }
                SupabaseData.recordAppAnalyticsEvent(token, "app_open", installationId)
                analyticsLaunchTrackedForUser = currentUserId
            } catch (_: Exception) {
                // Statistik darf Anmeldung, Synchronisierung oder App-Nutzung niemals blockieren.
                analyticsLaunchTrackedForUser = null
            }
        }
    }

    // Netzwerkstatus regelmäßig prüfen. Bei Rückkehr einer validierten Verbindung
    // werden fehlgeschlagene Ladevorgänge und lokale Warteschlangen automatisch angestoßen.
    LaunchedEffect(context, accessToken, userId, syncQuotaBlocked, syncQuotaBlockedPeriod) {
        var wasOnline = hasValidatedInternet(context)
        isOnline = wasOnline
        while (true) {
            delay(5_000)
            val onlineNow = hasValidatedInternet(context)
            isOnline = onlineNow
            val currentUsagePeriod = java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString()
            if (syncQuotaBlocked && syncQuotaBlockedPeriod != null && syncQuotaBlockedPeriod != currentUsagePeriod) {
                // Nach dem UTC-Monatswechsel das zuvor ausgeschöpfte Kontingent erneut versuchen.
                syncQuotaBlocked = false
                syncQuotaBlockedPeriod = null
                if (LocalStore.loadSyncPending(context, activeLocalScope)) {
                    localChangesPending = true
                    syncRetry++
                }
            }
            if (onlineNow && !wasOnline && !accessToken.isNullOrBlank() && !userId.isNullOrBlank()) {
                if (!syncReady || familyId.isNullOrBlank()) {
                    familyRefresh++
                } else if (!syncConflictPending && !syncQuotaBlocked && LocalStore.loadSyncPending(context, activeLocalScope)) {
                    localChangesPending = true
                    syncRetry++
                }
            }
            wasOnline = onlineNow
        }
    }

    LaunchedEffect(tasks.toList(), events.toList()) {
        val today = java.time.LocalDate.now()
        events.toList().forEach { event ->
            val eventDate = DateNormalizer.parse(event.date)
            if (event.recurrence != "none" && eventDate != null && eventDate.isBefore(today)) {
                var nextText = event.date
                var nextDate: java.time.LocalDate = eventDate
                while (!nextDate.isAfter(today)) {
                    nextText = nextRecurringDate(nextText, event.recurrence) ?: break
                    nextDate = DateNormalizer.parse(nextText) ?: break
                }
                val index = events.indexOfFirst { it.id == event.id }
                if (index >= 0 && nextDate.isAfter(today)) events[index] = event.copy(date = nextText)
            }
        }
        ReminderScheduler.schedule(context, tasks.toList(), events.toList())
    }

    LaunchedEffect(tasks.toList(), events.toList(), documents.toList(), deletedRecords.toList(), children.toList(), syncRetry, syncReady, familyId, syncConflictPending, syncQuotaBlocked) {
        LocalStore.save(context, tasks, events, documents, deletedRecords, activeLocalScope, children)
        if (syncReady && !syncConflictPending && accessToken != null && familyId != null && userId != null) {
            localChangesPending = true
            LocalStore.saveSyncPending(context, activeLocalScope, true)
            // Während der Sammelphase darf das Polling keine lokalen Änderungen ersetzen.
            delay(600)
            val taskSnapshot = tasks.toList()
            val eventSnapshot = events.toList()
            val documentSnapshot = documents.toList()
            val deletedSnapshot = deletedRecords.toList()
            val deletedTaskIds = deletedSnapshot.filter { it.type == "task" }.map { it.id }.toSet()
            val deletedEventIds = deletedSnapshot.filter { it.type == "event" }.map { it.id }.toSet()
            val deletedDocumentIds = deletedSnapshot.filter { it.type == "document" }.map { it.id }.toSet()

            // Keine vollständigen Listen hochladen: unveränderte alte Datensätze
            // dürfen neuere Änderungen des anderen Elternteils nicht überschreiben.
            val changedTasks = taskSnapshot.filter { item -> syncedTasks.none { it.id == item.id && it == item } && item.id !in deletedTaskIds }
            val changedEvents = eventSnapshot.filter { item -> syncedEvents.none { it.id == item.id && it == item } && item.id !in deletedEventIds }
            val changedDocuments = if (syncQuotaBlocked) emptyList() else documentSnapshot.filter { item -> syncedDocuments.none { it.id == item.id && it == item } && item.id !in deletedDocumentIds }
            try {
                if (changedTasks.isNotEmpty() || changedEvents.isNotEmpty() || changedDocuments.isNotEmpty() || deletedSnapshot.isNotEmpty()) {
                    SupabaseData.pushAll(accessToken!!, familyId!!, userId!!, changedTasks, changedEvents, changedDocuments, deletedSnapshot)
                }
                // Originaldateien erst nach bestätigter Datenbank-Löschung entfernen.
                val deletedDocumentPaths = syncedDocuments
                    .filter { it.id in deletedDocumentIds }
                    .mapNotNull { it.storagePath }
                    .distinct()
                deletedDocumentPaths.forEach { path ->
                    SupabaseData.deleteOriginalDocument(accessToken!!, path)
                }

                // Den exakten lokalen Snapshot als neue Basis übernehmen und Reihenfolge erhalten.
                // Änderungen, die während des Uploads dazukommen, bleiben dadurch als Differenz sichtbar.
                syncedTasks = taskSnapshot.filterNot { it.id in deletedTaskIds }
                syncedEvents = eventSnapshot.filterNot { it.id in deletedEventIds }
                syncedDocuments = documentSnapshot.filterNot { it.id in deletedDocumentIds }
                deletedRecords.removeAll { it in deletedSnapshot }
                syncError = null
                localChangesPending = tasks.toList() != syncedTasks ||
                    events.toList() != syncedEvents ||
                    documents.toList() != syncedDocuments ||
                    deletedRecords.isNotEmpty()
                LocalStore.saveSyncPending(context, activeLocalScope, localChangesPending)
            } catch (error: Exception) {
                LocalStore.saveSyncPending(context, activeLocalScope, true)
                syncError = error.message ?: "Synchronisierung fehlgeschlagen."
                if (error is FamilyUsageLimitReached) {
                    // Ein ausgeschöpftes Monatskontingent ist kein Netzwerkfehler:
                    // Dokumente lokal behalten, aber nicht in einer Retry-Schleife erneut senden.
                    syncQuotaBlocked = true
                    syncQuotaBlockedPeriod = java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString()
                    localChangesPending = true
                    LocalStore.saveSyncPending(context, activeLocalScope, true)
                } else if (error is FamilyRecordConflict) {
                    // Konflikte nicht blind erneut senden: lokale Fassung bleibt erhalten,
                    // bis die Eltern den aktuellen Cloud-Stand neu geladen haben.
                    localChangesPending = false
                    syncConflictPending = true
                    LocalStore.saveSyncConflict(context, activeLocalScope, true)
                    // Das Nachladen übernimmt ein eigener Retry-Effekt. So bleibt ein erkannter
                    // Konflikt auch bei einem vorübergehenden Netzwerkausfall zuverlässig sichtbar.
                } else {
                    // Lokale Änderungen behalten und den Upload nach kurzer Pause erneut versuchen.
                    delay(5_000)
                    syncRetry++
                }
            }
        }
    }

    // Einen erkannten Konflikt so lange erneut laden, bis der Vergleich verfügbar ist.
    // Die lokale Fassung bleibt währenddessen gesperrt und wird nicht überschrieben.
    LaunchedEffect(accessToken, userId, familyId, syncConflictPending, showConflictDialog) {
        val token = accessToken
        val uid = userId
        val fid = familyId
        if (syncConflictPending && !showConflictDialog &&
            !token.isNullOrBlank() && !uid.isNullOrBlank() && !fid.isNullOrBlank()
        ) {
            while (syncConflictPending && !showConflictDialog) {
                try {
                    val cloud = SupabaseData.loadAll(token, fid, uid)
                    conflictCloudTasks = cloud.tasks
                    conflictCloudEvents = cloud.events
                    conflictCloudDocuments = cloud.documents
                    conflictCloudDeleted = cloud.deletedRecords
                    conflictCloudChildren = cloud.children
                    conflictCloudMembers = cloud.members
                    syncedTasks = cloud.tasks
                    syncedEvents = cloud.events
                    syncedDocuments = cloud.documents
                    showConflictDialog = true
                    syncError = null
                } catch (loadError: Exception) {
                    syncError = "Konflikt erkannt. Cloud-Stand wird erneut geladen: ${loadError.message ?: "Netzwerkfehler"}"
                    delay(5_000)
                }
            }
        }
    }

    // Regelmäßige Aktualisierung, solange die App geöffnet ist.
    LaunchedEffect(accessToken, userId, familyId, syncReady, syncConflictPending) {
        val token = accessToken
        val uid = userId
        val fid = familyId
        if (syncReady && !token.isNullOrBlank() && !uid.isNullOrBlank() && !fid.isNullOrBlank()) {
            while (true) {
                delay(20_000)
                if (!latestLocalChangesPending && !syncConflictPending) {
                    try {
                        val snapshot = SupabaseData.loadAll(token, fid, uid)
                        // Während des Cloud-Ladevorgangs können lokale Änderungen entstehen.
                        // Immer den aktuellen Zustand prüfen, nicht den beim Start des Pollings.
                        if (!latestLocalChangesPending && !syncConflictPending) {
                            familyMembers = snapshot.members
                            children.clear(); children.addAll(snapshot.children)
                            tasks.clear(); tasks.addAll(snapshot.tasks)
                            events.clear(); events.addAll(snapshot.events)
                            documents.clear(); documents.addAll(snapshot.documents)
                            syncedTasks = snapshot.tasks
                            syncedEvents = snapshot.events
                            syncedDocuments = snapshot.documents
                            syncError = null
                        }
                    } catch (error: Exception) {
                        syncError = error.message ?: "Aktualisierung der Familiendaten fehlgeschlagen."
                    }
                }
            }
        }
    }

    LaunchedEffect(accessToken, userId, familyRefresh) {
        syncReady = false
        syncConflictPending = false
        familyId = null
        familyMembers = emptyList()
        syncError = null
        syncFailureDiagnostic = null
        syncQuotaBlocked = false
        syncQuotaBlockedPeriod = null
        val token = accessToken
        val uid = userId
        if (!token.isNullOrBlank() && !uid.isNullOrBlank()) {
            // Während des Kontowechsels keine Daten des vorherigen Kontos anzeigen oder hochladen.
            activeLocalScope = "loading:$uid"
            tasks.clear()
            events.clear()
            documents.clear()
            deletedRecords.clear()
            children.clear()
            localChangesPending = false
            var syncStage = "Familienzugehörigkeit prüfen"
            try {
                val fid = SupabaseData.findFamily(token, uid)
                if (fid != null) {
                    val scope = "family:$fid"
                    syncStage = "Familiendaten laden"
                    val snapshot = SupabaseData.loadAll(token, fid, uid) { stage ->
                        syncStage = stage
                    }
                    activeLocalScope = scope
                    syncConflictPending = LocalStore.loadSyncConflict(context, scope)
                    val hasOfflineChanges = LocalStore.loadSyncPending(context, scope)
                    familyMembers = snapshot.members
                    children.clear(); children.addAll(snapshot.children)
                    if (syncConflictPending || hasOfflineChanges) {
                        // Bei einem offenen Konflikt lokale Fassungen laden und Cloud-Stand nur zum Vergleich vormerken.
                        tasks.clear(); tasks.addAll(LocalStore.loadTasks(context, scope))
                        events.clear(); events.addAll(LocalStore.loadEvents(context, scope))
                        documents.clear(); documents.addAll(LocalStore.loadDocuments(context, scope))
                        if (syncConflictPending) {
                            conflictCloudTasks = snapshot.tasks
                            conflictCloudEvents = snapshot.events
                            conflictCloudDocuments = snapshot.documents
                            conflictCloudDeleted = snapshot.deletedRecords
                            showConflictDialog = true
                        }
                        syncedTasks = snapshot.tasks
                        syncedEvents = snapshot.events
                        syncedDocuments = snapshot.documents
                        localChangesPending = hasOfflineChanges
                    } else {
                        tasks.clear(); tasks.addAll(snapshot.tasks)
                        events.clear(); events.addAll(snapshot.events)
                        documents.clear(); documents.addAll(snapshot.documents)
                    }
                    // Lokale, noch nicht bestätigte Löschmarkierungen dieser Familie bleiben erhalten.
                    deletedRecords.clear()
                    deletedRecords.addAll((snapshot.deletedRecords + LocalStore.loadDeleted(context, scope)).distinct())
                    val removedTasks = deletedRecords.filter { it.type == "task" }.map { it.id }.toSet()
                    val removedEvents = deletedRecords.filter { it.type == "event" }.map { it.id }.toSet()
                    val removedDocuments = deletedRecords.filter { it.type == "document" }.map { it.id }.toSet()
                    tasks.removeAll { it.id in removedTasks }
                    events.removeAll { it.id in removedEvents }
                    documents.removeAll { it.id in removedDocuments }
                    if (!syncConflictPending && !hasOfflineChanges) {
                        syncedTasks = tasks.toList()
                        syncedEvents = events.toList()
                        syncedDocuments = documents.toList()
                    }
                    familyId = fid
                } else {
                    // Konten ohne Familie erhalten einen eigenen lokalen Datenbereich.
                    val scope = "user:$uid"
                    activeLocalScope = scope
                    tasks.clear(); tasks.addAll(LocalStore.loadTasks(context, scope))
                    events.clear(); events.addAll(LocalStore.loadEvents(context, scope))
                    documents.clear(); documents.addAll(LocalStore.loadDocuments(context, scope))
                    children.clear(); children.addAll(LocalStore.loadChildren(context, scope))
                    deletedRecords.clear(); deletedRecords.addAll(LocalStore.loadDeleted(context, scope))
                    syncedTasks = tasks.toList()
                    syncedEvents = events.toList()
                    syncedDocuments = documents.toList()
                }
                if (activeLocalScope.startsWith("family:") && LocalStore.loadSyncPending(context, activeLocalScope)) {
                    localChangesPending = true
                }
                syncReady = true
            } catch (error: Exception) {
                // Bei Ladefehlern niemals lokale Daten in die Cloud zurückschreiben.
                syncError = error.message ?: "Familiendaten konnten nicht geladen werden."
                val safeMessage = error.message.orEmpty()
                syncFailureDiagnostic = if (safeMessage.startsWith("Das Originaldokument konnte nicht gelöscht werden (HTTP ")) {
                    "Diagnose: $syncStage (${safeMessage.substringAfterLast("(HTTP ").substringBefore(")")})"
                } else {
                    "Diagnose: $syncStage (${error.javaClass.simpleName})"
                }
                syncReady = false
            }
        }
    }

    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Turquoise,
            onPrimary = Color.White,
            primaryContainer = PaleGreen,
            onPrimaryContainer = Navy,
            secondary = Navy,
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFF1EDF7),
            onSecondaryContainer = Navy,
            tertiary = Color(0xFFE3A5D1),
            background = SoftBackground,
            onBackground = Navy,
            surface = Color.White,
            onSurface = Navy,
            surfaceVariant = PaleGreen,
            onSurfaceVariant = Muted,
            outline = Color(0xFFDCC9DD)
        ),
        shapes = MaterialTheme.shapes.copy(
            small = RoundedCornerShape(14.dp),
            medium = RoundedCornerShape(20.dp),
            large = RoundedCornerShape(26.dp)
        )
    ) {
        Scaffold(
            containerColor = SoftBackground,
            bottomBar = {
                Column {
                NavigationBar(
                    containerColor = Color.White,
                    contentColor = Navy,
                    tonalElevation = 8.dp
                ) {
                    tabs.forEachIndexed { index, tab ->
                        NavigationBarItem(
                            selected = selected == index,
                            onClick = { selected = index },
                            icon = { Icon(tab.icon, contentDescription = tab.title) },
                            label = { Text(tab.title, fontSize = 10.sp, fontWeight = if (selected == index) FontWeight.Bold else FontWeight.Medium) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Navy,
                                selectedTextColor = Navy,
                                indicatorColor = PaleGreen,
                                unselectedIconColor = Muted,
                                unselectedTextColor = Muted
                            )
                        )
                    }
                }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding)) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    KinderKompassLogo(Modifier.size(58.dp))
                    Spacer(Modifier.width(13.dp))
                    Column(Modifier.weight(1f)) {
                        Text(localizedText(LocalAppLanguage.current, "JADENORA KIDS"), color = Turquoise, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                        Text(if (selected == 4) moreSection else tabs[selected].title, color = Navy, fontSize = 28.sp, fontWeight = FontWeight.Bold)
                        if (signedInEmail != null) {
                            val status = when {
                                !isOnline -> "Offline · Änderungen bleiben lokal gespeichert"
                                syncConflictPending -> "Abgleich erforderlich · Lokale Daten geschützt"
                                syncQuotaBlocked -> "Monatslimit erreicht · Dokumente bleiben lokal gespeichert"
                                syncError != null -> "Synchronisierung pausiert · erneuter Versuch folgt"
                                localChangesPending -> "Änderungen werden synchronisiert …"
                                syncReady && familyId != null -> "Mit beiden Elternkonten synchronisiert"
                                !syncReady -> "Familiendaten werden geladen …"
                                else -> "Noch keine Familie verbunden"
                            }
                            Text(status, color = when {
                                !isOnline || syncConflictPending -> Color(0xFFB26A00)
                                syncError != null || syncQuotaBlocked -> MaterialTheme.colorScheme.error
                                else -> Muted
                            }, fontSize = 12.sp)
                            // Nur unsere ausdrücklich freigegebenen HTTP-Diagnosen anzeigen.
                            val safeSyncDiagnostic = syncError?.takeIf {
                                it.startsWith("Die Anmeldung ist beim Server nicht mehr gültig (HTTP ") ||
                                it.startsWith("Der Server verweigert den Zugriff auf die Familiendaten (HTTP ") ||
                                it.startsWith("Der angeforderte Synchronisationsdienst wurde nicht gefunden (HTTP ") ||
                                it.startsWith("Der Synchronisationsserver hat vorübergehend einen Fehler (HTTP ") ||
                                it.startsWith("Die Synchronisierung wurde vom Server abgelehnt (HTTP ")
                            }
                            val visibleDiagnostic = safeSyncDiagnostic ?: syncFailureDiagnostic
                            if (visibleDiagnostic != null) {
                                Text(visibleDiagnostic, color = MaterialTheme.colorScheme.error, fontSize = 11.sp)
                            }
                        }
                    }
                }
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    PagePlayIllustration(
                        page = if (selected == 4) moreSection else tabs[selected].title,
                        modifier = Modifier.fillMaxSize()
                    )
                    when (selected) {
                    0 -> HomeScreen(tasks, events, documents, onOpenTasks = { selected = 1 }, onOpenCalendar = { selected = 2 }, onOpenDocuments = { moreSection = "Dokumente"; selected = 4 }, onAddPhotos = { pendingHomePhotoImport = true; moreSection = "Dokumente"; selected = 4 })
                    1 -> TasksScreen(
                        tasks, familyMembers, children,
                        onAdd = { title, due, who, whoId, childId, recurrence ->
                            tasks.add(TaskItem(java.util.UUID.randomUUID().toString(), title, due, who, assignedToId = whoId, childId = childId, recurrence = recurrence))
                            trackFeatureUsage(conflictScope, context, accessToken, "task_created")
                            requestNotificationPermissionForFirstReminder()
                        },
                        onEdit = { updated ->
                            val i = tasks.indexOfFirst { it.id == updated.id }
                            if (i >= 0) tasks[i] = updated
                        },
                        onToggle = { id ->
                            val i = tasks.indexOfFirst { it.id == id }
                            if (i >= 0) {
                                val current = tasks[i]
                                val markDone = !current.done
                                tasks[i] = current.copy(done = markDone)
                                if (markDone && current.recurrence != "none") {
                                    nextRecurringDate(current.due, current.recurrence, appLanguage)?.let { next ->
                                        tasks.add(current.copy(id = java.util.UUID.randomUUID().toString(), due = next, done = false))
                                    }
                                }
                            }
                        },
                        onDelete = { id -> tasks.removeAll { it.id == id }; deletedRecords.add(DeletedRecord("task", id)) }
                    )
                    2 -> CalendarScreen(
                        events, children,
                        onAdd = { title, date, note, childId, recurrence ->
                            events.add(CalendarEntry(java.util.UUID.randomUUID().toString(), title, date, note, childId, recurrence))
                            trackFeatureUsage(conflictScope, context, accessToken, "calendar_event_created")
                            requestNotificationPermissionForFirstReminder()
                        },
                        onEdit = { updated -> events.indexOfFirst { it.id == updated.id }.takeIf { it >= 0 }?.let { events[it] = updated } },
                        onDelete = { id -> events.removeAll { it.id == id }; deletedRecords.add(DeletedRecord("event", id)) }
                    )
                    3 -> FamilyScreen(
                        signedInEmail = signedInEmail,
                        accessToken = accessToken,
                        familyId = familyId,
                        familyMembers = familyMembers,
                        children = children,
                        onAddChild = { firstName, school ->
                            val token = accessToken
                            val fid = familyId
                            if (!token.isNullOrBlank() && !fid.isNullOrBlank() &&
                                children.none { !it.archived && it.firstName.equals(firstName.trim(), ignoreCase = true) && it.schoolOrDaycare.equals(school.trim(), ignoreCase = true) }) {
                                conflictScope.launch {
                                    try {
                                        SupabaseData.addChild(token, fid, firstName, school)
                                        val refreshed = SupabaseData.loadAll(token, fid, userId.orEmpty())
                                        children.clear(); children.addAll(refreshed.children)
                                        syncError = null
                                    } catch (e: Exception) { syncError = e.message ?: "Kind konnte nicht gespeichert werden." }
                                }
                            }
                        },
                        onArchiveChild = { childId ->
                            val token = accessToken
                            val fid = familyId
                            if (!token.isNullOrBlank() && !fid.isNullOrBlank()) {
                                conflictScope.launch {
                                    try {
                                        SupabaseData.archiveChild(token, fid, childId)
                                        val refreshed = SupabaseData.loadAll(token, fid, userId.orEmpty())
                                        children.clear(); children.addAll(refreshed.children)
                                        syncError = null
                                    } catch (e: Exception) { syncError = e.message ?: "Kind konnte nicht archiviert werden." }
                                }
                            }
                        },
                        onSignedIn = { email, token, refresh, id ->
                            if (!email.isBlank() && !token.isNullOrBlank() && !refresh.isNullOrBlank() && id.isNotBlank()) {
                                LocalStore.saveSession(context, email, token, refresh, id)
                                signedInEmail = email
                                accessToken = token
                                refreshToken = refresh
                                userId = id
                            } else {
                                throw IllegalStateException("Die Anmeldung lieferte keine vollständigen Sitzungsdaten. Bitte versuche es erneut.")
                            }
                        },
                        onFamilyChanged = { familyRefresh++ },
                        canLeaveFamily = syncReady && !localChangesPending && !syncConflictPending,
                        onSignOut = {
                            LocalStore.clearSession(context)
                            signedInEmail = null
                            accessToken = null
                            refreshToken = null
                            userId = null
                            familyId = null
                            familyMembers = emptyList()
                            children.clear()
                            localChangesPending = false
                            syncReady = false
                            activeLocalScope = "guest"
                            tasks.clear(); tasks.addAll(LocalStore.loadTasks(context, "guest"))
                            events.clear(); events.addAll(LocalStore.loadEvents(context, "guest"))
                            documents.clear(); documents.addAll(LocalStore.loadDocuments(context, "guest"))
                            deletedRecords.clear(); deletedRecords.addAll(LocalStore.loadDeleted(context, "guest"))
                            children.clear(); children.addAll(LocalStore.loadChildren(context, "guest"))
                            syncedTasks = tasks.toList()
                            syncedEvents = events.toList()
                            syncedDocuments = documents.toList()
                        }
                    )
                    4 -> {
                        if (moreSection == "Übersicht") {
                            MoreHubScreen(
                                onDocuments = { moreSection = "Dokumente" },
                                onChildren = { moreSection = "Kinder" },
                                onStatistics = { moreSection = "Statistik" },
                                onDeveloperStatistics = { moreSection = "Entwicklerstatistik" },
                                showDeveloperStatistics = developerStatsAvailable,
                                onSecurity = { moreSection = "Sicherheit" },
                                onLanguage = { moreSection = "Sprache" },
                                onDataExport = { moreSection = "Datenexport" },
                                onImpressum = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://etzo00190-crypto.github.io/KinderKomPass/impressum.html"))) },
                                onDatenschutz = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://etzo00190-crypto.github.io/KinderKomPass/datenschutz.html"))) },
                                onAccountDeletion = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://etzo00190-crypto.github.io/KinderKomPass/konto-loeschen.html"))) }
                            )
                        } else {
                            Column(Modifier.fillMaxSize()) {
                                TextButton(onClick = { moreSection = "Übersicht" }, modifier = Modifier.padding(horizontal = 16.dp)) {
                                    Icon(Icons.Default.ArrowBack, contentDescription = null)
                                    Spacer(Modifier.width(6.dp))
                                    Text(localizedText(LocalAppLanguage.current, "Zurück zu Mehr"))
                                }
                                when (moreSection) {
                                    "Sprache" -> LanguageSettingsScreen(language = appLanguage, onLanguageChange = { selectedLanguage ->
                                        AppLanguage.save(context, selectedLanguage)
                                        appLanguage = selectedLanguage
                                    })
                                    "Dokumente" -> DocumentsScreen(
                                        documents = documents,
                                        pendingPhotoImport = pendingHomePhotoImport,
                                        onPhotoImportHandled = { pendingHomePhotoImport = false },
                                        children = children,
                                        onConsumeOcr = {
                                            val token = accessToken
                                            val fid = familyId
                                            if (!token.isNullOrBlank() && !fid.isNullOrBlank()) {
                                                SupabaseData.consumeFamilyOcrQuota(token, fid)
                                            } else {
                                                val month = java.time.YearMonth.now(java.time.ZoneOffset.UTC).toString()
                                                val prefs = context.getSharedPreferences("kinderkompass_usage", Context.MODE_PRIVATE)
                                                synchronized(prefs) {
                                                    val key = "guest_ocr_$month"
                                                    val used = prefs.getInt(key, 0)
                                                    prefs.edit().putInt(key, used + 1).apply()
                                                }
                                            }
                                        },
                                        onEdit = { updated ->
                                            val i = documents.indexOfFirst { it.id == updated.id }
                                            if (i >= 0) documents[i] = updated
                                        },
                                        onDelete = { id -> documents.removeAll { it.id == id }; deletedRecords.add(DeletedRecord("document", id)) },
                                        onOpenOriginal = { document ->
                                            val token = accessToken ?: throw IllegalStateException("Bitte melde dich an, um das Original zu öffnen.")
                                            val path = document.storagePath ?: throw IllegalStateException("Für dieses ältere Dokument ist kein Original hinterlegt.")
                                            val signedUrl = SupabaseData.createDocumentSignedUrl(token, path)
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(signedUrl)))
                                        },
                                        onAdd = { title, note, childId, sourceUri ->
                                            val documentId = java.util.UUID.randomUUID().toString()
                                            val storagePath = if (sourceUri != null && !accessToken.isNullOrBlank() && !familyId.isNullOrBlank()) {
                                                val mime = context.contentResolver.getType(sourceUri) ?: when {
                                                    title.endsWith(".pdf", true) -> "application/pdf"
                                                    title.endsWith(".png", true) -> "image/png"
                                                    title.endsWith(".webp", true) -> "image/webp"
                                                    else -> "image/jpeg"
                                                }
                                                val bytes = withContext(Dispatchers.IO) {
                                                    context.contentResolver.openInputStream(sourceUri)?.use { it.readBytes() }
                                                        ?: throw IllegalStateException("Die ausgewählte Datei konnte nicht gelesen werden.")
                                                }
                                                SupabaseData.uploadOriginalDocument(accessToken!!, familyId!!, documentId, bytes, mime)
                                            } else null
                                            val previous = documents.lastOrNull { it.title.trim().equals(title.trim(), ignoreCase = true) }
                                            val normalizedNew = normalizeDocumentText(note)
                                            val normalizedOld = previous?.let { normalizeDocumentText(it.note) }.orEmpty()
                                            if (previous == null || normalizedNew != normalizedOld || storagePath != null) {
                                                val oldHints = previous?.let { DocumentHintParser.parse(it.note) }
                                                val newHints = DocumentHintParser.parse(note)
                                                val changes = mutableListOf<String>()
                                                if (oldHints != null && oldHints.dates != newHints.dates) changes.add("Termine: ${oldHints.dates.joinToString(", ").ifBlank { "keine" }} → ${newHints.dates.joinToString(", ").ifBlank { "keine" }}")
                                                if (oldHints != null && oldHints.amounts != newHints.amounts) changes.add("Beträge: ${oldHints.amounts.joinToString(", ").ifBlank { "keine" }} → ${newHints.amounts.joinToString(", ").ifBlank { "keine" }}")
                                                if (oldHints != null && oldHints.actionLines != newHints.actionLines) changes.add("Aufgaben- oder Fristtexte wurden geändert.")
                                                documents.add(DocumentItem(
                                                    documentId, title, note,
                                                    previousNote = previous?.note.orEmpty(),
                                                    changeSummary = if (previous == null) "" else changes.joinToString("\\n").ifBlank { "Der erkannte Dokumenttext wurde geändert." },
                                                    childId = childId,
                                                    storagePath = storagePath
                                                ))
                                                if (previous == null) {
                                                    trackFeatureUsage(conflictScope, context, accessToken, "document_added")
                                                }
                                            }
                                        },
                                        onApplyHints = { hints, childId ->
                                            val datedActions = hints.actionLines.map { line ->
                                                line to DocumentHintParser.datesInLine(line).firstOrNull()
                                            }
                                            val datesUsedByTasks = datedActions.mapNotNull { it.second }.toSet()
                                            datedActions.forEach { (line, dueDate) ->
                                                val label = when {
                                                    line in hints.urgentLines -> "🔴 Dringend: "
                                                    line in hints.paymentLines -> "💶 Zahlung: "
                                                    else -> ""
                                                }
                                                tasks.add(TaskItem(
                                                    java.util.UUID.randomUUID().toString(),
                                                    label + line,
                                                    dueDate.orEmpty(),
                                                    "Noch nicht zugeteilt",
                                                    childId = childId
                                                ))
                                                trackFeatureUsage(conflictScope, context, accessToken, "task_created")
                                            }
                                            // Nur Datumsangaben ohne zugehörige Aufgaben-/Fristzeile
                                            // werden zusätzlich als allgemeine Kalendereinträge angelegt.
                                            hints.dates.filterNot { it in datesUsedByTasks }.forEach { date ->
                                                events.add(CalendarEntry(
                                                    java.util.UUID.randomUUID().toString(),
                                                    "Termin aus Schreiben",
                                                    date,
                                                    "Automatisch erkannt – bitte Angaben prüfen.",
                                                    childId
                                                ))
                                                trackFeatureUsage(conflictScope, context, accessToken, "calendar_event_created")
                                            }
                                        }
                                    )
                                    "Kinder" -> ChildOverviewScreen(children, tasks, events, documents, onRestoreChild = { childId ->
                                        val token = accessToken
                                        val fid = familyId
                                        if (!token.isNullOrBlank() && !fid.isNullOrBlank()) {
                                            conflictScope.launch {
                                                try {
                                                    SupabaseData.restoreChild(token, fid, childId)
                                                    val refreshed = SupabaseData.loadAll(token, fid, userId.orEmpty())
                                                    children.clear(); children.addAll(refreshed.children)
                                                    syncError = null
                                                } catch (e: Exception) { syncError = e.message ?: "Kinderprofil konnte nicht wiederhergestellt werden." }
                                            }
                                        }
                                    })
                                    "Statistik" -> StatisticsScreen(tasks, events, documents, children)
                                    "Entwicklerstatistik" -> if (developerStatsAvailable && !accessToken.isNullOrBlank()) {
                                        DeveloperAnalyticsScreen(accessToken!!)
                                    } else {
                                        EmptyState("Kein Zugriff", "Die Entwicklerstatistik ist nur für freigeschaltete Betreiber verfügbar.", Icons.Default.Lock)
                                    }
                                    "Sicherheit" -> AppLockSettingsScreen(context)
                                    "Datenexport" -> DataExportScreen(
                                        tasks, events, documents, children,
                                        localChangesPending || syncConflictPending,
                                        onImport = { imported ->
                                            val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")
                                            fun validId(id: String) = uuidPattern.matches(id)
                                            require(imported.children.all { validId(it.id) } &&
                                                imported.tasks.all { validId(it.id) } &&
                                                imported.events.all { validId(it.id) } &&
                                                imported.documents.all { validId(it.id) }) {
                                                "Die Sicherung enthält ungültige Kennungen. Zum Schutz der Familienzuordnung wurde der Import gestoppt."
                                            }
                                            require(imported.tasks.all { it.assignedToId == null || validId(it.assignedToId) }) {
                                                "Die Sicherung enthält eine ungültige Eltern-Zuordnung."
                                            }
                                            if (familyId != null) {
                                                require(imported.children.all { item -> children.any { it.id.equals(item.id, ignoreCase = true) } }) {
                                                    "Diese Familiensicherung enthält Kinderprofile, die in der verbundenen Cloud-Familie nicht vorhanden sind. Zum Schutz der Familienzuordnungen wurde der Import gestoppt."
                                                }
                                                val familyMemberIds = familyMembers.map { it.id }.toSet()
                                                require(imported.tasks.all { it.assignedToId == null || it.assignedToId in familyMemberIds }) {
                                                    "Die Sicherung enthält Aufgaben, die einem Elternkonto außerhalb dieser Familie zugeordnet sind. Der Import wurde gestoppt."
                                                }
                                            }
                                            val childIds = (children.map { it.id } + if (familyId == null) imported.children.map { it.id } else emptyList()).toSet()
                                            require(imported.tasks.all { it.childId == null || validId(it.childId) && childIds.any { id -> id.equals(it.childId, ignoreCase = true) } }) { "Die Sicherung enthält Aufgaben mit ungültigen oder unbekannten Kinderprofilen." }
                                            require(imported.events.all { it.childId == null || validId(it.childId) && childIds.any { id -> id.equals(it.childId, ignoreCase = true) } }) { "Die Sicherung enthält Termine mit ungültigen oder unbekannten Kinderprofilen." }
                                            require(imported.documents.all { it.childId == null || validId(it.childId) && childIds.any { id -> id.equals(it.childId, ignoreCase = true) } }) { "Die Sicherung enthält Dokumente mit ungültigen oder unbekannten Kinderprofilen." }
                                            val addedChildren = if (familyId == null) imported.children.count { item -> children.none { it.id == item.id } } else 0
                                            val addedTasks = imported.tasks.count { item -> tasks.none { it.id == item.id } }
                                            val addedEvents = imported.events.count { item -> events.none { it.id == item.id } }
                                            val addedDocuments = imported.documents.count { item -> documents.none { it.id == item.id } }
                                            val mergedChildren = (children + if (familyId == null) imported.children else emptyList()).distinctBy { it.id }
                                            val mergedTasks = (tasks + imported.tasks).distinctBy { it.id }
                                            val mergedEvents = (events + imported.events).distinctBy { it.id }
                                            val mergedDocuments = (documents + imported.documents).distinctBy { it.id }
                                            LocalStore.save(context, mergedTasks, mergedEvents, mergedDocuments, deletedRecords.toList(), activeLocalScope, mergedChildren)
                                            children.clear(); children.addAll(mergedChildren)
                                            tasks.clear(); tasks.addAll(mergedTasks)
                                            events.clear(); events.addAll(mergedEvents)
                                            documents.clear(); documents.addAll(mergedDocuments)
                                            localChangesPending = activeLocalScope.startsWith("family:")
                                            if (localChangesPending) syncRetry++
                                            "Import abgeschlossen: ${addedChildren} neue Kinder, ${addedTasks} neue Aufgaben, ${addedEvents} neue Termine und ${addedDocuments} neue Dokumente ergänzt. Vorhandene IDs blieben unverändert. Originaldateien werden nicht importiert."
                                        }
                                    )
                                }
                            }
                        }
                    }
                    }
                }
            }
        }

        if (showConflictDialog) {
            AlertDialog(
                onDismissRequest = { },
                title = { Text(localizedText(LocalAppLanguage.current, "Änderungskonflikt"), color = Navy, fontWeight = FontWeight.Bold) },
                text = {
                    val details = remember(tasks.toList(), events.toList(), documents.toList(), deletedRecords.toList(), conflictCloudTasks, conflictCloudEvents, conflictCloudDocuments, conflictCloudDeleted) {
                        buildConflictDetails(
                            tasks.toList(), conflictCloudTasks,
                            events.toList(), conflictCloudEvents,
                            documents.toList(), conflictCloudDocuments,
                            deletedRecords.toList(), conflictCloudDeleted
                        )
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(localizedText(LocalAppLanguage.current, "Eintrag für Eintrag vergleichen. Gezeigt werden nur Inhalte, die voneinander abweichen."), color = Muted)
                        Text(appText(LocalAppLanguage.current, "Lokale Fassung: ${tasks.size} Aufgaben · ${events.size} Termine · ${documents.size} Dokumente", "Local version: ${tasks.size} tasks · ${events.size} appointments · ${documents.size} documents"), color = Navy, fontWeight = FontWeight.SemiBold)
                        Text(appText(LocalAppLanguage.current, "Cloud-Fassung: ${conflictCloudTasks.size} Aufgaben · ${conflictCloudEvents.size} Termine · ${conflictCloudDocuments.size} Dokumente · ${conflictCloudChildren.size} Kinder", "Cloud version: ${conflictCloudTasks.size} tasks · ${conflictCloudEvents.size} appointments · ${conflictCloudDocuments.size} documents · ${conflictCloudChildren.size} children"), color = Navy, fontWeight = FontWeight.SemiBold)
                        Divider(color = SoftBackground)
                        Text(appText(LocalAppLanguage.current, "INHALTSVERGLEICH · ${details.size} Unterschiede", "CONTENT COMPARISON · ${details.size} differences"), color = Navy, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        if (details.isEmpty()) {
                            Text(localizedText(LocalAppLanguage.current, "Keine Feldunterschiede gefunden. Es gibt möglicherweise nur abweichende Versionsstände."), color = Muted, fontSize = 13.sp)
                        } else {
                            LazyColumn(Modifier.heightIn(max = 300.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(details) { detail ->
                                    Card(colors = CardDefaults.cardColors(containerColor = SoftBackground), modifier = Modifier.fillMaxWidth()) {
                                        Text(detail, modifier = Modifier.padding(10.dp), color = Navy, fontSize = 12.sp)
                                    }
                                }
                            }
                        }
                        Text(localizedText(LocalAppLanguage.current, "Wähle danach, welche vollständige Fassung für die Familie gelten soll."), color = Muted, fontSize = 12.sp)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        tasks.clear(); tasks.addAll(conflictCloudTasks)
                        children.clear(); children.addAll(conflictCloudChildren)
                        familyMembers = conflictCloudMembers
                        events.clear(); events.addAll(conflictCloudEvents)
                        documents.clear(); documents.addAll(conflictCloudDocuments)
                        deletedRecords.clear(); deletedRecords.addAll(conflictCloudDeleted)
                        syncedTasks = conflictCloudTasks
                        syncedEvents = conflictCloudEvents
                        syncedDocuments = conflictCloudDocuments
                        syncConflictPending = false
                        LocalStore.saveSyncConflict(context, activeLocalScope, false)
                        showConflictDialog = false
                        localChangesPending = false
                        LocalStore.saveSyncPending(context, activeLocalScope, false)
                        syncError = null
                    }) { Text(localizedText(LocalAppLanguage.current, "Cloud-Fassung übernehmen"), color = Turquoise) }
                },
                dismissButton = {
                    TextButton(onClick = {
                        // Vor dem erneuten Senden zuerst alle aktuellen Cloud-Revisionen laden.
                        // Die geladenen Inhalte ersetzen NICHT die lokale Fassung.
                        conflictScope.launch {
                            val token = accessToken
                            val fid = familyId
                            val uid = userId
                            if (token.isNullOrBlank() || fid.isNullOrBlank() || uid.isNullOrBlank()) {
                                syncError = "Die Verbindung zur Familie ist nicht mehr verfügbar. Bitte erneut anmelden."
                            } else {
                                try {
                                    // Den tatsächlich neuesten Cloud-Stand übernehmen, nicht den
                                    // möglicherweise bereits veralteten Snapshot des ersten Konflikts.
                                    // Die lokale Fassung bleibt unverändert; beim nächsten Sync werden
                                    // ihre Abweichungen gegen diesen frischen Stand erneut gesendet.
                                    val latestCloud = SupabaseData.loadAll(token, fid, uid)
                                    conflictCloudTasks = latestCloud.tasks
                                    conflictCloudEvents = latestCloud.events
                                    conflictCloudDocuments = latestCloud.documents
                                    conflictCloudDeleted = latestCloud.deletedRecords
                                    familyMembers = latestCloud.members
                                    children.clear(); children.addAll(latestCloud.children)
                                    syncedTasks = latestCloud.tasks
                                    syncedEvents = latestCloud.events
                                    syncedDocuments = latestCloud.documents
                                    // Löschmarkierungen des anderen Elternteils müssen auch beim
                                    // Behalten lokaler Änderungen Vorrang haben. Sonst könnte ein
                                    // lokal noch vorhandener Datensatz beim nächsten Sync wiederkehren.
                                    val cloudDeleted = latestCloud.deletedRecords
                                    deletedRecords.addAll(cloudDeleted.filterNot { it in deletedRecords })
                                    val cloudDeletedTaskIds = cloudDeleted.filter { it.type == "task" }.map { it.id }.toSet()
                                    val cloudDeletedEventIds = cloudDeleted.filter { it.type == "event" }.map { it.id }.toSet()
                                    val cloudDeletedDocumentIds = cloudDeleted.filter { it.type == "document" }.map { it.id }.toSet()
                                    tasks.removeAll { it.id in cloudDeletedTaskIds }
                                    events.removeAll { it.id in cloudDeletedEventIds }
                                    documents.removeAll { it.id in cloudDeletedDocumentIds }
                                    syncConflictPending = false
                                    LocalStore.saveSyncConflict(context, activeLocalScope, false)
                                    showConflictDialog = false
                                    localChangesPending = true
                                    syncError = null
                                    syncRetry++
                                } catch (refreshError: Exception) {
                                    // Konfliktsperre bleibt aktiv: lokale Daten werden nicht überschrieben.
                                    syncError = "Cloud-Versionen konnten nicht aktualisiert werden. Deine lokale Fassung bleibt geschützt. ${refreshError.message ?: ""}"
                                }
                            }
                        }
                    }) { Text(localizedText(LocalAppLanguage.current, "Lokale Fassung behalten"), color = Navy) }
                }
            )
        }
    }
}

}

@Composable
private fun KinderKompassLogo(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(id = R.drawable.ic_launcher_original),
        contentDescription = "JADENORA Kids – Organisieren, Planen, Gemeinsam",
        modifier = modifier,
        contentScale = ContentScale.Fit
    )
}

@Composable
private fun ChildOverviewScreen(children: List<ChildProfile>, tasks: List<TaskItem>, events: List<CalendarEntry>, documents: List<DocumentItem>, onRestoreChild: (String) -> Unit) {
    val activeChildren = children.filterNot { it.archived }
    val archivedChildren = children.filter { it.archived }
    val unassignedTasks = tasks.filter { it.childId == null }
    val unassignedEvents = events.filter { it.childId == null }
    val unassignedDocuments = documents.filter { it.childId == null }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Text(localizedText(LocalAppLanguage.current, "Alles pro Kind im Blick"), color = Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            Text(localizedText(LocalAppLanguage.current, "Aufgaben, Termine und Dokumente sind hier nach Kinderprofilen gesammelt."), color = Muted, fontSize = 13.sp)
        }
        if (activeChildren.isEmpty()) {
            item { EmptyState("Noch keine Kinderprofile", "Lege zuerst unter Familie ein Kinderprofil an. Danach erscheinen hier die zugeordneten Inhalte.", Icons.Default.Face) }
        }
        items(activeChildren, key = { "child-${it.id}" }) { child ->
            val childTasks = tasks.filter { it.childId == child.id }
            val childEvents = events.filter { it.childId == child.id }
            val childDocuments = documents.filter { it.childId == child.id }
            Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Face, null, tint = Turquoise, modifier = Modifier.size(28.dp))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(child.firstName, color = Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            if (child.schoolOrDaycare.isNotBlank()) Text(child.schoolOrDaycare, color = Muted, fontSize = 12.sp)
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(appText(LocalAppLanguage.current, "${childTasks.count { !it.done }} offene Aufgaben", "${childTasks.count { !it.done }} open tasks"), color = Navy, fontSize = 12.sp)
                        Text(appText(LocalAppLanguage.current, "${childEvents.size} Termine", "${childEvents.size} appointments"), color = Navy, fontSize = 12.sp)
                        Text(appText(LocalAppLanguage.current, "${childDocuments.size} Dokumente", "${childDocuments.size} documents"), color = Navy, fontSize = 12.sp)
                    }
                    Divider(color = SoftBackground)
                    Text(localizedText(LocalAppLanguage.current, "AUFGABEN"), color = Turquoise, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    if (childTasks.isEmpty()) Text(localizedText(LocalAppLanguage.current, "Keine zugeordneten Aufgaben."), color = Muted, fontSize = 12.sp)
                    childTasks.forEach { task ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (task.done) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked, null, tint = if (task.done) Turquoise else Muted, modifier = Modifier.size(17.dp))
                            Spacer(Modifier.width(8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(task.title, color = Navy, fontSize = 13.sp)
                                if (task.due.isNotBlank()) Text(appText(LocalAppLanguage.current, "Bis: ${task.due}", "Due: ${task.due}"), color = Muted, fontSize = 11.sp)
                            }
                        }
                    }
                    Text(localizedText(LocalAppLanguage.current, "TERMINE"), color = Turquoise, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    if (childEvents.isEmpty()) Text(localizedText(LocalAppLanguage.current, "Keine zugeordneten Termine."), color = Muted, fontSize = 12.sp)
                    childEvents.sortedBy { it.date }.forEach { event ->
                        Column {
                            Text(event.title, color = Navy, fontSize = 13.sp)
                            Text(event.date, color = Muted, fontSize = 11.sp)
                        }
                    }
                    Text(localizedText(LocalAppLanguage.current, "DOKUMENTE"), color = Turquoise, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    if (childDocuments.isEmpty()) Text(localizedText(LocalAppLanguage.current, "Keine zugeordneten Dokumente."), color = Muted, fontSize = 12.sp)
                    childDocuments.forEach { document ->
                        Column {
                            Text(document.title, color = Navy, fontSize = 13.sp)
                            if (document.note.isNotBlank()) Text(document.note, color = Muted, fontSize = 11.sp, maxLines = 2)
                        }
                    }
                }
            }
        }
        if (unassignedTasks.isNotEmpty() || unassignedEvents.isNotEmpty() || unassignedDocuments.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text(localizedText(LocalAppLanguage.current, "Noch keinem Kind zugeordnet"), color = Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                        Text(appText(LocalAppLanguage.current, "${unassignedTasks.size} Aufgaben · ${unassignedEvents.size} Termine · ${unassignedDocuments.size} Dokumente", "${unassignedTasks.size} tasks · ${unassignedEvents.size} appointments · ${unassignedDocuments.size} documents"), color = Muted, fontSize = 12.sp)
                        Text(localizedText(LocalAppLanguage.current, "Diese Einträge bleiben erhalten und können später einem Kind zugeordnet werden."), color = Muted, fontSize = 12.sp)
                    }
                }
            }
        }
        if (archivedChildren.isNotEmpty()) {
            item { Text(localizedText(LocalAppLanguage.current, "Archivierte Kinder"), color = Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
            items(archivedChildren, key = { "archived-${it.id}" }) { child ->
                val linkedCount = tasks.count { it.childId == child.id } + events.count { it.childId == child.id } + documents.count { it.childId == child.id }
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(child.firstName, color = Navy, fontWeight = FontWeight.SemiBold)
                                Text(appText(LocalAppLanguage.current, "$linkedCount verknüpfte Einträge · Archiviert", "$linkedCount linked entries · Archived"), color = Muted, fontSize = 12.sp)
                            }
                            TextButton(onClick = { onRestoreChild(child.id) }) {
                                Text(localizedText(LocalAppLanguage.current, "Wiederherstellen"), color = Turquoise)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PagePlayIllustration(page: String, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = size.minDimension.coerceAtLeast(1f) / 220f
        val alpha = 0.13f
        val blue = Turquoise.copy(alpha = alpha)
        val navy = Navy.copy(alpha = alpha)
        val pale = Color(0xFFD9B7D5).copy(alpha = alpha)
        val peach = Color(0xFFE8C5D8).copy(alpha = alpha)
        val yellow = Color(0xFFE9C66D).copy(alpha = alpha)
        val x = size.width - 112f * unit
        val y = size.height - 18f * unit

        drawLine(pale, Offset(x - 86f * unit, y), Offset(x + 95f * unit, y), 2f * unit)
        drawCircle(yellow, 9f * unit, Offset(x - 53f * unit, y - 93f * unit))
        drawCircle(peach, 10f * unit, Offset(x + 22f * unit, y - 98f * unit))

        drawCircle(peach, 13f * unit, Offset(x - 53f * unit, y - 72f * unit))
        drawCircle(navy, 13.5f * unit, Offset(x - 53f * unit, y - 77f * unit), style = Stroke(2f * unit))
        drawLine(navy, Offset(x - 53f * unit, y - 57f * unit), Offset(x - 57f * unit, y - 27f * unit), 7f * unit)
        drawLine(blue, Offset(x - 55f * unit, y - 49f * unit), Offset(x - 76f * unit, y - 35f * unit), 4f * unit)
        drawLine(blue, Offset(x - 55f * unit, y - 49f * unit), Offset(x - 34f * unit, y - 62f * unit), 4f * unit)
        drawLine(navy, Offset(x - 57f * unit, y - 27f * unit), Offset(x - 72f * unit, y - 7f * unit), 4f * unit)
        drawLine(navy, Offset(x - 57f * unit, y - 27f * unit), Offset(x - 39f * unit, y - 8f * unit), 4f * unit)

        drawCircle(peach, 13f * unit, Offset(x + 22f * unit, y - 76f * unit))
        drawCircle(blue, 13.5f * unit, Offset(x + 22f * unit, y - 81f * unit), style = Stroke(2f * unit))
        drawLine(blue, Offset(x + 22f * unit, y - 61f * unit), Offset(x + 28f * unit, y - 29f * unit), 7f * unit)
        drawLine(navy, Offset(x + 25f * unit, y - 53f * unit), Offset(x + 4f * unit, y - 66f * unit), 4f * unit)
        drawLine(navy, Offset(x + 25f * unit, y - 53f * unit), Offset(x + 47f * unit, y - 42f * unit), 4f * unit)
        drawLine(blue, Offset(x + 28f * unit, y - 29f * unit), Offset(x + 12f * unit, y - 8f * unit), 4f * unit)
        drawLine(blue, Offset(x + 28f * unit, y - 29f * unit), Offset(x + 46f * unit, y - 8f * unit), 4f * unit)

        when (page) {
            "Aufgaben" -> {
                drawRoundRect(yellow, Offset(x - 97f * unit, y - 28f * unit), androidx.compose.ui.geometry.Size(19f * unit, 16f * unit), androidx.compose.ui.geometry.CornerRadius(3f * unit))
                drawLine(blue, Offset(x - 93f * unit, y - 22f * unit), Offset(x - 89f * unit, y - 18f * unit), 2f * unit)
                drawLine(blue, Offset(x - 89f * unit, y - 18f * unit), Offset(x - 82f * unit, y - 26f * unit), 2f * unit)
            }
            "Kalender" -> {
                drawRoundRect(pale, Offset(x + 56f * unit, y - 49f * unit), androidx.compose.ui.geometry.Size(28f * unit, 25f * unit), androidx.compose.ui.geometry.CornerRadius(4f * unit))
                drawLine(blue, Offset(x + 56f * unit, y - 40f * unit), Offset(x + 84f * unit, y - 40f * unit), 2f * unit)
                drawCircle(yellow, 2f * unit, Offset(x + 63f * unit, y - 32f * unit))
                drawCircle(yellow, 2f * unit, Offset(x + 76f * unit, y - 32f * unit))
            }
            "Dokumente" -> {
                drawRoundRect(pale, Offset(x + 58f * unit, y - 51f * unit), androidx.compose.ui.geometry.Size(23f * unit, 31f * unit), androidx.compose.ui.geometry.CornerRadius(3f * unit))
                drawLine(blue, Offset(x + 63f * unit, y - 42f * unit), Offset(x + 76f * unit, y - 42f * unit), 2f * unit)
                drawLine(blue, Offset(x + 63f * unit, y - 35f * unit), Offset(x + 76f * unit, y - 35f * unit), 2f * unit)
            }
            "Statistik" -> drawCircle(yellow, 6f * unit, Offset(x + 69f * unit, y - 67f * unit))
            "Kinder" -> drawCircle(yellow, 7f * unit, Offset(x + 70f * unit, y - 72f * unit))
            "Abo" -> drawCircle(yellow, 9f * unit, Offset(x + 70f * unit, y - 65f * unit))
            "Sicherheit" -> {
                drawCircle(pale, 11f * unit, Offset(x + 70f * unit, y - 65f * unit))
                drawLine(blue, Offset(x + 70f * unit, y - 71f * unit), Offset(x + 70f * unit, y - 59f * unit), 2f * unit)
            }
            else -> {
                drawCircle(yellow, 8f * unit, Offset(x + 72f * unit, y - 30f * unit))
                drawLine(blue, Offset(x + 65f * unit, y - 30f * unit), Offset(x + 79f * unit, y - 30f * unit), 1.5f * unit)
            }
        }
    }
}

@Composable
private fun HomeScreen(
    tasks: List<TaskItem>,
    events: List<CalendarEntry>,
    documents: List<DocumentItem>,
    onOpenTasks: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenDocuments: () -> Unit,
    onAddPhotos: () -> Unit
) {
    val today = java.time.LocalDate.now()
    val upcomingEvents = events.mapNotNull { event ->
        DateNormalizer.parse(event.date)?.takeIf { !it.isBefore(today) }?.let { it to event }
    }.sortedBy { it.first }.map { it.second }
    val priorityTasks = tasks.filter { !it.done }.sortedWith(
        compareBy<TaskItem> { task ->
            val due = DateNormalizer.parse(task.due)
            when {
                due != null && due.isBefore(today) -> 0
                due != null -> 1
                else -> 2
            }
        }.thenBy { DateNormalizer.parse(it.due) ?: java.time.LocalDate.MAX }
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Navy), modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.PhotoCamera, contentDescription = null, tint = Turquoise, modifier = Modifier.size(38.dp))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(localizedText(LocalAppLanguage.current, "Foto hinzufügen – wir sortieren den Rest."), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                            Text(localizedText(LocalAppLanguage.current, "Wähle deine Fotos direkt hier aus. JADENORA Kids erkennt wichtige Informationen und schlägt Dokumente, Aufgaben und Termine vor."), color = Color.White.copy(alpha = .9f), fontSize = 13.sp)
                        }
                    }
                    Button(onClick = onAddPhotos, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Turquoise)) {
                        Icon(Icons.Default.AddAPhoto, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(localizedText(LocalAppLanguage.current, "Fotos hinzufügen"))
                    }
                }
            }
        }
        item { Text(localizedText(LocalAppLanguage.current, "Dein Überblick"), color = Navy, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
        item { SummaryCard("Nächste Termine", upcomingEvents.size.toString(), "heute und in der Zukunft", Icons.Default.CalendarMonth, onClick = onOpenCalendar) }
        item { SummaryCard("Offene Aufgaben", priorityTasks.size.toString(), "noch zu erledigen", Icons.Default.CheckCircle, onClick = onOpenTasks) }
        item { SummaryCard("Dokumente", documents.size.toString(), "gespeicherte Notizen und Hinweise", Icons.Default.Folder, onClick = onOpenDocuments) }
        if (upcomingEvents.isNotEmpty()) item { Text(localizedText(LocalAppLanguage.current, "Als Nächstes"), color = Navy, fontWeight = FontWeight.Bold) }
        items(upcomingEvents.take(3), key = { it.id }) { event ->
            HomePreviewCard(
                title = event.title,
                subtitle = event.date,
                icon = Icons.Default.Event,
                onClick = onOpenCalendar
            )
        }
        if (priorityTasks.isNotEmpty()) item { Text(localizedText(LocalAppLanguage.current, "Offene Aufgaben – zuerst die dringendsten"), color = Navy, fontWeight = FontWeight.Bold) }
        items(priorityTasks.take(3), key = { it.id }) { task ->
            val due = DateNormalizer.parse(task.due)
            val overdue = due != null && due.isBefore(today)
            val subtitle = when {
                overdue -> "Überfällig · ${task.due}"
                task.due.isBlank() -> "Ohne Fälligkeitsdatum"
                else -> "Fällig am ${task.due}"
            } + if (task.assignedTo.isNotBlank()) " · ${task.assignedTo}" else ""
            HomePreviewCard(
                title = task.title,
                subtitle = subtitle,
                icon = Icons.Default.CheckCircle,
                onClick = onOpenTasks,
                warning = overdue
            )
        }
    }
}

@Composable
private fun HomePreviewCard(
    title: String,
    subtitle: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    warning: Boolean = false
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                icon,
                contentDescription = null,
                tint = if (warning) Color(0xFFB3261E) else Turquoise,
                modifier = Modifier.size(26.dp)
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(localizedText(LocalAppLanguage.current, title), color = Navy, fontWeight = FontWeight.SemiBold)
                Text(
                    subtitle,
                    color = if (warning) Color(0xFFB3261E) else Muted,
                    fontSize = 12.sp
                )
            }
            Icon(Icons.Default.ChevronRight, contentDescription = localizedText(LocalAppLanguage.current, "Bereich öffnen"), tint = Turquoise)
        }
    }
}

@Composable
private fun SummaryCard(title: String, count: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit = {}) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = Turquoise, modifier = Modifier.size(30.dp))
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(localizedText(LocalAppLanguage.current, title), color = Navy, fontWeight = FontWeight.Bold)
                Text(localizedText(LocalAppLanguage.current, subtitle), color = Muted, fontSize = 12.sp)
            }
            Text(count, color = Navy, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private data class RestoreBundle(
    val children: List<ChildProfile>, val tasks: List<TaskItem>,
    val events: List<CalendarEntry>, val documents: List<DocumentItem>
)

@Composable
private fun DataExportScreen(
    tasks: List<TaskItem>, events: List<CalendarEntry>, documents: List<DocumentItem>,
    children: List<ChildProfile>, changesPending: Boolean,
    onImport: (RestoreBundle) -> String
) {
    val context = LocalContext.current
    var exportContent by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var restoreBundle by remember { mutableStateOf<RestoreBundle?>(null) }
    var restorePreview by remember { mutableStateOf<String?>(null) }
    val openBackupFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) {
            message = appText(AppLanguage.load(context), "Die Wiederherstellung wurde abgebrochen.", "Restore was cancelled.")
        } else {
            try {
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        require(total <= 5 * 1024 * 1024) { "Die Sicherungsdatei ist größer als 5 MB." }
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                } ?: throw IllegalArgumentException("Datei konnte nicht geöffnet werden.")
                val root = JSONObject(String(bytes, Charsets.UTF_8))
                require(root.optString("format") == "KinderKomPass-Export") { "Diese Datei ist keine KinderKomPass-Sicherung." }
                require(root.optInt("version", -1) == 1) { "Diese Sicherungsversion wird nicht unterstützt." }
                fun array(name: String) = root.optJSONArray(name) ?: throw IllegalArgumentException("In der Sicherung fehlt der Bereich $name.")
                val importedChildren = (0 until array("children").length()).map { i ->
                    val o = array("children").getJSONObject(i)
                    ChildProfile(o.getString("id"), o.getString("firstName"), o.optString("schoolOrDaycare"), o.optBoolean("archived"))
                }
                val importedTasks = (0 until array("tasks").length()).map { i ->
                    val o = array("tasks").getJSONObject(i)
                    TaskItem(o.getString("id"), o.getString("title"), o.optString("due"), o.optString("assignedTo"), o.optBoolean("done"), o.optString("assignedToId").takeIf { it.isNotBlank() && it != "null" }, o.optString("childId").takeIf { it.isNotBlank() && it != "null" }, o.optString("recurrence", "none"))
                }
                val importedEvents = (0 until array("events").length()).map { i ->
                    val o = array("events").getJSONObject(i)
                    CalendarEntry(o.getString("id"), o.getString("title"), o.optString("date"), o.optString("note"), o.optString("childId").takeIf { it.isNotBlank() && it != "null" }, o.optString("recurrence", "none"))
                }
                val importedDocuments = (0 until array("documents").length()).map { i ->
                    val o = array("documents").getJSONObject(i)
                    DocumentItem(o.getString("id"), o.getString("title"), o.optString("note"), o.optString("previousNote"), o.optString("changeSummary"), o.optString("childId").takeIf { it.isNotBlank() && it != "null" }, null)
                }
                require(importedChildren.map { it.id }.distinct().size == importedChildren.size &&
                    importedTasks.map { it.id }.distinct().size == importedTasks.size &&
                    importedEvents.map { it.id }.distinct().size == importedEvents.size &&
                    importedDocuments.map { it.id }.distinct().size == importedDocuments.size) { "Die Sicherung enthält doppelte IDs und kann nicht sicher importiert werden." }
                restoreBundle = RestoreBundle(importedChildren, importedTasks, importedEvents, importedDocuments)
                restorePreview = "Gefunden: ${importedChildren.size} Kinder, ${importedTasks.size} Aufgaben, ${importedEvents.size} Termine und ${importedDocuments.size} Dokumente."
                message = null
            } catch (e: Exception) {
                restoreBundle = null
                restorePreview = null
                message = e.message ?: "Die Sicherungsdatei ist ungültig."
            }
        }
    }
    val createJsonFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri == null) {
            message = appText(AppLanguage.load(context), "Der Export wurde abgebrochen.", "Export was cancelled.")
            exportContent = null
        } else {
            try {
                val content = exportContent ?: throw IllegalStateException()
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException()
                message = appText(AppLanguage.load(context), "Datenexport wurde erfolgreich gespeichert.", "Data export saved successfully.")
            } catch (_: Exception) {
                message = appText(AppLanguage.load(context), "Die Datei konnte nicht gespeichert werden. Bitte versuche es erneut.", "The file could not be saved. Please try again.")
            } finally { exportContent = null }
        }
    }
    val createCalendarFile = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/calendar")
    ) { uri ->
        if (uri == null) {
            message = appText(AppLanguage.load(context), "Der Kalenderexport wurde abgebrochen.", "Calendar export was cancelled.")
            exportContent = null
        } else {
            try {
                val content = exportContent ?: throw IllegalStateException()
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(content.toByteArray(Charsets.UTF_8))
                } ?: throw IllegalStateException()
                message = appText(AppLanguage.load(context), "Kalenderdatei wurde erfolgreich gespeichert.", "Calendar file saved successfully.")
            } catch (_: Exception) {
                message = appText(AppLanguage.load(context), "Die Kalenderdatei konnte nicht gespeichert werden. Bitte versuche es erneut.", "The calendar file could not be saved. Please try again.")
            } finally { exportContent = null }
        }
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Icon(Icons.Default.FileDownload, null, tint = Turquoise, modifier = Modifier.size(34.dp))
                Text(localizedText(LocalAppLanguage.current, "Familieninformationen exportieren"), color = Navy, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(localizedText(LocalAppLanguage.current, "Speichere Aufgaben, Termine, Kinderprofile und Dokumentnotizen als JSON-Datei. Du kannst sie anschließend selbst sichern oder weiterverarbeiten."), color = Muted, fontSize = 14.sp)
                Text(localizedText(LocalAppLanguage.current, "Erkannte Dokumenttexte und Notizen sind enthalten. Original-PDFs und -Bilder werden nicht in diese Datei kopiert."), color = Muted, fontSize = 13.sp)
                if (changesPending) Text(localizedText(LocalAppLanguage.current, "Es gibt noch nicht vollständig abgeglichene Änderungen. Der Export enthält den aktuell auf diesem Gerät gespeicherten Stand."), color = Color(0xFF9A6500), fontSize = 13.sp)
                Button(onClick = {
                    val root = JSONObject()
                        .put("format", "KinderKomPass-Export")
                        .put("version", 1)
                        .put("exportedAt", java.time.Instant.now().toString())
                    root.put("children", JSONArray().apply {
                        children.forEach { c -> put(JSONObject().put("id", c.id).put("firstName", c.firstName).put("schoolOrDaycare", c.schoolOrDaycare).put("archived", c.archived)) }
                    })
                    root.put("tasks", JSONArray().apply {
                        tasks.forEach { t -> put(JSONObject().put("id", t.id).put("title", t.title).put("due", t.due).put("assignedTo", t.assignedTo).put("assignedToId", t.assignedToId ?: JSONObject.NULL).put("childId", t.childId ?: JSONObject.NULL).put("done", t.done).put("recurrence", t.recurrence)) }
                    })
                    root.put("events", JSONArray().apply {
                        events.forEach { e -> put(JSONObject().put("id", e.id).put("title", e.title).put("date", e.date).put("note", e.note).put("childId", e.childId ?: JSONObject.NULL).put("recurrence", e.recurrence)) }
                    })
                    root.put("documents", JSONArray().apply {
                        documents.forEach { d -> put(JSONObject().put("id", d.id).put("title", d.title).put("note", d.note).put("previousNote", d.previousNote).put("changeSummary", d.changeSummary).put("childId", d.childId ?: JSONObject.NULL).put("hasOriginal", !d.storagePath.isNullOrBlank())) }
                    })
                    exportContent = root.toString(2)
                    message = null
                    createJsonFile.launch("kinderkompass-export-${java.time.LocalDate.now()}.json")
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.FileDownload, null)
                    Spacer(Modifier.width(8.dp))
                    Text(localizedText(LocalAppLanguage.current, "Kompletten Datenexport erstellen"))
                }
                Divider(color = Color(0xFFE6EDF3))
                Text(localizedText(LocalAppLanguage.current, "Sicherung wiederherstellen"), color = Navy, fontWeight = FontWeight.Bold)
                Text(localizedText(LocalAppLanguage.current, "Wähle eine zuvor erstellte JADENORA Kids-JSON-Datei. Der Import ergänzt nur Einträge mit bisher unbekannten IDs; vorhandene Einträge bleiben unverändert."), color = Muted, fontSize = 13.sp)
                OutlinedButton(onClick = { openBackupFile.launch(arrayOf("application/json", "text/plain", "*/*")) }, modifier = Modifier.fillMaxWidth()) {
                    Text(localizedText(LocalAppLanguage.current, "Sicherungsdatei auswählen"))
                }
                restorePreview?.let { preview ->
                    Text(preview, color = Navy, fontSize = 13.sp)
                    Text(localizedText(LocalAppLanguage.current, "Achtung: Original-PDFs und -Bilder sowie Cloud-Speicherdateien sind nicht Bestandteil dieser Sicherung."), color = Color(0xFF9A6500), fontSize = 12.sp)
                    Button(onClick = {
                        try {
                            message = onImport(restoreBundle ?: throw IllegalStateException("Keine geprüfte Sicherung ausgewählt."))
                            restoreBundle = null
                            restorePreview = null
                        } catch (e: Exception) {
                            message = e.message ?: "Die Sicherung konnte nicht importiert werden."
                        }
                    }, modifier = Modifier.fillMaxWidth()) { Text(localizedText(LocalAppLanguage.current, "Geprüfte Daten wiederherstellen")) }
                }
                Divider(color = Color(0xFFE6EDF3))
                Text(localizedText(LocalAppLanguage.current, "Kalender für andere Apps"), color = Navy, fontWeight = FontWeight.Bold)
                Text(localizedText(LocalAppLanguage.current, "Exportiere eure Termine und offenen Aufgaben mit Datum als Kalenderdatei (.ics), zum Beispiel für Google Kalender oder den Android-Kalender."), color = Muted, fontSize = 13.sp)
                OutlinedButton(onClick = {
                    fun escapeIcs(value: String): String = value
                        .replace("\\", "\\\\")
                        .replace(";", "\\;")
                        .replace(",", "\\,")
                        .replace("\r", "")
                        .replace("\n", "\\n")
                    fun recurrenceRule(value: String): String = when (value) {
                        "weekly" -> "RRULE:FREQ=WEEKLY"
                        "monthly" -> "RRULE:FREQ=MONTHLY"
                        "yearly" -> "RRULE:FREQ=YEARLY"
                        else -> ""
                    }
                    val stamp = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                        .withZone(java.time.ZoneOffset.UTC).format(java.time.Instant.now())
                    val lines = mutableListOf("BEGIN:VCALENDAR", "VERSION:2.0", "PRODID:-//KinderKomPass//Familienkalender//DE", "CALSCALE:GREGORIAN", "METHOD:PUBLISH")
                    fun addEntry(id: String, title: String, rawDate: String, description: String, recurrence: String) {
                        val date = DateNormalizer.parse(rawDate) ?: return
                        val start = date.format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                        val end = date.plusDays(1).format(java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
                        lines.addAll(listOf(
                            "BEGIN:VEVENT",
                            "UID:${escapeIcs(id)}@kinderkompass.app",
                            "DTSTAMP:$stamp",
                            "DTSTART;VALUE=DATE:$start",
                            "DTEND;VALUE=DATE:$end",
                            "SUMMARY:${escapeIcs(title)}"
                        ))
                        if (description.isNotBlank()) lines.add("DESCRIPTION:${escapeIcs(description)}")
                        recurrenceRule(recurrence).takeIf { it.isNotBlank() }?.let(lines::add)
                        lines.add("END:VEVENT")
                    }
                    events.forEach { event ->
                        val child = children.firstOrNull { it.id == event.childId }?.firstName
                        val description = listOf(event.note, child?.let { appText(AppLanguage.load(context), "Kind: $it", "Child: $it") }).filterNotNull().filter { it.isNotBlank() }.joinToString("\n")
                        addEntry("event-${event.id}", event.title, event.date, description, event.recurrence)
                    }
                    tasks.filter { !it.done && it.due.isNotBlank() }.forEach { task ->
                        val child = children.firstOrNull { it.id == task.childId }?.firstName
                        val description = listOf(appText(AppLanguage.load(context), "Zuständig: ${task.assignedTo}", "Assigned to: ${task.assignedTo}"), child?.let { appText(AppLanguage.load(context), "Kind: $it", "Child: $it") }).filterNotNull().joinToString("\n")
                        addEntry("task-${task.id}", appText(AppLanguage.load(context), "Aufgabe: ${task.title}", "Task: ${task.title}"), task.due, description, task.recurrence)
                    }
                    lines.add("END:VCALENDAR")
                    exportContent = lines.joinToString("\r\n") + "\r\n"
                    message = null
                    createCalendarFile.launch("kinderkompass-kalender-${java.time.LocalDate.now()}.ics")
                }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.CalendarMonth, null)
                    Spacer(Modifier.width(8.dp))
                    Text(localizedText(LocalAppLanguage.current, "Kalenderdatei erstellen"))
                }
                message?.let { Text(it, color = if (it.contains("erfolgreich")) Turquoise else Muted, fontSize = 13.sp) }
            }
        }
    }
}


@Composable
private fun LanguageSettingsScreen(language: AppLanguage, onLanguageChange: (AppLanguage) -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(appText(language, "App-Sprache", "App language"), color = Navy, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Text(
            appText(language, "Wähle die Sprache für die JADENORA Kids-Oberfläche. Deine Familieninhalte bleiben unverändert.", "Choose the language for the KinderKomPass interface. Your family data stays unchanged."),
            color = Muted, fontSize = 14.sp
        )
        AppLanguage.entries.forEach { option ->
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onLanguageChange(option) },
                colors = CardDefaults.cardColors(containerColor = if (language == option) PaleGreen else Color.White)
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = language == option, onClick = { onLanguageChange(option) })
                    Spacer(Modifier.width(10.dp))
                    Text(option.displayName, color = Navy, fontWeight = FontWeight.SemiBold)
                }
            }
        }
        Text(
            appText(language, "Deine Sprachauswahl wird auf diesem Gerät gespeichert. Deine Familieninhalte bleiben unverändert.", "Your language choice is saved on this device. Your family content remains unchanged."),
            color = Muted, fontSize = 12.sp
        )
    }
}

@Composable
private fun MoreHubScreen(
    onDocuments: () -> Unit,
    onLanguage: () -> Unit,
    onChildren: () -> Unit,
    onStatistics: () -> Unit,
    onDeveloperStatistics: () -> Unit,
    showDeveloperStatistics: Boolean,
    onSecurity: () -> Unit,
    onDataExport: () -> Unit,
    onImpressum: () -> Unit,
    onDatenschutz: () -> Unit,
    onAccountDeletion: () -> Unit
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(localizedText(LocalAppLanguage.current, "Weitere Bereiche"), color = Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(4.dp))
            Text(localizedText(LocalAppLanguage.current, "Alles rund um eure Familienorganisation an einem Ort."), color = Muted, fontSize = 14.sp)
        }
        item { MoreMenuCard("Dokumente", "Briefe, PDFs und erkannte Hinweise", Icons.Default.Folder, onDocuments) }
        item { MoreMenuCard("Kinder", "Profile und zugeordnete Einträge", Icons.Default.Face, onChildren) }
        item { MoreMenuCard("Statistik", "Aufgaben, Termine und Familienübersicht", Icons.Default.BarChart, onStatistics) }
        if (showDeveloperStatistics) {
            item { MoreMenuCard("Entwicklerstatistik", "Installationen und aggregierte Nutzungszahlen", Icons.Default.QueryStats, onDeveloperStatistics) }
        }
        item { MoreMenuCard("Sprache / Language", "Deutsch oder English auswählen", Icons.Default.Language, onLanguage) }
        item { MoreMenuCard("Sicherheit", "App-Sperre und Privatsphäre", Icons.Default.Lock, onSecurity) }
        item { MoreMenuCard("Datenexport", "Eure Familieninformationen als Datei sichern", Icons.Default.FileDownload, onDataExport) }
        item { MoreMenuCard("Impressum", "Anbieterkennzeichnung und Kontakt", Icons.Default.Info, onImpressum) }
        item { MoreMenuCard("Datenschutzerklärung", "Informationen zur Verarbeitung eurer Daten", Icons.Default.Policy, onDatenschutz) }
        item { MoreMenuCard("Konto löschen", "Löschung deines Elternkontos und deiner zugehörigen Daten beantragen", Icons.Default.DeleteForever, onAccountDeletion) }
    }
}

@Composable
private fun MoreMenuCard(
    title: String,
    description: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val language = LocalAppLanguage.current
    val translatedTitle = when (title) {
        "Dokumente" -> appText(language, title, "Documents")
        "Kinder" -> appText(language, title, "Children")
        "Statistik" -> appText(language, title, "Statistics")
        "Entwicklerstatistik" -> appText(language, title, "Developer statistics")
        "Sprache / Language" -> appText(language, title, "Language")
        "Sicherheit" -> appText(language, title, "Security")
        "Datenexport" -> appText(language, title, "Data export")
        "Impressum" -> appText(language, title, "Legal notice")
        "Datenschutzerklärung" -> appText(language, title, "Privacy policy")
        "Konto löschen" -> appText(language, title, "Delete account")
        else -> title
    }
    val translatedDescription = when (description) {
        "Briefe, PDFs und erkannte Hinweise" -> appText(language, description, "Letters, PDFs and detected information")
        "Profile und zugeordnete Einträge" -> appText(language, description, "Profiles and assigned entries")
        "Aufgaben, Termine und Familienübersicht" -> appText(language, description, "Tasks, appointments and family overview")
        "Installationen und aggregierte Nutzungszahlen" -> appText(language, description, "Installs and aggregated usage figures")
        "Deutsch oder English auswählen" -> appText(language, description, "Choose Deutsch or English")
        "App-Sperre und Privatsphäre" -> appText(language, description, "App lock and privacy")
        "Eure Familieninformationen als Datei sichern" -> appText(language, description, "Save your family information as a file")
        "Anbieterkennzeichnung und Kontakt" -> appText(language, description, "Provider details and contact")
        "Informationen zur Verarbeitung eurer Daten" -> appText(language, description, "Information about how your data is processed")
        "Löschung deines Elternkontos und deiner zugehörigen Daten beantragen" -> appText(language, description, "Request deletion of your parent account and associated data")
        else -> description
    }
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Row(
            Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(46.dp),
                contentAlignment = Alignment.Center
            ) {
                androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
                    drawCircle(PaleGreen)
                }
                Icon(icon, contentDescription = null, tint = Navy)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(translatedTitle, color = Navy, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                Text(translatedDescription, color = Muted, fontSize = 12.sp)
            }
            Icon(Icons.Default.ChevronRight, contentDescription = null, tint = Turquoise)
        }
    }
}

@Composable
private fun DeveloperAnalyticsScreen(token: String) {
    var summary by remember(token) { mutableStateOf<JSONObject?>(null) }
    var featureSummary by remember(token) { mutableStateOf<JSONObject?>(null) }
    var loading by remember(token) { mutableStateOf(true) }
    var error by remember(token) { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }

    LaunchedEffect(token, refresh) {
        loading = true
        error = null
        try {
            summary = SupabaseData.loadAppAnalyticsSummary(token)
            featureSummary = SupabaseData.loadAppFeatureUsageSummary(token)
        } catch (e: Exception) {
            summary = null
            featureSummary = null
            error = e.message ?: "Statistik konnte nicht geladen werden."
        } finally {
            loading = false
        }
    }

    val data = summary
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(localizedText(LocalAppLanguage.current, "JADENORA Kids · Betreiber"), color = Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(localizedText(LocalAppLanguage.current, "Aggregierte Nutzungszahlen. Keine Familien- oder Dokumentinhalte."), color = Muted, fontSize = 13.sp)
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { refresh++ }, enabled = !loading) {
                    Icon(Icons.Default.Refresh, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(localizedText(LocalAppLanguage.current, "Aktualisieren"))
                }
            }
        }
        if (loading) {
            item { Text(localizedText(LocalAppLanguage.current, "Statistik wird geladen …"), color = Muted) }
        } else if (error != null) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
                    Text(error ?: "Fehler", modifier = Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
                }
            }
        } else if (data != null) {
            item { SummaryCard("Installationen erfasst", data.optLong("installations_total").toString(), "Erste Anmeldung je Installation", Icons.Default.InstallMobile) }
            item { SummaryCard("Aktive Nutzer heute", data.optLong("dau_today").toString(), "Eindeutige Konten (UTC)", Icons.Default.People) }
            item { SummaryCard("Aktive Nutzer im Monat", data.optLong("mau_current_month").toString(), "Seit Monatsbeginn (UTC)", Icons.Default.PeopleAlt) }
            item { SummaryCard("App-Aufrufe insgesamt", data.optLong("app_opens_total").toString(), "App-Starts nach Anmeldung", Icons.Default.OpenInNew) }
            item {
                Text(localizedText(LocalAppLanguage.current, "Letzte 30 Tage"), color = Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val daily = data.optJSONArray("daily") ?: JSONArray()
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (i in 0 until daily.length()) {
                        val day = daily.optJSONObject(i) ?: continue
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(day.optString("date"), color = Muted, fontSize = 12.sp)
                            Text(appText(LocalAppLanguage.current, day.optLong("active_users").toString() + " aktive · " + day.optLong("app_opens") + " Aufrufe", day.optLong("active_users").toString() + " active · " + day.optLong("app_opens") + " opens"), color = Navy, fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                Text(localizedText(LocalAppLanguage.current, "Letzte 12 Monate"), color = Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val monthly = data.optJSONArray("monthly") ?: JSONArray()
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (i in 0 until monthly.length()) {
                        val month = monthly.optJSONObject(i) ?: continue
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(month.optString("month"), color = Muted, fontSize = 12.sp)
                            Text(appText(LocalAppLanguage.current, month.optLong("active_users").toString() + " aktive · " + month.optLong("app_opens") + " Aufrufe", month.optLong("active_users").toString() + " active · " + month.optLong("app_opens") + " opens"), color = Navy, fontSize = 12.sp)
                        }
                    }
                }
            }
            item {
                Text(localizedText(LocalAppLanguage.current, "Funktionsnutzung insgesamt"), color = Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val totals = featureSummary?.optJSONObject("totals") ?: JSONObject()
                SummaryCard("Dokumente hinzugefügt", totals.optLong("documents").toString(), "Gesamt", Icons.Default.Description)
                SummaryCard("Aufgaben erstellt", totals.optLong("tasks").toString(), "Gesamt", Icons.Default.CheckCircle)
                SummaryCard("Termine erstellt", totals.optLong("calendar_events").toString(), "Gesamt", Icons.Default.Event)
            }
            item {
                Text(localizedText(LocalAppLanguage.current, "Funktionsnutzung · letzte 30 Tage"), color = Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val dailyFeatures = featureSummary?.optJSONArray("daily") ?: JSONArray()
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (i in 0 until dailyFeatures.length()) {
                        val day = dailyFeatures.optJSONObject(i) ?: continue
                        Text(appText(LocalAppLanguage.current, day.optString("day") + " · " + day.optLong("documents") + " Dokumente · " + day.optLong("tasks") + " Aufgaben · " + day.optLong("calendar_events") + " Termine", day.optString("day") + " · " + day.optLong("documents") + " documents · " + day.optLong("tasks") + " tasks · " + day.optLong("calendar_events") + " appointments"), color = Navy, fontSize = 12.sp)
                    }
                }
            }
            item {
                Text(localizedText(LocalAppLanguage.current, "Funktionsnutzung · letzte 12 Monate"), color = Navy, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                val monthlyFeatures = featureSummary?.optJSONArray("monthly") ?: JSONArray()
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    for (i in 0 until monthlyFeatures.length()) {
                        val month = monthlyFeatures.optJSONObject(i) ?: continue
                        Text(appText(LocalAppLanguage.current, month.optString("month") + " · " + month.optLong("documents") + " Dokumente · " + month.optLong("tasks") + " Aufgaben · " + month.optLong("calendar_events") + " Termine", month.optString("month") + " · " + month.optLong("documents") + " documents · " + month.optLong("tasks") + " tasks · " + month.optLong("calendar_events") + " appointments"), color = Navy, fontSize = 12.sp)
                    }
                }
            }
            item {
                Text(localizedText(LocalAppLanguage.current, "Hinweis: Installationen werden erst nach der ersten Anmeldung erfasst. Downloads aus dem Play Store sind hier nicht enthalten."), color = Muted, fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun StatisticsScreen(
    tasks: List<TaskItem>,
    events: List<CalendarEntry>,
    documents: List<DocumentItem>,
    children: List<ChildProfile>
) {
    val completed = tasks.count { it.done }
    val open = tasks.count { !it.done }
    val overdue = tasks.count { task ->
        !task.done && DateNormalizer.parse(task.due)?.isBefore(java.time.LocalDate.now()) == true
    }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(localizedText(LocalAppLanguage.current, "Euer Familienüberblick"), color = Navy, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text(localizedText(LocalAppLanguage.current, "Ein kompakter Überblick über eure Organisation."), color = Muted, fontSize = 13.sp)
        }
        item { SummaryCard("Offene Aufgaben", open.toString(), "noch zu erledigen", Icons.Default.CheckCircle) }
        item { SummaryCard("Erledigte Aufgaben", completed.toString(), "bereits abgeschlossen", Icons.Default.TaskAlt) }
        item { SummaryCard("Überfällige Aufgaben", overdue.toString(), "bitte im Blick behalten", Icons.Default.Schedule) }
        item { SummaryCard("Termine", events.size.toString(), "im Familienkalender", Icons.Default.CalendarMonth) }
        item { SummaryCard("Dokumente", documents.size.toString(), "gespeicherte Schreiben", Icons.Default.Folder) }
        item { SummaryCard("Kinderprofile", children.count { !it.archived }.toString(), "aktive Profile", Icons.Default.Face) }
    }
}

@Composable
private fun ChildPicker(children: List<ChildProfile>, selectedId: String?, onSelect: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val selectedName = children.firstOrNull { it.id == selectedId }?.firstName ?: localizedText(LocalAppLanguage.current, "Alle Kinder / nicht zugeordnet")
    Box {
        OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(appText(LocalAppLanguage.current, "Kind: $selectedName", "Child: $selectedName")) }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, "Alle Kinder / nicht zugeordnet")) }, onClick = { onSelect(null); expanded = false })
            children.filterNot { it.archived }.forEach { child ->
                DropdownMenuItem(text = { Text(child.firstName) }, onClick = { onSelect(child.id); expanded = false })
            }
        }
    }
}

@Composable
private fun CalendarAddDialog(children: List<ChildProfile>, initialEvent: CalendarEntry? = null, onDismiss: () -> Unit, onSave: (String, String, String, String?, String) -> Unit) {
    var title by remember(initialEvent?.id) { mutableStateOf(initialEvent?.title.orEmpty()) }
    var date by remember(initialEvent?.id) { mutableStateOf(initialEvent?.date.orEmpty()) }
    var note by remember(initialEvent?.id) { mutableStateOf(initialEvent?.note.orEmpty()) }
    var childId by remember(initialEvent?.id) { mutableStateOf(initialEvent?.childId) }
    var recurrence by remember(initialEvent?.id) { mutableStateOf(initialEvent?.recurrence ?: "none") }
    var repeatExpanded by remember { mutableStateOf(false) }
    val recurrenceDateValid = recurrence == "none" || DateNormalizer.parse(date) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(appText(LocalAppLanguage.current, if (initialEvent == null) "Neuer Termin" else "Termin bearbeiten", if (initialEvent == null) "New appointment" else "Edit appointment"), color = Navy, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it.take(200) }, label = { Text(localizedText(LocalAppLanguage.current, "Titel des Termins")) }, supportingText = { Text("${title.length}/200") }, singleLine = true)
                OutlinedTextField(date, { date = it.take(40) }, label = { Text(localizedText(LocalAppLanguage.current, "Datum (z. B. 18.01.2027)")) }, singleLine = true)
                if (!recurrenceDateValid) Text(localizedText(LocalAppLanguage.current, "Für eine Wiederholung bitte ein gültiges Datum eingeben."), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                OutlinedTextField(note, { note = it.take(10000) }, label = { Text(localizedText(LocalAppLanguage.current, "Zusätzliche Info (optional)")) }, supportingText = { Text("${note.length}/10000") })
                ChildPicker(children, childId) { childId = it }
                Box { OutlinedButton(onClick = { repeatExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(appText(LocalAppLanguage.current, "Wiederholung: ${recurrenceLabel(recurrence, LocalAppLanguage.current)}", "Repeat: ${recurrenceLabel(recurrence, LocalAppLanguage.current)}")) }; DropdownMenu(expanded = repeatExpanded, onDismissRequest = { repeatExpanded = false }) { listOf("none", "weekly", "monthly", "yearly").forEach { value -> DropdownMenuItem(text = { Text(recurrenceLabel(value, LocalAppLanguage.current)) }, onClick = { recurrence = value; repeatExpanded = false }) } } }
            }
        },
        confirmButton = { TextButton(onClick = { if (title.isNotBlank() && recurrenceDateValid) onSave(title.trim(), date.trim(), note.trim(), childId, recurrence) }, enabled = title.isNotBlank() && recurrenceDateValid) { Text(localizedText(LocalAppLanguage.current, "Speichern"), color = Turquoise) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) } }
    )
}

@Composable
private fun TasksScreen(tasks: List<TaskItem>, members: List<ParentMember>, children: List<ChildProfile>, onAdd: (String, String, String, String?, String?, String) -> Unit, onEdit: (TaskItem) -> Unit, onToggle: (String) -> Unit, onDelete: (String) -> Unit) {
    var showDialog by remember { mutableStateOf(false) }
    var editingTask by remember { mutableStateOf<TaskItem?>(null) }
    var selectedStatus by remember { mutableStateOf("all") }
    var selectedAssignee by remember { mutableStateOf<String?>(null) }
    var assigneeMenuExpanded by remember { mutableStateOf(false) }
    val today = java.time.LocalDate.now()
    fun isOverdue(task: TaskItem): Boolean {
        val dueDate = DateNormalizer.parse(task.due) ?: return false
        return !task.done && dueDate.isBefore(today)
    }
    val assignedTasks = tasks.filter { task ->
        when (selectedAssignee) {
            null -> true
            "__unassigned__" -> task.assignedToId.isNullOrBlank() || task.assignedTo == "Noch nicht zugeteilt"
            else -> task.assignedToId == selectedAssignee
        }
    }
    val filteredTasks = assignedTasks.filter { task ->
        when (selectedStatus) {
            "open" -> !task.done
            "overdue" -> isOverdue(task)
            "done" -> task.done
            else -> true
        }
    }.sortedWith(
        compareBy<TaskItem> { if (it.done) 1 else 0 }
            .thenBy { DateNormalizer.parse(it.due) ?: java.time.LocalDate.MAX }
    )
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text(appText(LocalAppLanguage.current, "${tasks.count { !it.done }} offen · ${tasks.count { isOverdue(it) }} überfällig · ${tasks.count { it.done }} erledigt", "${tasks.count { !it.done }} open · ${tasks.count { isOverdue(it) }} overdue · ${tasks.count { it.done }} completed"), color = Muted, fontSize = 11.sp)
                Box {
                    OutlinedButton(onClick = { assigneeMenuExpanded = true }) {
                        Text(appText(LocalAppLanguage.current, "Zuständig: ${when (selectedAssignee) { null -> "Alle"; "__unassigned__" -> "Niemand"; else -> members.firstOrNull { it.id == selectedAssignee }?.label ?: "Elternteil" }}", "Assigned to: ${when (selectedAssignee) { null -> "All"; "__unassigned__" -> "Nobody"; else -> members.firstOrNull { it.id == selectedAssignee }?.label ?: "Parent" }}"))
                    }
                    DropdownMenu(expanded = assigneeMenuExpanded, onDismissRequest = { assigneeMenuExpanded = false }) {
                        DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, "Alle Eltern")) }, onClick = { selectedAssignee = null; assigneeMenuExpanded = false })
                        DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, "Nicht zugeteilt")) }, onClick = { selectedAssignee = "__unassigned__"; assigneeMenuExpanded = false })
                        members.forEach { member ->
                            DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, member.label)) }, onClick = { selectedAssignee = member.id; assigneeMenuExpanded = false })
                        }
                    }
                }
            }
            Button(onClick = { showDialog = true }, colors = ButtonDefaults.buttonColors(containerColor = Turquoise)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(localizedText(LocalAppLanguage.current, "Hinzufügen"))
            }
        }
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = selectedStatus == "all", onClick = { selectedStatus = "all" }, label = { Text(localizedText(LocalAppLanguage.current, "Alle")) })
                FilterChip(selected = selectedStatus == "open", onClick = { selectedStatus = "open" }, label = { Text(localizedText(LocalAppLanguage.current, "Offen")) })
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(selected = selectedStatus == "overdue", onClick = { selectedStatus = "overdue" }, label = { Text(localizedText(LocalAppLanguage.current, "Überfällig")) })
                FilterChip(selected = selectedStatus == "done", onClick = { selectedStatus = "done" }, label = { Text(localizedText(LocalAppLanguage.current, "Erledigt")) })
            }
        }
        if (tasks.isEmpty()) {
            EmptyState("Noch keine Aufgaben", "Lege eine Aufgabe an und teile sie Mama oder Papa zu.", Icons.Default.CheckCircle)
        } else if (filteredTasks.isEmpty()) {
            EmptyState("Keine passenden Aufgaben", "Für diese Zuständigkeit und diesen Status gibt es gerade keine Einträge.", Icons.Default.FilterList)
        } else {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(filteredTasks, key = { it.id }) { task ->
                    TaskCard(task, onToggle = { onToggle(task.id) }, onEdit = { editingTask = task }, onDelete = { onDelete(task.id) }, childLabel = children.firstOrNull { it.id == task.childId }?.firstName)
                }
            }
        }
    }
    if (showDialog) TaskAddDialog(members = members, children = children, onDismiss = { showDialog = false }) { name, date, member, childId, recurrence ->
        onAdd(name, date, member?.label ?: "Noch nicht zugeteilt", member?.id, childId, recurrence)
        showDialog = false
    }
    editingTask?.let { task ->
        TaskEditDialog(task, members, children, onDismiss = { editingTask = null }) { updated ->
            onEdit(updated)
            editingTask = null
        }
    }
}

@Composable
private fun TaskAddDialog(members: List<ParentMember>, children: List<ChildProfile>, onDismiss: () -> Unit, onSave: (String, String, ParentMember?, String?, String) -> Unit) {
    var title by remember { mutableStateOf("") }
    var due by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<ParentMember?>(null) }
    var selectedChildId by remember { mutableStateOf<String?>(null) }
    var recurrence by remember { mutableStateOf("none") }
    var repeatExpanded by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val recurrenceDateValid = recurrence == "none" || DateNormalizer.parse(due) != null
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedText(LocalAppLanguage.current, "Neue Aufgabe"), color = Navy, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it.take(200) }, label = { Text(localizedText(LocalAppLanguage.current, "Was ist zu erledigen?")) }, supportingText = { Text("${title.length}/200") }, singleLine = true)
                OutlinedTextField(due, { due = it.take(40) }, label = { Text(localizedText(LocalAppLanguage.current, "Bis wann? (z. B. 12.01.)")) }, singleLine = true)
                if (!recurrenceDateValid) Text(localizedText(LocalAppLanguage.current, "Für eine Wiederholung bitte ein gültiges Datum eingeben."), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                ChildPicker(children, selectedChildId) { selectedChildId = it }
                Box {
                    OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) { Text(selected?.label ?: localizedText(LocalAppLanguage.current, "Nicht zugeteilt")) }
                    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                        DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, "Nicht zugeteilt")) }, onClick = { selected = null; expanded = false })
                        members.forEach { member -> DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, member.label)) }, onClick = { selected = member; expanded = false }) }
                    }
                }
                if (members.isEmpty()) Text(localizedText(LocalAppLanguage.current, "Verbinde zuerst beide Elternkonten, um Aufgaben zuzuweisen."), color = Muted, fontSize = 12.sp)
                Box { OutlinedButton(onClick = { repeatExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(appText(LocalAppLanguage.current, "Wiederholung: ${recurrenceLabel(recurrence, LocalAppLanguage.current)}", "Repeat: ${recurrenceLabel(recurrence, LocalAppLanguage.current)}")) }; DropdownMenu(expanded = repeatExpanded, onDismissRequest = { repeatExpanded = false }) { listOf("none", "weekly", "monthly", "yearly").forEach { value -> DropdownMenuItem(text = { Text(recurrenceLabel(value, LocalAppLanguage.current)) }, onClick = { recurrence = value; repeatExpanded = false }) } } }
            }
        },
        confirmButton = { TextButton(onClick = { if (title.isNotBlank() && recurrenceDateValid) onSave(title.trim(), due.trim(), selected, selectedChildId, recurrence) }, enabled = title.isNotBlank() && recurrenceDateValid) { Text(localizedText(LocalAppLanguage.current, "Speichern"), color = Turquoise) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) } }
    )
}
@Composable
private fun TaskEditDialog(
    task: TaskItem,
    members: List<ParentMember>,
    children: List<ChildProfile>,
    onDismiss: () -> Unit,
    onSave: (TaskItem) -> Unit
) {
    var title by remember(task.id) { mutableStateOf(task.title) }
    var due by remember(task.id) { mutableStateOf(task.due) }
    var selectedMemberId by remember(task.id) { mutableStateOf(task.assignedToId) }
    var selectedChildId by remember(task.id) { mutableStateOf(task.childId) }
    var recurrence by remember(task.id) { mutableStateOf(task.recurrence) }
    var memberExpanded by remember { mutableStateOf(false) }
    var recurrenceExpanded by remember { mutableStateOf(false) }
    val recurrenceDateValid = recurrence == "none" || DateNormalizer.parse(due) != null
    val selectedMember = members.firstOrNull { it.id == selectedMemberId }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedText(LocalAppLanguage.current, "Aufgabe bearbeiten"), color = Navy, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(title, { title = it.take(200) }, label = { Text(localizedText(LocalAppLanguage.current, "Aufgabe")) }, singleLine = true)
                OutlinedTextField(due, { due = it.take(40) }, label = { Text(localizedText(LocalAppLanguage.current, "Fällig am")) }, singleLine = true)
                if (!recurrenceDateValid) Text(localizedText(LocalAppLanguage.current, "Für eine Wiederholung bitte ein gültiges Datum eingeben."), color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
                Box {
                    OutlinedButton(onClick = { memberExpanded = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(selectedMember?.label ?: localizedText(LocalAppLanguage.current, "Nicht zugeteilt"))
                    }
                    DropdownMenu(expanded = memberExpanded, onDismissRequest = { memberExpanded = false }) {
                        DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, "Nicht zugeteilt")) }, onClick = { selectedMemberId = null; memberExpanded = false })
                        members.forEach { member -> DropdownMenuItem(text = { Text(localizedText(LocalAppLanguage.current, member.label)) }, onClick = { selectedMemberId = member.id; memberExpanded = false }) }
                    }
                }
                ChildPicker(children, selectedChildId) { selectedChildId = it }
                Box {
                    OutlinedButton(onClick = { recurrenceExpanded = true }, modifier = Modifier.fillMaxWidth()) { Text(appText(LocalAppLanguage.current, "Wiederholung: ${recurrenceLabel(recurrence, LocalAppLanguage.current)}", "Repeat: ${recurrenceLabel(recurrence, LocalAppLanguage.current)}")) }
                    DropdownMenu(expanded = recurrenceExpanded, onDismissRequest = { recurrenceExpanded = false }) {
                        listOf("none", "weekly", "monthly", "yearly").forEach { value ->
                            DropdownMenuItem(text = { Text(recurrenceLabel(value, LocalAppLanguage.current)) }, onClick = { recurrence = value; recurrenceExpanded = false })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (title.isNotBlank() && recurrenceDateValid) onSave(task.copy(
                    title = title.trim(), due = due.trim(),
                    assignedTo = selectedMember?.label ?: "Noch nicht zugeteilt",
                    assignedToId = selectedMember?.id,
                    childId = selectedChildId, recurrence = recurrence
                ))
            }, enabled = title.isNotBlank() && recurrenceDateValid) { Text(localizedText(LocalAppLanguage.current, "Speichern"), color = Turquoise) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) } }
    )
}

@Composable
private fun TaskCard(task: TaskItem, onToggle: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, childLabel: String? = null) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = task.done, onCheckedChange = { onToggle() }, colors = CheckboxDefaults.colors(checkedColor = Turquoise))
            Column(Modifier.weight(1f)) {
                Text(task.title, color = Navy, fontWeight = FontWeight.SemiBold)
                Text((listOf(task.due.takeIf { it.isNotBlank() }, task.assignedTo.takeUnless { it == "Noch nicht zugeteilt" } ?: localizedText(LocalAppLanguage.current, "Noch nicht zugeteilt"), childLabel?.let { appText(LocalAppLanguage.current, "Kind: $it", "Child: $it") }, task.recurrence.takeIf { it != "none" }?.let { appText(LocalAppLanguage.current, "Wiederholt: ${recurrenceLabel(it, LocalAppLanguage.current)}", "Repeats: ${recurrenceLabel(it, LocalAppLanguage.current)}") })).filterNotNull().joinToString(" · "), color = Muted, fontSize = 12.sp)
            }
            if (task.done) Icon(Icons.Default.CheckCircle, null, tint = Turquoise)
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, localizedText(LocalAppLanguage.current, "Aufgabe bearbeiten"), tint = Turquoise) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, localizedText(LocalAppLanguage.current, "Aufgabe löschen"), tint = Muted) }
        }
    }
}

@Composable
private fun CalendarScreen(events: List<CalendarEntry>, children: List<ChildProfile>, onAdd: (String, String, String, String?, String) -> Unit, onEdit: (CalendarEntry) -> Unit, onDelete: (String) -> Unit) {
    var showDialog by remember { mutableStateOf(false) }
    var editingEvent by remember { mutableStateOf<CalendarEntry?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.End) {
            Button(onClick = { showDialog = true }, colors = ButtonDefaults.buttonColors(containerColor = Turquoise)) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(localizedText(LocalAppLanguage.current, "Termin hinzufügen"))
            }
        }
        if (events.isEmpty()) EmptyState("Dein Kalender ist noch leer", "Trage Elternabende, Ausflüge, Feste und Fristen ein.", Icons.Default.CalendarMonth)
        else LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items(events.sortedWith(compareBy<CalendarEntry> { DateNormalizer.parse(it.date) ?: java.time.LocalDate.MAX })) { event ->
                EventCard(event, onEdit = { editingEvent = event; showDialog = true }, onDelete = { onDelete(event.id) }, childLabel = children.firstOrNull { it.id == event.childId }?.firstName)
            }
        }
    }
    if (showDialog) CalendarAddDialog(children = children, initialEvent = editingEvent, onDismiss = { showDialog = false; editingEvent = null }) { name, date, note, childId, recurrence ->
        val current = editingEvent
        if (current == null) onAdd(name, date, note, childId, recurrence)
        else onEdit(current.copy(title = name, date = date, note = note, childId = childId, recurrence = recurrence))
        showDialog = false
        editingEvent = null
    }
}

@Composable
private fun EventCard(event: CalendarEntry, onEdit: () -> Unit, onDelete: () -> Unit, childLabel: String? = null) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Event, null, tint = Turquoise, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(12.dp))
            Column {
                Text(event.title, color = Navy, fontWeight = FontWeight.Bold)
                Text(event.date + if (event.recurrence != "none") " · ${recurrenceLabel(event.recurrence, LocalAppLanguage.current)}" else "", color = Turquoise, fontWeight = FontWeight.Medium, fontSize = 13.sp)
                childLabel?.let { Text(appText(LocalAppLanguage.current, "Kind: $it", "Child: $it"), color = Turquoise, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                if (event.note.isNotBlank()) Text(event.note, color = Muted, fontSize = 12.sp)
            }
            IconButton(onClick = onEdit) { Icon(Icons.Default.Edit, localizedText(LocalAppLanguage.current, "Termin bearbeiten"), tint = Turquoise) }
            IconButton(onClick = onDelete) { Icon(Icons.Default.Delete, localizedText(LocalAppLanguage.current, "Termin löschen"), tint = Muted) }
        }
    }
}

@Composable
private fun DocumentsScreen(documents: List<DocumentItem>, children: List<ChildProfile>, pendingPhotoImport: Boolean, onPhotoImportHandled: () -> Unit, onConsumeOcr: suspend () -> Unit, onAdd: suspend (String, String, String?, Uri?) -> Unit, onEdit: (DocumentItem) -> Unit, onDelete: (String) -> Unit, onOpenOriginal: suspend (DocumentItem) -> Unit, onApplyHints: (DocumentHints, String?) -> Unit) {
    var showDialog by remember { mutableStateOf(false) }
    var editingDocument by remember { mutableStateOf<DocumentItem?>(null) }
    var deletingDocument by remember { mutableStateOf<DocumentItem?>(null) }
    var scanning by remember { mutableStateOf(false) }
    var scanMessage by remember { mutableStateOf<String?>(null) }
    var reviewHints by remember { mutableStateOf<DocumentHints?>(null) }
    var selectedChildId by remember { mutableStateOf<String?>(null) }
    var searchQuery by remember { mutableStateOf("") }
    var filterChildId by remember { mutableStateOf<String?>(null) }
    val filteredDocuments = remember(documents, searchQuery, filterChildId) {
        documents.filter { doc ->
            val matchesSearch = searchQuery.isBlank() ||
                doc.title.contains(searchQuery.trim(), ignoreCase = true) ||
                doc.note.contains(searchQuery.trim(), ignoreCase = true)
            val matchesChild = filterChildId == null || doc.childId == filterChildId
            matchesSearch && matchesChild
        }
    }
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNotEmpty()) {
            scanning = true
            scanMessage = appText(AppLanguage.load(context), "${uris.size} Bild(er) werden gelesen …", "Reading ${uris.size} image(s) …")
            coroutineScope.launch {
                val combinedHints = mutableListOf<DocumentHints>()
                var successful = 0
                var failed = 0
                var quotaMessage: String? = null
                uris.forEachIndexed { index, uri ->
                    if (quotaMessage != null) return@forEachIndexed
                    scanMessage = appText(AppLanguage.load(context), "Bild ${index + 1} von ${uris.size} wird gelesen …", "Reading image ${index + 1} of ${uris.size} …")
                    try {
                        onConsumeOcr()
                        val extracted = PhotoTextExtractor.extract(context, uri)
                        if (extracted.isNotBlank()) {
                            onAdd(documentDisplayName(context, uri), extracted, selectedChildId, uri)
                            combinedHints.add(DocumentHintParser.parse(extracted))
                            successful++
                        } else failed++
                    } catch (e: FamilyUsageLimitReached) {
                        quotaMessage = e.message ?: "Das monatliche OCR-Kontingent ist aufgebraucht."
                    } catch (_: Exception) {
                        failed++
                    }
                }
                if (combinedHints.isNotEmpty()) {
                    reviewHints = DocumentHints(
                        dates = combinedHints.flatMap { it.dates }.distinct(),
                        amounts = combinedHints.flatMap { it.amounts }.distinct(),
                        actionLines = combinedHints.flatMap { it.actionLines }.distinct(),
                        urgentLines = combinedHints.flatMap { it.urgentLines }.distinct(),
                        paymentLines = combinedHints.flatMap { it.paymentLines }.distinct()
                    )
                }
                scanMessage = appText(
                    AppLanguage.load(context),
                    "$successful von ${uris.size} Bildern gelesen" + (if (failed > 0) " · $failed fehlgeschlagen" else "") + (if (quotaMessage != null) " · ${quotaMessage} Weitere Bilder wurden übersprungen." else if (combinedHints.isNotEmpty()) ". Hinweise bitte prüfen." else "."),
                    "$successful of ${uris.size} images read" + (if (failed > 0) " · $failed failed" else "") + (if (quotaMessage != null) " · ${quotaMessage} More images were skipped." else if (combinedHints.isNotEmpty()) ". Please review the suggestions." else ".")
                )
                scanning = false
            }
        }
    }
    LaunchedEffect(pendingPhotoImport) {
        if (pendingPhotoImport) {
            onPhotoImportHandled()
            imagePicker.launch("image/*")
        }
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            scanning = true
            scanMessage = appText(AppLanguage.load(context), "${uris.size} PDF(s) werden gelesen …", "Reading ${uris.size} PDF(s) …")
            coroutineScope.launch {
                val combinedHints = mutableListOf<DocumentHints>()
                var successful = 0
                var failed = 0
                var pagesRead = 0
                var quotaMessage: String? = null
                uris.forEachIndexed { index, uri ->
                    if (quotaMessage != null) return@forEachIndexed
                    scanMessage = appText(AppLanguage.load(context), "PDF ${index + 1} von ${uris.size} wird gelesen …", "Reading PDF ${index + 1} of ${uris.size} …")
                    try {
                        onConsumeOcr()
                        val result = PdfTextExtractor.extract(context, uri)
                        val title = documentDisplayName(context, uri)
                        onAdd(title, result.text, selectedChildId, uri)
                        if (result.text.isNotBlank()) combinedHints.add(DocumentHintParser.parse(result.text))
                        pagesRead += result.processedPages
                        successful++
                    } catch (e: FamilyUsageLimitReached) {
                        quotaMessage = e.message ?: "Das monatliche OCR-Kontingent ist aufgebraucht."
                    } catch (_: Exception) {
                        failed++
                    }
                }
                if (combinedHints.isNotEmpty()) {
                    reviewHints = DocumentHints(
                        dates = combinedHints.flatMap { it.dates }.distinct(),
                        amounts = combinedHints.flatMap { it.amounts }.distinct(),
                        actionLines = combinedHints.flatMap { it.actionLines }.distinct(),
                        urgentLines = combinedHints.flatMap { it.urgentLines }.distinct(),
                        paymentLines = combinedHints.flatMap { it.paymentLines }.distinct()
                    )
                }
                scanMessage = appText(
                    AppLanguage.load(context),
                    "$successful von ${uris.size} PDFs gelesen · $pagesRead Seiten" + (if (failed > 0) " · $failed fehlgeschlagen" else "") + (if (quotaMessage != null) " · ${quotaMessage} Weitere PDFs wurden übersprungen." else if (combinedHints.isNotEmpty()) ". Hinweise bitte prüfen." else "."),
                    "$successful of ${uris.size} PDFs read · $pagesRead pages" + (if (failed > 0) " · $failed failed" else "") + (if (quotaMessage != null) " · ${quotaMessage} More PDFs were skipped." else if (combinedHints.isNotEmpty()) ". Please review the suggestions." else ".")
                )
                scanning = false
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(localizedText(LocalAppLanguage.current, "Dokumente sammeln"), color = Navy, fontWeight = FontWeight.Bold, fontSize = 17.sp)
                ChildPicker(children, selectedChildId) { selectedChildId = it }
                Spacer(Modifier.height(5.dp))
                Text(localizedText(LocalAppLanguage.current, "Hier findest du deine gespeicherten Dokumente. Neue Fotos fügst du direkt auf der Startseite hinzu."), color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = { pdfPicker.launch(arrayOf("application/pdf")) },
                    enabled = !scanning,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.PictureAsPdf, null); Spacer(Modifier.width(6.dp))
                    Text(appText(LocalAppLanguage.current, if (scanning) "PDF wird gelesen …" else "Mehrere PDFs auswählen", if (scanning) "Reading PDF …" else "Select multiple PDFs"))
                }
                OutlinedButton(onClick = { showDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Default.Add, null); Spacer(Modifier.width(6.dp)); Text(localizedText(LocalAppLanguage.current, "Hinweis manuell speichern"))
                }
                if (scanMessage != null) Text(scanMessage!!, color = Muted, fontSize = 12.sp)
            }
        }
        if (documents.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                EmptyState("Noch keine Dokumente", "Fotos und gespeicherte Hinweise erscheinen hier.", Icons.Default.Folder)
            }
        } else {
            Column(Modifier.weight(1f).fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it.take(120) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text(localizedText(LocalAppLanguage.current, "Dokumente durchsuchen")) },
                        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                        trailingIcon = {
                            if (searchQuery.isNotBlank()) IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = "Suche löschen")
                            }
                        }
                    )
                    ChildPicker(children, filterChildId) { filterChildId = it }
                    Text(appText(LocalAppLanguage.current, "${filteredDocuments.size} von ${documents.size} Dokumenten", "${filteredDocuments.size} of ${documents.size} documents"), color = Muted, fontSize = 12.sp)
                }
                if (filteredDocuments.isEmpty()) {
                    EmptyState("Keine passenden Dokumente", "Ändere den Suchbegriff oder die Kind-Auswahl.", Icons.Default.Search)
                } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(filteredDocuments, key = { it.id }) { doc ->
                Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text(doc.title, color = Navy, fontWeight = FontWeight.Bold)
                        children.firstOrNull { it.id == doc.childId }?.let { Text(appText(LocalAppLanguage.current, "Kind: ${it.firstName}", "Child: ${it.firstName}"), color = Turquoise, fontSize = 12.sp, fontWeight = FontWeight.SemiBold) }
                        if (doc.changeSummary.isNotBlank()) {
                            Text(localizedText(LocalAppLanguage.current, "ÄNDERUNG ERKANNT"), color = Color(0xFFB26A00), fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            Text(localizedText(LocalAppLanguage.current, doc.changeSummary), color = Navy, fontSize = 12.sp)
                            Text(localizedText(LocalAppLanguage.current, "Vorherige Fassung bleibt gespeichert."), color = Muted, fontSize = 11.sp)
                        }
                        Text(if (doc.note.isBlank()) localizedText(LocalAppLanguage.current, "Kein Text erkannt. Das Originaldokument ist gespeichert.") else doc.note, color = Muted, fontSize = 13.sp, maxLines = 8)
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            if (doc.storagePath != null) TextButton(onClick = { coroutineScope.launch { try { onOpenOriginal(doc) } catch (e: Exception) { scanMessage = e.message ?: appText(AppLanguage.load(context), "Original konnte nicht geöffnet werden.", "Could not open original.") } } }) {
                                Icon(Icons.Default.OpenInNew, null); Spacer(Modifier.width(4.dp)); Text(localizedText(LocalAppLanguage.current, "Original öffnen"))
                            }
                            TextButton(onClick = { editingDocument = doc }) {
                                Icon(Icons.Default.Edit, null); Spacer(Modifier.width(4.dp)); Text(localizedText(LocalAppLanguage.current, "Bearbeiten"))
                            }
                            TextButton(onClick = { deletingDocument = doc }) {
                                Icon(Icons.Default.Delete, null); Spacer(Modifier.width(4.dp)); Text(localizedText(LocalAppLanguage.current, "Löschen"))
                            }
                        }
                    }
                }
            }
            }
        }
    }
    reviewHints?.let { hints ->
        AlertDialog(
            onDismissRequest = { reviewHints = null },
            title = { Text(localizedText(LocalAppLanguage.current, "Erkannte Hinweise prüfen"), color = Navy, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(localizedText(LocalAppLanguage.current, "Datumsangaben"), color = Navy, fontWeight = FontWeight.Bold)
                    Text(if (hints.dates.isEmpty()) localizedText(LocalAppLanguage.current, "Keine eindeutigen Datumsangaben gefunden.") else hints.dates.joinToString("\n"), color = Muted)
                    Text(localizedText(LocalAppLanguage.current, "Geldbeträge"), color = Navy, fontWeight = FontWeight.Bold)
                    Text(if (hints.amounts.isEmpty()) localizedText(LocalAppLanguage.current, "Keine Geldbeträge gefunden.") else hints.amounts.joinToString(", "), color = Muted)
                    if (hints.urgentLines.isNotEmpty()) {
                        Text(localizedText(LocalAppLanguage.current, "🔴 Hohe Priorität / Fristen"), color = Color(0xFFB3261E), fontWeight = FontWeight.Bold)
                        Text(hints.urgentLines.joinToString("\n"), color = Muted)
                    }
                    if (hints.paymentLines.isNotEmpty() || hints.amounts.isNotEmpty()) {
                        Text(localizedText(LocalAppLanguage.current, "💶 Zahlungen"), color = Navy, fontWeight = FontWeight.Bold)
                        Text((hints.paymentLines + hints.amounts).distinct().joinToString("\n"), color = Muted)
                    }
                    Text(localizedText(LocalAppLanguage.current, "Weitere mögliche Aufgaben"), color = Navy, fontWeight = FontWeight.Bold)
                    val otherActions = hints.actionLines.filterNot { it in hints.urgentLines || it in hints.paymentLines }
                    Text(if (otherActions.isEmpty()) localizedText(LocalAppLanguage.current, "Keine weiteren Aufgaben erkannt.") else otherActions.joinToString("\n"), color = Muted)
                    Text(localizedText(LocalAppLanguage.current, "Bitte prüfe alle Angaben im Originaldokument. Die Erkennung kann Fehler enthalten."), color = Muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { onApplyHints(hints, selectedChildId); reviewHints = null }) { Text(localizedText(LocalAppLanguage.current, "Vorschläge übernehmen"), color = Turquoise) }
            },
            dismissButton = { TextButton(onClick = { reviewHints = null }) { Text(localizedText(LocalAppLanguage.current, "Nur Dokument speichern")) } }
        )
    }
    if (showDialog) AddItemDialog(title = "Hinweis speichern", firstLabel = "Titel", secondLabel = "Inhalt / wichtige Information", onDismiss = { showDialog = false }) { title, note, _ ->
        coroutineScope.launch { onAdd(title, note, selectedChildId, null) }; showDialog = false
    }
    deletingDocument?.let { document ->
        AlertDialog(
            onDismissRequest = { deletingDocument = null },
            title = { Text(localizedText(LocalAppLanguage.current, "Dokument löschen?"), color = Navy, fontWeight = FontWeight.Bold) },
            text = { Text(appText(LocalAppLanguage.current, "Möchtest du \"${document.title}\" wirklich löschen? Bei einem verbundenen Familienkonto wird die Löschung auch mit dem anderen Elternteil synchronisiert.", "Do you really want to delete \"${document.title}\"? If your family account is connected, this deletion will also sync with the other parent."), color = Muted) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(document.id)
                    deletingDocument = null
                }) { Text(localizedText(LocalAppLanguage.current, "Endgültig löschen"), color = Color(0xFFB3261E)) }
            },
            dismissButton = {
                TextButton(onClick = { deletingDocument = null }) { Text(localizedText(LocalAppLanguage.current, "Abbrechen"), color = Turquoise) }
            }
        )
    }
    editingDocument?.let { document ->
        DocumentEditDialog(
            document = document,
            children = children,
            onDismiss = { editingDocument = null },
            onSave = { updated -> onEdit(updated); editingDocument = null }
        )
    }
    }
}

@Composable
private fun DocumentEditDialog(
    document: DocumentItem,
    children: List<ChildProfile>,
    onDismiss: () -> Unit,
    onSave: (DocumentItem) -> Unit
) {
    var title by remember(document.id) { mutableStateOf(document.title) }
    var note by remember(document.id) { mutableStateOf(document.note) }
    var childId by remember(document.id) { mutableStateOf(document.childId) }
    val hasChanges = title.trim() != document.title || note.trim() != document.note || childId != document.childId
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedText(LocalAppLanguage.current, "Dokument bearbeiten"), color = Navy, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(200) },
                    label = { Text(localizedText(LocalAppLanguage.current, "Dokumenttitel")) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it.take(240000) },
                    label = { Text(localizedText(LocalAppLanguage.current, "Erkannter Text / Inhalt")) },
                    minLines = 5,
                    maxLines = 10,
                    modifier = Modifier.fillMaxWidth()
                )
                ChildPicker(children, childId) { childId = it }
                Text(localizedText(LocalAppLanguage.current, "Die vorherige Fassung bleibt als Änderungsverlauf erhalten."), color = Muted, fontSize = 12.sp)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(document.copy(
                        title = title.trim(),
                        note = note.trim(),
                        previousNote = document.note,
                        changeSummary = "Manuell bearbeitet · vorherige Fassung gespeichert.",
                        childId = childId
                    ))
                },
                enabled = title.isNotBlank() && hasChanges
            ) { Text(localizedText(LocalAppLanguage.current, "Änderungen speichern"), color = Turquoise) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) } }
    )
}

@Composable
private fun AppLockSettingsScreen(context: Context) {
    val authenticators = BiometricManager.Authenticators.BIOMETRIC_STRONG or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL
    val lockAvailable = remember {
        BiometricManager.from(context).canAuthenticate(authenticators) ==
            BiometricManager.BIOMETRIC_SUCCESS
    }
    var enabled by remember {
        mutableStateOf(context.getSharedPreferences("kinderkompass_security", Context.MODE_PRIVATE)
            .getBoolean("app_lock_enabled", false))
    }
    Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Card(colors = CardDefaults.cardColors(containerColor = Color.White), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = Turquoise, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(localizedText(LocalAppLanguage.current, "App-Sperre"), color = Navy, fontWeight = FontWeight.Bold, fontSize = 18.sp)
                        Text(localizedText(LocalAppLanguage.current, "Schützt private Familieninformationen."), color = Muted, fontSize = 13.sp)
                    }
                    Switch(
                        checked = enabled,
                        enabled = lockAvailable || enabled,
                        onCheckedChange = { requested ->
                            if (requested && !lockAvailable) return@Switch
                            enabled = requested
                            context.getSharedPreferences("kinderkompass_security", Context.MODE_PRIVATE)
                                .edit().putBoolean("app_lock_enabled", requested).apply()
                        }
                    )
                }
                Text(localizedText(LocalAppLanguage.current, "Wenn aktiviert, verlangt JADENORA Kids beim Öffnen und bei der Rückkehr zur App eine Bestätigung per Fingerabdruck oder Geräte-PIN."), color = Muted, fontSize = 14.sp)
                if (lockAvailable) {
                    Text(localizedText(LocalAppLanguage.current, "Gerätesperre verfügbar. Die App-Sperre kann ein- und ausgeschaltet werden."), color = Turquoise, fontSize = 12.sp)
                } else {
                    Text(localizedText(LocalAppLanguage.current, "Keine geeignete Displaysperre gefunden. Richte zuerst eine PIN, ein Muster oder einen Fingerabdruck in den Android-Einstellungen ein. Danach kannst du die App-Sperre aktivieren."), color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

private fun recurrenceLabel(value: String, language: AppLanguage = AppLanguage.GERMAN): String = when (value) {
    "weekly" -> appText(language, "Wöchentlich", "Weekly")
    "monthly" -> appText(language, "Monatlich", "Monthly")
    "yearly" -> appText(language, "Jährlich", "Yearly")
    else -> appText(language, "Keine", "None")
}

private fun nextRecurringDate(rawDate: String, recurrence: String, language: AppLanguage = AppLanguage.GERMAN): String? =
    DateNormalizer.nextRecurringDate(rawDate, recurrence, language)

private fun normalizeDocumentText(value: String): String =
    value.lowercase()
        .replace(Regex("\\s+"), " ")
        .replace(Regex("[^\\p{L}\\p{N}€,.]"), "")
        .trim()

private fun documentDisplayName(context: Context, uri: android.net.Uri): String {
    return try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (column >= 0 && cursor.moveToFirst()) {
                cursor.getString(column)?.takeIf { it.isNotBlank() }?.take(80)
            } else null
        } ?: "PDF-Dokument"
    } catch (_: Exception) {
        "PDF-Dokument"
    }
}

@Composable
private fun FeatureLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Default.CheckCircleOutline, null, tint = Turquoise)
        Spacer(Modifier.width(9.dp))
        Text(text, color = Navy)
    }
}

@Composable
private fun EmptyState(title: String, description: String, icon: androidx.compose.ui.graphics.vector.ImageVector) {
    Column(Modifier.fillMaxSize().padding(28.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = Turquoise, modifier = Modifier.size(54.dp))
        Spacer(Modifier.height(14.dp))
        Text(localizedText(LocalAppLanguage.current, title), color = Navy, fontSize = 20.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text(localizedText(LocalAppLanguage.current, description), color = Muted, fontSize = 14.sp)
    }
}

@Composable
private fun AddItemDialog(
    title: String,
    firstLabel: String,
    secondLabel: String,
    onDismiss: () -> Unit,
    thirdLabel: String = "",
    showThird: Boolean = false,
    onSave: (String, String, String) -> Unit
) {
    var first by remember { mutableStateOf("") }
    var second by remember { mutableStateOf("") }
    var third by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(localizedText(LocalAppLanguage.current, title), color = Navy, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(first, { first = it.take(200) }, label = { Text(localizedText(LocalAppLanguage.current, firstLabel)) }, supportingText = { Text("${first.length}/200") }, singleLine = true)
                OutlinedTextField(second, { second = it.take(240000) }, label = { Text(localizedText(LocalAppLanguage.current, secondLabel)) }, supportingText = { Text("${second.length}/240000") }, singleLine = !showThird)
                if (showThird) OutlinedTextField(third, { third = it }, label = { Text(localizedText(LocalAppLanguage.current, thirdLabel)) })
            }
        },
        confirmButton = { TextButton(onClick = { if (first.isNotBlank()) onSave(first.trim(), second.trim(), third.trim()) }, enabled = first.isNotBlank()) { Text(localizedText(LocalAppLanguage.current, "Speichern"), color = Turquoise) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(localizedText(LocalAppLanguage.current, "Abbrechen")) } }
    )
}