package com.desertcomm.core

import android.content.Context
import android.util.Base64
import com.desertcomm.security.HardwareKeystore
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal object ChatHistoryStore {
    private val uuidRegex = Regex("^[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}$")

    data class LoadedHistory(
        val conversations: Map<String, List<ChatMessage>>,
        val pendingExpiries: List<Triple<String, ChatMessage, Long>>,
        val needsResave: Boolean
    )

    fun saveSync(context: Context, map: Map<String, List<ChatMessage>>) {
        val root = JSONObject()
        map.forEach { (chatId, msgs) ->
            val arr = JSONArray()
            msgs.takeLast(150).forEach { m ->
                if (m.text.startsWith("GRP_SK|") || m.text.startsWith("GRP_SK_REQ|") || m.text.startsWith("PROFILE_NAME|")) return@forEach
                val o = JSONObject()
                o.put("t", m.text)
                o.put("me", m.isMe)
                o.put("tm", m.timeText)
                o.put("b", m.statusBadge)
                o.put("u", m.uid)
                o.put("e", m.expiresAtMs)
                arr.put(o)
            }
            root.put(chatId, arr)
        }
        HardwareKeystore.saveEncryptedHistory(context, "JSON_V5|" + root.toString())
    }

    fun loadSync(context: Context): LoadedHistory? {
        val data = HardwareKeystore.loadEncryptedHistory(context) ?: return null
        val restored = mutableMapOf<String, MutableList<ChatMessage>>()
        val pendingExpiries = mutableListOf<Triple<String, ChatMessage, Long>>()
        val nowMs = System.currentTimeMillis()
        var needsResave = false
        if (data.startsWith("JSON_V5|")) {
            runCatching {
                val root = JSONObject(data.removePrefix("JSON_V5|"))
                root.keys().forEach { chatId ->
                    val arr = root.optJSONArray(chatId) ?: return@forEach
                    for (i in 0 until arr.length()) {
                        val o = arr.optJSONObject(i) ?: continue
                        val text = o.optString("t", "")
                        if (text.startsWith("GRP_SK|") || text.startsWith("GRP_SK_REQ|") || text.startsWith("PROFILE_NAME|")) { needsResave = true; continue }
                        val isMeVal = o.optBoolean("me", false)
                        val tm = o.optString("tm", "")
                        val badge = o.optString("b", "")
                        val uidVal = o.optString("u", "").ifBlank { UUID.randomUUID().toString() }
                        val expVal = o.optLong("e", 0L)
                        if (expVal in 1L..nowMs) { EnvelopeCodec.deleteMediaFilesForText(context, text); needsResave = true; continue }
                        val msg = ChatMessage(text, isMeVal, tm, badge, uidVal, expVal)
                        restored.getOrPut(chatId) { mutableListOf() }.add(msg)
                        if (expVal > nowMs) pendingExpiries.add(Triple(chatId, msg, expVal - nowMs))
                    }
                }
            }
        } else {
            needsResave = true
            data.lineSequence().forEach { line ->
                val p = line.split('\t')
                if (p.size >= 5) {
                    val text = runCatching { String(Base64.decode(p[4], Base64.NO_WRAP), Charsets.UTF_8) }.getOrNull() ?: return@forEach
                    if (text.startsWith("GRP_SK|") || text.startsWith("GRP_SK_REQ|") || text.startsWith("PROFILE_NAME|")) return@forEach
                    val uidVal = p.getOrNull(5)?.takeIf { uuidRegex.matches(it) } ?: UUID.randomUUID().toString()
                    val expVal = p.getOrNull(6)?.toLongOrNull() ?: 0L
                    if (expVal in 1L..nowMs) { EnvelopeCodec.deleteMediaFilesForText(context, text); return@forEach }
                    val isMeVal = p[1] == "1"
                    val msg = ChatMessage(text, isMeVal, p[2], p[3], uidVal, expVal)
                    restored.getOrPut(p[0]) { mutableListOf() }.add(msg)
                    if (expVal > nowMs) pendingExpiries.add(Triple(p[0], msg, expVal - nowMs))
                }
            }
        }
        return LoadedHistory(restored, pendingExpiries, needsResave)
    }
}
