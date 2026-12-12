package com.oxied.app.vpn

import android.content.Context
import com.oxied.app.nativebridge.OxiedNative
import org.json.JSONArray

object OxiedRulesStore {
    private const val PREFS_NAME = "oxied_rules_prefs"
    private const val KEY_WHITELIST = "whitelist"
    private const val KEY_BLOCKLIST = "blocklist"
    private const val KEY_TOTAL_BLOCKED = "total_blocked"

    fun getTotalBlocked(context: Context): Long {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_TOTAL_BLOCKED, 0L)
    }

    fun saveTotalBlocked(context: Context, count: Long) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putLong(KEY_TOTAL_BLOCKED, count)
            .apply()
    }

    fun getWhitelist(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_WHITELIST, "[]") ?: "[]"
        return parseJsonList(raw)
    }

    fun getCustomBlocklist(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_BLOCKLIST, "[]") ?: "[]"
        return parseJsonList(raw)
    }

    fun addWhitelist(context: Context, domain: String) {
        val clean = normalizeDomain(domain) ?: return
        val current = getWhitelist(context).toMutableList()
        if (!current.contains(clean)) {
            current.add(0, clean)
            saveList(context, KEY_WHITELIST, current)
        }
        syncToNative(context)
    }

    fun removeWhitelist(context: Context, domain: String) {
        val current = getWhitelist(context).filterNot { it == domain }
        saveList(context, KEY_WHITELIST, current)
        syncToNative(context)
    }

    fun addCustomBlock(context: Context, domain: String) {
        val clean = normalizeDomain(domain) ?: return
        val current = getCustomBlocklist(context).toMutableList()
        if (!current.contains(clean)) {
            current.add(0, clean)
            saveList(context, KEY_BLOCKLIST, current)
        }
        syncToNative(context)
    }

    fun removeCustomBlock(context: Context, domain: String) {
        val current = getCustomBlocklist(context).filterNot { it == domain }
        saveList(context, KEY_BLOCKLIST, current)
        syncToNative(context)
    }

    fun syncToNative(context: Context) {
        val wlJson = JSONArray(getWhitelist(context)).toString()
        val blJson = JSONArray(getCustomBlocklist(context)).toString()
        OxiedNative.setCustomRules(wlJson, blJson)
    }

    private fun saveList(context: Context, key: String, list: List<String>) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, JSONArray(list).toString())
            .apply()
    }

    private fun parseJsonList(raw: String): List<String> {
        return try {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i, "").trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun normalizeDomain(input: String): String? {
        val clean = input.trim().lowercase().removePrefix("http://").removePrefix("https://")
            .substringBefore('/').trimEnd('.')
        return if (clean.contains('.') && clean.length >= 3) clean else null
    }
}
