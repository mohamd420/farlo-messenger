package com.desertcomm.security

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

internal object EncryptedMetadataStore {
    private const val ENC_PREFIX = "enc_meta_"

    fun serializeSet(values: Set<String>): String {
        val arr = JSONArray()
        values.sorted().forEach { arr.put(it) }
        return arr.toString()
    }

    fun deserializeSet(json: String): Set<String> = runCatching {
        val arr = JSONArray(json)
        buildSet {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotEmpty()) add(s)
            }
        }
    }.getOrDefault(emptySet())

    fun serializeMap(values: Map<String, String>): String {
        val obj = JSONObject()
        values.forEach { (k, v) -> obj.put(k, v) }
        return obj.toString()
    }

    fun deserializeMap(json: String): Map<String, String> = runCatching {
        val obj = JSONObject(json)
        buildMap {
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                put(k, obj.optString(k, ""))
            }
        }
    }.getOrDefault(emptyMap())

    fun getStringSet(prefs: SharedPreferences, key: String): Set<String> {
        val encKey = ENC_PREFIX + key
        val enc = prefs.getString(encKey, null)
        if (enc != null) {
            val plain = HardwareKeystore.decryptKeystoreAad(enc, "farlo_meta_v61|$key")?.toString(Charsets.UTF_8)
            if (plain != null) return deserializeSet(plain)
        }
        val legacy = prefs.getStringSet(key, null) ?: return emptySet()
        putStringSet(prefs, key, legacy)
        return legacy
    }

    fun putStringSet(prefs: SharedPreferences, key: String, values: Set<String>) {
        val raw = serializeSet(values).toByteArray(Charsets.UTF_8)
        val enc = HardwareKeystore.encryptKeystoreAad(raw, "farlo_meta_v61|$key") ?: return
        prefs.edit().putString(ENC_PREFIX + key, enc).remove(key).apply()
    }

    fun getStringMap(prefs: SharedPreferences, key: String): Map<String, String> {
        val encKey = ENC_PREFIX + key
        val enc = prefs.getString(encKey, null)
        if (enc != null) {
            val plain = HardwareKeystore.decryptKeystoreAad(enc, "farlo_meta_v61|$key")?.toString(Charsets.UTF_8)
            if (plain != null) return deserializeMap(plain)
        }
        val legacySet = prefs.getStringSet(key, null) ?: return emptyMap()
        val legacyMap = legacySet.mapNotNull { entry ->
            val idx = entry.indexOf('=')
            if (idx > 0) entry.substring(0, idx) to entry.substring(idx + 1) else null
        }.toMap()
        putStringMap(prefs, key, legacyMap)
        return legacyMap
    }

    fun putStringMap(prefs: SharedPreferences, key: String, values: Map<String, String>) {
        val raw = serializeMap(values).toByteArray(Charsets.UTF_8)
        val enc = HardwareKeystore.encryptKeystoreAad(raw, "farlo_meta_v61|$key") ?: return
        prefs.edit().putString(ENC_PREFIX + key, enc).remove(key).apply()
    }

    fun getString(prefs: SharedPreferences, key: String, defaultValue: String = ""): String {
        val encKey = ENC_PREFIX + key
        val enc = prefs.getString(encKey, null)
        if (enc != null) {
            val plain = HardwareKeystore.decryptKeystoreAad(enc, "farlo_meta_v61|$key")?.toString(Charsets.UTF_8)
            if (plain != null) return plain
        }
        val legacy = prefs.getString(key, null) ?: return defaultValue
        putString(prefs, key, legacy)
        return legacy
    }

    fun putString(prefs: SharedPreferences, key: String, value: String) {
        val raw = value.toByteArray(Charsets.UTF_8)
        val enc = HardwareKeystore.encryptKeystoreAad(raw, "farlo_meta_v61|$key") ?: return
        prefs.edit().putString(ENC_PREFIX + key, enc).remove(key).apply()
    }
}
