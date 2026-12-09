package com.desertcomm.ui.screens

import android.content.Context

import android.content.ClipboardManager
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SettingsVoice
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.Icons
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.desertcomm.BleManager
import com.desertcomm.BleState
import com.desertcomm.core.ChatMessage
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.EncryptedBackupManager
import com.desertcomm.core.ImageHelper
import com.desertcomm.core.LocationHelper
import com.desertcomm.core.MediaActionsHelper
import com.desertcomm.core.QrHelper
import com.desertcomm.core.SendTransportMode
import com.desertcomm.modem.SatelliteNtnManager
import com.desertcomm.modem.SubNoiseAudioModem
import com.desertcomm.modem.VoiceNoteManager
import com.desertcomm.p2p.OnlineBlindRelay
import com.desertcomm.p2p.SadaCallManager
import com.desertcomm.p2p.WifiDirectManager
import com.desertcomm.PeerDevice
import com.desertcomm.security.HardwareKeystore
import com.desertcomm.security.SafetyNumberHelper
import com.desertcomm.service.DesertCommFgService
import com.desertcomm.ui.AcousticWaveformPlayer
import com.desertcomm.ui.avatarBrushFor
import com.desertcomm.ui.EncryptedBackupDialog
import com.desertcomm.ui.FarloStatusTicks
import com.desertcomm.ui.MeshDiagnosticsDialog
import com.desertcomm.ui.RelayConstellationDialog
import com.desertcomm.ui.SadaCallOverlay
import com.desertcomm.ui.SadaPulsePill
import com.desertcomm.ui.SadaStrings
import com.desertcomm.ui.SafetyNumberDialog
import com.desertcomm.ui.screens.BatteryOptimizationDialog
import com.desertcomm.ui.screens.ChatInfoScreen
import com.desertcomm.ui.screens.ConfirmChatActionDialog
import com.desertcomm.ui.screens.DisablePinDialog
import com.desertcomm.ui.screens.HomeScreen
import com.desertcomm.ui.screens.MyQrDialog
import com.desertcomm.ui.screens.QrSourceDialog
import com.desertcomm.ui.screens.SetPinDialog
import com.desertcomm.ui.screens.SettingsScreen
import com.desertcomm.ui.WalkieTalkieDialog
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlin.math.abs
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
internal fun ChatScreen(
    context: Context,
    currentChat: String,
    myId: String,
    isDarkMode: Boolean,
    conversations: Map<String, List<ChatMessage>>,
    savedPeers: List<String>,
    nicknames: Map<String, String>,
    peerProfileNames: Map<String, String>,
    blockedPeers: Set<String>,
    groups: Map<String, String>,
    onlineConnected: Boolean,
    connectedRelays: Int,
    isOnlineUnlimited: Boolean,
    peers: List<PeerDevice>,
    isSecure: Boolean,
    displayStatus: String,
    activeChatIdState: MutableState<String?>,
    showChatInfoDialogState: MutableState<Boolean>,
    confirmChatActionState: MutableState<String?>,
    showSafetyDialogState: MutableState<Boolean>,
    showPttDialogState: MutableState<Boolean>,
    sendModeState: MutableState<SendTransportMode>,
    isRecordingState: MutableState<Boolean>,
    recordSecondsState: MutableState<Int>,
    renameTargetIdState: MutableState<String?>,
    renameInputState: MutableState<String>,
    editMsgInputState: MutableState<String>,
    editingMsgTargetState: MutableState<ChatMessage?>,
    forwardMsgContentState: MutableState<String?>,
    fullScreenImageB64State: MutableState<String?>,
    showAttachMenuState: MutableState<Boolean>,
    showEmojiPickerState: MutableState<Boolean>,
    onLaunchImagePicker: () -> Unit,
    onLaunchMediaPicker: () -> Unit
) {
    var activeChatId by activeChatIdState
    var showChatInfoDialog by showChatInfoDialogState
    var confirmChatAction by confirmChatActionState
    var showSafetyDialog by showSafetyDialogState
    var showPttDialog by showPttDialogState
    var sendMode by sendModeState
    var isRecording by isRecordingState
    var recordSeconds by recordSecondsState
    var renameTargetId by renameTargetIdState
    var renameInput by renameInputState
    var editMsgInput by editMsgInputState
    var editingMsgTarget by editingMsgTargetState
    var forwardMsgContent by forwardMsgContentState
    var fullScreenImageB64 by fullScreenImageB64State
    var showAttachMenu by showAttachMenuState
    var showEmojiPicker by showEmojiPickerState
    val reactions by ChatRepository.reactions.collectAsState()
    val voicePlayback by VoiceNoteManager.playback.collectAsState()
    val transferProgress by ChatRepository.transferProgress.collectAsState()
    var replyingToMsg by remember(currentChat) { mutableStateOf<ChatMessage?>(null) }
    var disappearSeconds by remember(currentChat) { mutableStateOf(0) }
    var messageText by remember(currentChat) { mutableStateOf("") }
    var recordCancelled by remember { mutableStateOf(false) }
    var showChatMenu by remember { mutableStateOf(false) }
    var showModeBar by remember { mutableStateOf(false) }
        // ===================== شاشة المحادثة الفردية الأسطورية =====================
        val alias = nicknames[currentChat]
        val displayName = if (currentChat.startsWith("GRP-")) (groups[currentChat] ?: alias ?: currentChat) else (alias ?: peerProfileNames[currentChat.uppercase()] ?: currentChat)
        val chatMessages = (conversations[currentChat] ?: emptyList()).filterNot { it.text.startsWith("WEBRTC_") || it.text.startsWith("PTT_LIVE|") || it.text.startsWith("CALL_") || it.text.startsWith("READ|") || it.text.startsWith("PRESENCE|") || it.text.startsWith("PROFILE_AVATAR|") || it.text.startsWith("PROFILE_BIO|") }
        val nearbyPeer = peers.firstOrNull { it.id == currentChat } ?: peers.firstOrNull()
        val listState = rememberLazyListState()
        val imeBottomPx = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
        LaunchedEffect(imeBottomPx) { if (imeBottomPx > 0 && chatMessages.isNotEmpty()) listState.animateScrollToItem(chatMessages.lastIndex) }

        LaunchedEffect(currentChat, chatMessages.size) {
            ChatRepository.markChatRead(context, currentChat)
            if (chatMessages.isNotEmpty()) listState.scrollToItem(chatMessages.lastIndex)
        }

        LaunchedEffect(Unit) { ChatRepository.ensureProfilesLoaded(context) }
        val peerLastSeenMap by ChatRepository.peerLastSeenMs.collectAsState()
        val peerAvatarsMap by ChatRepository.peerAvatars.collectAsState()
        val peerBiosMap by ChatRepository.peerBios.collectAsState()
        val peerAvatarB64 = peerAvatarsMap[currentChat.uppercase()]
        val peerBioText = peerBiosMap[currentChat.uppercase()] ?: ""
        val peerLastSeenText = ChatRepository.formatLastSeen(peerLastSeenMap[currentChat.uppercase()])
        val peerIsOnlineNow = peerLastSeenMap[currentChat.uppercase()]?.let { System.currentTimeMillis() - it < 90_000L } == true
        var showShareContactPicker by remember(currentChat) { mutableStateOf(false) }
        var isRecordLocked by remember(currentChat) { mutableStateOf(false) }
        var recordDragX by remember(currentChat) { mutableStateOf(0f) }
        var recordDragY by remember(currentChat) { mutableStateOf(0f) }
        var recordStartMs by remember(currentChat) { mutableStateOf(0L) }
        val haptic = androidx.compose.ui.platform.LocalHapticFeedback.current
        val keyboardController = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
        val inputFocusRequester = remember { androidx.compose.ui.focus.FocusRequester() }
        val chatScope = androidx.compose.runtime.rememberCoroutineScope()
        val cameraLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.TakePicturePreview()
        ) { bmp ->
            if (bmp != null) {
                chatScope.launch(Dispatchers.IO) {
                    runCatching {
                        val baos = java.io.ByteArrayOutputStream()
                        bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, baos)
                        val rawBytes = baos.toByteArray()
                        if (isOnlineUnlimited && rawBytes.size > 14_000) {
                            ChatRepository.sendOnlineEncryptedMedia(context, currentChat, "HDIMG", rawBytes, "cam_${System.currentTimeMillis()}.jpg", sendMode)
                        } else {
                            val b64 = Base64.encodeToString(rawBytes, Base64.NO_WRAP)
                            ChatRepository.sendImageBase64(context, currentChat, b64, sendMode)
                        }
                    }
                }
            }
        }

        var selectedUids by remember(currentChat) { mutableStateOf(emptySet<String>()) }
        val selectedList = chatMessages.filter { it.uid in selectedUids }
        val singleSel = if (selectedList.size == 1) selectedList.first() else null

        androidx.activity.compose.BackHandler(enabled = selectedUids.isNotEmpty() || showEmojiPicker || showAttachMenu) {
            if (selectedUids.isNotEmpty()) {
                selectedUids = emptySet()
            } else {
                showEmojiPicker = false
                showAttachMenu = false
            }
        }

        LaunchedEffect(currentChat) {
            ChatRepository.sendPresenceHeartbeat(context, currentChat)
        }

        if (showShareContactPicker) {
            val shareablePeers = savedPeers.filter { it.startsWith("DC-") }
            AlertDialog(
                onDismissRequest = { showShareContactPicker = false },
                title = { Text(SadaStrings.tr("مشاركة جهة اتصال", "Share Contact"), fontWeight = FontWeight.Bold) },
                text = {
                    if (shareablePeers.isEmpty()) {
                        Text(SadaStrings.tr("لا توجد جهات اتصال محفوظة بعد", "No saved contacts yet"), color = MaterialTheme.colorScheme.outline)
                    } else {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            shareablePeers.take(15).forEach { pid ->
                                val pName = nicknames[pid] ?: peerProfileNames[pid.uppercase()] ?: pid.take(14)
                                Surface(
                                    onClick = {
                                        val code = ChatRepository.getShareableCodeForPeer(context, pid)
                                        if (code != null) {
                                            ChatRepository.sendMessage(context, currentChat, code, sendMode)
                                            android.widget.Toast.makeText(context, SadaStrings.tr("تم إرسال بطاقة $pName", "Shared contact $pName"), android.widget.Toast.LENGTH_SHORT).show()
                                        } else {
                                            android.widget.Toast.makeText(context, SadaStrings.tr("مفاتيح $pName غير مكتملة بعد", "Missing keys for $pName"), android.widget.Toast.LENGTH_SHORT).show()
                                        }
                                        showShareContactPicker = false
                                    },
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Box(modifier = Modifier.size(34.dp).clip(CircleShape).background(avatarBrushFor(pid)), contentAlignment = Alignment.Center) {
                                            Text(pName.take(2), color = Color.White, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                                        }
                                        Spacer(Modifier.width(10.dp))
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(pName, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(pid.take(18) + "...", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showShareContactPicker = false }) { Text(SadaStrings.current().close) } }
            )
        }

        val myBubbleBrush = if (isDarkMode) {
            Brush.linearGradient(listOf(Color(0xFF0F5E52), Color(0xFF0B433E)))
        } else {
            Brush.linearGradient(listOf(Color(0xFFD1FAE5), Color(0xFFA7F3D0)))
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
                Column {
                    if (selectedUids.isNotEmpty()) {
                        val isSingle = singleSel != null
                        val isTextSingle = singleSel != null && !singleSel.text.startsWith("VOICE:") && !singleSel.text.startsWith("IMG:") && !singleSel.text.startsWith("HDIMG|") && !singleSel.text.startsWith("HDVOICE|") && !singleSel.text.startsWith("FILE|") && !singleSel.text.startsWith("VIDEO|")
                        val copyableTexts = selectedList.filter { !it.text.startsWith("VOICE:") && !it.text.startsWith("IMG:") && !it.text.startsWith("HDIMG|") && !it.text.startsWith("HDVOICE|") && !it.text.startsWith("FILE|") && !it.text.startsWith("VIDEO|") }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                IconButton(onClick = { selectedUids = emptySet() }) {
                                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "إلغاء التحديد")
                                }
                                Text("${selectedUids.size}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                                if (isSingle) {
                                    IconButton(onClick = { replyingToMsg = singleSel; selectedUids = emptySet() }) {
                                        Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = "رد")
                                    }
                                }
                                if (copyableTexts.isNotEmpty()) {
                                    IconButton(onClick = {
                                        val joined = copyableTexts.joinToString("\n") { it.text }
                                        val cm = context.getSystemService(ClipboardManager::class.java)
                                        val clip = ClipData.newPlainText("Messages", joined)
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                            clip.description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
                                        }
                                        cm?.setPrimaryClip(clip)
                                        android.widget.Toast.makeText(context, SadaStrings.tr("تم النسخ (${copyableTexts.size})", "Copied (${copyableTexts.size})"), android.widget.Toast.LENGTH_SHORT).show()
                                        selectedUids = emptySet()
                                    }) {
                                        Icon(Icons.Filled.ContentCopy, contentDescription = "نسخ")
                                    }
                                }
                                if (isSingle && singleSel!!.isMe && isTextSingle && !currentChat.startsWith("GRP-")) {
                                    IconButton(onClick = {
                                        editMsgInput = singleSel.text
                                        editingMsgTarget = singleSel
                                        selectedUids = emptySet()
                                    }) {
                                        Icon(Icons.Filled.Edit, contentDescription = "تعديل")
                                    }
                                }
                                if (isSingle) {
                                    IconButton(onClick = { forwardMsgContent = singleSel!!.text; selectedUids = emptySet() }) {
                                        Icon(Icons.AutoMirrored.Filled.Forward, contentDescription = "توجيه")
                                    }
                                }
                                IconButton(onClick = {
                                    val targets = selectedList.toList()
                                    selectedUids = emptySet()
                                    targets.forEach { tMsg ->
                                        ChatRepository.deleteMessage(context, currentChat, tMsg.uid, sendMode, notifyPeer = tMsg.isMe)
                                    }
                                }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "حذف", tint = Color(0xFFF87171))
                                }
                            }
                        }
                    } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconButton(onClick = { activeChatId = null }) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "رجوع")
                        }
                        Row(modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable { showChatInfoDialog = true }.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(modifier = Modifier.size(42.dp)) {
                            val peerBmp = remember(peerAvatarB64) { if (!peerAvatarB64.isNullOrEmpty()) ImageHelper.decodeBase64ToBitmap(peerAvatarB64) else null }
                            Box(
                                modifier = Modifier.size(42.dp).clip(CircleShape).background(avatarBrushFor(currentChat)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (peerBmp != null) {
                                    Image(bitmap = peerBmp.asImageBitmap(), contentDescription = displayName, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                } else {
                                    Text(displayName.take(2), color = Color.White, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (isSecure || peerIsOnlineNow) {
                                Box(
                                    modifier = Modifier
                                        .size(12.dp)
                                        .align(Alignment.BottomEnd)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .padding(2.dp)
                                        .clip(CircleShape)
                                        .background(Color(0xFF34D399))
                                )
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(displayName, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                when {
                                    isSecure -> SadaStrings.tr("متصل قريب (Off-Grid E2EE)", "Nearby Off-Grid (E2EE)")
                                    peerLastSeenText != null -> peerLastSeenText
                                    nearbyPeer != null -> SadaStrings.tr("قريب عبر البلوتوث", "Nearby via Bluetooth")
                                    onlineConnected -> SadaStrings.tr("متصل مشفّر عالمياً ($connectedRelays)", "Encrypted Online ($connectedRelays)")
                                    else -> displayStatus
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (isSecure || peerIsOnlineNow) Color(0xFF34D399) else MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        }
                        if (nearbyPeer != null && !isSecure) {
                            TextButton(onClick = { BleManager.connectToDevice(context, nearbyPeer.device) }) { Text(SadaStrings.tr("اتصال", "Connect")) }
                        }
                        if (!currentChat.startsWith("GRP-")) {
                            IconButton(onClick = {
                                if (!isOnlineUnlimited) {
                                    android.widget.Toast.makeText(context, SadaStrings.tr("المكالمة الصوتية تتطلب إنترنت — استخدم اللاسلكي أوفلاين", "Voice calls require internet — use PTT off-grid"), android.widget.Toast.LENGTH_LONG).show()
                                } else {
                                    SadaCallManager.startOutgoingCall(context, currentChat, nicknames[currentChat] ?: currentChat, sendMode)
                                }
                            }) {
                                Icon(Icons.Filled.Call, contentDescription = SadaStrings.current().voiceCall, tint = MaterialTheme.colorScheme.primary)
                            }
                        }
                        Box {
                            IconButton(onClick = { showChatMenu = true }) {
                                Icon(Icons.Filled.MoreVert, contentDescription = "المزيد")
                            }
                            DropdownMenu(expanded = showChatMenu, onDismissRequest = { showChatMenu = false }) {
                                if (currentChat.startsWith("GRP-")) {
                                        DropdownMenuItem(
                                            text = { Text(SadaStrings.tr("تدوير مفتاح المجموعة (Epoch)", "Rotate Group Key (Epoch)")) },
                                            onClick = {
                                                showChatMenu = false
                                                val ep = ChatRepository.rotateGroupKey(context, currentChat)
                                                BleManager.setStatus(SadaStrings.tr("تم تدوير مفتاح المجموعة إلى الحقبة #$ep", "Group key rotated to Epoch #$ep"))
                                            }
                                        )
                                        DropdownMenuItem(
                                            text = { Text(SadaStrings.tr("مغادرة المجموعة", "Leave Group"), color = MaterialTheme.colorScheme.error) },
                                            onClick = { showChatMenu = false; confirmChatAction = "leave_group" }
                                        )
                                } else {
                                    DropdownMenuItem(
                                        text = { Text(SadaStrings.tr("مشاركة جهة الاتصال", "Share Contact")) },
                                        onClick = {
                                            showChatMenu = false
                                            val code = ChatRepository.getShareableCodeForPeer(context, currentChat)
                                            if (code != null) {
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, code)
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, SadaStrings.tr("مشاركة جهة اتصال $displayName", "Share $displayName")))
                                            } else {
                                                android.widget.Toast.makeText(context, SadaStrings.tr("مفاتيح جهة الاتصال غير مكتملة بعد", "Contact keys not available yet"), android.widget.Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(SadaStrings.tr("رقم الأمان (التحقق)", "Safety Number")) },
                                        onClick = { showChatMenu = false; showSafetyDialog = true }
                                    )
                                }
                                DropdownMenuItem(
                                    text = { Text(SadaStrings.tr("تعديل الاسم المستعار", "Edit Nickname")) },
                                    onClick = {
                                        showChatMenu = false
                                        renameTargetId = currentChat
                                        renameInput = alias ?: ""
                                    }
                                )
                                val isBlockedNow = blockedPeers.contains(currentChat.uppercase())
                                DropdownMenuItem(
                                    text = { Text(if (isBlockedNow) SadaStrings.tr("فك الحظر", "Unblock Contact") else SadaStrings.tr("حظر جهة الاتصال", "Block Contact")) },
                                    onClick = {
                                        showChatMenu = false
                                        ChatRepository.setBlocked(context, currentChat, !isBlockedNow)
                                    }
                                )
                                DropdownMenuItem(
                                    text = { Text(SadaStrings.tr("حذف المحادثة", "Delete Conversation"), color = MaterialTheme.colorScheme.error) },
                                    onClick = {
                                        showChatMenu = false
                                        ChatRepository.deleteConversation(context, currentChat)
                                        activeChatId = null
                                    }
                                )
                            }
                        }
                    }
                    }
                    if (showModeBar) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            SendTransportMode.entries.filter { it != SendTransportMode.SATELLITE_NTN && it != SendTransportMode.TACTICAL_RADIO && it != SendTransportMode.SUB_NOISE_8FSK }.forEach { mode ->
                                FilterChip(
                                    selected = sendMode == mode,
                                    onClick = {
                                        sendMode = mode
                                        if (mode == SendTransportMode.SATELLITE_NTN) {
                                            BleManager.setStatus(SatelliteNtnManager.getCapabilityStatus(context))
                                        }
                                    },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }

            val isIncomingRequestChat = !currentChat.startsWith("GRP-") && savedPeers.none { it.equals(currentChat, ignoreCase = true) }
            if (isIncomingRequestChat) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 4.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            SadaStrings.tr("طلب مراسلة جديد — هذا الشخص ليس في جهات اتصالك بعد", "Message Request — this person is not in your contacts yet"),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = Color(0xFFF59E0B)
                        )
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = {
                                    ChatRepository.savePeer(context, currentChat)
                                    android.widget.Toast.makeText(context, SadaStrings.tr("تم قبول طلب المراسلة", "Message request accepted"), android.widget.Toast.LENGTH_SHORT).show()
                                },
                                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = Color.White),
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(vertical = 6.dp)
                            ) { Text(SadaStrings.tr("قبول", "Accept"), color = Color.White, fontWeight = FontWeight.Bold) }
                            OutlinedButton(
                                onClick = {
                                    ChatRepository.setBlocked(context, currentChat, true)
                                    ChatRepository.deleteConversation(context, currentChat)
                                    activeChatId = null
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(vertical = 6.dp)
                            ) { Text(SadaStrings.tr("حظر", "Block"), color = MaterialTheme.colorScheme.error) }
                            OutlinedButton(
                                onClick = {
                                    ChatRepository.deleteConversation(context, currentChat)
                                    activeChatId = null
                                },
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(vertical = 6.dp)
                            ) { Text(SadaStrings.tr("حذف", "Delete")) }
                        }
                    }
                }
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                itemsIndexed(chatMessages, key = { idx, msg -> "${msg.uid}_$idx" }) { _, msg ->
                    val bubbleShape = RoundedCornerShape(
                        topStart = 18.dp,
                        topEnd = 18.dp,
                        bottomStart = if (msg.isMe) 18.dp else 4.dp,
                        bottomEnd = if (msg.isMe) 4.dp else 18.dp
                    )
                    val isSelectedRow = msg.uid in selectedUids
                    Column(modifier = Modifier.fillMaxWidth()) {
                    if (singleSel?.uid == msg.uid) {
                        androidx.compose.ui.window.Popup(alignment = if (msg.isMe) Alignment.TopEnd else Alignment.TopStart, offset = androidx.compose.ui.unit.IntOffset(0, -148), properties = androidx.compose.ui.window.PopupProperties(focusable = false, dismissOnClickOutside = false, dismissOnBackPress = false)) {
                            Surface(
                                shape = RoundedCornerShape(26.dp),
                                color = MaterialTheme.colorScheme.surface,
                                shadowElevation = 8.dp
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    listOf("👍", "❤️", "😂", "😮", "😢", "🙏", "🔥").forEach { em ->
                                        Box(
                                            contentAlignment = Alignment.Center,
                                            modifier = Modifier
                                                .size(38.dp)
                                                .clip(CircleShape)
                                                .clickable {
                                                    ChatRepository.sendReaction(context, currentChat, msg.uid, em, sendMode)
                                                    selectedUids = emptySet()
                                                }
                                        ) { Text(em, style = MaterialTheme.typography.titleLarge) }
                                    }
                                }
                            }
                        }
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isSelectedRow) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable(enabled = selectedUids.isNotEmpty()) {
                                selectedUids = if (isSelectedRow) selectedUids - msg.uid else selectedUids + msg.uid
                            }
                            .padding(vertical = if (isSelectedRow) 2.dp else 0.dp),
                        horizontalArrangement = if (msg.isMe) Arrangement.End else Arrangement.Start
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 285.dp)
                                .clip(bubbleShape)
                                .then(
                                    if (msg.isMe) Modifier.background(myBubbleBrush)
                                    else Modifier.background(MaterialTheme.colorScheme.surfaceVariant)
                                )
                                .combinedClickable(
                                    onClick = {
                                        if (selectedUids.isNotEmpty()) {
                                            selectedUids = if (msg.uid in selectedUids) selectedUids - msg.uid else selectedUids + msg.uid
                                            return@combinedClickable
                                        }
                                        when {
                                            msg.text.startsWith("IMG:") -> fullScreenImageB64 = msg.text.removePrefix("IMG:")
                                            msg.text.startsWith("LOC:") -> {
                                                val coords = msg.text.removePrefix("LOC:").trim()
                                                if (Regex("""^-?\d{1,2}(\.\d{1,8})?,-?\d{1,3}(\.\d{1,8})?$""").matches(coords)) {
                                                    val mapIntent = Intent(Intent.ACTION_VIEW, Uri.parse("geo:$coords?q=$coords(Farlo)"))
                                                    runCatching { context.startActivity(mapIntent) }
                                                        .onFailure {
                                                            val cm = context.getSystemService(ClipboardManager::class.java)
                                                            val clip = ClipData.newPlainText("GPS", coords); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) { clip.description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) } }; cm?.setPrimaryClip(clip)
                                                            BleManager.setStatus(SadaStrings.tr("تم نسخ الإحداثيات: $coords", "Coordinates copied: $coords"))
                                                        }
                                                }
                                            }
                                    msg.text.startsWith("PTT:") -> {
                                                VoiceNoteManager.togglePlayBase64(context, msg.uid, msg.text.removePrefix("PTT:"))
                                                    .onFailure { BleManager.setStatus(SadaStrings.tr("تعذر تشغيل اللاسلكي", "Could not play PTT audio")) }
                                            }
                                    msg.text.startsWith("VOICE:") -> {
                                                VoiceNoteManager.togglePlayBase64(context, msg.uid, msg.text.removePrefix("VOICE:"))
                                                    .onFailure { BleManager.setStatus(SadaStrings.tr("تعذر تشغيل الصوت", "Could not play audio")) }
                                            }
                                        }
                                    },
                                    onLongClick = {
                                        selectedUids = selectedUids + msg.uid
                                    }
                                )
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            Column {
                                when {
                                    msg.text.startsWith("IMG:") -> {
                                        val b64Img = msg.text.removePrefix("IMG:")
                                        val bmp = remember(b64Img) { ImageHelper.decodeBase64ToBitmap(b64Img) }
                                        if (bmp != null) {
                                            Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = "صورة",
                                                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp),
                                                    contentScale = ContentScale.Crop
                                                )
                                                Row(
                                                    modifier = Modifier
                                                        .align(Alignment.BottomEnd)
                                                        .padding(6.dp)
                                                        .clip(RoundedCornerShape(10.dp))
                                                        .background(Color.Black.copy(alpha = 0.58f))
                                                        .padding(horizontal = 7.dp, vertical = 2.dp),
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(msg.timeText, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.92f))
                                                    if (msg.isMe) FarloStatusTicks(msg.statusBadge, onImage = true)
                                                }
                                            }
                                        } else {
                                            Text(SadaStrings.tr("صورة مشفرة", "Encrypted Photo"))
                                        }
                                    }
                                    msg.text.startsWith("LOC:") -> {
                                        val coords = msg.text.removePrefix("LOC:")
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Box(
                                                modifier = Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondary),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Filled.LocationOn, contentDescription = "موقع", tint = Color.White)
                                            }
                                            Column {
                                                Text(SadaStrings.tr("موقع جغرافي مشفر", "Encrypted Location"), fontWeight = FontWeight.Bold)
                                                Text(coords, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                            }
                                        }
                                        Row(modifier = Modifier.align(Alignment.End).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(msg.timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                            if (msg.isMe) FarloStatusTicks(msg.statusBadge)
                                        }
                                    }
                                    msg.text.startsWith("PTT:") -> {
                                        val isActive = voicePlayback.playingUid == msg.uid
                                        val isPlaying = isActive && voicePlayback.isPlaying
                                        val dur = if (isActive) voicePlayback.durationMs.coerceAtLeast(1) else 1
                                        val pos = if (isActive) voicePlayback.positionMs.coerceIn(0, dur) else 0
                                        AcousticWaveformPlayer(
                                            uid = msg.uid,
                                            isPlaying = isPlaying,
                                            isActive = isActive,
                                            positionMs = pos,
                                            durationMs = dur,
                                            speed = voicePlayback.speed,
                                            labelWhenIdle = SadaStrings.tr("📻 بث لاسلكي فوري", "📻 Live PTT"),
                                            isMe = msg.isMe,
                                            onTogglePlay = {
                                                if (!msg.isMe) ChatRepository.markMediaOpened(context, currentChat, msg.uid)
                                                VoiceNoteManager.togglePlayBase64(context, msg.uid, msg.text.removePrefix("PTT:"))
                                                    .onFailure { BleManager.setStatus(SadaStrings.tr("تعذر تشغيل اللاسلكي", "Could not play PTT audio")) }
                                            },
                                            onSeekMs = { ms -> VoiceNoteManager.seekTo(ms) },
                                            onCycleSpeed = { VoiceNoteManager.cycleSpeed() }
                                        )
                                        Row(modifier = Modifier.align(Alignment.End).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(msg.timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                            if (msg.isMe) FarloStatusTicks(msg.statusBadge)
                                        }
                                    }
                                    msg.text.startsWith("VOICE:") -> {
                                        val isActive = voicePlayback.playingUid == msg.uid
                                        val isPlaying = isActive && voicePlayback.isPlaying
                                        val dur = if (isActive) voicePlayback.durationMs.coerceAtLeast(1) else 1
                                        val pos = if (isActive) voicePlayback.positionMs.coerceIn(0, dur) else 0
                                        AcousticWaveformPlayer(
                                            uid = msg.uid,
                                            isPlaying = isPlaying,
                                            isActive = isActive,
                                            positionMs = pos,
                                            durationMs = dur,
                                            speed = voicePlayback.speed,
                                            labelWhenIdle = SadaStrings.tr("بصمة صوتية مشفرة", "Encrypted Voice Note"),
                                            isMe = msg.isMe,
                                            onTogglePlay = {
                                                if (!msg.isMe) ChatRepository.markMediaOpened(context, currentChat, msg.uid)
                                                VoiceNoteManager.togglePlayBase64(context, msg.uid, msg.text.removePrefix("VOICE:"))
                                                    .onFailure { BleManager.setStatus(SadaStrings.tr("تعذر تشغيل الصوت", "Could not play audio")) }
                                            },
                                            onSeekMs = { ms -> VoiceNoteManager.seekTo(ms) },
                                            onCycleSpeed = { VoiceNoteManager.cycleSpeed() }
                                        )
                                        Row(modifier = Modifier.align(Alignment.End).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                            Text(msg.timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                            if (msg.isMe) FarloStatusTicks(msg.statusBadge)
                                        }
                                    }
                                    msg.text.startsWith("HDIMG|") || msg.text.startsWith("VIDEO|") || msg.text.startsWith("FILE|") || msg.text.startsWith("HDVOICE|") -> {
                                        val parts = msg.text.split("|")
                                        val kind = parts.getOrNull(0) ?: "FILE"
                                        val fName = parts.getOrNull(1) ?: SadaStrings.tr("ملف مشفر", "Encrypted File")
                                        val fSize = parts.getOrNull(2)?.toLongOrNull() ?: 0L
                                        val dlUrl = parts.getOrNull(3) ?: ""
                                        val keyB64 = parts.getOrNull(4) ?: ""
                                        val safeName = "${msg.uid}_${fName.replace(Regex("[^a-zA-Z0-9._-]"), "_")}"
                                        val isVaultOnlyKind = (kind == "HDIMG" || kind == "HDVOICE")
                                        val expectedFile = remember(msg.uid, safeName) {
                                            if (isVaultOnlyKind) {
                                                com.desertcomm.core.EncryptedMediaTransfer.encryptedVaultFile(context, keyB64)
                                            } else {
                                                com.desertcomm.core.EncryptedMediaTransfer.stableCacheFile(context, keyB64, fName).let { f -> if (f.exists() && f.length() > 0) f else java.io.File(java.io.File(context.filesDir, "sada_media"), safeName) }
                                            }
                                        }
                                        var localFile by remember(msg.uid) { mutableStateOf(expectedFile.takeIf { it.exists() && it.length() > 0L }) }
                                        val dlProgCheck = transferProgress[msg.uid]
                                        LaunchedEffect(msg.uid, isOnlineUnlimited, localFile) {
                                            val isTrustedChat = currentChat.startsWith("GRP-") || savedPeers.any { it.equals(currentChat, ignoreCase = true) }
                                            if (isTrustedChat && HardwareKeystore.isTorProxyEnabled(context) && localFile == null && dlProgCheck == null && isOnlineUnlimited && isVaultOnlyKind && dlUrl.startsWith("http")) {
                                                ChatRepository.downloadMediaForMessage(context, msg.uid, fName, dlUrl, keyB64, maxBytes = 8L * 1024L * 1024L, writePlainToDisk = false) { readyFile ->
                                                    localFile = readyFile
                                                }
                                            }
                                        }
                                        val dlProg = transferProgress[msg.uid]
                                        val sizeLabel = if (fSize >= 1024 * 1024) String.format(java.util.Locale.US, "%.1f MB", fSize / (1024.0 * 1024.0)) else "${(fSize / 1024).coerceAtLeast(1)} KB"
                                        val iconLabel = when (kind) {
                                            "HDIMG" -> "🖼"
                                            "VIDEO" -> "🎬"
                                            "HDVOICE" -> "🎤"
                                            else -> "📄"
                                        }
                                        if (kind == "HDIMG" && localFile != null) {
                                            val imgBytes = remember(localFile) { com.desertcomm.core.EncryptedMediaTransfer.decryptVaultBytes(context, keyB64) }
                                            val bmp = remember(imgBytes) { imgBytes?.let { ImageHelper.decodeSafeBitmap(it) } }
                                            if (bmp != null) {
                                                Image(
                                                    bitmap = bmp.asImageBitmap(),
                                                    contentDescription = fName,
                                                    modifier = Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(10.dp)).combinedClickable(onClick = {
                                                        imgBytes?.let { fullScreenImageB64 = android.util.Base64.encodeToString(it, android.util.Base64.NO_WRAP) }
                                                    }),
                                                    contentScale = ContentScale.Crop
                                                )
                                                Spacer(Modifier.height(4.dp))
                                            }
                                            Text("$iconLabel $fName ($sizeLabel)", style = MaterialTheme.typography.labelSmall)
                                        } else if (kind == "HDVOICE" && localFile != null) {
                                            val isActive = voicePlayback.playingUid == msg.uid
                                            val isPlaying = isActive && voicePlayback.isPlaying
                                            val dur = if (isActive) voicePlayback.durationMs.coerceAtLeast(1) else 1
                                            val pos = if (isActive) voicePlayback.positionMs.coerceIn(0, dur) else 0
                                            AcousticWaveformPlayer(
                                                uid = msg.uid,
                                                isPlaying = isPlaying,
                                                isActive = isActive,
                                                positionMs = pos,
                                                durationMs = dur,
                                                speed = voicePlayback.speed,
                                                labelWhenIdle = SadaStrings.tr("صوت HD • $sizeLabel", "HD Voice • $sizeLabel"),
                                                isMe = msg.isMe,
                                                onTogglePlay = {
                                                    if (!msg.isMe) ChatRepository.markMediaOpened(context, currentChat, msg.uid)
                                                    val vBytes = com.desertcomm.core.EncryptedMediaTransfer.decryptVaultBytes(context, keyB64)
                                                    if (vBytes != null) {
                                                        VoiceNoteManager.togglePlayBytes(msg.uid, vBytes)
                                                            .onFailure { BleManager.setStatus(SadaStrings.tr("تعذر تشغيل الصوت", "Could not play audio")) }
                                                    } else {
                                                        BleManager.setStatus(SadaStrings.tr("تعذر فك تشفير الصوت", "Could not decrypt audio"))
                                                    }
                                                },
                                                onSeekMs = { ms -> VoiceNoteManager.seekTo(ms) },
                                                onCycleSpeed = { VoiceNoteManager.cycleSpeed() }
                                            )
                                        } else {
                                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                Text("$iconLabel $fName", fontWeight = FontWeight.Bold)
                                                Text(SadaStrings.tr("ملف مشفر • $sizeLabel", "Encrypted File • $sizeLabel"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                                if (dlProg != null) {
                                                    Box(modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(Color.Gray.copy(alpha = 0.25f))) {
                                                        Box(modifier = Modifier.fillMaxWidth(dlProg.coerceIn(0.05f, 1f)).height(6.dp).background(MaterialTheme.colorScheme.primary))
                                                    }
                                                    Text(SadaStrings.tr("جاري التنزيل وفك التشفير ${(dlProg * 100).toInt()}%", "Decrypting ${(dlProg * 100).toInt()}%"), style = MaterialTheme.typography.labelSmall)
                                                } else if (localFile == null) {
                                                    Button(
                                                        onClick = {
                                                            ChatRepository.downloadMediaForMessage(context, msg.uid, fName, dlUrl, keyB64) { readyFile ->
                                                                localFile = readyFile
                                                                BleManager.setStatus(SadaStrings.tr("تم فك تشفير الملف: $fName", "Decrypted file: $fName"))
                                                            }
                                                        },
                                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)
                                                    ) {
                                                        Text(SadaStrings.tr("⬇ تنزيل وفك التشفير", "⬇ Download & Decrypt"))
                                                    }
                                                } else {
                                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                                        Button(
                                                            onClick = { if (!msg.isMe) ChatRepository.markMediaOpened(context, currentChat, msg.uid); localFile?.let { MediaActionsHelper.openFileNatively(context, it) } },
                                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                                                        ) {
                                                            Icon(Icons.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                                            Spacer(Modifier.width(4.dp))
                                                            Text(SadaStrings.tr("فتح", "Open"), style = MaterialTheme.typography.labelMedium)
                                                        }
                                                        IconButton(
                                                            onClick = { localFile?.let { MediaActionsHelper.saveToDownloads(context, it, fName) } },
                                                            modifier = Modifier.size(34.dp)
                                                        ) {
                                                            Icon(Icons.Filled.Download, contentDescription = "حفظ", tint = if (msg.isMe) Color.White else MaterialTheme.colorScheme.primary)
                                                        }
                                                        IconButton(
                                                            onClick = { localFile?.let { MediaActionsHelper.shareFile(context, it) } },
                                                            modifier = Modifier.size(34.dp)
                                                        ) {
                                                            Icon(Icons.Filled.Share, contentDescription = "مشاركة", tint = if (msg.isMe) Color.White else MaterialTheme.colorScheme.primary)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                        Text(
                                            "${msg.timeText} ${msg.statusBadge}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.align(Alignment.End).padding(top = 2.dp)
                                        )
                                    }
                                    else -> {
                                        val isExp = msg.text.startsWith("EXP|")
                                        val expSec = if (isExp) msg.text.split("|", limit = 3).getOrNull(1) else null
                                        val cleanText = if (isExp) msg.text.split("|", limit = 3).getOrNull(2) ?: msg.text else msg.text
                                        if (isExp && expSec != null) {
                                            Text(SadaStrings.tr("⏱ ذاتية الاختفاء (${expSec}ث)", "⏱ Self-destruct (${expSec}s)"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        }
                                        val reactEmoji = reactions["${currentChat.trim().uppercase()}|${msg.uid}"]
                                        val isShortInline = !isExp && cleanText.length <= 24 && !cleanText.contains('\n') && reactEmoji == null
                                        val isGroupIncomingNamed = currentChat.startsWith("GRP-") && !msg.isMe && cleanText.contains(":\n")
                                        val grpSenderName = if (isGroupIncomingNamed) cleanText.substringBefore(":\n") else null
                                        val actualBody = if (isGroupIncomingNamed) cleanText.substringAfter(":\n") else cleanText
                                        val senderPalette = listOf(Color(0xFF34D399), Color(0xFF38BDF8), Color(0xFFFBBF24), Color(0xFFA78BFA), Color(0xFFF472B6), Color(0xFFFB923C))
                                        val senderColor = grpSenderName?.let { senderPalette[kotlin.math.abs(it.hashCode()) % senderPalette.size] } ?: MaterialTheme.colorScheme.primary

                                        if (grpSenderName != null) {
                                            Text(
                                                grpSenderName,
                                                style = MaterialTheme.typography.labelMedium,
                                                fontWeight = FontWeight.Bold,
                                                color = senderColor,
                                                modifier = Modifier.padding(bottom = 2.dp)
                                            )
                                        }

                                        if (isShortInline && grpSenderName == null) {
                                            Row(
                                                verticalAlignment = Alignment.Bottom,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Text(actualBody, style = MaterialTheme.typography.bodyMedium)
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(msg.timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                                    if (msg.isMe) FarloStatusTicks(msg.statusBadge)
                                                }
                                            }
                                        } else {
                                            Text(actualBody, style = MaterialTheme.typography.bodyMedium)
                                            Row(
                                                modifier = Modifier.align(Alignment.End).padding(top = 2.dp),
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                reactEmoji?.let { rEm ->
                                                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface.copy(alpha = 0.7f)) {
                                                        Text(rEm, modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
                                                    }
                                                }
                                                Text(msg.timeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                                                if (msg.isMe) FarloStatusTicks(msg.statusBadge)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    }
                }
            }

            if (listState.canScrollForward) {
                Surface(
                    onClick = { chatScope.launch { if (chatMessages.isNotEmpty()) listState.animateScrollToItem(chatMessages.lastIndex) } },
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(14.dp).size(40.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            }

            if (false && transferProgress.isNotEmpty()) {
                val activeProg = transferProgress.values.firstOrNull() ?: 0f
                Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                    Text(SadaStrings.tr("جاري تشفير ونقل الوسائط... ${(activeProg * 100).toInt()}%", "Encrypting & sending media... ${(activeProg * 100).toInt()}%"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Box(modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(Color.Gray.copy(alpha = 0.25f))) {
                        Box(modifier = Modifier.fillMaxWidth(activeProg.coerceIn(0.05f, 1f)).height(5.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
            if (isRecording) {
                val mm = recordSeconds / 60
                val ss = recordSeconds % 60
                val maxLabel = if (isOnlineUnlimited) "10:00" else "00:29"
                Surface(color = Color(0xFFB71C1C).copy(alpha = 0.16f), tonalElevation = 2.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(Color.Red))
                            Text(
                                String.format(java.util.Locale.US, SadaStrings.tr("جاري التسجيل  %02d:%02d / %s", "Recording  %02d:%02d / %s"), mm, ss, maxLabel),
                                fontWeight = FontWeight.Bold,
                                color = Color.Red,
                                style = MaterialTheme.typography.bodyMedium
                            )
                        }
                        Text(
                            if (isOnlineUnlimited) "HD • AAC" else "Radio • 3GP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = showAttachMenu,
                enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)),
                exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
            ) {
                Surface(
                    shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 6.dp,
                    shadowElevation = 10.dp
                ) {
                    Column(modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 14.dp, start = 14.dp, end = 14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(modifier = Modifier.align(Alignment.CenterHorizontally).width(38.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)))
                        @Composable
                        fun AttachItem(label: String, tint: Color, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp)
                            ) {
                                Box(
                                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = 0.16f)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(22.dp))
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            AttachItem(SadaStrings.tr("الكاميرا", "Camera"), Color(0xFFEC4899), Icons.Filled.PhotoCamera) { showAttachMenu = false; cameraLauncher.launch(null) }
                            AttachItem(SadaStrings.current().photoHd, Color(0xFF38BDF8), Icons.Filled.Image) { showAttachMenu = false; onLaunchImagePicker() }
                            AttachItem(SadaStrings.current().fileVideo, Color(0xFFA78BFA), Icons.Filled.InsertDriveFile) { showAttachMenu = false; onLaunchMediaPicker() }
                            AttachItem(SadaStrings.current().myLocation, Color(0xFF34D399), Icons.Filled.LocationOn) {
                                showAttachMenu = false
                                LocationHelper.getBestLastKnownLocation(context)
                                    .onSuccess { (lat, lon) ->
                                        ChatRepository.sendLocation(context, currentChat, lat, lon, sendMode)
                                        android.widget.Toast.makeText(context, SadaStrings.tr("تم إرسال موقعك مشفراً", "Encrypted location sent"), android.widget.Toast.LENGTH_SHORT).show()
                                    }
                                    .onFailure { err -> android.widget.Toast.makeText(context, err.message ?: SadaStrings.tr("تعذر تحديد الموقع", "Could not get location"), android.widget.Toast.LENGTH_SHORT).show() }
                            }
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                            AttachItem(SadaStrings.tr("جهة اتصال", "Contact"), Color(0xFF10B981), Icons.Filled.Person) { showAttachMenu = false; showShareContactPicker = true }
                            AttachItem(SadaStrings.current().walkieTalkie, Color(0xFFF59E0B), Icons.Filled.SettingsVoice) { showAttachMenu = false; showPttDialog = true }
                            AttachItem(
                                when (disappearSeconds) { 0 -> SadaStrings.current().disappear; 30 -> SadaStrings.tr("30ث", "30s"); 300 -> SadaStrings.tr("5د", "5m"); 3600 -> SadaStrings.tr("1س", "1h"); else -> SadaStrings.tr("24س", "24h") },
                                if (disappearSeconds > 0) Color(0xFFFB923C) else Color(0xFF94A3B8),
                                Icons.Filled.Timer
                            ) {
                                disappearSeconds = when (disappearSeconds) { 0 -> 30; 30 -> 300; 300 -> 3600; 3600 -> 86400; else -> 0 }
                                showAttachMenu = false
                            }
                        }
                    }
                }
            }
            androidx.compose.animation.AnimatedVisibility(
                visible = showEmojiPicker,
                enter = androidx.compose.animation.expandVertically(androidx.compose.animation.core.tween(200)) + androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(180)),
                exit = androidx.compose.animation.shrinkVertically(androidx.compose.animation.core.tween(180)) + androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(150))
            ) {
                val emojiCats = remember {
                    listOf(
                        "😀" to listOf("😀","😃","😄","😁","😆","😅","🤣","😂","🙂","😉","😊","😇","🥰","😍","🤩","😘","😋","😛","😜","🤪","😎","🤓","🧐","🤔","🤨","😐","😑","😶","😏","😒","🙄","😬","😌","😔","😪","😴","😷","🤒","🤕","🤢","🤮","🥵","🥶","😵","🤯","🥳","🥺","😢","😭","😤","😠","😡","🤬","😱","😨","😰","😥","😓","🤗","🫡","🤫","🤭","🫣","🥱"),
                        "❤️" to listOf("❤️","🧡","💛","💚","💙","💜","🖤","🤍","🤎","💔","❤️‍🔥","💕","💞","💓","💗","💖","💘","💝","👍","👎","👌","🤌","🤏","✌️","🤞","🤟","🤘","🤙","👈","👉","👆","👇","☝️","👋","🤚","🖐️","✋","👏","🙌","🫶","👐","🤲","🤝","🙏","✍️","💪","🔥","✨","⭐","🌟","💫","⚡","💯","🎉","🎊","🏆","🥇","✅","❌","⚠️"),
                        "🔒" to listOf("🔒","🔓","🔐","🔑","🗝️","🛡️","📡","🛰️","🌐","📶","🔋","🔌","💻","📱","🖥️","⌨️","🎙️","🎧","📷","🎥","🎬","📄","📁","📎","📌","📍","🧭","🗺️","⏰","⏱️","⏳","🔔","🔕","📢","💬","💭","🚀","✈️","🚗","🏠","🕌","🕋","🌍","🌙","☀️","⛈️","❄️","🌊")
                    )
                }
                val emojiPager = androidx.compose.foundation.pager.rememberPagerState(pageCount = { emojiCats.size })
                Surface(color = MaterialTheme.colorScheme.surface, tonalElevation = 4.dp) {
                    Column(modifier = Modifier.fillMaxWidth().height(240.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                emojiCats.forEachIndexed { idx, (icon, _) ->
                                    Surface(
                                        onClick = { chatScope.launch { emojiPager.animateScrollToPage(idx) } },
                                        shape = RoundedCornerShape(10.dp),
                                        color = if (emojiPager.currentPage == idx) MaterialTheme.colorScheme.primary.copy(alpha = 0.2f) else Color.Transparent
                                    ) {
                                        Text(icon, modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp), style = MaterialTheme.typography.titleMedium)
                                    }
                                }
                            }
                            TextButton(onClick = { if (messageText.isNotEmpty()) messageText = messageText.dropLast(1) }) {
                                Text("⌫", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.outline)
                            }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f))
                        androidx.compose.foundation.pager.HorizontalPager(
                            state = emojiPager,
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) { pageIdx ->
                            Column(
                                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 6.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                emojiCats[pageIdx].second.chunked(8).forEach { rowEm ->
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                        rowEm.forEach { em ->
                                            Box(
                                                contentAlignment = Alignment.Center,
                                                modifier = Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).clickable { messageText += em }
                                            ) {
                                                Text(em, style = MaterialTheme.typography.titleLarge)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            val isRemovedFromGroup = currentChat.startsWith("GRP-") && !groups.containsKey(currentChat)
            if (isRemovedFromGroup) {
                Surface(color = MaterialTheme.colorScheme.errorContainer, tonalElevation = 2.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            SadaStrings.tr("🚫 لم تعد عضواً في هذه المجموعة", "🚫 You are no longer a member of this group"),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            ChatRepository.deleteChatKeepContact(context, currentChat)
                            activeChatId = null
                        }) { Text(SadaStrings.tr("حذف المحادثة", "Delete"), color = MaterialTheme.colorScheme.error) }
                    }
                }
            }
            if (replyingToMsg != null || disappearSeconds > 0) {
                Surface(color = MaterialTheme.colorScheme.surfaceVariant, tonalElevation = 2.dp) {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        replyingToMsg?.let { rMsg ->
                            val preview = rMsg.text.removePrefix("EXP|30|").removePrefix("EXP|300|").take(45)
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("${SadaStrings.current().replyPrefix} $preview", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, maxLines = 1)
                                TextButton(onClick = { replyingToMsg = null }, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(24.dp)) { Text("✕") }
                            }
                        }
                        if (disappearSeconds > 0) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(SadaStrings.tr("⏱ وضع الاختفاء الذاتي (${when (disappearSeconds) { 30 -> "30 ثانية"; 300 -> "5 دقائق"; 3600 -> "ساعة"; else -> "24 ساعة" }})", "⏱ Disappearing (${when (disappearSeconds) { 30 -> "30s"; 300 -> "5m"; 3600 -> "1h"; else -> "24h" }})"), style = MaterialTheme.typography.labelSmall, color = Color(0xFFF59E0B))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(onClick = { disappearSeconds = when (disappearSeconds) { 30 -> 300; 300 -> 3600; 3600 -> 86400; else -> 30 } }, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(24.dp)) { Text(SadaStrings.tr("تغيير المدة", "Change")) }
                                    TextButton(onClick = { disappearSeconds = 0 }, contentPadding = PaddingValues(0.dp), modifier = Modifier.height(24.dp)) { Text(SadaStrings.tr("إيقاف", "Off")) }
                                }
                            }
                        }
                    }
                }
            }
            // شريط الإدخال العصري (بدون قص النص + تسجيل صوتي بالضغط المطول والسحب للسلة أو القفل)
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 6.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val lockedGroupsFlow by ChatRepository.lockedGroups.collectAsState()
                    val isLockedForMe = currentChat.startsWith("GRP-") && remember(currentChat, lockedGroupsFlow) { ChatRepository.isGroupLocked(context, currentChat) } && !remember(currentChat, myId) { com.desertcomm.core.GroupAdminManager.isAdmin(context, currentChat, myId) }
                    if (isLockedForMe) {
                        Row(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text(SadaStrings.tr("المشرف فقط يمكنه إرسال الرسائل في هذه المجموعة", "Only admins can send messages in this group"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.outline)
                        }
                    } else {
                        Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                IconButton(
                                    onClick = {
                                        if (showEmojiPicker) {
                                            showEmojiPicker = false
                                            inputFocusRequester.requestFocus()
                                            keyboardController?.show()
                                        } else {
                                            keyboardController?.hide()
                                            focusManager.clearFocus()
                                            showAttachMenu = false
                                            showEmojiPicker = true
                                        }
                                    },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(
                                        if (showEmojiPicker) Icons.Filled.Keyboard else Icons.Filled.EmojiEmotions,
                                        contentDescription = "إيموجي / لوحة المفاتيح",
                                        tint = if (showEmojiPicker) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                        modifier = Modifier.size(22.dp)
                                    )
                                }
                                Box(
                                    modifier = Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 10.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (messageText.isEmpty()) {
                                        Text(
                                            SadaStrings.current().messageHint,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.outline,
                                            maxLines = 1
                                        )
                                    }
                                    androidx.compose.foundation.text.BasicTextField(
                                        value = messageText,
                                        onValueChange = { messageText = it },
                                        enabled = !(currentChat.startsWith("GRP-") && !groups.containsKey(currentChat)),
                                        maxLines = 4,
                                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                        cursorBrush = androidx.compose.ui.graphics.SolidColor(MaterialTheme.colorScheme.primary),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .focusRequester(inputFocusRequester)
                                            .onFocusChanged { fs -> if (fs.isFocused) { showEmojiPicker = false; showAttachMenu = false } }
                                    )
                                }
                                IconButton(
                                    onClick = { keyboardController?.hide(); focusManager.clearFocus(); showAttachMenu = !showAttachMenu; if (showAttachMenu) showEmojiPicker = false },
                                    modifier = Modifier.size(38.dp)
                                ) {
                                    Icon(Icons.Filled.AttachFile, contentDescription = "مرفقات", tint = if (showAttachMenu) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline, modifier = Modifier.size(22.dp))
                                }
                            }
                        }

                            if (isRecording) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(24.dp))
                                .background(if (recordCancelled) Color(0xFFDC2626).copy(alpha = 0.22f) else MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0xFFEF4444)))
                                Text(String.format(java.util.Locale.US, "%02d:%02d", recordSeconds / 60, recordSeconds % 60), fontWeight = FontWeight.Bold, color = Color(0xFFEF4444))
                            }
                            if (isRecordLocked) {
                                Text(SadaStrings.tr("🔒 تم قفل التسجيل", "🔒 Recording locked"), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            } else {
                                val arrowInf = androidx.compose.animation.core.rememberInfiniteTransition(label = "recArrows")
                                val arrowShift by arrowInf.animateFloat(
                                    initialValue = 0f,
                                    targetValue = -10f,
                                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                        androidx.compose.animation.core.tween(650),
                                        androidx.compose.animation.core.RepeatMode.Reverse
                                    ),
                                    label = "arrowX"
                                )
                                val lockShift by arrowInf.animateFloat(
                                    initialValue = 2f,
                                    targetValue = -6f,
                                    animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                                        androidx.compose.animation.core.tween(600),
                                        androidx.compose.animation.core.RepeatMode.Reverse
                                    ),
                                    label = "lockY"
                                )
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                                        modifier = Modifier.offset(x = arrowShift.dp)
                                    ) {
                                        Icon(Icons.Filled.Delete, contentDescription = null, tint = if (recordCancelled) Color(0xFFEF4444) else MaterialTheme.colorScheme.outline, modifier = Modifier.size(if (recordCancelled) 22.dp else 18.dp))
                                        Text(
                                            if (recordCancelled) "✕" else "‹ ‹ ‹",
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                            color = if (recordCancelled) Color(0xFFEF4444) else MaterialTheme.colorScheme.outline
                                        )
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(2.dp),
                                        modifier = Modifier.offset(y = lockShift.dp)
                                    ) {
                                        Text("▲", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                        Text("🔒", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }

                            }
                        }
                    }

                    fun finishAndSendVoice(elapsedMs: Long) {
                        isRecording = false
                        isRecordLocked = false
                        recordCancelled = false
                        if (elapsedMs < 1000L) {
                            VoiceNoteManager.cancelRecording()
                            android.widget.Toast.makeText(context, SadaStrings.tr("اضغط مطولاً للتسجيل (ثانية على الأقل)", "Hold to record (at least 1 second)"), android.widget.Toast.LENGTH_SHORT).show()
                            return
                        }
                        val bytes = VoiceNoteManager.stopRecordingBytes()
                        if (bytes != null && bytes.size > 200) {
                            if (isOnlineUnlimited && bytes.size > 10_000) {
                                ChatRepository.sendOnlineEncryptedMedia(context, currentChat, "HDVOICE", bytes, "voice_${System.currentTimeMillis()}.m4a", sendMode)
                                android.widget.Toast.makeText(context, SadaStrings.tr("جاري إرسال الرسالة الصوتية...", "Sending voice note..."), android.widget.Toast.LENGTH_SHORT).show()
                            } else {
                                ChatRepository.sendVoiceNote(context, currentChat, bytes, sendMode)
                            }
                        } else {
                            android.widget.Toast.makeText(context, SadaStrings.tr("التسجيل قصير جداً أو فارغ", "Recording too short or empty"), android.widget.Toast.LENGTH_SHORT).show()
                        }
                    }

                    AnimatedContent(targetState = messageText.isNotBlank(), label = "sendOrMic") { hasText ->
                        if (hasText) {
                            FilledIconButton(
                                onClick = {
                                    val rawTxt = messageText.trim()
                                    if (rawTxt.isNotEmpty()) {
                                        val withReply = replyingToMsg?.let { r ->
                                            val q = r.text.removePrefix("EXP|30|").removePrefix("EXP|300|").take(35)
                                            "↩ «$q»\n$rawTxt"
                                        } ?: rawTxt
                                        val finalTxt = if (disappearSeconds > 0) "EXP|$disappearSeconds|$withReply" else withReply
                                        messageText = ""
                                        replyingToMsg = null
                                        ChatRepository.sendMessage(context, currentChat, finalTxt, sendMode)
                                    }
                                },
                                shape = CircleShape,
                                modifier = Modifier.size(46.dp)
                            ) {
                                Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "إرسال", tint = Color.White)
                            }
                        } else if (isRecording && isRecordLocked) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = {
                                        VoiceNoteManager.cancelRecording()
                                        isRecording = false
                                        isRecordLocked = false
                                        recordCancelled = false
                                    },
                                    modifier = Modifier.size(42.dp).clip(CircleShape).background(Color(0xFFDC2626))
                                ) {
                                    Icon(Icons.Filled.Delete, contentDescription = "إلغاء التسجيل", tint = Color.White)
                                }
                                IconButton(
                                    onClick = { finishAndSendVoice(System.currentTimeMillis() - recordStartMs) },
                                    modifier = Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary)
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "إرسال الصوت", tint = Color.White)
                                }
                            }
                        } else {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .size(46.dp)
                                    .clip(CircleShape)
                                    .background(if (isRecording) Color(0xFFEF4444) else MaterialTheme.colorScheme.primary)
                                    .pointerInput(currentChat, isOnlineUnlimited, sendMode) {
                                        awaitEachGesture {
                                            val down = awaitFirstDown(requireUnconsumed = false)
                                            showAttachMenu = false
                                            showEmojiPicker = false
                                            recordDragX = 0f
                                            recordDragY = 0f
                                            recordCancelled = false
                                            isRecordLocked = false
                                            recordStartMs = System.currentTimeMillis()
                                            isRecording = true
                                            chatScope.launch(Dispatchers.IO) {
                                                val ok = VoiceNoteManager.startRecording(context, isOnlineUnlimited = isOnlineUnlimited).isSuccess
                                                if (!ok) {
                                                    launch(Dispatchers.Main) {
                                                        isRecording = false
                                                        android.widget.Toast.makeText(context, SadaStrings.tr("امنح صلاحية الميكروفون للتسجيل", "Grant microphone permission to record"), android.widget.Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                            }
                                            haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                            var locked = false
                                            var cancelled = false
                                            while (true) {
                                                val ev = awaitPointerEvent()
                                                val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                                                if (!ch.pressed) break
                                                val delta = ch.position - down.position
                                                recordDragX = delta.x
                                                recordDragY = delta.y
                                                if (delta.y < -110f) {
                                                    locked = true
                                                    isRecordLocked = true
                                                    haptic.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.LongPress)
                                                    break
                                                }
                                                cancelled = kotlin.math.abs(delta.x) > 120f
                                                recordCancelled = cancelled
                                            }
                                            if (!locked) {
                                                if (cancelled) {
                                                    VoiceNoteManager.cancelRecording()
                                                    isRecording = false
                                                    recordCancelled = false
                                                } else {
                                                    finishAndSendVoice(System.currentTimeMillis() - recordStartMs)
                                                }
                                            }
                                        }
                                    }
                            ) {
                                Icon(Icons.Filled.Mic, contentDescription = "اضغط مطولاً للتسجيل", tint = Color.White)
                            }
                        }
                    }
                }
            }
        }
}
