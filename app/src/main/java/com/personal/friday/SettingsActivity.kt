package com.personal.friday

import android.app.AppOpsManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.personal.friday.briefing.NightRecap
import com.personal.friday.college.CollegeMode
import com.personal.friday.college.Timetable
import com.personal.friday.detox.FridayDetoxManager
import com.personal.friday.expenses.Expenses
import com.personal.friday.focus.FocusMode
import com.personal.friday.meals.FridayMealScheduler
import com.personal.friday.meals.MealDialogueGenerator
import com.personal.friday.notes.FridayNotes
import com.personal.friday.notifications.FridayNotificationListener
import com.personal.friday.notifications.MessageUpdates
import com.personal.friday.notifications.VipList
import com.personal.friday.privacy.ApiKeyStore
import com.personal.friday.telephony.ContactBook
import kotlinx.coroutines.runBlocking
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class SettingsActivity : AppCompatActivity() {

    private lateinit var tvPermissionSummary: TextView

    private lateinit var rowVoiceMorning: SettingRow
    private lateinit var rowEdith: SettingRow
    private lateinit var rowDetox: SettingRow
    private lateinit var rowMemory: SettingRow
    private lateinit var rowMessages: SettingRow
    private lateinit var rowCollege: SettingRow
    private lateinit var rowCalls: SettingRow
    private lateinit var rowMeals: SettingRow
    private lateinit var rowApiKey: SettingRow
    private lateinit var rowProfile: SettingRow

    private val prefs by lazy { getSharedPreferences("friday_prefs", Context.MODE_PRIVATE) }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        updatePermissionStatuses()
    }

    private val singlePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        updatePermissionStatuses()
    }

    private var onPhotoPicked: ((Uri) -> Unit)? = null
    private val photoPicker = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        result.data?.data?.let { onPhotoPicked?.invoke(it) }
    }

    private val telephonyPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updatePermissionStatuses()
        updateAllTileSummaries()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)

        initViews()
        updatePermissionStatuses()
        updateAllTileSummaries()
    }

    override fun onResume() {
        super.onResume()
        updatePermissionStatuses()
        updateAllTileSummaries()
    }

    private fun initViews() {
        findViewById<View>(R.id.btnBack).setOnClickListener { finish() }
        tvPermissionSummary = findViewById(R.id.tvPermissionSummary)

        rowVoiceMorning = SettingRow(R.id.rowVoiceMorning, "Voice and briefings", R.drawable.ic_sys_voice) { showVoiceMorningSheet() }
        rowEdith = SettingRow(R.id.rowEdithDetox, "Edith and reels", R.drawable.ic_sys_edith) { showEdithSheet() }
        rowDetox = SettingRow(R.id.rowDetoxApps, "Detox and focus", R.drawable.ic_sys_detox) { showDetoxSheet() }
        rowMemory = SettingRow(R.id.rowMemory, "Memory", R.drawable.ic_set_memory) { showMemorySheet() }
        rowMessages = SettingRow(R.id.rowMessages, "Messages", R.drawable.ic_act_chat) { showMessagesSheet() }
        rowCollege = SettingRow(R.id.rowCollege, "College", R.drawable.ic_set_college) { showCollegeSheet() }
        rowCalls = SettingRow(R.id.rowCalls, "Calls", R.drawable.ic_set_call) { showCallsSheet() }
        rowMeals = SettingRow(R.id.rowMeals, "Meals", R.drawable.ic_set_meals) { showMealsSheet() }
        rowApiKey = SettingRow(R.id.rowApiKey, "Gemini key", R.drawable.ic_set_key) { showApiKeySheet() }
        rowProfile = SettingRow(R.id.rowProfile, "About you", R.drawable.ic_set_person) { showProfileSheet() }

        bindPermission(R.id.permOverlay, "Show over other apps") {
            overlayPermissionLauncher.launch(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
        }
        bindPermission(R.id.permMic, "Microphone") {
            if (!isGranted(android.Manifest.permission.RECORD_AUDIO)) {
                singlePermissionLauncher.launch(android.Manifest.permission.RECORD_AUDIO)
            }
        }
        bindPermission(R.id.permAccessibility, "Accessibility") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Find Friday under installed apps")
        }
        bindPermission(R.id.permPhone, "Phone and contacts") { requestTelephonyPermissions() }
        bindPermission(R.id.permNotifications, "Read notifications") {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            toast("Turn on Friday here")
        }
        bindPermission(R.id.permCalendar, "Calendar") {
            if (!isGranted(android.Manifest.permission.READ_CALENDAR)) {
                singlePermissionLauncher.launch(android.Manifest.permission.READ_CALENDAR)
            }
        }
        bindPermission(R.id.permSms, "Bank SMS, for spending") {
            if (!Expenses.canRead(this)) singlePermissionLauncher.launch(android.Manifest.permission.READ_SMS)
        }
        bindPermission(R.id.permUsage, "Usage access") { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
        bindPermission(R.id.permBattery, "Run in background") { openBatterySettings() }
    }

    private fun bindPermission(id: Int, name: String, onClick: () -> Unit) {
        val row = findViewById<View>(id)
        row.findViewById<TextView>(R.id.tvPermissionName).text = name
        row.setOnClickListener { onClick() }
    }

    private fun openBatterySettings() {
        try {
            startActivity(
                Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            )
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                toast("Set Friday's battery use to unrestricted in phone settings")
            }
        }
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private fun isGranted(permission: String) =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun isOn(key: String) = prefs.getBoolean(key, true)

    private fun mealTime(meal: Meal) = prefs.getString(meal.prefKey, meal.defaultTime) ?: meal.defaultTime

    private fun updateAllTileSummaries() {
        val voice = listOfNotNull(
            "wake word".takeIf { isOn("wakeword_enabled") },
            "morning greeting".takeIf { isOn("morning_greeting_enabled") },
            "night recap".takeIf { isOn(NightRecap.PREF_ENABLED) }
        )
        rowVoiceMorning.state =
            if (voice.isEmpty()) "Off" else "${voice.joinToString(", ").replaceFirstChar { it.uppercase() }} on"

        val guards = listOfNotNull(
            "Edith".takeIf { isOn("overwatch_enabled") },
            "reel guard".takeIf { isOn("doomscroll_enabled") }
        )
        rowEdith.state =
            if (guards.isEmpty()) "Off" else "${guards.joinToString(", ").replaceFirstChar { it.uppercase() }} on"

        val detoxApps = FridayDetoxManager.rules(this)
        rowDetox.state = when {
            !FridayDetoxManager.isDetoxEnabled(this) -> "Off"
            detoxApps.isEmpty() -> "No apps added"
            else -> detoxApps.joinToString(", ") { "${FridayDetoxManager.appName(this, it.pkg)} ${it.limitMinutes} min" }
        }

        val facts = FridayNotes.facts(this).size
        val tasks = FridayNotes.tasks(this).size
        rowMemory.state = if (facts + tasks == 0) "Say “yaad rakhna ki…”" else "$facts remembered, $tasks to do"

        val vips = VipList.all(this)
        rowMessages.state = when {
            !MessageUpdates.isEnabled(this) -> "Off"
            !FridayNotificationListener.isAllowed(this) -> "Needs “Read notifications” below"
            vips.isEmpty() -> "Update on unlock, no VIPs yet"
            else -> "Update on unlock, VIP: ${vips.joinToString(", ") { it.name }}"
        }

        val lectures = Timetable.parse(CollegeMode.text(this)).timetable.lectures.size
        rowCollege.state = if (lectures == 0) "Add your timetable" else "$lectures lectures a week"

        rowCalls.state = if (hasPhoneAccess()) "Friday can dial, answer and reply by message" else "Needs phone access"

        rowMeals.state =
            if (isOn(FridayMealScheduler.PREF_MEAL_ENABLED)) MEALS.joinToString("  ") { mealTime(it) } else "Off"

        rowApiKey.state =
            if (!ApiKeyStore.hasKey(this)) "Not set, Friday can't answer without it" else "Saved, encrypted"

        rowProfile.state = prefs.getString("user_personal_context", "").orEmpty()
            .lines().firstOrNull { it.isNotBlank() } ?: "Tell Friday about your goals and tone"
    }

    // --- Sheets ---

    private fun openSheet(layout: Int): Pair<BottomSheetDialog, View> {
        val dialog = BottomSheetDialog(this, R.style.Theme_Friday_BottomSheetDialog)
        val view = layoutInflater.inflate(layout, null)
        dialog.setContentView(view)
        dialog.behavior.skipCollapsed = true
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.setOnDismissListener { updateAllTileSummaries() }
        dialog.show()
        return dialog to view
    }

    /** Binds a switch row. [onToggle] stores and applies the new value. */
    private fun bindSwitch(
        sheet: View, id: Int, name: String, icon: Int, onState: String,
        isEnabled: () -> Boolean, onToggle: (Boolean) -> Unit
    ) {
        val row = SystemRow(sheet.findViewById(id), name, icon)
        fun refresh() = isEnabled().let { row.show(it, it, if (it) onState else "Off") }
        refresh()
        row.root.setOnClickListener {
            onToggle(!isEnabled())
            refresh()
        }
    }

    private fun savePref(key: String, enabled: Boolean) = prefs.edit().putBoolean(key, enabled).apply()

    private fun notifyService(serviceAction: String, extra: String, enabled: Boolean) {
        if (!FridayOverlayService.isRunning) return
        startService(Intent(this, FridayOverlayService::class.java).apply {
            action = serviceAction
            putExtra(extra, enabled)
        })
    }

    private fun showVoiceMorningSheet() {
        val (_, sheet) = openSheet(R.layout.sheet_voice_morning)
        bindSwitch(sheet, R.id.rowWakeWord, "Wake word", R.drawable.ic_sys_voice, "Say “Friday” or “Hey Friday”",
            { isOn("wakeword_enabled") }) { on ->
            savePref("wakeword_enabled", on)
            notifyService(FridayOverlayService.ACTION_UPDATE_WAKEWORD, FridayOverlayService.EXTRA_WAKEWORD_ENABLED, on)
        }
        bindSwitch(sheet, R.id.rowMorning, "Morning greeting", R.drawable.ic_set_morning, "First unlock, 5 am to noon",
            { isOn("morning_greeting_enabled") }) { on ->
            savePref("morning_greeting_enabled", on)
        }
        bindSwitch(sheet, R.id.rowRecap, "Night recap", R.drawable.ic_set_memory, "Your day and tomorrow, once a night",
            { isOn(NightRecap.PREF_ENABLED) }) { on ->
            savePref(NightRecap.PREF_ENABLED, on)
        }
        bindPhoneVoice(sheet.findViewById(R.id.rowPhoneVoice))
        bindRecapTime(sheet.findViewById(R.id.rowRecapTime))
        sheet.findViewById<View>(R.id.btnTestMorning).setOnClickListener {
            val service = FridayOverlayService.instance
            if (service != null) service.checkAndTriggerMorningGreeting(isManualTest = true) else toast("Start Friday first, Sir")
        }
    }

    /** For everything that is not recorded. Picking a voice plays it, and the list stays open to compare. */
    private fun bindPhoneVoice(row: View) {
        row.findViewById<TextView>(R.id.tvPermissionName).text = "Voice for other lines"
        row.findViewById<TextView>(R.id.tvPermissionState).text = "Choose"
        row.setOnClickListener {
            val tts = FridayOverlayService.instance?.ttsManager ?: return@setOnClickListener toast("Start Friday first, Sir")
            val voices = tts.voices()
            if (voices.isEmpty()) return@setOnClickListener toast("No Indian voices on this phone")
            val names = voices.mapIndexed { i, voice -> "${if (voice.locale.language == "hi") "Hindi" else "English"} ${i + 1}" }
            AlertDialog.Builder(this)
                .setTitle("Voice for other lines")
                .setSingleChoiceItems(names.toTypedArray(), voices.indexOfFirst { it.name == tts.currentVoice() }) { _, i ->
                    tts.chooseVoice(voices[i].name)
                    tts.speak("Sir, Rahul ka message aaya hai. Kal 5 baje milna hai.")
                }
                .setPositiveButton("Done", null)
                .show()
        }
    }

    private fun bindRecapTime(row: View) {
        fun time() = prefs.getString(NightRecap.PREF_TIME, null) ?: NightRecap.DEFAULT_TIME
        val tvTime = row.findViewById<TextView>(R.id.tvPermissionState)
        row.findViewById<TextView>(R.id.tvPermissionName).text = "Recap time"
        tvTime.text = time()
        tvTime.setTextColor(getColor(R.color.friday_text))
        row.setOnClickListener {
            val (hour, minute) = time().split(":").map { it.toInt() }
            TimePickerDialog(this, { _, h, m ->
                prefs.edit().putString(NightRecap.PREF_TIME, String.format(Locale.ROOT, "%02d:%02d", h, m)).apply()
                tvTime.text = time()
            }, hour, minute, true).show()
        }
    }

    private fun showEdithSheet() {
        val (_, sheet) = openSheet(R.layout.sheet_app_sentry)
        bindSwitch(sheet, R.id.rowEdithSheet, "Edith", R.drawable.ic_sys_edith, "Watches the screen and comments",
            { isOn("overwatch_enabled") }) { on ->
            savePref("overwatch_enabled", on)
            notifyService(FridayOverlayService.ACTION_UPDATE_OVERWATCH, FridayOverlayService.EXTRA_OVERWATCH_ENABLED, on)
        }
        bindSwitch(sheet, R.id.rowReelsSheet, "Reel guard", R.drawable.ic_sys_reels, "Speaks up after 10 reels",
            { isOn("doomscroll_enabled") }) { on ->
            savePref("doomscroll_enabled", on)
            notifyService(FridayOverlayService.ACTION_UPDATE_DOOMSCROLL, FridayOverlayService.EXTRA_DOOMSCROLL_ENABLED, on)
        }
    }

    private fun showDetoxSheet() {
        val (_, sheet) = openSheet(R.layout.sheet_detox)
        bindSwitch(sheet, R.id.rowDetoxSheet, "Detox", R.drawable.ic_sys_detox, "Locks an app once its time is up",
            { FridayDetoxManager.isDetoxEnabled(this) }) { on ->
            FridayDetoxManager.setDetoxEnabled(this, on)
        }
        bindFocusApps(sheet.findViewById(R.id.rowFocusApps))
        val list = sheet.findViewById<LinearLayout>(R.id.listDetoxApps)
        fun refresh() {
            list.removeAllViews()
            FridayDetoxManager.rules(this).forEach { rule ->
                addListRow(list, FridayDetoxManager.appName(this, rule.pkg), "${rule.limitMinutes} min, then ${rule.lockHours}h lock") {
                    pickDetoxTimes(rule.pkg, isNew = false, ::refresh)
                }
            }
        }
        refresh()
        sheet.findViewById<View>(R.id.btnAddDetoxApp).setOnClickListener { pickDetoxApp(::refresh) }
    }

    private fun bindFocusApps(row: View) {
        val tvCount = row.findViewById<TextView>(R.id.tvPermissionState)
        fun refresh() {
            tvCount.text = "${FocusMode.apps(this).size} apps"
        }
        row.findViewById<TextView>(R.id.tvPermissionName).text = "Locked in focus mode"
        refresh()
        row.setOnClickListener {
            thread {
                pickMany("Lock in focus mode", lockableApps(), FocusMode.apps(this)) { picked ->
                    FocusMode.setApps(this, picked)
                    refresh()
                }
            }
        }
    }

    private fun pickDetoxApp(onDone: () -> Unit) {
        val added = FridayDetoxManager.rules(this).map { it.pkg }.toSet()
        thread {
            val apps = lockableApps().filter { it.id !in added }
                .sortedWith(compareBy({ it.id !in FocusMode.OFTEN_DISTRACTING }, { it.label.lowercase() }))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("Add an app")
                    .setItems(apps.map { it.label }.toTypedArray()) { _, i -> pickDetoxTimes(apps[i].id, isNew = true, onDone) }
                    .show()
            }
        }
    }

    /** Asks for the daily time, then for how long the app stays locked. */
    private fun pickDetoxTimes(pkg: String, isNew: Boolean, onDone: () -> Unit) {
        val name = FridayDetoxManager.appName(this, pkg)
        val limits = listOf(5, 10, 15, 20, 30, 45, 60, 90, 120)
        val locks = listOf(1, 2, 3, 5, 8, 12)
        val dialog = AlertDialog.Builder(this)
            .setTitle("$name, time a day")
            .setItems(limits.map { "$it min" }.toTypedArray()) { _, i ->
                AlertDialog.Builder(this)
                    .setTitle("Then lock it for")
                    .setItems(locks.map { if (it == 1) "1 hour" else "$it hours" }.toTypedArray()) { _, j ->
                        FridayDetoxManager.setRule(this, pkg, limits[i], locks[j])
                        onDone()
                    }
                    .show()
            }
        if (!isNew) {
            dialog.setNegativeButton("Remove") { _, _ ->
                FridayDetoxManager.removeRule(this, pkg)
                onDone()
            }
        }
        dialog.show()
    }

    private fun showMemorySheet() {
        val (_, sheet) = openSheet(R.layout.sheet_memory)
        val list = sheet.findViewById<LinearLayout>(R.id.listNotes)
        fun refresh() {
            list.removeAllViews()
            val notes = FridayNotes.tasks(this) + FridayNotes.facts(this)
            sheet.findViewById<View>(R.id.tvNotesEmpty).visibility = if (notes.isEmpty()) View.VISIBLE else View.GONE
            notes.forEach { note ->
                addListRow(list, note.text, if (note.isTask) "To do" else "Remembered") {
                    AlertDialog.Builder(this)
                        .setMessage(note.text)
                        .setPositiveButton(if (note.isTask) "Done" else "Forget") { _, _ ->
                            when {
                                !FridayNotes.remove(this, note.id) -> toast("Could not change it, Sir")
                                note.isTask -> NightRecap.countDone(this)
                            }
                            refresh()
                        }
                        .setNegativeButton("Keep", null)
                        .show()
                }
            }
        }
        refresh()
    }

    private fun showMessagesSheet() {
        val (_, sheet) = openSheet(R.layout.sheet_messages)
        bindSwitch(sheet, R.id.rowUnlockUpdate, "Message updates", R.drawable.ic_act_chat, "On unlock, and at once for VIPs",
            { MessageUpdates.isEnabled(this) }) { on ->
            savePref(MessageUpdates.PREF_ENABLED, on)
        }
        val list = sheet.findViewById<LinearLayout>(R.id.listVips)
        fun refresh() {
            list.removeAllViews()
            VipList.all(this).forEach { vip ->
                addListRow(list, vip.name, "VIP") {
                    AlertDialog.Builder(this)
                        .setMessage("Remove ${vip.name} from VIPs?")
                        .setPositiveButton("Remove") { _, _ ->
                            if (!VipList.remove(this, vip)) toast("Could not change it, Sir")
                            refresh()
                        }
                        .setNegativeButton("Keep", null)
                        .show()
                }
            }
        }
        refresh()
        sheet.findViewById<View>(R.id.btnAddVip).setOnClickListener {
            if (ContactBook.canRead(this)) pickVips(::refresh) else requestTelephonyPermissions()
        }
    }

    private fun pickVips(onDone: () -> Unit) {
        thread {
            val numbers = ContactBook.load(this).groupBy({ it.name }, { it.number })
            val before = VipList.all(this)
            val names = (numbers.keys + before.map { it.name }).map { Option(it, it) }
            pickMany("Choose VIPs", names, before.map { it.name }.toSet()) { picked ->
                val vips = picked.map { name ->
                    VipList.Vip(name, numbers[name]?.joinToString(",") ?: before.first { it.name == name }.numbers)
                }
                if (!VipList.save(this, vips)) toast("Could not save VIPs, Sir")
                onDone()
                updateAllTileSummaries()
            }
        }
    }

    private class Option(val id: String, val label: String) {
        override fun toString() = label
    }

    /** A searchable list where several entries can be ticked at once. Call it from a background thread. */
    private fun pickMany(title: String, all: List<Option>, before: Set<String>, onSave: (Set<String>) -> Unit) {
        val options = all.sortedWith(compareBy<Option> { it.id !in before }.thenBy { it.label.lowercase() })
        runOnUiThread {
            if (isFinishing || isDestroyed) return@runOnUiThread
            val picked = before.toMutableSet()
            val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_multiple_choice, options.toMutableList())
            val list = ListView(this)
            list.choiceMode = ListView.CHOICE_MODE_MULTIPLE
            list.adapter = adapter
            fun showTicks() = (0 until adapter.count).forEach { list.setItemChecked(it, adapter.getItem(it)?.id in picked) }
            showTicks()
            list.setOnItemClickListener { _, _, i, _ ->
                adapter.getItem(i)?.let { if (!picked.remove(it.id)) picked.add(it.id) }
                showTicks()
            }
            val search = EditText(this)
            search.hint = "Search"
            search.isSingleLine = true
            search.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    adapter.clear()
                    adapter.addAll(options.filter { it.label.contains(s.toString().trim(), ignoreCase = true) })
                    showTicks()
                }
            })
            val dp = resources.displayMetrics.density
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((16 * dp).toInt(), (8 * dp).toInt(), (16 * dp).toInt(), 0)
                addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
                addView(list, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (320 * dp).toInt()))
            }
            AlertDialog.Builder(this)
                .setTitle(title)
                .setView(content)
                .setPositiveButton("Save") { _, _ -> onSave(picked) }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    /** Apps Sir can open, without the ones whose lock could leave the phone unusable. */
    private fun lockableApps(): List<Option> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .map { Option(it.activityInfo.packageName, it.loadLabel(packageManager).toString()) }
            .distinctBy { it.id }
            .filter { !FridayDetoxManager.isProtected(this, it.id) }
    }

    private fun addListRow(list: LinearLayout, name: String, state: String, onClick: () -> Unit) {
        val row = layoutInflater.inflate(R.layout.item_permission_row, list, false)
        row.findViewById<TextView>(R.id.tvPermissionName).apply {
            text = name
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        row.findViewById<TextView>(R.id.tvPermissionState).text = state
        row.setOnClickListener { onClick() }
        list.addView(row)
    }

    private fun showCallsSheet() {
        val (dialog, sheet) = openSheet(R.layout.sheet_call_proxy)
        val btnPhoneAccess = sheet.findViewById<View>(R.id.btnPhoneAccess)
        btnPhoneAccess.visibility = if (hasPhoneAccess()) View.GONE else View.VISIBLE
        btnPhoneAccess.setOnClickListener {
            dialog.dismiss()
            requestTelephonyPermissions()
        }
    }

    private fun showMealsSheet() {
        val (_, sheet) = openSheet(R.layout.sheet_bio_fuel)
        bindSwitch(sheet, R.id.rowMealsToggle, "Meal reminders", R.drawable.ic_set_meals, "5 a day",
            { isOn(FridayMealScheduler.PREF_MEAL_ENABLED) }) { on ->
            savePref(FridayMealScheduler.PREF_MEAL_ENABLED, on)
            if (on) FridayMealScheduler.scheduleAllMeals(this) else FridayMealScheduler.cancelAllMeals(this)
        }
        MEALS.forEach { meal ->
            val row = sheet.findViewById<View>(meal.rowId)
            val tvTime = row.findViewById<TextView>(R.id.tvPermissionState)
            row.findViewById<TextView>(R.id.tvPermissionName).text = MealDialogueGenerator.getMealDisplayName(meal.type)
            tvTime.text = mealTime(meal)
            tvTime.setTextColor(getColor(R.color.friday_text))
            row.setOnClickListener { showMealTimePicker(meal.type, tvTime, meal.prefKey) }
        }
        sheet.findViewById<View>(R.id.btnTestMeal).setOnClickListener { triggerTestMealAlert() }
    }

    private fun showApiKeySheet() {
        val (dialog, sheet) = openSheet(R.layout.sheet_api_key)
        val etApiKey = sheet.findViewById<EditText>(R.id.etApiKeySheet)
        if (ApiKeyStore.hasKey(this)) etApiKey.hint = "Saved. Paste a new key to replace it"
        sheet.findViewById<View>(R.id.btnSaveApiKeySheet).setOnClickListener {
            val key = etApiKey.text.toString().trim()
            when {
                // A key is plain letters, digits and a few symbols; anything else is a bad paste.
                key.isEmpty() || key.any { it !in '!'..'~' } -> toast("Paste a valid key, Sir")
                ApiKeyStore.save(this, key) -> {
                    toast("Key saved, Sir")
                    dialog.dismiss()
                }
                else -> toast("This phone could not encrypt the key, so it was not saved")
            }
        }
    }

    private fun showCollegeSheet() {
        val (dialog, sheet) = openSheet(R.layout.sheet_college)
        bindSwitch(sheet, R.id.rowCollegeQuiet, "Quiet in lectures", R.drawable.ic_set_college, "Phone on vibrate, Friday silent",
            { isOn(CollegeMode.PREF_QUIET) }) { on ->
            savePref(CollegeMode.PREF_QUIET, on)
            CollegeMode.refresh(this)
        }
        val etTimetable = sheet.findViewById<EditText>(R.id.etTimetable)
        etTimetable.setText(CollegeMode.text(this))
        sheet.findViewById<View>(R.id.btnTimetablePhoto).setOnClickListener {
            onPhotoPicked = { photo -> readTimetable(photo, etTimetable) }
            try {
                photoPicker.launch(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE))
            } catch (_: Exception) {
                toast("No gallery app found")
            }
        }
        sheet.findViewById<View>(R.id.btnSaveTimetable).setOnClickListener {
            val text = etTimetable.text.toString()
            val bad = Timetable.parse(text).badLines
            if (bad.isEmpty()) {
                CollegeMode.save(this, text)
                toast("Saved, Sir")
                dialog.dismiss()
            } else {
                toast("Check this line: ${bad[0]}")
            }
        }
    }

    private fun readTimetable(photo: Uri, target: EditText) {
        toast("Reading the photo, Sir")
        thread {
            val text = try {
                loadPhoto(photo)?.let { runBlocking { CollegeMode.readPhoto(GeminiApiClient({ ApiKeyStore.get(this@SettingsActivity) }), it) } }
            } catch (_: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (text == null) toast("Could not read a timetable in this photo") else target.setText(text)
            }
        }
    }

    /** Camera photos are far larger than Gemini needs. */
    private fun loadPhoto(photo: Uri): Bitmap? {
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it, null, size) }
        val options = BitmapFactory.Options().apply { inSampleSize = (maxOf(size.outWidth, size.outHeight) / 1600).coerceAtLeast(1) }
        return contentResolver.openInputStream(photo)?.use { BitmapFactory.decodeStream(it, null, options) }
    }

    private fun showProfileSheet() {
        val (dialog, sheet) = openSheet(R.layout.sheet_personal_context)
        val etUserContext = sheet.findViewById<EditText>(R.id.etUserContextSheet)
        etUserContext.setText(prefs.getString("user_personal_context", ""))
        sheet.findViewById<View>(R.id.btnDefaultUserContextSheet).setOnClickListener {
            etUserContext.setText(PROFILE_TEMPLATE)
        }
        sheet.findViewById<View>(R.id.btnSaveUserContextSheet).setOnClickListener {
            prefs.edit().putString("user_personal_context", etUserContext.text.toString().trim()).apply()
            toast("Saved, Sir")
            dialog.dismiss()
        }
    }

    private fun showMealTimePicker(mealType: String, timeView: TextView, prefKey: String) {
        val curr = timeView.text.toString()
        val parts = curr.split(":")
        val h = parts.getOrNull(0)?.toIntOrNull() ?: 12
        val m = parts.getOrNull(1)?.toIntOrNull() ?: 0

        TimePickerDialog(this, { _, hourOfDay, minute ->
            val formatted = String.format(Locale.getDefault(), "%02d:%02d", hourOfDay, minute)
            timeView.text = formatted
            getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
                .edit()
                .putString(prefKey, formatted)
                .apply()

            if (isOn(FridayMealScheduler.PREF_MEAL_ENABLED)) {
                FridayMealScheduler.scheduleSingleMeal(this, mealType, formatted)
            }
            Toast.makeText(this, "${MealDialogueGenerator.getMealDisplayName(mealType)} at $formatted, Sir", Toast.LENGTH_SHORT).show()
            updateAllTileSummaries()
        }, h, m, true).show()
    }

    private fun triggerTestMealAlert() {
        val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
        val mealType = when (hour) {
            in 5..7 -> MealDialogueGenerator.MEAL_BREAKFAST
            in 8..10 -> MealDialogueGenerator.MEAL_BREAKFAST_CHECK
            in 11..15 -> MealDialogueGenerator.MEAL_LUNCH
            in 16..18 -> MealDialogueGenerator.MEAL_SNACKS
            else -> MealDialogueGenerator.MEAL_DINNER
        }

        try {
            val toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 85)
            toneGenerator.startTone(ToneGenerator.TONE_PROP_BEEP2, 280)
        } catch (_: Exception) {}

        val dialogue = MealDialogueGenerator.getNextDialogue(this, mealType)

        if (FridayOverlayService.isRunning && FridayOverlayService.instance != null) {
            FridayOverlayService.instance?.triggerMealAlert(mealType, dialogue)
        } else {
            val tts = TtsManager(this)
            tts.onReadyListener = {
                tts.speak(dialogue)
            }
        }
    }

    private fun hasPhoneAccess() = PHONE_PERMISSIONS.all { isGranted(it) }

    private fun updatePermissionStatuses() {
        val powerManager = getSystemService(Context.POWER_SERVICE) as android.os.PowerManager
        val permissions = listOf(
            R.id.permOverlay to Settings.canDrawOverlays(this),
            R.id.permMic to isGranted(android.Manifest.permission.RECORD_AUDIO),
            R.id.permAccessibility to FridayAccessibilityService.isRunning(),
            R.id.permPhone to hasPhoneAccess(),
            R.id.permNotifications to FridayNotificationListener.isAllowed(this),
            R.id.permCalendar to isGranted(android.Manifest.permission.READ_CALENDAR),
            R.id.permSms to Expenses.canRead(this),
            R.id.permUsage to hasUsageStatsPermission(),
            R.id.permBattery to powerManager.isIgnoringBatteryOptimizations(packageName)
        )
        permissions.forEach { (id, allowed) ->
            val tvState = findViewById<View>(id).findViewById<TextView>(R.id.tvPermissionState)
            tvState.text = if (allowed) "Allowed" else "Allow"
            tvState.setTextColor(getColor(if (allowed) R.color.friday_text_3 else R.color.friday_accent))
        }
        val missing = permissions.count { !it.second }
        tvPermissionSummary.text = when (missing) {
            0 -> "All permissions allowed"
            1 -> "1 permission missing, see below"
            else -> "$missing permissions missing, see below"
        }
    }

    private fun requestTelephonyPermissions() {
        telephonyPermissionLauncher.launch(PHONE_PERMISSIONS)
    }

    private fun hasUsageStatsPermission(): Boolean {
        val appOps = getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    override fun finish() {
        super.finish()
        if (Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.slide_in_left, R.anim.slide_out_right)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
        }
    }

    /** A row that opens a sheet (item_setting_row). */
    private inner class SettingRow(id: Int, name: String, icon: Int, onClick: () -> Unit) {
        private val tvState: TextView

        init {
            val root = findViewById<View>(id)
            tvState = root.findViewById(R.id.tvSettingState)
            root.findViewById<TextView>(R.id.tvSettingName).text = name
            root.findViewById<ImageView>(R.id.ivSetting).setImageResource(icon)
            root.setOnClickListener { onClick() }
        }

        var state: String
            get() = tvState.text.toString()
            set(value) {
                tvState.text = value
            }
    }

    private class Meal(val rowId: Int, val type: String, val prefKey: String, val defaultTime: String)

    private companion object {
        val MEALS = listOf(
            Meal(R.id.mealBreakfast, MealDialogueGenerator.MEAL_BREAKFAST, FridayMealScheduler.PREF_BREAKFAST_TIME, FridayMealScheduler.DEFAULT_BREAKFAST),
            Meal(R.id.mealBreakfastCheck, MealDialogueGenerator.MEAL_BREAKFAST_CHECK, FridayMealScheduler.PREF_BREAKFAST_CHECK_TIME, FridayMealScheduler.DEFAULT_BREAKFAST_CHECK),
            Meal(R.id.mealLunch, MealDialogueGenerator.MEAL_LUNCH, FridayMealScheduler.PREF_LUNCH_TIME, FridayMealScheduler.DEFAULT_LUNCH),
            Meal(R.id.mealSnacks, MealDialogueGenerator.MEAL_SNACKS, FridayMealScheduler.PREF_SNACKS_TIME, FridayMealScheduler.DEFAULT_SNACKS),
            Meal(R.id.mealDinner, MealDialogueGenerator.MEAL_DINNER, FridayMealScheduler.PREF_DINNER_TIME, FridayMealScheduler.DEFAULT_DINNER)
        )

        val PHONE_PERMISSIONS = arrayOf(
            android.Manifest.permission.CALL_PHONE,
            android.Manifest.permission.READ_PHONE_STATE,
            android.Manifest.permission.READ_CALL_LOG,
            android.Manifest.permission.READ_CONTACTS,
            android.Manifest.permission.ANSWER_PHONE_CALLS
        )

        val PROFILE_TEMPLATE = """
            Role: Android & AI Specialist
            Focus: Developing Friday
            Daily goals: Sleep before 1 AM, code daily, limit doomscrolling to 15 mins
            Behavior rules: Keep me accountable, be witty and slightly sarcastic if I procrastinate
        """.trimIndent()
    }
}
