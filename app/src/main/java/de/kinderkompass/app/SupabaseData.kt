package de.kinderkompass.app

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

internal data class ParentMember(val id: String, val label: String)

internal data class FamilySnapshot(
    val members: List<ParentMember>,
    val tasks: List<TaskItem>,
    val events: List<CalendarEntry>,
    val documents: List<DocumentItem>,
    val deletedRecords: List<DeletedRecord>
)

internal object SupabaseData {
    // Verhindert überlappende Cloud-Lese- und Schreibvorgänge.
    private val syncMutex = Mutex()

    suspend fun findFamily(token: String, userId: String): String? {
        val rows = JSONArray(request(
            "family_members?select=family_id&user_id=eq.$userId",
            token, "GET"
        ))
        return rows.optJSONObject(0)?.optString("family_id")?.takeIf { it.isNotBlank() }
    }

    suspend fun loadAll(token: String, familyId: String, currentUserId: String): FamilySnapshot =
        syncMutex.withLock {
        val memberRows = JSONArray(request(
            "family_members?select=user_id,joined_at&family_id=eq.$familyId&order=joined_at.asc",
            token, "GET"
        ))
        val memberIds = (0 until memberRows.length()).mapNotNull { memberRows.optJSONObject(it)?.optString("user_id")?.takeIf { id -> id.isNotBlank() } }
        val members = memberIds.map { id -> ParentMember(id, if (id == currentUserId) "Ich" else "Anderer Elternteil") }
        val taskRows = JSONArray(request("tasks?select=*&family_id=eq.$familyId&deleted_at=is.null&order=created_at.asc", token, "GET"))
        val eventRows = JSONArray(request("events?select=*&family_id=eq.$familyId&deleted_at=is.null&order=created_at.asc", token, "GET"))
        val documentRows = JSONArray(request("documents?select=*&family_id=eq.$familyId&deleted_at=is.null&order=created_at.asc", token, "GET"))
        val deletedRecords = mutableListOf<DeletedRecord>()
        listOf("tasks" to "task", "events" to "event", "documents" to "document").forEach { (table, type) ->
            val deletedRows = JSONArray(request("$table?select=id&family_id=eq.$familyId&deleted_at=not.is.null", token, "GET"))
            for (i in 0 until deletedRows.length()) deletedRows.optJSONObject(i)?.optString("id")?.takeIf { it.isNotBlank() }?.let { deletedRecords.add(DeletedRecord(type, it)) }
        }

        val tasks = (0 until taskRows.length()).mapNotNull { i ->
            taskRows.optJSONObject(i)?.let { row ->
                run {
                    val assignedId = row.optString("assigned_to").takeIf { it.isNotBlank() && it != "null" }
                    val assignedLabel = members.firstOrNull { it.id == assignedId }?.label ?: "Noch nicht zugeteilt"
                    TaskItem(row.optString("id"), row.optString("title"), row.optString("due_date"), assignedLabel, row.optBoolean("is_done"), assignedId)
                }
            }
        }
        val events = (0 until eventRows.length()).mapNotNull { i ->
            eventRows.optJSONObject(i)?.let { row ->
                CalendarEntry(row.optString("id"), row.optString("title"), row.optString("event_date"), row.optString("note"))
            }
        }
        val documents = (0 until documentRows.length()).mapNotNull { i ->
            documentRows.optJSONObject(i)?.let { row ->
                decodeDocument(row.optString("id"), row.optString("title"), row.optString("extracted_text"))
            }
        }
        FamilySnapshot(members, tasks, events, documents, deletedRecords)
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
        // Löschungen immer nach Datentyp und ID unterscheiden.\n        // So kann eine theoretisch gleiche UUID in verschiedenen Tabellen nichts blockieren.\n        val deletedKeys = deletedRecords.map { "${it.type}:${it.id}" }.toSet()
        if (tasks.isNotEmpty()) {
            val rows = JSONArray()
            tasks.filterNot { "task:${it.id}" in deletedKeys }.forEach { item ->
                val row = JSONObject()
                    .put("id", item.id).put("family_id", familyId)
                    .put("title", item.title).put("is_done", item.done).put("created_by", userId)
                if (item.assignedToId.isNullOrBlank()) row.put("assigned_to", JSONObject.NULL)
                else row.put("assigned_to", item.assignedToId)
                DateNormalizer.toIsoDate(item.due)?.let { row.put("due_date", it) }
                rows.put(row)
            }
            request("tasks?on_conflict=id", token, "POST", rows.toString(), "resolution=merge-duplicates,return=minimal")
        }
        if (events.isNotEmpty()) {
            val rows = JSONArray()
            events.filterNot { "event:${it.id}" in deletedKeys }.forEach { item ->
                val row = JSONObject().put("id", item.id).put("family_id", familyId)
                    .put("title", item.title).put("note", item.note).put("created_by", userId)
                DateNormalizer.toIsoDate(item.date)?.let { row.put("event_date", it) }
                rows.put(row)
            }
            request("events?on_conflict=id", token, "POST", rows.toString(), "resolution=merge-duplicates,return=minimal")
        }
        if (documents.isNotEmpty()) {
            val rows = JSONArray()
            documents.filterNot { "document:${it.id}" in deletedKeys }.forEach { item ->
                rows.put(JSONObject().put("id", item.id).put("family_id", familyId)
                    .put("title", item.title).put("extracted_text", encodeDocument(item)).put("created_by", userId))
            }
            request("documents?on_conflict=id", token, "POST", rows.toString(), "resolution=merge-duplicates,return=minimal")
        }
        deletedRecords.groupBy { it.type }.forEach { (type, records) ->
            val table = when (type) { "task" -> "tasks"; "event" -> "events"; "document" -> "documents"; else -> null }
            if (table != null) records.map { it.id }.distinct().chunked(50).forEach { ids ->
                ids.forEach { id ->
                    val body = JSONObject().put("p_table", table).put("p_id", id).put("p_family_id", familyId).toString()
                    request("rpc/soft_delete_family_record", token, "POST", body)
                }
            }
        }
    }

    private const val DOCUMENT_MARKER = "KINDERKOMPASS_DOC_V1:"

    private fun encodeDocument(item: DocumentItem): String =
        DOCUMENT_MARKER + JSONObject()
            .put("note", item.note)
            .put("previousNote", item.previousNote)
            .put("changeSummary", item.changeSummary)
            .toString()

    private fun decodeDocument(id: String, title: String, storedText: String): DocumentItem {
        if (!storedText.startsWith(DOCUMENT_MARKER)) return DocumentItem(id, title, storedText)
        return try {
            val payload = JSONObject(storedText.removePrefix(DOCUMENT_MARKER))
            DocumentItem(id, title, payload.optString("note"), payload.optString("previousNote"), payload.optString("changeSummary"))
        } catch (_: Exception) {
            DocumentItem(id, title, storedText)
        }
    }

    private suspend fun request(
        path: String, token: String, method: String,
        body: String? = null, prefer: String? = null
    ): String = withContext(Dispatchers.IO) {
        val connection = URL(BuildConfig.SUPABASE_URL.trimEnd('/') + "/rest/v1/" + path)
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.connectTimeout = 15000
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
                val error = runCatching { JSONObject(raw).optString("message") }.getOrNull()
                throw IllegalStateException(error?.takeIf { it.isNotBlank() } ?: "Supabase-Datensync fehlgeschlagen (HTTP $code).")
            }
            raw
        } finally {
            connection.disconnect()
        }
    }
}
