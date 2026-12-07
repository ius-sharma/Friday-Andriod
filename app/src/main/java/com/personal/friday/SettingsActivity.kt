package com.personal.friday

import android.app.AppOpsManager
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.personal.friday.detox.FridayDetoxManager
import com.personal.friday.meals.FridayMealScheduler
import com.personal.friday.meals.MealDialogueGenerator
import com.personal.friday.notes.FridayNotes
import com.personal.friday.notifications.FridayNotificationListener
import com.personal.friday.privacy.ApiKeyStore
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class SettingsActivity : AppCompatActivity() {

    private lateinit var tvPermissionSummary: TextView

    private lateinit var rowVoiceMorning: SettingRow
    private lateinit var rowEdith: SettingRow
    private lateinit var rowDetox: SettingRow
    private lateinit var rowMemory: SettingRow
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

        rowVoiceMorning = SettingRow(R.id.rowVoiceMorning, "Voice and morning", R.drawable.ic_sys_voice) { showVoiceMorningSheet() }
        rowEdith = SettingRow(R.id.rowEdithDetox, "Edith and reels", R.drawable.ic_sys_edith) { showEdithSheet() }
        rowDetox = SettingRow(R.id.rowDetoxApps, "Detox", R.drawable.ic_sys_detox) { showDetoxSheet() }
        rowMemory = SettingRow(R.id.rowMemory, "Memory", R.drawable.ic_set_memory) { showMemorySheet() }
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
        rowVoiceMorning.state = when {
            isOn("wakeword_enabled") && isOn("morning_greeting_enabled") -> "Wake word and morning greeting on"
            isOn("wakeword_enabled") -> "Wake word on"
            isOn("morning_greeting_enabled") -> "Morning greeting on"
            else -> "Off"
        }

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

        rowCalls.state = if (hasPhoneAccess()) "Friday can dial, answer and take messages" else "Needs phone access"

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
        sheet.findViewById<View>(R.id.btnTestMorning).setOnClickListener {
            val service = FridayOverlayService.instance
            if (service != null) service.checkAndTriggerMorningGreeting(isManualTest = true) else toast("Start Friday first, Sir")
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

    private fun pickDetoxApp(onDone: () -> Unit) {
        val added = FridayDetoxManager.rules(this).map { it.pkg }.toSet()
        thread {
            val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val apps = packageManager.queryIntentActivities(launcher, 0)
                .map { it.activityInfo.packageName to it.loadLabel(packageManager).toString() }
                .distinctBy { it.first }
                .filter { (pkg, _) -> pkg !in added && !FridayDetoxManager.isProtected(this, pkg) }
                .sortedWith(compareBy({ it.first !in OFTEN_LOCKED }, { it.second.lowercase() }))
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                AlertDialog.Builder(this)
                    .setTitle("Add an app")
                    .setItems(apps.map { it.second }.toTypedArray()) { _, i -> pickDetoxTimes(apps[i].first, isNew = true, onDone) }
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
                            if (!FridayNotes.remove(this, note.id)) toast("Could not change it, Sir")
                            refresh()
                        }
                        .setNegativeButton("Keep", null)
                        .show()
                }
            }
        }
        refresh()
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
        sheet.findViewById<View>(R.id.btnTestIntro).setOnClickListener {
            val introText = "Hello! Main Ayush Sir ki AI Personal Assistant Friday hoon. Sir abhi available nahi hain. Kya aap mujhe bata sakte hain kya zaroori kaam hai?"
            val service = FridayOverlayService.instance
            if (service != null) {
                service.pulseBubbleGlow()
                service.ttsManager.speak(introText)
            } else {
                val tts = TtsManager(this)
                tts.onReadyListener = { tts.speak(introText) }
            }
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

        /** Listed first when adding an app to detox. */
        val OFTEN_LOCKED = setOf(
            "com.google.android.youtube", "com.instagram.android", "com.facebook.katana", "com.snapchat.android",
            "com.twitter.android", "com.reddit.frontpage", "com.netflix.mediaclient", "in.startv.hotstar"
        )

        val PROFILE_TEMPLATE = """
            Role: Android & AI Specialist
            Focus: Developing Friday
            Daily goals: Sleep before 1 AM, code daily, limit doomscrolling to 15 mins
            Behavior rules: Keep me accountable, be witty and slightly sarcastic if I procrastinate
        """.trimIndent()
    }
}
