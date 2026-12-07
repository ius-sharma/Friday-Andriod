package com.personal.friday.actions

import android.content.Context

/** Some phones only have WhatsApp Business. */
internal object WhatsApp {

    private val PACKAGES = listOf("com.whatsapp", "com.whatsapp.w4b")

    /** The installed one, or null. */
    fun installed(context: Context): String? = PACKAGES.firstOrNull { context.packageManager.getLaunchIntentForPackage(it) != null }
}
