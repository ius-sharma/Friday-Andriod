package com.personal.friday

import android.content.res.ColorStateList
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.widget.SwitchCompat

/** One switchable system (item_system_row): its icon, name, current state and switch. */
internal class SystemRow(val root: View, val name: String, icon: Int) {
    private val ivSystem: ImageView = root.findViewById(R.id.ivSystem)
    private val tvState: TextView = root.findViewById(R.id.tvSystemState)
    private val toggle: SwitchCompat = root.findViewById(R.id.swSystem)
    var working = false
        private set

    init {
        ivSystem.setImageResource(icon)
        root.findViewById<TextView>(R.id.tvSystemName).text = name
    }

    fun show(enabled: Boolean, working: Boolean, state: String) {
        this.working = working
        if (toggle.isChecked != enabled) toggle.isChecked = enabled
        if (tvState.text.toString() != state) tvState.text = state
        root.contentDescription = "$name, ${if (enabled) "on" else "off"}, $state"
        ivSystem.imageTintList = ColorStateList.valueOf(
            root.context.getColor(if (working) R.color.friday_accent else R.color.friday_text_3)
        )
    }
}
