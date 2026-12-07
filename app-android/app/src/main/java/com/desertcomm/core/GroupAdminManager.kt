package com.desertcomm.core

import android.content.Context
import android.util.Base64
import com.desertcomm.security.HardwareKeystore
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

data class GroupMemberInfo(
    val id: String,
    val xPubB64: String,
    val edPubB64: String
)

data class SignedGroupRoster(
    val groupId: String,
    val name: String,
    val epoch: Int,
    val adminId: String,
    val members: List<GroupMemberInfo>,
    val adminSigB64: String,
    val keyHashB64: String = ""
)

object GroupAdminManager {
    private const val PREFS = "farlo_grp_rosters_v51"

    fun sha256B64(data: ByteArray): String =
        Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(data), Base64.NO_WRAP)

    fun canonicalRosterPayload(
        groupId: String,
        name: String,
        epoch: Int,
        adminId: String,
        members: List<GroupMemberInfo>,
        keyHashB64: String = ""
    ): String {
        val sorted = members.sortedBy { it.id.uppercase() }
        val memStr = sorted.joinToString(",") { "${it.id.uppercase()}:${it.xPubB64}:${it.edPubB64}" }
        val nameB64 = Base64.encodeToString(name.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return if (keyHashB64.isNotEmpty()) {
            "GRP-ROSTER-V52|${groupId.uppercase()}|$epoch|${adminId.uppercase()}|$nameB64|$keyHashB64|$memStr"
        } else {
            "GRP-ROSTER-V51|${groupId.uppercase()}|$epoch|${adminId.uppercase()}|$nameB64|$memStr"
        }
    }

    fun createSignedRoster(
        adminPriv: ByteArray,
        groupId: String,
        name: String,
        epoch: Int,
        adminId: String,
        members: List<GroupMemberInfo>,
        keyHashB64: String = ""
    ): SignedGroupRoster? {
        val cleanGroupId = groupId.uppercase()
        val cleanName = name.trim().ifEmpty { cleanGroupId }
        val cleanEpoch = epoch.coerceAtLeast(1)
        val cleanAdminId = adminId.uppercase()
        val cleanMembers = members.distinctBy { it.id.uppercase() }.sortedBy { it.id.uppercase() }
        val canon = canonicalRosterPayload(cleanGroupId, cleanName, cleanEpoch, cleanAdminId, cleanMembers, keyHashB64)
        val sig = NativeBridgeV3.signSenderPayload(adminPriv, canon.toByteArray(Charsets.UTF_8)) ?: return null
        return SignedGroupRoster(
            groupId = cleanGroupId,
            name = cleanName,
            epoch = cleanEpoch,
            adminId = cleanAdminId,
            members = cleanMembers,
            adminSigB64 = Base64.encodeToString(sig, Base64.NO_WRAP),
            keyHashB64 = keyHashB64
        )
    }

    fun verifyRoster(
        context: Context,
        roster: SignedGroupRoster,
        expectedAdminId: String? = null,
        expectedKeyHashB64: String? = null
    ): Boolean {
        if (!roster.groupId.startsWith("GRP-") || roster.epoch !in 1..1_000_000 || roster.members.isEmpty()) return false
        if (expectedAdminId != null && !roster.adminId.equals(expectedAdminId, ignoreCase = true)) return false
        if (roster.keyHashB64.isBlank()) return false
        if (expectedKeyHashB64 != null && roster.keyHashB64 != expectedKeyHashB64) return false
        val adminEntry = roster.members.firstOrNull { it.id.equals(roster.adminId, ignoreCase = true) } ?: return false

        for (m in roster.members) {
            val xBytes = runCatching { Base64.decode(m.xPubB64, Base64.NO_WRAP) }.getOrNull() ?: return false
            val edBytes = runCatching { Base64.decode(m.edPubB64, Base64.NO_WRAP) }.getOrNull() ?: return false
            if (xBytes.size != 32 || edBytes.size != 32) return false
            val derived = HardwareKeystore.deriveIdV5(edBytes, xBytes) ?: return false
            if (!derived.equals(m.id, ignoreCase = true)) return false
        }

        val sigBlock = runCatching { Base64.decode(roster.adminSigB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        if (sigBlock.size != 96) return false
        val sigEdPub = sigBlock.copyOfRange(0, 32)
        val adminEdPub = runCatching { Base64.decode(adminEntry.edPubB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        if (!sigEdPub.contentEquals(adminEdPub)) return false

        val canon = canonicalRosterPayload(roster.groupId, roster.name, roster.epoch, roster.adminId, roster.members, roster.keyHashB64)
        if (!NativeBridgeV3.verifySenderPayload(adminEdPub, sigBlock, canon.toByteArray(Charsets.UTF_8))) return false

        return true
    }

    fun commitRosterKeys(context: Context, roster: SignedGroupRoster) {
        for (m in roster.members) {
            val xBytes = runCatching { Base64.decode(m.xPubB64, Base64.NO_WRAP) }.getOrNull() ?: continue
            val edBytes = runCatching { Base64.decode(m.edPubB64, Base64.NO_WRAP) }.getOrNull() ?: continue
            if (xBytes.size == 32 && edBytes.size == 32) HardwareKeystore.savePeerKeysV5(context, m.id.uppercase(), xBytes, edBytes)
        }
    }

    fun toJson(roster: SignedGroupRoster): String {
        val root = JSONObject()
        root.put("gid", roster.groupId)
        root.put("name", roster.name)
        root.put("ep", roster.epoch)
        root.put("admin", roster.adminId)
        root.put("sig", roster.adminSigB64)
        if (roster.keyHashB64.isNotEmpty()) root.put("kh", roster.keyHashB64)
        val arr = JSONArray()
        roster.members.forEach { m ->
            val o = JSONObject()
            o.put("id", m.id.uppercase())
            o.put("x", m.xPubB64)
            o.put("ed", m.edPubB64)
            arr.put(o)
        }
        root.put("members", arr)
        return root.toString()
    }

    fun fromJson(json: String): SignedGroupRoster? = runCatching {
        val root = JSONObject(json)
        val arr = root.getJSONArray("members")
        val list = mutableListOf<GroupMemberInfo>()
        for (i in 0 until arr.length().coerceAtMost(100)) {
            val o = arr.getJSONObject(i)
            list.add(GroupMemberInfo(o.getString("id").uppercase(), o.getString("x"), o.getString("ed")))
        }
        SignedGroupRoster(
            groupId = root.getString("gid").uppercase(),
            name = root.getString("name"),
            epoch = root.getInt("ep"),
            adminId = root.getString("admin").uppercase(),
            members = list,
            adminSigB64 = root.getString("sig"),
            keyHashB64 = root.optString("kh", "")
        )
    }.getOrNull()

    fun saveRoster(context: Context, roster: SignedGroupRoster): Boolean {
        commitRosterKeys(context, roster)
        val gid = roster.groupId.uppercase()
        val enc = HardwareKeystore.encryptKeystoreAad(toJson(roster).toByteArray(Charsets.UTF_8), "grp_roster|$gid") ?: return false
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("roster_$gid", enc).commit()
    }

    fun loadRoster(context: Context, groupId: String): SignedGroupRoster? {
        val gid = groupId.trim().uppercase()
        val stored = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("roster_$gid", null) ?: return null
        val bytes = HardwareKeystore.decryptKeystoreAad(stored, "grp_roster|$gid") ?: return null
        return fromJson(String(bytes, Charsets.UTF_8))
    }

    fun exportAllRostersJson(context: Context): Map<String, String> {
        val out = linkedMapOf<String, String>()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.all.keys.filter { it.startsWith("roster_GRP-") }.forEach { k ->
            val gid = k.removePrefix("roster_")
            loadRoster(context, gid)?.let { r -> out[gid] = toJson(r) }
        }
        return out
    }

    fun removeRoster(context: Context, groupId: String) {
        val gid = groupId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ed = prefs.edit().remove("roster_$gid")
        prefs.all.keys.filter { it.startsWith("stag_owner_${gid}_") }.forEach { ed.remove(it) }
        ed.commit()
    }

    fun isVerifiedMember(context: Context, groupId: String, epoch: Int, memberId: String): Boolean {
        val r = loadRoster(context, groupId) ?: return false
        return r.epoch == epoch && r.members.any { it.id.equals(memberId, ignoreCase = true) }
    }

    fun isAdmin(context: Context, groupId: String, myId: String): Boolean {
        val r = loadRoster(context, groupId) ?: return false
        return r.adminId.equals(myId, ignoreCase = true)
    }

    fun bindSenderTagOwner(context: Context, groupId: String, epoch: Int, stagHex: String, ownerId: String): Boolean {
        val gid = groupId.trim().uppercase()
        val owner = ownerId.trim().uppercase()
        val key = "stag_owner_${gid}_${epoch}_$stagHex"
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val existing = prefs.getString(key, null)
        if (existing != null && !existing.equals(owner, ignoreCase = true)) return false
        return prefs.edit().putString(key, owner).commit()
    }

    fun getSenderTagOwner(context: Context, groupId: String, epoch: Int, stagHex: String): String? {
        val gid = groupId.trim().uppercase()
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("stag_owner_${gid}_${epoch}_$stagHex", null)
    }

    fun clearSenderTagOwners(context: Context, groupId: String) {
        val gid = groupId.trim().uppercase()
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val ed = prefs.edit()
        prefs.all.keys.filter { it.startsWith("stag_owner_${gid}_") }.forEach { ed.remove(it) }
        ed.commit()
    }
}