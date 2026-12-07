package com.personal.friday.notifications

import android.content.Context
import android.util.Log
import com.personal.friday.privacy.LocalCipher
import org.json.JSONArray
import org.json.JSONObject

/** People whose messages Friday announces at once. Stored encrypted on this phone. */
internal object VipList {

    /** [numbers] holds every number of the contact, separated by commas. */
    data class Vip(val name: String, val numbers: String)

    private const val PREF = "friday_vips_encrypted"
    private var cached: List<Vip>? = null

    @Synchronized
    fun all(context: Context): List<Vip> = cached ?: try {
        val stored = prefs(context).getString(PREF, null)
        val array = if (stored == null) JSONArray() else JSONArray(LocalCipher.decrypt(stored))
        (0 until array.length()).map { array.getJSONObject(it) }.map { Vip(it.getString("name"), it.getString("number")) }
            .also { cached = it }
    } catch (e: Exception) {
        Log.e("VipList", "Saved VIPs cannot be read: ${e.javaClass.simpleName}")
        emptyList()
    }

    /** Both return false when the change could not be saved. */
    fun remove(context: Context, vip: Vip) = save(context, all(context) - vip)

    fun hasName(context: Context, name: String) = all(context).any { UnlockUpdate.sameName(it.name, name) }

    fun hasNumber(context: Context, number: String): Boolean {
        val digits = digits(number)
        return digits.length >= 7 && all(context).any { vip -> vip.numbers.split(',').any { digits(it) == digits } }
    }

    private fun digits(number: String) = number.filter { it.isDigit() }.takeLast(10)

    @Synchronized
    fun save(context: Context, vips: List<Vip>): Boolean = try {
        val json = JSONArray(vips.map { JSONObject().put("name", it.name).put("number", it.numbers) }).toString()
        prefs(context).edit().putString(PREF, LocalCipher.encrypt(json)).commit().also { if (it) cached = vips }
    } catch (e: Exception) {
        Log.e("VipList", "Could not save VIPs: ${e.javaClass.simpleName}")
        false
    }

    private fun prefs(context: Context) = context.getSharedPreferences("friday_prefs", Context.MODE_PRIVATE)
}
