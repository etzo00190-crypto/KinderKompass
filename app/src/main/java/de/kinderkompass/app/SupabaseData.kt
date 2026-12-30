package de.kinderkompass.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class FamilySubscription(val planKey: String, val status: String, val expiresAt: String?)
internal data class FamilyMonthlyUsage(val documentsCount: Int, val ocrCount: Int)
internal class FamilyUsageLimitReached(message: String) : IllegalStateException(message)

internal data class ParentMember(val id: String, val label: String)
internal data class ChildProfile(val id: String, val firstName: String, val schoolOrDaycare: String, val archived: Boolean = false)

internal data class FamilySnapshot(
    val members: List<ParentMember>,
    val tasks: List<TaskItem>,
    val events: List<CalendarEntry>,
    val documents: List<DocumentItem>,
    val deletedRecords: List<DeletedRecord>,
    val children: List<ChildProfile>
)

internal class FamilyRecordConflict(message: String) : IllegalStateException(message)

internal object SupabaseData {
    private val uuidPattern = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    private fun requireUuid(value: String, field: String) {
        require(uuidPattern.matches(value)) { "Ungültige Kennung für $field." }
    }

    private val revisions = mutableMapOf<String, Int>()
    // Verhindert überlappende Cloud-Lese- und Schreibvorgänge.
    private val syncMutex = Mutex()

    suspend fun loadFamilySubscription(token: String, familyId: String): FamilySubscription? {
        requireUuid(familyId, "Familie")
        val rows = JSONArray(request(
            "family_subscriptions?select=plan_key,status,expires_at&family_id=eq.$familyId&limit=1",
            token, "GET"
        ))
        val row = rows.optJSONObject(0) ?: return null
        val plan = row.optString("plan_key", "basis")
        require(plan in setOf("basis", "standard", "pro", "premium")) { "Unbekannter Familientarif." }
        return FamilySubscription(plan, row.optString("status", "pending"),
            row.optString("expires_at").takeIf { it.isNotBlank() && it != "null" })
    }

    suspend fun loadFamilyMonthlyUsage(token: String, familyId: String): FamilyMonthlyUsage {
        requireUuid(familyId, "Familie")
        val periodStart = java.time.YearMonth.now(java.time.ZoneOffset.UTC).atDay(1).toString()
        val rows = JSONArray(request(
            "family_usage_monthly?select=documents_count,ocr_count&family_id=eq.$familyId&period_start=eq.$periodStart&limit=1",
            token, "GET"
        ))
        val row = rows.optJSONObject(0)
        return FamilyMonthlyUsage(
            documentsCount = (row?.optInt("documents_count") ?: 0).coerceAtLeast(0),
            ocrCount = (row?.optInt("ocr_count") ?: 0).coerceAtLeast(0)
        )
    }

    suspend fun consumeFamilyOcrQuota(token: String, familyId: String) {
        requireUuid(familyId, "Familie")
        val body = JSONObject().put("p_family_id", familyId).toString()
        request("rpc/consume_family_ocr_quota", token, "POST", body)
    }

    suspend fun recordAppAnalyticsEvent(token: String, eventType: String, installationId: String) {
        require(eventType in setOf("app_install", "app_open")) { "Ungültiges Statistikereignis." }
        requireUuid(installationId, "Installation")
        val body = JSONObject()
            .put("p_event_type", eventType)
            .put("p_installation_id", installationId)
            .toString()
        request("rpc/record_app_analytics_event", token, "POST", body)
    }

    suspend fun recordAppFeatureUsageEvent(token: String, eventType: String, installationId: String) {
        require(eventType in setOf("document_added", "task_created", "calendar_event_created")) { "Ungültiges Nutzungsereignis." }
        requireUuid(installationId, "Installation")
        val body = JSONObject().put("p_event_type", eventType).put("p_installation_id", installationId).toString()
        request("rpc/record_app_feature_usage_event", token, "POST", body)
    }

    suspend fun loadAppAnalyticsSummary(token: String): JSONObject {
        return JSONObject(request("rpc/get_app_analytics_summary", token, "POST", "{}"))
    }

    suspend fun loadAppFeatureUsageSummary(token: String): JSONObject {
        return JSONObject(request("rpc/get_app_feature_usage_summary", token, "POST", "{}"))
    }

    suspend fun findFamily(token: String, userId: String): String? {
        requireUuid(userId, "Benutzer")
        val rows = JSONArray(request(
            "family_members?select=family_id&user_id=eq.$userId",
            token, "GET"
        ))
        return rows.optJSONObject(0)?.optString("family_id")?.takeIf { it.isNotBlank() }?.also { requireUuid(it, "Familie") }
    }

    suspend fun loadAll(
        token: String,
        familyId: String,
        currentUserId: String,
        onProgress: (String) -> Unit = {}
    ): FamilySnapshot = syncMutex.withLock {
        onProgress("Familienkennung prüfen")
        requireUuid(familyId, "Familie")
        requireUuid(currentUserId, "Benutzer")
        onProgress("Elternkonten abrufen")
        val memberRows = JSONArray(request(
            "family_members?select=user_id,joined_at&family_id=eq.$familyId&order=joined_at.asc",
            token, "GET"
        ))
        val memberIds = (0 until memberRows.length()).mapNotNull { memberRows.optJSONObject(it)?.optString("user_id")?.takeIf { id -> id.isNotBlank() } }
        memberIds.forEach { requireUuid(it, "Elternkonto") }
        val members = memberIds.map { id -> ParentMember(id, if (id == currentUserId) "Ich" else "Anderer Elternteil") }
        onProgress("Aufgaben abrufen")
        val taskRows = JSONArray(request("tasks?select=*&family_id=eq.$familyId&deleted_at=is.null&order=created_at.asc", token, "GET"))
        onProgress("Termine abrufen")
        val eventRows = JSONArray(request("events?select=*&family_id=eq.$familyId&deleted_at=is.null&order=created_at.asc", token, "GET"))
        onProgress("Dokumente abrufen")
        val documentRows = JSONArray(request("documents?select=*&family_id=eq.$familyId&deleted_at=is.null&order=created_at.asc", token, "GET"))
        onProgress("Kinderprofile abrufen")
        val childRows = JSONArray(request("children?select=id,first_name,school_or_daycare,archived_at&family_id=eq.$familyId&order=created_at.asc", token, "GET"))
        onProgress("Gelöschte Einträge prüfen")
        val deletedRecords = mutableListOf<DeletedRecord>()
        val deletedDocumentPaths = mutableListOf<String>()
        listOf("tasks" to "task", "events" to "event", "documents" to "document").forEach { (table, type) ->
            // Bei Dokumenten brauchen wir den Speicherpfad des bereits soft-gelöschten
            // Datensatzes, damit auch das zweite Elternkonto das private Original aufräumt.
            val columns = if (type == "document") "id,storage_path" else "id"
            val deletedRows = JSONArray(request("$table?select=$columns&family_id=eq.$familyId&deleted_at=not.is.null", token, "GET"))
            for (i in 0 until deletedRows.length()) deletedRows.optJSONObject(i)?.let { row ->
                row.optString("id").takeIf { it.isNotBlank() }?.let { id ->
                    requireUuid(id, "Gelöschter Datensatz")
                    deletedRecords.add(DeletedRecord(type, id))
                }
                if (type == "document") {
                    row.optString("storage_path").takeIf {
                        it.isNotBlank() && it != "null" &&
                            it.matches(Regex("^[0-9a-fA-F-]{36}/[0-9a-fA-F-]{36}\\.(pdf|jpg|png|webp)$"))
                    }?.let { deletedDocumentPaths.add(it) }
                }
            }
        }
        // Nur Pfade aus den familiengebundenen, bereits gelöschten Dokumentzeilen.
        // 404 gilt als erledigt: Das Original kann schon vom anderen Gerät entfernt sein.
        onProgress("Gelöschte Dokumentdateien abgleichen")
        deletedDocumentPaths.distinct().forEach { path -> deleteOriginalDocument(token, path) }

        onProgress("Datensatzkennungen prüfen")
        synchronized(revisions) {
            revisions.keys.removeAll { it.startsWith("$familyId:") }
            for (i in 0 until taskRows.length()) taskRows.optJSONObject(i)?.let { requireUuid(it.optString("id"), "Aufgabe"); it.optString("child_id").takeIf { id -> id.isNotBlank() && id != "null" }?.let { id -> requireUuid(id, "Kind") }; it.optString("assigned_to").takeIf { id -> id.isNotBlank() && id != "null" }?.let { id -> requireUuid(id, "Elternkonto") }; revisions["$familyId:task:${it.optString("id")}"] = it.optInt("revision", 1) }
            for (i in 0 until eventRows.length()) eventRows.optJSONObject(i)?.let { requireUuid(it.optString("id"), "Termin"); it.optString("child_id").takeIf { id -> id.isNotBlank() && id != "null" }?.let { id -> requireUuid(id, "Kind") }; revisions["$familyId:event:${it.optString("id")}"] = it.optInt("revision", 1) }
            for (i in 0 until documentRows.length()) documentRows.optJSONObject(i)?.let { requireUuid(it.optString("id"), "Dokument"); it.optString("child_id").takeIf { id -> id.isNotBlank() && id != "null" }?.let { id -> requireUuid(id, "Kind") }; revisions["$familyId:document:${it.optString("id")}"] = it.optInt("revision", 1) }
        }
        onProgress("Aufgaben aufbereiten")
        val tasks = (0 until taskRows.length()).mapNotNull { i ->
            taskRows.optJSONObject(i)?.let { row ->
                run {
                    val assignedId = row.optString("assigned_to").takeIf { it.isNotBlank() && it != "null" }
                    val assignedLabel = members.firstOrNull { it.id == assignedId }?.label ?: "Noch nicht zugeteilt"
                    TaskItem(row.optString("id"), row.optString("title"), row.optString("due_date"), assignedLabel, row.optBoolean("is_done"), assignedId, row.optString("child_id").takeIf { it.isNotBlank() && it != "null" }, row.optString("recurrence", "none"))
                }
            }
        }
        onProgress("Termine aufbereiten")
        val events = (0 until eventRows.length()).mapNotNull { i ->
            eventRows.optJSONObject(i)?.let { row ->
                CalendarEntry(row.optString("id"), row.optString("title"), row.optString("event_date"), row.optString("note"), row.optString("child_id").takeIf { it.isNotBlank() && it != "null" }, row.optString("recurrence", "none"))
            }
        }
        onProgress("Dokumente aufbereiten")
        val documents = (0 until documentRows.length()).mapNotNull { i ->
            documentRows.optJSONObject(i)?.let { row ->
                decodeDocument(row.optString("id"), row.optString("title"), row.optString("extracted_text"), row.optString("child_id").takeIf { it.isNotBlank() && it != "null" }, row.optString("storage_path").takeIf { it.isNotBlank() && it != "null" })
            }
        }
        onProgress("Kinderprofile aufbereiten")
        val children = (0 until childRows.length()).mapNotNull { i -> childRows.optJSONObject(i)?.let { row -> requireUuid(row.optString("id"), "Kind"); ChildProfile(row.optString("id"), row.optString("first_name"), row.optString("school_or_daycare"), !row.isNull("archived_at")) } }
        onProgress("Familiendaten abschließen")
        FamilySnapshot(members, tasks, events, documents, deletedRecords, children)
    }

    suspend fun pushAll(
        token: String,
        familyId: String,
        userId: String,
        tasks: List<TaskItem>,
        events: List<CalendarEntry>,
        documents: List<DocumentItem>,
        deletedRecords: List<DeletedRecord>
    ) = syncMutex.withLock {
        requireUuid(familyId, "Familie")
        requireUuid(userId, "Benutzer")
        // Jede Änderung wird mit der zuletzt geladenen Revision gespeichert.
        // Neue Datensätze verwenden Revision 0; vorhandene Datensätze müssen exakt passen.
        val deletedKeys = deletedRecords.map { "${it.type}:${it.id}" }.toSet()
        suspend fun save(table: String, type: String, id: String, record: JSONObject) {
            requireUuid(id, "Datensatz")
            val key = "$familyId:$type:$id"
            val expected = synchronized(revisions) { revisions[key] ?: 0 }
            val body = JSONObject().put("p_table", table).put("p_id", id)
                .put("p_family_id", familyId).put("p_expected_revision", expected)
                .put("p_record", record).toString()
            val result = JSONObject(request("rpc/save_family_record", token, "POST", body))
            if (result.optString("status") == "conflict") {
                val latest = result.optInt("revision", -1)
                throw FamilyRecordConflict("Konflikt erkannt: Ein anderer Elternteil hat diesen Eintrag inzwischen geändert. Bitte lade die Familiendaten neu. (Aktuelle Version: $latest)")
            }
            synchronized(revisions) { revisions[key] = result.optInt("revision", expected + 1) }
        }
        tasks.filterNot { "task:${it.id}" in deletedKeys }.forEach { item ->
            item.childId?.let { requireUuid(it, "Kind") }
            item.assignedToId?.let { requireUuid(it, "Elternkonto") }
            val row = JSONObject().put("title", item.title).put("is_done", item.done).put("child_id", item.childId ?: JSONObject.NULL).put("recurrence", item.recurrence)
            if (item.assignedToId.isNullOrBlank()) row.put("assigned_to", JSONObject.NULL) else row.put("assigned_to", item.assignedToId)
            DateNormalizer.toIsoDate(item.due)?.let { row.put("due_date", it) }
            save("tasks", "task", item.id, row)
        }
        events.filterNot { "event:${it.id}" in deletedKeys }.forEach { item ->
            item.childId?.let { requireUuid(it, "Kind") }
            val row = JSONObject().put("title", item.title).put("note", item.note).put("child_id", item.childId ?: JSONObject.NULL).put("recurrence", item.recurrence)
            DateNormalizer.toIsoDate(item.date)?.let { row.put("event_date", it) }
            save("events", "event", item.id, row)
        }
        documents.filterNot { "document:${it.id}" in deletedKeys }.forEach { item ->
            item.childId?.let { requireUuid(it, "Kind") }
            val row = JSONObject().put("title", item.title).put("extracted_text", encodeDocument(item)).put("storage_path", item.storagePath ?: JSONObject.NULL).put("child_id", item.childId ?: JSONObject.NULL)
            save("documents", "document", item.id, row)
        }
        deletedRecords.groupBy { it.type }.forEach { (type, records) ->
            val table = when (type) { "task" -> "tasks"; "event" -> "events"; "document" -> "documents"; else -> null }
            if (table != null) records.map { it.id }.distinct().chunked(50).forEach { ids ->
                ids.forEach { id ->
                    requireUuid(id, "Datensatz")
                    val body = JSONObject().put("p_table", table).put("p_id", id).put("p_family_id", familyId).toString()
                    request("rpc/soft_delete_family_record", token, "POST", body)
                }
            }
        }
    }


    suspend fun uploadOriginalDocument(
        token: String, familyId: String, documentId: String, bytes: ByteArray, mimeType: String
    ): String = withContext(Dispatchers.IO) {
        requireUuid(familyId, "Familie")
        requireUuid(documentId, "Dokument")
        require(bytes.isNotEmpty() && bytes.size <= 20 * 1024 * 1024) { "Die Datei muss kleiner als 20 MB sein." }
        val extension = when (mimeType.lowercase()) {
            "application/pdf" -> "pdf"
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/webp" -> "webp"
            else -> throw IllegalArgumentException("Dieses Dateiformat wird nicht unterstützt.")
        }
        val path = "$familyId/$documentId.$extension"
        val base = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/")
        require(base.protocol.equals("https", true) && BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank())
        val connection = URL(base, "storage/v1/object/family-documents/$path").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 20000
            connection.readTimeout = 30000
            connection.instanceFollowRedirects = false
            connection.doOutput = true
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", mimeType)
            connection.setRequestProperty("x-upsert", "true")
            connection.outputStream.use { it.write(bytes) }
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Das Originaldokument konnte nicht sicher gespeichert werden.")
            path
        } finally { connection.disconnect() }
    }

    suspend fun deleteOriginalDocument(token: String, storagePath: String) = withContext(Dispatchers.IO) {
        require(storagePath.matches(Regex("^[0-9a-fA-F-]{36}/[0-9a-fA-F-]{36}\\.(pdf|jpg|png|webp)$"))) {
            "Ungültiger Dokumentpfad."
        }
        val base = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/")
        // Supabase Storage entfernt Objekte über POST /object/{bucket} mit einem prefixes-Array.
        // Ein DELETE direkt auf /object/{bucket}/{path} führt zu HTTP 400.
        val connection = URL(base, "storage/v1/object/family-documents").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("prefixes", JSONArray().put(storagePath)).toString()
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299 && code != 404) throw IllegalStateException("Das Originaldokument konnte nicht gelöscht werden (HTTP $code).")
        } finally { connection.disconnect() }
    }

    suspend fun createDocumentSignedUrl(token: String, storagePath: String): String = withContext(Dispatchers.IO) {
        require(storagePath.matches(Regex("^[0-9a-fA-F-]{36}/[0-9a-fA-F-]{36}\\.(pdf|jpg|png|webp)$"))) {
            "Ungültiger Dokumentpfad."
        }
        val base = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/")
        val connection = URL(base, "storage/v1/object/sign/family-documents/$storagePath").openConnection() as HttpURLConnection
        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = 15000
            connection.readTimeout = 15000
            connection.doOutput = true
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write("{\"expiresIn\":300}".toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            if (code !in 200..299) throw IllegalStateException("Das Originaldokument kann gerade nicht geöffnet werden.")
            val signed = JSONObject(connection.inputStream.bufferedReader().use { it.readText() }).optString("signedURL")
            if (signed.startsWith("https://")) signed else URL(base, "storage/v1/" + signed.trimStart('/')).toString()
        } finally { connection.disconnect() }
    }

    suspend fun addChild(token: String, familyId: String, firstName: String, schoolOrDaycare: String) {
        requireUuid(familyId, "Familie")
        val normalizedName = firstName.trim()
        val normalizedSchool = schoolOrDaycare.trim()
        require(normalizedName.isNotEmpty() && normalizedName.length <= 80) {
            "Der Vorname muss zwischen 1 und 80 Zeichen enthalten."
        }
        require(normalizedSchool.length <= 120) {
            "Kita oder Schule darf höchstens 120 Zeichen enthalten."
        }
        require(normalizedName.none { it.isISOControl() } && normalizedSchool.none { it.isISOControl() }) {
            "Die Eingabe enthält ungültige Steuerzeichen."
        }
        val body = JSONObject().put("p_first_name", normalizedName)
            .put("p_school_or_daycare", normalizedSchool).toString()
        request("rpc/create_family_child", token, "POST", body)
    }

    suspend fun archiveChild(token: String, familyId: String, childId: String) {
        requireUuid(familyId, "Familie")
        requireUuid(childId, "Kind")
        val body = JSONObject().put("p_child_id", childId).toString()
        request("rpc/archive_family_child", token, "POST", body)
    }

    suspend fun restoreChild(token: String, familyId: String, childId: String) {
        requireUuid(familyId, "Familie")
        requireUuid(childId, "Kind")
        val body = JSONObject().put("p_child_id", childId).toString()
        request("rpc/restore_family_child", token, "POST", body)
    }

    private const val DOCUMENT_MARKER = "KINDERKOMPASS_DOC_V1:"

    private fun encodeDocument(item: DocumentItem): String =
        DOCUMENT_MARKER + JSONObject()
            .put("note", item.note)
            .put("previousNote", item.previousNote)
            .put("changeSummary", item.changeSummary)
            .toString()

    private fun decodeDocument(id: String, title: String, storedText: String, childId: String? = null, storagePath: String? = null): DocumentItem {
        if (!storedText.startsWith(DOCUMENT_MARKER)) return DocumentItem(id, title, storedText, childId = childId, storagePath = storagePath)
        return try {
            val payload = JSONObject(storedText.removePrefix(DOCUMENT_MARKER))
            DocumentItem(id, title, payload.optString("note"), payload.optString("previousNote"), payload.optString("changeSummary"), childId, storagePath)
        } catch (_: Exception) {
            // Auch bei einem unlesbaren Verlaufsblock den Verweis auf das private
            // Original erhalten, damit es weiterhin geöffnet oder gelöscht werden kann.
            DocumentItem(id, title, storedText, childId = childId, storagePath = storagePath)
        }
    }

    private suspend fun request(
        path: String, token: String, method: String,
        body: String? = null, prefer: String? = null
    ): String = withContext(Dispatchers.IO) {
        require(token.isNotBlank()) { "Für diese Familienaktion ist keine gültige Sitzung vorhanden." }
        require(method == "GET" || method == "POST") { "Nicht unterstützte Anfrage." }
        require(BuildConfig.SUPABASE_PUBLISHABLE_KEY.isNotBlank()) {
            "Die sichere Serververbindung ist nicht korrekt konfiguriert."
        }
        // Auch Datenbank- und RPC-Aufrufe duerfen ausschliesslich ueber TLS laufen.
        val base = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/")
        require(base.protocol.equals("https", ignoreCase = true) && base.host.isNotBlank()) {
            "Die sichere Serververbindung ist nicht korrekt konfiguriert."
        }
        val connection = URL(base, "rest/v1/" + path.trimStart('/'))
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
            // Authentifizierte Anfragen dürfen Zugangstoken nicht über Weiterleitungen weitergeben.
            connection.instanceFollowRedirects = false
            connection.readTimeout = 15000
            connection.setRequestProperty("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            connection.setRequestProperty("Authorization", "Bearer $token")
            connection.setRequestProperty("Accept", "application/json")
            connection.setRequestProperty("Content-Type", "application/json")
            if (prefer != null) connection.setRequestProperty("Prefer", prefer)
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                val serverMessage = try { JSONObject(raw).optString("message") } catch (_: Exception) { "" }
                if (serverMessage.contains("LIMIT_REACHED")) {
                    val friendly = when {
                        serverMessage.contains("Texterkennungen") -> "Dein monatliches Kontingent für Texterkennungen ist aufgebraucht."
                        serverMessage.contains("Dokumentenkontingent") -> "Dein monatliches Dokumentenkontingent ist aufgebraucht."
                        else -> "Dein monatliches Nutzungskontingent ist aufgebraucht."
                    }
                    throw FamilyUsageLimitReached(friendly)
                }
                // Nur den HTTP-Status anzeigen: keine internen Tabellen- oder Serverdetails offenlegen.
                val reason = when (code) {
                    401 -> "Die Anmeldung ist beim Server nicht mehr gültig (HTTP 401)."
                    403 -> "Der Server verweigert den Zugriff auf die Familiendaten (HTTP 403)."
                    404 -> "Der angeforderte Synchronisationsdienst wurde nicht gefunden (HTTP 404)."
                    in 500..599 -> "Der Synchronisationsserver hat vorübergehend einen Fehler (HTTP $code)."
                    else -> "Die Synchronisierung wurde vom Server abgelehnt (HTTP $code)."
                }
                throw IllegalStateException(reason)
            }
            raw
        } finally {
            connection.disconnect()
        }
    }
}
