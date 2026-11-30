package com.desertcomm.core

import android.content.Context
import android.util.Base64
import com.desertcomm.security.HardwareKeystore
import org.json.JSONArray
import org.json.JSONObject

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
    val adminSigB64: String
)

object GroupAdminManager {
    private const val PREFS = "farlo_grp_rosters_v51"

    fun canonicalRosterPayload(
        groupId: String,
        name: String,
        epoch: Int,
        adminId: String,
        members: List<GroupMemberInfo>
    ): String {
        val sorted = members.sortedBy { it.id.uppercase() }
        val memStr = sorted.joinToString(",") { "${it.id.uppercase()}:${it.xPubB64}:${it.edPubB64}" }
        val nameB64 = Base64.encodeToString(name.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
        return "GRP-ROSTER-V51|${groupId.uppercase()}|$epoch|${adminId.uppercase()}|$nameB64|$memStr"
    }

    fun createSignedRoster(
        adminPriv: ByteArray,
        groupId: String,
        name: String,
        epoch: Int,
        adminId: String,
        members: List<GroupMemberInfo>
    ): SignedGroupRoster? {
        val canon = canonicalRosterPayload(groupId, name, epoch, adminId, members)
        val sig = NativeBridgeV3.signSenderPayload(adminPriv, canon.toByteArray(Charsets.UTF_8)) ?: return null
        return SignedGroupRoster(
            groupId = groupId.uppercase(),
            name = name.trim().ifEmpty { groupId.uppercase() },
            epoch = epoch.coerceAtLeast(1),
            adminId = adminId.uppercase(),
            members = members.distinctBy { it.id.uppercase() }.sortedBy { it.id.uppercase() },
            adminSigB64 = Base64.encodeToString(sig, Base64.NO_WRAP)
        )
    }

    fun verifyRoster(context: Context, roster: SignedGroupRoster, expectedAdminId: String? = null): Boolean {
        if (!roster.groupId.startsWith("GRP-") || roster.epoch < 1 || roster.members.isEmpty()) return false
        if (expectedAdminId != null && !roster.adminId.equals(expectedAdminId, ignoreCase = true)) return false
        val adminEntry = roster.members.firstOrNull { it.id.equals(roster.adminId, ignoreCase = true) } ?: return false

        // Verify every member's 128-bit ID matches BLAKE3(edPub || xPub)
        for (m in roster.members) {
            val xBytes = runCatching { Base64.decode(m.xPubB64, Base64.NO_WRAP) }.getOrNull() ?: return false
            val edBytes = runCatching { Base64.decode(m.edPubB64, Base64.NO_WRAP) }.getOrNull() ?: return false
            if (xBytes.size != 32 || edBytes.size != 32) return false
            val derived = HardwareKeystore.deriveIdV5(edBytes, xBytes) ?: return false
            if (!derived.equals(m.id, ignoreCase = true)) return false
        }

        // Verify Admin's Ed25519 signature over canonical roster payload
        val sigBlock = runCatching { Base64.decode(roster.adminSigB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        if (sigBlock.size != 96) return false
        val sigEdPub = sigBlock.copyOfRange(0, 32)
        val adminEdPub = runCatching { Base64.decode(adminEntry.edPubB64, Base64.NO_WRAP) }.getOrNull() ?: return false
        if (!sigEdPub.contentEquals(adminEdPub)) return false

        val canon = canonicalRosterPayload(roster.groupId, roster.name, roster.epoch, roster.adminId, roster.members)
        if (!NativeBridgeV3.verifySenderPayload(sigBlock, canon.toByteArray(Charsets.UTF_8))) return false

        // Pin verified member keys safely (R6: allows non-contacts in the same group to verify & message each other)
        for (m in roster.members) {
            val xBytes = Base64.decode(m.xPubB64, Base64.NO_WRAP)
            val edBytes = Base64.decode(m.edPubB64, Base64.NO_WRAP)
            HardwareKeystore.savePeerKeysV5(context, m.id.uppercase(), xBytes, edBytes)
        }
        return true
    }

    fun toJson(roster: SignedGroupRoster): String {
        val root = JSONObject()
        root.put("gid", roster.groupId)
        root.put("name", roster.name)
        root.put("ep", roster.epoch)
        root.put("admin", roster.adminId)
        root.put("sig", roster.adminSigB64)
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
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list.add(GroupMemberInfo(o.getString("id").uppercase(), o.getString("x"), o.getString("ed")))
        }
        SignedGroupRoster(
            groupId = root.getString("gid").uppercase(),
            name = root.getString("name"),
            epoch = root.getInt("ep"),
            adminId = root.getString("admin").uppercase(),
            members = list,
            adminSigB64 = root.getString("sig")
        )
    }.getOrNull()

    fun saveRoster(context: Context, roster: SignedGroupRoster): Boolean {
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

    // R7: Bind each sender_tag strictly to the authenticated memberId who owns it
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