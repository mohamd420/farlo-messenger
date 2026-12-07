package com.desertcomm.ui.screens

import android.content.Context
import android.graphics.Bitmap
import android.net.wifi.p2p.WifiP2pDevice
import android.util.Base64
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.desertcomm.BleManager
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.ImageHelper
import com.desertcomm.core.SendTransportMode
import com.desertcomm.p2p.EmbeddedTorManager
import com.desertcomm.p2p.OnlineBlindRelay
import com.desertcomm.p2p.SadaCallManager
import com.desertcomm.p2p.WifiDirectManager
import com.desertcomm.p2p.WispLanMesh
import com.desertcomm.security.HardwareKeystore
import com.desertcomm.ui.SadaStrings
import com.desertcomm.ui.avatarBrushFor
import java.io.ByteArrayOutputStream

@Composable
internal fun SettingsScreen(
    context: Context,
    myId: String,
    myDisplayName: String,
    appLockEnabled: Boolean,
    blockedPeers: Set<String>,
    nicknames: Map<String, String>,
    isDarkMode: Boolean,
    onToggleDarkMode: (Boolean) -> Unit,
    isMuted: Boolean,
    onMutedChange: (Boolean) -> Unit,
    onlineEnabled: Boolean,
    onlineConnected: Boolean,
    torProxyEnabled: Boolean,
    torStatus: String,
    onTorProxyChange: (Boolean) -> Unit,
    isTacticalMode: Boolean,
    onTacticalModeChange: (Boolean) -> Unit,
    permissionsGranted: Boolean,
    sendMode: SendTransportMode,
    stratum: Int,
    dtnQueuedCount: Int,
    wfdStatus: String,
    wfdPeers: List<WifiP2pDevice>,
    onDismiss: () -> Unit,
    onOpenMyQr: () -> Unit,
    onRequestEnablePin: () -> Unit,
    onRequestDisablePin: () -> Unit,
    onOpenBackup: () -> Unit,
    onOpenMeshDiag: () -> Unit
) {
    LaunchedEffect(Unit) { ChatRepository.ensureProfilesLoaded(context) }
    val myBioVal by ChatRepository.myBio.collectAsState()
    val myAvatarB64Val by ChatRepository.myAvatarB64.collectAsState()
    val curLang by SadaStrings.langOverride.collectAsState()
    var myNameDraft by remember(myDisplayName) { mutableStateOf(myDisplayName) }
    var myBioDraft by remember(myBioVal) { mutableStateOf(myBioVal) }
    var readReceiptsOn by remember { mutableStateOf(HardwareKeystore.isReadReceiptsEnabled(context)) }
    var presenceOn by remember { mutableStateOf(HardwareKeystore.isPresenceEnabled(context)) }
    var turnRelayOnly by remember { mutableStateOf(HardwareKeystore.isTurnRelayOnly(context)) }
    var showAdvancedSec by remember { mutableStateOf(false) }

    val avatarPickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            runCatching {
                val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                val bmp = bytes?.let { ImageHelper.decodeSafeBitmap(it) }
                if (bmp != null) {
                    val size = minOf(bmp.width, bmp.height)
                    val xOff = (bmp.width - size) / 2
                    val yOff = (bmp.height - size) / 2
                    val sq = Bitmap.createBitmap(bmp, xOff, yOff, size, size)
                    val scaled = Bitmap.createScaledBitmap(sq, 160, 160, true)
                    val baos = ByteArrayOutputStream()
                    scaled.compress(Bitmap.CompressFormat.JPEG, 76, baos)
                    val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    ChatRepository.setMyAvatarB64(context, b64)
                    Toast.makeText(context, SadaStrings.tr("تم تحديث الصورة الشخصية ومزامنتها مشفّرة", "Profile photo updated & synced"), Toast.LENGTH_SHORT).show()
                }
            }.onFailure {
                Toast.makeText(context, SadaStrings.tr("تعذر تحميل الصورة", "Could not load photo"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
                Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 3.dp) {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = onDismiss) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع") }
                        Text(SadaStrings.current().settings, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                        TextButton(onClick = onOpenMyQr) { Text("QR", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                    }
                }
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                val myBmp = remember(myAvatarB64Val) { if (myAvatarB64Val.isNotEmpty()) ImageHelper.decodeBase64ToBitmap(myAvatarB64Val) else null }
                                Box(modifier = Modifier.size(68.dp).clip(CircleShape).background(avatarBrushFor(myId)).clickable { avatarPickerLauncher.launch("image/*") }, contentAlignment = Alignment.Center) {
                                    if (myBmp != null) Image(bitmap = myBmp.asImageBitmap(), contentDescription = "صورتي", modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    else Text((myDisplayName.ifBlank { "FL" }).take(2), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(myDisplayName.ifBlank { SadaStrings.tr("ملفك الشخصي", "Your Profile") }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                    Text(SadaStrings.tr("اضغط على الصورة لتغييرها (مشفّرة E2EE)", "Tap photo to change (E2EE synced)"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    Text(myId.take(18) + "...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                }
                            }
                            var editProfileField by remember { mutableStateOf<String?>(null) }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                            Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { editProfileField = "name" }.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Icons.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("الاسم", "Name"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline); Text(myNameDraft.ifBlank { SadaStrings.tr("اضغط لتعيين الاسم", "Tap to set name") }, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium) }
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f))
                            Row(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { editProfileField = "bio" }.padding(vertical = 8.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Icons.Filled.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("النبذة / الحالة", "About / Bio"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline); Text(myBioDraft.ifBlank { SadaStrings.tr("متاح عبر فارلو", "Available on Farlo") }, style = MaterialTheme.typography.bodyMedium, maxLines = 2) }
                                Icon(Icons.Filled.Edit, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                            }
                            if (editProfileField != null) {
                                val isNameF = editProfileField == "name"
                                AlertDialog(
                                    onDismissRequest = { editProfileField = null },
                                    title = { Text(if (isNameF) SadaStrings.tr("تعديل الاسم", "Edit Name") else SadaStrings.tr("تعديل النبذة", "Edit Bio")) },
                                    text = { OutlinedTextField(value = if (isNameF) myNameDraft else myBioDraft, onValueChange = { if (isNameF) myNameDraft = it.take(40) else myBioDraft = it.take(120) }, singleLine = isNameF, maxLines = if (isNameF) 1 else 3, modifier = Modifier.fillMaxWidth()) },
                                    confirmButton = { TextButton(onClick = { if (isNameF) ChatRepository.setMyDisplayName(context, myNameDraft) else ChatRepository.setMyBio(context, myBioDraft); Toast.makeText(context, SadaStrings.tr("تم الحفظ والمزامنة", "Saved & synced"), Toast.LENGTH_SHORT).show(); editProfileField = null }) { Text(SadaStrings.tr("حفظ", "Save"), fontWeight = FontWeight.Bold) } },
                                    dismissButton = { TextButton(onClick = { editProfileField = null }) { Text(SadaStrings.tr("إلغاء", "Cancel")) } }
                                )
                            }
                        }
                    }

                    Text(SadaStrings.tr("الخصوصية والأمان", "Privacy & Security"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(SadaStrings.current().appLock, fontWeight = FontWeight.Medium); Text(SadaStrings.tr("قفل بالرمز السري أو البصمة", "PIN or biometric lock"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                                Switch(checked = appLockEnabled, onCheckedChange = { enable -> if (enable) onRequestEnablePin() else onRequestDisablePin() })
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("آخر ظهور ومتصل الآن", "Online & Last Seen"), fontWeight = FontWeight.Medium); Text(SadaStrings.tr("مشاركة حالتك بشكل مشفّر مع جهات اتصالك", "Share encrypted presence with contacts"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                                Switch(checked = presenceOn, onCheckedChange = { presenceOn = it; HardwareKeystore.setPresenceEnabled(context, it) })
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("إشعارات القراءة (الصحين الخضر)", "Read Receipts (Green Ticks)"), fontWeight = FontWeight.Medium); Text(SadaStrings.tr("إعلام المرسل عند قراءة الرسالة أو تشغيل الصوت/الملف", "Notify sender when read or media opened"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                                Switch(checked = readReceiptsOn, onCheckedChange = { readReceiptsOn = it; HardwareKeystore.setReadReceiptsEnabled(context, it) })
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                            var strictPqOn by remember { mutableStateOf(ChatRepository.isStrictPqMode(context)) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("وضع التشفير الكمي الصارم (Strict PQ)", "Strict Post-Quantum Mode"), fontWeight = FontWeight.Medium); Text(SadaStrings.tr("انتظار إتمام مصافحة ML-KEM قبل إرسال أول رسالة", "Wait for ML-KEM handshake before sending first message"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                                Switch(checked = strictPqOn, onCheckedChange = { strictPqOn = it; ChatRepository.setStrictPqMode(context, it) })
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) { Text(SadaStrings.tr("إخفاء IP المكالمات (TURN)", "Hide Call IP (TURN Only)"), fontWeight = FontWeight.Medium); Text(SadaStrings.tr("توجيه الصوت عبر مرحّل TURN فقط", "Route call audio strictly via TURN"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline) }
                                Switch(checked = turnRelayOnly, onCheckedChange = { turnRelayOnly = it; HardwareKeystore.setTurnRelayOnly(context, it) })
                            }
                            if (turnRelayOnly) {
                                val existingTurn = remember { HardwareKeystore.getTurnServerConfig(context) }
                                var turnUrlDraft by remember { mutableStateOf(existingTurn?.first ?: "") }
                                var turnUserDraft by remember { mutableStateOf(existingTurn?.second ?: "sada") }
                                var turnPassDraft by remember { mutableStateOf(existingTurn?.third ?: "") }
                                OutlinedTextField(value = turnUrlDraft, onValueChange = { turnUrlDraft = it.take(120) }, label = { Text("TURN URL (turns:turn.domain.com:5349)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OutlinedTextField(value = turnUserDraft, onValueChange = { turnUserDraft = it.take(40) }, label = { Text("User") }, singleLine = true, modifier = Modifier.weight(1f))
                                    OutlinedTextField(value = turnPassDraft, onValueChange = { turnPassDraft = it.take(80) }, label = { Text("Pass") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.weight(1f))
                                }
                                OutlinedButton(onClick = { HardwareKeystore.setTurnServerConfig(context, turnUrlDraft, turnUserDraft, turnPassDraft); Toast.makeText(context, SadaStrings.tr("تم حفظ إعدادات TURN", "TURN config saved"), Toast.LENGTH_SHORT).show() }, modifier = Modifier.fillMaxWidth()) { Text(SadaStrings.tr("حفظ خادم TURN", "Save TURN Server")) }
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onOpenBackup, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text(SadaStrings.current().backup) }
                                OutlinedButton(onClick = onOpenMeshDiag, modifier = Modifier.weight(1f), shape = RoundedCornerShape(12.dp)) { Text(SadaStrings.current().meshDiag) }
                            }
                            if (blockedPeers.isNotEmpty()) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                Text("${SadaStrings.current().blockedTitle} (${blockedPeers.size})", fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
                                blockedPeers.forEach { bId ->
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                        Text(nicknames[bId] ?: bId.take(16), style = MaterialTheme.typography.bodySmall)
                                        TextButton(onClick = { ChatRepository.setBlocked(context, bId, false) }) { Text(SadaStrings.tr("فك الحظر", "Unblock")) }
                                    }
                                }
                            }
                        }
                    }

                    Text(SadaStrings.tr("المظهر واللغة", "Appearance & Language"), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
                    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("auto" to "Auto", "ar" to "العربية", "en" to "English").forEach { (code, lbl) ->
                                    val sel = curLang == code
                                    Surface(onClick = { SadaStrings.setLanguage(context, code) }, shape = RoundedCornerShape(10.dp), color = if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.weight(1f)) {
                                        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 8.dp)) {
                                            Text(lbl, style = MaterialTheme.typography.labelMedium, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, color = if (sel) Color.White else MaterialTheme.colorScheme.onSurface)
                                        }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(SadaStrings.current().darkMode, fontWeight = FontWeight.Medium)
                                Switch(checked = isDarkMode, onCheckedChange = onToggleDarkMode)
                            }
                            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(SadaStrings.current().muteNotif, fontWeight = FontWeight.Medium)
                                Switch(checked = isMuted, onCheckedChange = { onMutedChange(it); HardwareKeystore.setMuted(context, it) })
                            }
                        }
                    }

                    Surface(onClick = { showAdvancedSec = !showAdvancedSec }, shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, tonalElevation = 2.dp) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column {
                                    Text(SadaStrings.tr("الشبكة والأدوات المتقدمة", "Network & Advanced"), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                                    Text(SadaStrings.tr("Nostr • Tor المدمج • Mesh • تشخيص تقني", "Nostr • Built-in Tor • Mesh • Diagnostics"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                }
                                Text(if (showAdvancedSec) "▲" else "▼", color = MaterialTheme.colorScheme.outline)
                            }
                            if (showAdvancedSec) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.15f))
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(SadaStrings.current().onlineHybrid, fontWeight = FontWeight.Medium)
                                        Text(if (onlineConnected) SadaStrings.current().onlineConnDesc else if (onlineEnabled) SadaStrings.current().waitingNetDesc else SadaStrings.current().airGapDesc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                    Switch(checked = onlineEnabled, onCheckedChange = { ChatRepository.setOnlineRelayEnabled(context, it) })
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(SadaStrings.tr("Tor المدمج (بدون Orbot)", "Built-in Tor (No Orbot)"), fontWeight = FontWeight.Medium)
                                        Text(if (torProxyEnabled) SadaStrings.tr("حالة Tor: $torStatus", "Tor: $torStatus") else SadaStrings.tr("إخفاء الـ IP وتجاوز الحجب", "Hide IP & bypass censorship"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                    Switch(checked = torProxyEnabled, onCheckedChange = { on ->
                                        onTorProxyChange(on)
                                        HardwareKeystore.setTorProxyEnabled(context, on)
                                        if (on) {
                                            WispLanMesh.stop()
                                            BleManager.disconnect()
                                            WifiDirectManager.stop(context)
                                            SadaCallManager.endCall(context, sendMode)
                                            Toast.makeText(context, SadaStrings.tr("جاري تشغيل نواة Tor المدمجة (10-20 ثانية)...", "Starting built-in Tor (10-20s)..."), Toast.LENGTH_LONG).show()
                                            OnlineBlindRelay.setTorRequired(true)
                                            EmbeddedTorManager.start(context) { p -> OnlineBlindRelay.setTorEnabled(true, p) }
                                        } else {
                                            EmbeddedTorManager.stop(context)
                                            OnlineBlindRelay.setTorEnabled(false)
                                            WispLanMesh.start(context)
                                            if (permissionsGranted) {
                                                BleManager.startDiscoveryAndServer(context, myId)
                                                WifiDirectManager.start(context)
                                            }
                                        }
                                    })
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                    Text(SadaStrings.current().tacticalMode, fontWeight = FontWeight.Medium)
                                    Switch(checked = isTacticalMode, onCheckedChange = onTacticalModeChange)
                                }
                                Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(12.dp), modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(SadaStrings.tr("الساعة: Stratum $stratum • حزم DTN: $dtnQueuedCount", "Clock: Stratum $stratum • DTN Queue: $dtnQueuedCount"), style = MaterialTheme.typography.labelSmall)
                                        Text(wfdStatus, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                    }
                                }
                                if (wfdPeers.isNotEmpty()) {
                                    wfdPeers.forEach { wp ->
                                        OutlinedButton(onClick = { WifiDirectManager.connect(wp); onDismiss() }, modifier = Modifier.fillMaxWidth()) {
                                            Text(SadaStrings.tr("اتصال Wi-Fi Direct بـ ${wp.deviceName}", "Connect Wi-Fi Direct: ${wp.deviceName}"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                }
            }
        }
    }
}
