package de.kinderkompass.app

import android.content.Context
import androidx.compose.runtime.compositionLocalOf

/**
 * User-selected interface language. The choice is stored locally and does not
 * alter family data, account settings, or Supabase synchronization.
 */
enum class AppLanguage(val code: String, val displayName: String) {
    GERMAN("de", "Deutsch"),
    ENGLISH("en", "English");

    companion object {
        private const val PREFS = "kinderkompass_settings"
        private const val KEY_LANGUAGE = "app_language"

        fun load(context: Context): AppLanguage {
            val saved = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getString(KEY_LANGUAGE, null)
            return entries.firstOrNull { it.code == saved }
                ?: if (java.util.Locale.getDefault().language == "en") ENGLISH else GERMAN
        }

        fun save(context: Context, language: AppLanguage) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(KEY_LANGUAGE, language.code)
                .apply()
        }
    }
}

val LocalAppLanguage = compositionLocalOf { AppLanguage.GERMAN }

/** Central translations for existing static interface labels. */
private val englishTranslations = mapOf(
    "Zurück zu Mehr" to "Back to More",
    "Änderungskonflikt" to "Sync conflict",
    "Eintrag für Eintrag vergleichen. Gezeigt werden nur Inhalte, die voneinander abweichen." to "Compare entries one by one. Only differing content is shown.",
    "Keine Feldunterschiede gefunden. Es gibt möglicherweise nur abweichende Versionsstände." to "No field differences found. Only the version numbers may differ.",
    "Wähle danach, welche vollständige Fassung für die Familie gelten soll." to "Then choose which complete version should be used by the family.",
    "Cloud-Fassung übernehmen" to "Use cloud version",
    "Lokale Fassung behalten" to "Keep local version",
    "Alles pro Kind im Blick" to "Everything for each child at a glance",
    "Aufgaben, Termine und Dokumente sind hier nach Kinderprofilen gesammelt." to "Tasks, appointments and documents are grouped here by child profile.",
    "AUFGABEN" to "TASKS",
    "Keine zugeordneten Aufgaben." to "No assigned tasks.",
    "TERMINE" to "APPOINTMENTS",
    "Keine zugeordneten Termine." to "No assigned appointments.",
    "DOKUMENTE" to "DOCUMENTS",
    "Keine zugeordneten Dokumente." to "No assigned documents.",
    "Noch keinem Kind zugeordnet" to "Not assigned to a child yet",
    "Diese Einträge bleiben erhalten und können später einem Kind zugeordnet werden." to "These entries are kept and can be assigned to a child later.",
    "Archivierte Kinder" to "Archived children",
    "Wiederherstellen" to "Restore",
    "Foto hinzufügen – wir sortieren den Rest." to "Add a photo – we'll sort out the rest.",
    "Fotos hinzufügen" to "Add photos",
    "Dein Überblick" to "Your overview",
    "Als Nächstes" to "Coming up",
    "Offene Aufgaben – zuerst die dringendsten" to "Open tasks – most urgent first",
    "Familieninformationen exportieren" to "Export family information",
    "Kompletten Datenexport erstellen" to "Create complete data export",
    "Sicherung wiederherstellen" to "Restore backup",
    "Sicherungsdatei auswählen" to "Select backup file",
    "Geprüfte Daten wiederherstellen" to "Restore verified data",
    "Kalender für andere Apps" to "Calendar for other apps",
    "Kalenderdatei erstellen" to "Create calendar file",
    "Weitere Bereiche" to "More sections",
    "Alles rund um eure Familienorganisation an einem Ort." to "Everything for your family organization in one place.",
    "KinderKomPass · Betreiber" to "KinderKomPass · Operator",
    "Aggregierte Nutzungszahlen. Keine Familien- oder Dokumentinhalte." to "Aggregated usage figures. No family or document content.",
    "Aktualisieren" to "Refresh",
    "Statistik wird geladen …" to "Loading statistics …",
    "Letzte 30 Tage" to "Last 30 days",
    "Letzte 12 Monate" to "Last 12 months",
    "Funktionsnutzung insgesamt" to "Feature usage overall",
    "Funktionsnutzung · letzte 30 Tage" to "Feature usage · last 30 days",
    "Funktionsnutzung · letzte 12 Monate" to "Feature usage · last 12 months",
    "Euer Familienüberblick" to "Your family overview",
    "Ein kompakter Überblick über eure Organisation." to "A compact overview of your organization.",
    "Alle Kinder / nicht zugeordnet" to "All children / unassigned",
    "Titel des Termins" to "Appointment title",
    "Datum (z. B. 18.01.2027)" to "Date (e.g. 18 Jan 2027)",
    "Für eine Wiederholung bitte ein gültiges Datum eingeben." to "Please enter a valid date for a recurring item.",
    "Zusätzliche Info (optional)" to "Additional information (optional)",
    "Speichern" to "Save",
    "Abbrechen" to "Cancel",
    "Alle Eltern" to "All parents",
    "Nicht zugeteilt" to "Unassigned",
    "Hinzufügen" to "Add",
    "Alle" to "All",
    "Offen" to "Open",
    "Überfällig" to "Overdue",
    "Erledigt" to "Completed",
    "Neue Aufgabe" to "New task",
    "Was ist zu erledigen?" to "What needs to be done?",
    "Bis wann? (z. B. 12.01.)" to "Due date (e.g. 12 Jan)",
    "Verbinde zuerst beide Elternkonten, um Aufgaben zuzuweisen." to "Connect both parent accounts first to assign tasks.",
    "Aufgabe bearbeiten" to "Edit task",
    "Aufgabe" to "Task",
    "Fällig am" to "Due date",
    "Termin hinzufügen" to "Add appointment",
    "Dokumente sammeln" to "Collect documents",
    "Hier findest du deine gespeicherten Dokumente. Neue Fotos fügst du direkt auf der Startseite hinzu." to "Here you'll find your saved documents. Add new photos directly from the home screen.",
    "Hinweis manuell speichern" to "Save note manually",
    "Dokumente durchsuchen" to "Search documents",
    "ÄNDERUNG ERKANNT" to "CHANGE DETECTED",
    "Vorherige Fassung bleibt gespeichert." to "Previous version remains saved.",
    "Original öffnen" to "Open original",
    "Bearbeiten" to "Edit",
    "Löschen" to "Delete",
    "Erkannte Hinweise prüfen" to "Review detected information",
    "Datumsangaben" to "Dates",
    "Geldbeträge" to "Amounts",
    "🔴 Hohe Priorität / Fristen" to "🔴 High priority / deadlines",
    "💶 Zahlungen" to "💶 Payments",
    "Weitere mögliche Aufgaben" to "Other possible tasks",
    "Bitte prüfe alle Angaben im Originaldokument. Die Erkennung kann Fehler enthalten." to "Please check all details in the original document. Recognition may contain errors.",
    "Vorschläge übernehmen" to "Apply suggestions",
    "Nur Dokument speichern" to "Save document only",
    "Dokument löschen?" to "Delete document?",
    "Endgültig löschen" to "Delete permanently",
    "Dokument bearbeiten" to "Edit document",
    "Dokumenttitel" to "Document title",
    "Erkannter Text / Inhalt" to "Recognized text / content",
    "Die vorherige Fassung bleibt als Änderungsverlauf erhalten." to "The previous version will remain in the change history.",
    "Änderungen speichern" to "Save changes",
    "App-Sperre" to "App lock",
    "Schützt private Familieninformationen." to "Protects private family information.",
    "Gerätesperre verfügbar. Die App-Sperre kann ein- und ausgeschaltet werden." to "Device lock available. App lock can be enabled or disabled.",
    "Noch keine Aufgaben" to "No tasks yet",
    "Lege eine Aufgabe an und teile sie Mama oder Papa zu." to "Create a task and assign it to a parent.",
    "Keine passenden Aufgaben" to "No matching tasks",
    "Für diese Zuständigkeit und diesen Status gibt es gerade keine Einträge." to "There are no entries for this assignee and status.",
    "Dein Kalender ist noch leer" to "Your calendar is still empty",
    "Trage Elternabende, Ausflüge, Feste und Fristen ein." to "Add parent evenings, trips, celebrations and deadlines.",
    "Kind" to "Child",
    "Wiederholt" to "Repeats",
    "Aufgabe löschen" to "Delete task",
    "Termin bearbeiten" to "Edit appointment",
    "Termin löschen" to "Delete appointment",
    "Bereich öffnen" to "Open section",
    "Noch nicht zugeteilt" to "Not assigned yet",
    "Manuell bearbeitet · vorherige Fassung gespeichert." to "Manually edited · previous version saved.",
    "Hinweis speichern" to "Save note",
    "Titel" to "Title",
    "Inhalt / wichtige Information" to "Content / important information",
    "Installationen erfasst" to "Installs recorded",
    "Erste Anmeldung je Installation" to "First sign-in per installation",
    "Aktive Nutzer heute" to "Active users today",
    "Eindeutige Konten (UTC)" to "Unique accounts (UTC)",
    "Aktive Nutzer im Monat" to "Active users this month",
    "Seit Monatsbeginn (UTC)" to "Since the start of the month (UTC)",
    "App-Aufrufe insgesamt" to "Total app opens",
    "App-Starts nach Anmeldung" to "App launches after sign-in",
    "Dokumente hinzugefügt" to "Documents added",
    "Aufgaben erstellt" to "Tasks created",
    "Termine erstellt" to "Appointments created",
    "Gesamt" to "Total",
    "PDF wird gelesen …" to "Reading PDF …",
    "Mehrere PDFs auswählen" to "Select multiple PDFs",
    "Kein Text erkannt. Das Originaldokument ist gespeichert." to "No text recognized. The original document has been saved.",
    "Keine eindeutigen Datumsangaben gefunden." to "No unambiguous dates found.",
    "Keine Geldbeträge gefunden." to "No amounts found.",
    "Keine weiteren Aufgaben erkannt." to "No additional tasks detected.",
    "Kein Zugriff" to "Access denied",
    "Die Entwicklerstatistik ist nur für freigeschaltete Betreiber verfügbar." to "Developer statistics are available only to authorized operators.",
    "Noch keine Kinderprofile" to "No child profiles yet",
    "Lege zuerst unter Familie ein Kinderprofil an. Danach erscheinen hier die zugeordneten Inhalte." to "First create a child profile under Family. Assigned content will then appear here.",
    "Noch keine Dokumente" to "No documents yet",
    "Fotos und gespeicherte Hinweise erscheinen hier." to "Photos and saved notes will appear here.",
    "Keine passenden Dokumente" to "No matching documents",
    "Ändere den Suchbegriff oder die Kind-Auswahl." to "Change the search term or child selection.",
    "Nächste Termine" to "Upcoming appointments",
    "heute und in der Zukunft" to "today and in the future",
    "Offene Aufgaben" to "Open tasks",
    "noch zu erledigen" to "still to do",
    "Dokumente" to "Documents",
    "gespeicherte Notizen und Hinweise" to "saved notes and information",
    "Erledigte Aufgaben" to "Completed tasks",
    "bereits abgeschlossen" to "already completed",
    "Überfällige Aufgaben" to "Overdue tasks",
    "bitte im Blick behalten" to "keep an eye on these",
    "Termine" to "Appointments",
    "im Familienkalender" to "in the family calendar",
    "gespeicherte Schreiben" to "saved letters",
    "Kinderprofile" to "Child profiles",
    "aktive Profile" to "active profiles",
    "Wähle deine Fotos direkt hier aus. KinderKomPass erkennt wichtige Informationen und schlägt Dokumente, Aufgaben und Termine vor." to "Choose your photos right here. KinderKomPass detects important information and suggests documents, tasks and appointments.",
    "Speichere Aufgaben, Termine, Kinderprofile und Dokumentnotizen als JSON-Datei. Du kannst sie anschließend selbst sichern oder weiterverarbeiten." to "Save tasks, appointments, child profiles and document notes as a JSON file. You can then back it up or process it yourself.",
    "Erkannte Dokumenttexte und Notizen sind enthalten. Original-PDFs und -Bilder werden nicht in diese Datei kopiert." to "Recognized document text and notes are included. Original PDFs and images are not copied into this file.",
    "Es gibt noch nicht vollständig abgeglichene Änderungen. Der Export enthält den aktuell auf diesem Gerät gespeicherten Stand." to "Some changes have not fully synchronized yet. The export contains the version currently saved on this device.",
    "Wähle eine zuvor erstellte KinderKomPass-JSON-Datei. Der Import ergänzt nur Einträge mit bisher unbekannten IDs; vorhandene Einträge bleiben unverändert." to "Choose a previously created KinderKomPass JSON file. The import adds only entries with previously unknown IDs; existing entries remain unchanged.",
    "Achtung: Original-PDFs und -Bilder sowie Cloud-Speicherdateien sind nicht Bestandteil dieser Sicherung." to "Note: Original PDFs and images, as well as cloud storage files, are not included in this backup.",
    "Exportiere eure Termine und offenen Aufgaben mit Datum als Kalenderdatei (.ics), zum Beispiel für Google Kalender oder den Android-Kalender." to "Export your dated appointments and open tasks as a calendar file (.ics), for example for Google Calendar or the Android calendar.",
    "Hinweis: Installationen werden erst nach der ersten Anmeldung erfasst. Downloads aus dem Play Store sind hier nicht enthalten." to "Note: Installs are recorded only after the first sign-in. Play Store downloads are not included here.",
    "Wenn aktiviert, verlangt KinderKomPass beim Öffnen und bei der Rückkehr zur App eine Bestätigung per Fingerabdruck oder Geräte-PIN." to "When enabled, KinderKomPass requires fingerprint or device PIN confirmation when opening the app and returning to it.",
    "Keine geeignete Displaysperre gefunden. Richte zuerst eine PIN, ein Muster oder einen Fingerabdruck in den Android-Einstellungen ein. Danach kannst du die App-Sperre aktivieren." to "No supported screen lock found. First set up a PIN, pattern or fingerprint in Android settings. You can then enable the app lock."
)

fun localizedText(language: AppLanguage, german: String): String =
    if (language == AppLanguage.ENGLISH) englishTranslations[german] ?: german else german

/** Explicit translation helper for dynamic or newly added UI text. */
fun appText(language: AppLanguage, german: String, english: String): String =
    if (language == AppLanguage.ENGLISH) english else german
