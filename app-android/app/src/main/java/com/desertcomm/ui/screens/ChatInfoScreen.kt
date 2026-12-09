package com.desertcomm.ui.screens

import android.content.Context
import android.content.Intent
import android.util.Base64
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.desertcomm.BleManager
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.GroupAdminManager
import com.desertcomm.core.ImageHelper
import com.desertcomm.core.SendTransportMode
import com.desertcomm.p2p.SadaCallManager
import com.desertcomm.security.HardwareKeystore
import com.desertcomm.security.SafetyNumberHelper
import com.desertcomm.ui.SadaStrings
import com.desertcomm.ui.avatarBrushFor

@Composable
internal fun ChatInfoScreen(
    context: Context,
    infoChat: String,
    myId: String,
    nicknames: Map<String, String>,
    groups: Map<String, String>,
    peerProfileNames: Map<String, String>,
    savedPeers: List<String>,
    isOnlineUnlimited: Boolean,
    sendMode: SendTransportMode,
    onDismiss: () -> Unit,
    onOpenSafety: () -> Unit,
    onOpenPrivateChat: (String) -> Unit,
    onRequestConfirmAction: (String) -> Unit
) {
    val isGrp = infoChat.startsWith("GRP-")
    val infoTitle = nicknames[infoChat] ?: groups[infoChat] ?: peerProfileNames[infoChat.uppercase()] ?: infoChat
    val syncedPeerName = peerProfileNames[infoChat.uppercase()]
    val infoAvatarsMap by ChatRepository.peerAvatars.collectAsState()
    val infoBiosMap by ChatRepository.peerBios.collectAsState()
    val infoLastSeenMap by ChatRepository.peerLastSeenMs.collectAsState()
    val infoAvatarB64 = infoAvatarsMap[infoChat.uppercase()]
    val infoBio = infoBiosMap[infoChat.uppercase()] ?: ""
    val infoLastSeen = ChatRepository.formatLastSeen(infoLastSeenMap[infoChat.uppercase()])

    if (!isGrp) {
        var nickEditDraft by remember(infoChat) { mutableStateOf(nicknames[infoChat] ?: "") }
        val infoBmpFull = remember(infoAvatarB64) { if (!infoAvatarB64.isNullOrEmpty()) ImageHelper.decodeBase64ToBitmap(infoAvatarB64) else null }
        val isVerContact = SafetyNumberHelper.isPeerVerified(context, infoChat)
        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع") }
                            Text(SadaStrings.tr("معلومات جهة الاتصال", "Contact Info"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(modifier = Modifier.size(96.dp).clip(CircleShape).background(avatarBrushFor(infoChat)), contentAlignment = Alignment.Center) {
                            if (infoBmpFull != null) Image(bitmap = infoBmpFull.asImageBitmap(), contentDescription = infoTitle, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Text(infoTitle.take(2), color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(infoTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            if (infoLastSeen != null) Text(infoLastSeen, style = MaterialTheme.typography.labelLarge, color = Color(0xFF34D399), fontWeight = FontWeight.SemiBold)
                            if (isVerContact) Text(SadaStrings.tr("🛡️ جهة اتصال موثّقة", "🛡️ Verified Contact"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                                onDismiss()
                                if (!isOnlineUnlimited) Toast.makeText(context, SadaStrings.tr("المكالمة تتطلب إنترنت", "Calls require internet"), Toast.LENGTH_SHORT).show()
                                else SadaCallManager.startOutgoingCall(context, infoChat, infoTitle, sendMode)
                            }.padding(10.dp)) {
                                Box(modifier = Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Call, contentDescription = null, tint = MaterialTheme.colorScheme.primary) }
                                Spacer(Modifier.height(4.dp))
                                Text(SadaStrings.current().voiceCall, style = MaterialTheme.typography.labelSmall)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable {
                                onDismiss()
                                val code = ChatRepository.getShareableCodeForPeer(context, infoChat)
                                if (code != null) {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, code) }
                                    context.startActivity(Intent.createChooser(shareIntent, SadaStrings.tr("مشاركة $infoTitle", "Share $infoTitle")))
                                } else Toast.makeText(context, SadaStrings.tr("مفاتيح جهة الاتصال غير مكتملة", "Contact keys unavailable"), Toast.LENGTH_SHORT).show()
                            }.padding(10.dp)) {
                                Box(modifier = Modifier.size(46.dp).clip(CircleShape).background(Color(0xFF38BDF8).copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Icon(Icons.Filled.Share, contentDescription = null, tint = Color(0xFF38BDF8)) }
                                Spacer(Modifier.height(4.dp))
                                Text(SadaStrings.tr("مشاركة", "Share"), style = MaterialTheme.typography.labelSmall)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable { onDismiss(); onOpenSafety() }.padding(10.dp)) {
                                Box(modifier = Modifier.size(46.dp).clip(CircleShape).background(Color(0xFF34D399).copy(alpha = 0.16f)), contentAlignment = Alignment.Center) { Text("🛡️", style = MaterialTheme.typography.titleMedium) }
                                Spacer(Modifier.height(4.dp))
                                Text(SadaStrings.tr("الأمان", "Safety"), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(SadaStrings.tr("الحالة / النبذة", "Bio / Status"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                Text(infoBio.ifBlank { SadaStrings.tr("متاح عبر فارلو المشفّر (E2EE)", "Available on Farlo E2EE") }, style = MaterialTheme.typography.bodyMedium)
                                if (!syncedPeerName.isNullOrBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(SadaStrings.tr("الاسم الأساسي: $syncedPeerName", "Profile name: $syncedPeerName"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                }
                                Text(infoChat, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        var showNickDlg by remember { mutableStateOf(false) }
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { showNickDlg = true }.padding(14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("الاسم المستعار", "Nickname"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline); Text(nickEditDraft.ifBlank { SadaStrings.tr("اضغط لتعيين اسم مستعار", "Tap to set nickname") }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium) }
                            }
                        }
                        if (showNickDlg) {
                            AlertDialog(onDismissRequest = { showNickDlg = false }, title = { Text(SadaStrings.tr("تعديل الاسم المستعار", "Edit Nickname")) }, text = { TextField(value = nickEditDraft, onValueChange = { nickEditDraft = it.take(40) }, singleLine = true, shape = RoundedCornerShape(14.dp), colors = TextFieldDefaults.colors(focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent), modifier = Modifier.fillMaxWidth()) }, confirmButton = { TextButton(onClick = { ChatRepository.setNickname(context, infoChat, nickEditDraft); Toast.makeText(context, SadaStrings.tr("تم حفظ الاسم", "Nickname saved"), Toast.LENGTH_SHORT).show(); showNickDlg = false }) { Text(SadaStrings.tr("حفظ", "Save"), fontWeight = FontWeight.Bold) } }, dismissButton = { TextButton(onClick = { showNickDlg = false }) { Text(SadaStrings.tr("إلغاء", "Cancel")) } })
                        }
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onDismiss(); ChatRepository.resetAndResyncPqSession(context, infoChat); Toast.makeText(context, SadaStrings.tr("تم إرسال طلب إعادة مزامنة التشفير", "PQ resync sent"), Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("إعادة مزامنة التشفير الكمي (PQ)", "Resync Post-Quantum Session")) }
                                OutlinedButton(onClick = { onDismiss(); onRequestConfirmAction("clear_chat") }, modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("مسح سجل المحادثة فقط", "Clear Chat History")) }
                                OutlinedButton(onClick = { onDismiss(); onRequestConfirmAction("delete_chat") }, modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("حذف المحادثة (مع إبقاء جهة الاتصال)", "Delete Chat (Keep Contact)")) }
                                Button(onClick = { onDismiss(); onRequestConfirmAction("remove_contact") }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White), modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("حذف جهة الاتصال نهائياً", "Remove Contact Permanently"), color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            }
        }
    } else {
        var rosterRefresh by remember(infoChat) { mutableIntStateOf(0) }
        var showAddMemberPicker by remember(infoChat) { mutableStateOf(false) }
        val roster = remember(infoChat, rosterRefresh) { GroupAdminManager.loadRoster(context, infoChat) }
        val amAdmin = roster?.adminId?.equals(myId, ignoreCase = true) == true
        var grpNameDraft by remember(infoChat, infoTitle) { mutableStateOf(groups[infoChat] ?: infoTitle) }
        val grpAvatarsMap by ChatRepository.peerAvatars.collectAsState()

        Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                    Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                        Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع") }
                            Text(SadaStrings.tr("معلومات المجموعة", "Group Info"), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                        }
                    }
                    Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(modifier = Modifier.size(88.dp).clip(CircleShape).background(avatarBrushFor(infoChat)), contentAlignment = Alignment.Center) {
                            Text(infoTitle.take(2), color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(infoTitle, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                            Text(SadaStrings.tr("مجموعة مشفّرة • الحقبة #${HardwareKeystore.getGroupEpoch(context, infoChat)} • ${roster?.members?.size ?: 0} عضو", "Encrypted Group • Epoch #${HardwareKeystore.getGroupEpoch(context, infoChat)} • ${roster?.members?.size ?: 0} members"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.outline)
                        }
                        if (amAdmin) {
                            var showGrpRenameDlg by remember { mutableStateOf(false) }
                            val lockedGrpSet by ChatRepository.lockedGroups.collectAsState()
                            val isGrpLockedNow = remember(infoChat, lockedGrpSet) { ChatRepository.isGroupLocked(context, infoChat) }
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(SadaStrings.tr("إعدادات المشرف", "Admin Controls"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { showGrpRenameDlg = true }.padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                        Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                        Column(Modifier.weight(1f)) { Text(SadaStrings.tr("اسم المجموعة", "Group Name"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline); Text(grpNameDraft.ifBlank { infoTitle }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium) }
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                                        Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                            Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                            Column { Text(SadaStrings.tr("قفل الدردشة (للمشرف فقط)", "Lock Chat (Admins Only)"), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium); Text(SadaStrings.tr("يمنع الأعضاء من إرسال رسائل جديدة", "Only admins can send messages"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                                        }
                                        Switch(checked = isGrpLockedNow, onCheckedChange = { ChatRepository.setGroupLocked(context, infoChat, it) })
                                    }
                                }
                            }
                            if (showGrpRenameDlg) {
                                AlertDialog(onDismissRequest = { showGrpRenameDlg = false }, title = { Text(SadaStrings.tr("تغيير اسم المجموعة", "Rename Group")) }, text = { OutlinedTextField(value = grpNameDraft, onValueChange = { grpNameDraft = it.take(48) }, singleLine = true, modifier = Modifier.fillMaxWidth()) }, confirmButton = { TextButton(onClick = { if (grpNameDraft.isNotBlank()) { ChatRepository.setNickname(context, infoChat, grpNameDraft); Toast.makeText(context, SadaStrings.tr("تم تحديث ومزامنة اسم المجموعة", "Group name updated & synced"), Toast.LENGTH_SHORT).show() }; showGrpRenameDlg = false }) { Text(SadaStrings.tr("حفظ", "Save"), fontWeight = FontWeight.Bold) } }, dismissButton = { TextButton(onClick = { showGrpRenameDlg = false }) { Text(SadaStrings.tr("إلغاء", "Cancel")) } })
                            }
                        }
                        if (roster != null) {
                            Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(SadaStrings.tr("الأعضاء الموثّقون (${roster.members.size})", "Verified Members (${roster.members.size})"), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    roster.members.forEach { m ->
                                        val isMeMember = m.id.equals(myId, ignoreCase = true)
                                        val mName = if (isMeMember) SadaStrings.tr("أنت", "You") else (nicknames[m.id] ?: peerProfileNames[m.id.uppercase()] ?: m.id.take(14))
                                        val isAdm = m.id.equals(roster.adminId, ignoreCase = true)
                                        val mAv = grpAvatarsMap[m.id.uppercase()]
                                        val mBmp = remember(mAv) { if (!mAv.isNullOrEmpty()) ImageHelper.decodeBase64ToBitmap(mAv) else null }
                                        Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled = !isMeMember) {
                                            val xBytes = runCatching { Base64.decode(m.xPubB64, Base64.NO_WRAP) }.getOrNull()
                                            val eBytes = runCatching { Base64.decode(m.edPubB64, Base64.NO_WRAP) }.getOrNull()
                                            if (xBytes != null && eBytes != null) HardwareKeystore.savePeerKeysV5(context, m.id, xBytes, eBytes)
                                            onDismiss()
                                            onOpenPrivateChat(m.id)
                                        }.padding(vertical = 6.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                            Box(modifier = Modifier.size(38.dp).clip(CircleShape).background(avatarBrushFor(m.id)), contentAlignment = Alignment.Center) {
                                                if (mBmp != null) Image(bitmap = mBmp.asImageBitmap(), contentDescription = mName, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                                else Text(mName.take(2), color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                    Text(mName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                    if (isAdm) Surface(shape = RoundedCornerShape(8.dp), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f)) { Text(SadaStrings.tr("مشرف", "Admin"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)) }
                                                }
                                                if (!isMeMember) Text(SadaStrings.tr("اضغط للمراسلة على الخاص", "Tap to message privately"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                            }
                                            if (amAdmin && !isAdm) {
                                                TextButton(onClick = {
                                                    if (ChatRepository.removeMemberFromGroup(context, infoChat, m.id)) {
                                                        rosterRefresh++
                                                        Toast.makeText(context, SadaStrings.tr("تمت إزالة العضو وتدوير المفتاح", "Member removed & key rotated"), Toast.LENGTH_SHORT).show()
                                                    }
                                                }) { Text(SadaStrings.tr("إزالة", "Kick"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall) }
                                            }
                                        }
                                    }
                                    if (amAdmin) {
                                        Button(onClick = { showAddMemberPicker = true }, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White), modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("إضافة عضو من جهات الاتصال", "Add Member from Contacts"), color = Color.White, fontWeight = FontWeight.Bold) }
                                    }
                                }
                            }
                        }
                        if (showAddMemberPicker) {
                            var shareRecentHistory by remember { mutableStateOf(false) }
                            val candidates = savedPeers.filter { !it.startsWith("GRP-") && (roster?.members?.none { m -> m.id.equals(it, ignoreCase = true) } == true) }
                            AlertDialog(
                                onDismissRequest = { showAddMemberPicker = false },
                                title = { Text(SadaStrings.tr("إضافة عضو للمجموعة", "Add Group Member"), fontWeight = FontWeight.Bold) },
                                text = {
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { shareRecentHistory = !shareRecentHistory }) {
                                            Checkbox(checked = shareRecentHistory, onCheckedChange = { shareRecentHistory = it })
                                            Text(SadaStrings.tr("مشاركة سجل المحادثة الأخير (اختياري)", "Share recent chat history (optional)"), style = MaterialTheme.typography.bodySmall)
                                        }
                                        if (candidates.isEmpty()) Text(SadaStrings.tr("لا توجد جهات اتصال إضافية لإضافتها.", "No additional contacts available."), style = MaterialTheme.typography.bodySmall)
                                        else candidates.forEach { cid ->
                                            val cname = nicknames[cid] ?: peerProfileNames[cid.uppercase()] ?: cid.take(16)
                                            OutlinedButton(onClick = {
                                                val ok = ChatRepository.addMemberToGroup(context, infoChat, cid, shareHistory = shareRecentHistory)
                                                showAddMemberPicker = false
                                                rosterRefresh++
                                                Toast.makeText(context, if (ok) SadaStrings.tr("تمت إضافة $cname وتحديث المفتاح", "Added $cname & rotated key") else SadaStrings.tr("تعذّرت الإضافة", "Failed to add member"), Toast.LENGTH_SHORT).show()
                                            }, modifier = Modifier.fillMaxWidth()) { Text(cname) }
                                        }
                                    }
                                },
                                confirmButton = { TextButton(onClick = { showAddMemberPicker = false }) { Text(SadaStrings.current().close) } }
                            )
                        }
                        Surface(shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (amAdmin) {
                                    OutlinedButton(onClick = { onDismiss(); val ep = ChatRepository.rotateGroupKey(context, infoChat); BleManager.setStatus(SadaStrings.tr("تم تدوير مفتاح المجموعة إلى الحقبة #$ep", "Group key rotated to Epoch #$ep")) }, modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("تدوير مفتاح المجموعة (Epoch)", "Rotate Group Key (Epoch)")) }
                                }
                                OutlinedButton(onClick = { onDismiss(); onRequestConfirmAction("clear_chat") }, modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("مسح سجل المحادثة فقط", "Clear Chat History")) }
                                Button(onClick = { onDismiss(); onRequestConfirmAction("leave_group") }, colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626), contentColor = Color.White), modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("مغادرة المجموعة", "Leave Group"), color = Color.White, fontWeight = FontWeight.Bold) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun ConfirmChatActionDialog(
    context: Context,
    action: String,
    targetId: String,
    sendMode: SendTransportMode,
    onDismiss: () -> Unit,
    onExitChat: () -> Unit
) {
    val titleTxt = when (action) {
        "leave_group" -> SadaStrings.tr("مغادرة المجموعة؟", "Leave Group?")
        "delete_chat" -> SadaStrings.tr("حذف المحادثة؟", "Delete Chat?")
        "remove_contact" -> SadaStrings.tr("حذف جهة الاتصال نهائياً؟", "Remove Contact Permanently?")
        else -> SadaStrings.tr("مسح سجل المحادثة؟", "Clear Chat History?")
    }
    val bodyTxt = when (action) {
        "leave_group" -> SadaStrings.tr("سيتم إشعار الأعضاء بمغادرتك وحذف مفتاح المجموعة ورسائلها من جهازك.", "Members will be notified and the group key and history will be removed from this device.")
        "delete_chat" -> SadaStrings.tr("ستُحذف الرسائل وتختفي المحادثة من الدردشات، لكن سيبقى الصديق باسمه ومفاتيحه في تبويب «جهات الاتصال».", "Messages will be cleared and hidden from Chats, while the contact stays saved in Contacts.")
        "remove_contact" -> SadaStrings.tr("سيتم حذف المحادثة وإزالة جهة الاتصال من السجل نهائياً.", "Chat history will be cleared and this contact will be permanently removed.")
        else -> SadaStrings.tr("سيتم مسح جميع الرسائل والوسائط من جهازك فقط مع إبقاء المحادثة مفتوحة.", "All messages and media will be cleared on this device only.")
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(titleTxt) },
        text = { Text(bodyTxt) },
        confirmButton = {
            Button(colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error), onClick = {
                onDismiss()
                when (action) {
                    "leave_group" -> { ChatRepository.leaveGroup(context, targetId, sendMode); onExitChat() }
                    "delete_chat" -> { ChatRepository.deleteChatKeepContact(context, targetId); onExitChat() }
                    "remove_contact" -> { ChatRepository.removeContactPermanently(context, targetId); onExitChat() }
                    "clear_chat" -> { ChatRepository.clearChatHistory(context, targetId) }
                }
            }) { Text(SadaStrings.tr("تأكيد", "Confirm")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(SadaStrings.current().cancel) } }
    )
}
