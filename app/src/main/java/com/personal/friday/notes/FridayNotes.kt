package com.personal.friday.notes

import android.content.Context
import android.util.Log
import com.personal.friday.privacy.LocalCipher
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** What Sir asked Friday to remember, and his pending tasks. Stored encrypted on this phone. */
object FridayNotes {

    /**
     * [label] is [text] without its day; see DateHint. [alertAt] is when to remind Sir.
     * [isFromMessage] marks someone else's words, which never go to Gemini.
     */
    class Note(
        val id: Long, val text: String, val label: String, val isTask: Boolean, val due: LocalDate?, val savedOn: LocalDate,
        val alertAt: Long? = null, val isFromMessage: Boolean = false
    ) {
        /** Sir's "mera" becomes "aapka"; in someone else's message it stays theirs. */
        val spoken get() = if (isFromMessage) label else NoteText.toSir(label)
    }

    private const val TAG = "FridayNotes"
    private const val PREFS = "friday_prefs"
    private const val PREF_NOTES = "friday_notes_encrypted"
    private const val MAX_NOTES = 200
    private const val MAX_CHARS = 300

    private var cached: List<Note>? = null

    @Synchronized
    fun all(context: Context): List<Note> {
        cached?.let { return it }
        val stored = prefs(context).getString(PREF_NOTES, null) ?: return emptyList()
        return try {
            val array = JSONArray(LocalCipher.decrypt(stored))
            (0 until array.length()).map { fromJson(array.getJSONObject(it)) }.also { cached = it }
        } catch (e: Exception) {
            Log.e(TAG, "Saved notes cannot be read: ${e.javaClass.simpleName}")
            emptyList()
        }
    }

    fun facts(context: Context) = all(context).filter { !it.isTask }

    fun tasks(context: Context) = all(context).filter { it.isTask }

    /** Returns the new note, or null when it could not be stored. */
    @Synchronized
    fun add(
        context: Context, text: String, isTask: Boolean, today: LocalDate = LocalDate.now(),
        due: LocalDate? = null, alertAt: Long? = null, isFromMessage: Boolean = false
    ): Note? {
        val notes = all(context)
        // Unreadable notes must not be overwritten by a list that only looks empty.
        if (notes.isEmpty() && cached == null && prefs(context).contains(PREF_NOTES)) return null
        if (notes.size >= MAX_NOTES) return null
        val clean = text.trim().take(MAX_CHARS)
        val hint = DateHint.find(clean, today)
        val id = maxOf(System.currentTimeMillis(), (notes.maxOfOrNull { it.id } ?: 0L) + 1)
        val note = Note(id, clean, hint?.label ?: clean, isTask, due ?: hint?.date, today, alertAt, isFromMessage)
        return note.takeIf { store(context, notes + note) }
    }

    @Synchronized
    fun remove(context: Context, id: Long): Boolean = store(context, all(context).filter { it.id != id })

    /** For Gemini: every note with real dates, since "kal" means nothing a week later. */
    fun describe(context: Context): String = all(context).filter { !it.isFromMessage }.joinToString("\n") { note ->
        val kind = if (note.isTask) "Pending task" else "Fact"
        val due = note.due?.let { ", for $it" }.orEmpty()
        "- $kind (saved ${note.savedOn}$due): ${note.text}"
    }

    private fun store(context: Context, notes: List<Note>): Boolean {
        return try {
            val json = JSONArray(notes.map(::toJson)).toString()
            val written = prefs(context).edit().putString(PREF_NOTES, LocalCipher.encrypt(json)).commit()
            if (written) cached = notes
            written
        } catch (e: Exception) {
            Log.e(TAG, "Could not save notes: ${e.javaClass.simpleName}")
            false
        }
    }

    private fun toJson(note: Note) = JSONObject()
        .put("id", note.id).put("text", note.text).put("label", note.label).put("task", note.isTask)
        .put("due", note.due?.toString() ?: "").put("saved", note.savedOn.toString())
        .put("alert", note.alertAt ?: 0L).put("fromMessage", note.isFromMessage)

    private fun fromJson(json: JSONObject) = Note(
        id = json.getLong("id"),
        text = json.getString("text"),
        label = json.getString("label"),
        isTask = json.getBoolean("task"),
        due = json.getString("due").takeIf { it.isNotEmpty() }?.let(LocalDate::parse),
        savedOn = LocalDate.parse(json.getString("saved")),
        alertAt = json.optLong("alert").takeIf { it > 0 },
        isFromMessage = json.optBoolean("fromMessage")
    )

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
