package com.personal.friday.notes

import android.app.KeyguardManager
import android.content.Context
import com.personal.friday.actions.ActionResult
import com.personal.friday.briefing.NightRecap
import java.time.LocalDateTime
import java.time.ZoneId

/** Carries out spoken note commands. */
object NoteCommands {

    private const val MAX_SPOKEN = 5

    fun tryExecute(context: Context, query: String): ActionResult? {
        return when (val intent = NoteIntent.parse(query) ?: return null) {
            is NoteIntent.Remember -> remember(context, intent.text)
            is NoteIntent.AddTask -> addTask(context, intent.text, intent.wantsAlert)
            is NoteIntent.Done -> finishTask(context, intent)
            is NoteIntent.Forget -> forget(context, intent.text)
            NoteIntent.ForgetEverything ->
                say("Sir, sab kuch main aise nahi mitaungi. Settings me Memory khol ke jo hatana ho hata dijiye.", "Settings, then Memory")
            NoteIntent.ListFacts -> list(context, FridayNotes.facts(context), "Sir, abhi kuch yaad nahi rakhwaya hai.", "baatein yaad hain")
            NoteIntent.ListTasks -> list(context, FridayNotes.tasks(context), "Sir, koi kaam baaki nahi hai.", "kaam baaki hain")
        }
    }

    fun remember(context: Context, text: String): ActionResult {
        if (NoteText.looksSecret(text)) return refuseSecret()
        FridayNotes.add(context, text, isTask = false) ?: return notSaved()
        return say("Yaad rakh liya, Sir.", "Yaad rahega: $text")
    }

    fun addTask(context: Context, text: String, wantsAlert: Boolean = false): ActionResult {
        if (NoteText.looksSecret(text)) return refuseSecret()
        val now = LocalDateTime.now()
        val at = if (wantsAlert) TimeHint.find(text, now, rollOver = true) else null
        val alertAt = at?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        val note = FridayNotes.add(context, text, isTask = true, due = at?.toLocalDate(), alertAt = alertAt) ?: return notSaved()
        if (at != null && NoteAlerts.schedule(context, note)) {
            val moment = TimeHint.describe(at, now.toLocalDate())
            return say("Theek hai Sir, $moment yaad dila dungi.", "$moment: $text")
        }
        val alert = if (wantsAlert) " Par time pe alert ke liye alarm lagwa lijiye." else ""
        return say("Kaam ki list me daal diya, Sir.$alert", "Kaam: $text")
    }

    private fun finishTask(context: Context, intent: NoteIntent.Done): ActionResult? {
        val tasks = FridayNotes.tasks(context)
        val index = NoteText.bestMatch(intent.text, tasks.map { it.text })
            ?: return if (intent.sure) say("Sir, ye kaam list me nahi mila.", "Kaam nahi mila") else null
        if (!FridayNotes.remove(context, tasks[index].id)) return notSaved()
        NightRecap.countDone(context)
        return say("Badhiya Sir, list se hata diya.", "Ho gaya: ${tasks[index].label}")
    }

    /** Unlike other commands this one ignores sentences that match no note, e.g. "usko bhool jao". */
    private fun forget(context: Context, text: String): ActionResult? {
        val notes = FridayNotes.all(context)
        val index = NoteText.bestMatch(text, notes.map { it.text }) ?: return null
        if (!FridayNotes.remove(context, notes[index].id)) return notSaved()
        return say("Bhool gayi, Sir.", "Hata diya: ${notes[index].text}")
    }

    private fun list(context: Context, notes: List<FridayNotes.Note>, empty: String, heading: String): ActionResult {
        if (isLocked(context)) return say("Sir, pehle phone unlock kijiye.", "Phone locked hai")
        if (notes.isEmpty()) return say(empty, empty)
        val spoken = notes.takeLast(MAX_SPOKEN).joinToString(". ") { if (it.isFromMessage) it.text else NoteText.toSir(it.text) }
        val more = if (notes.size > MAX_SPOKEN) " Baaki Settings me Memory me hain." else ""
        return say("Sir, ${notes.size} $heading. $spoken.$more", notes.takeLast(MAX_SPOKEN).joinToString("\n") { it.text })
    }

    fun isLocked(context: Context) =
        (context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager)?.isDeviceLocked == true

    private fun refuseSecret() =
        say("Sir, password aur PIN jaisi cheezein main yaad nahi rakhungi, ye safe nahi hai.", "Ye save nahi kiya")

    private fun notSaved() = ActionResult(false, "Sir, ye save nahi ho paya.", "Save nahi hua")

    private fun say(speech: String, whisper: String) = ActionResult(true, speech, whisper)
}
