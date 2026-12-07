package com.desertcomm

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Forward
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.desertcomm.core.ChatMessage
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.automirrored.filled.Reply

import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.animation.core.animateFloat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.SettingsVoice
import com.desertcomm.core.EncryptedBackupManager
import com.desertcomm.p2p.SadaCallManager
import com.desertcomm.ui.EncryptedBackupDialog
import com.desertcomm.ui.SadaCallOverlay
import com.desertcomm.ui.WalkieTalkieDialog
import com.desertcomm.ui.AcousticWaveformPlayer
import com.desertcomm.ui.RelayConstellationDialog
import com.desertcomm.ui.SadaPulsePill
import com.desertcomm.ui.SadaStrings
import com.desertcomm.ui.FarloStatusTicks
import com.desertcomm.ui.avatarBrushFor
import com.desertcomm.ui.screens.BatteryOptimizationDialog
import com.desertcomm.ui.screens.DisablePinDialog
import com.desertcomm.ui.screens.MyQrDialog
import com.desertcomm.ui.screens.QrSourceDialog
import com.desertcomm.ui.screens.SetPinDialog
import com.desertcomm.ui.screens.SettingsScreen
import com.desertcomm.ui.screens.ChatInfoScreen
import com.desertcomm.ui.screens.HomeScreen
import com.desertcomm.ui.screens.ChatScreen
import com.desertcomm.ui.screens.ConfirmChatActionDialog
import com.desertcomm.ui.MeshDiagnosticsDialog
import com.desertcomm.ui.SafetyNumberDialog
import com.desertcomm.security.SafetyNumberHelper
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material.icons.filled.Share
import androidx.compose.ui.graphics.graphicsLayer
import com.desertcomm.core.MediaActionsHelper
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Pause
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.ImageHelper
import com.desertcomm.core.LocationHelper
import com.desertcomm.core.QrHelper
import com.desertcomm.core.SendTransportMode
import com.desertcomm.modem.SatelliteNtnManager
import com.desertcomm.modem.SubNoiseAudioModem
import com.desertcomm.modem.VoiceNoteManager
import com.desertcomm.p2p.OnlineBlindRelay
import com.desertcomm.p2p.WifiDirectManager
import com.desertcomm.security.HardwareKeystore
import com.desertcomm.service.DesertCommFgService
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.delay
import kotlin.math.abs

private val TelegramDarkScheme = darkColorScheme(
    primary = Color(0xFF10B981),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF0E4F46),
    onPrimaryContainer = Color(0xFFECFDF5),
    secondary = Color(0xFF38BDF8),
    onSecondary = Color.White,
    tertiary = Color(0xFF34D399),
    background = Color(0xFF0B1120),
    onBackground = Color(0xFFF8FAFC),
    surface = Color(0xFF111827),
    onSurface = Color(0xFFF8FAFC),
    surfaceVariant = Color(0xFF192338),
    onSurfaceVariant = Color(0xFFE2E8F0),
    outline = Color(0xFF8B9BB4)
)

private val TelegramLightScheme = lightColorScheme(
    primary = Color(0xFF059669),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD1FAE5),
    onPrimaryContainer = Color(0xFF064E3B),
    secondary = Color(0xFF0284C7),
    onSecondary = Color.White,
    tertiary = Color(0xFF10B981),
    background = Color(0xFFF1F5F9),
    onBackground = Color(0xFF0F172A),
    surface = Color.White,
    onSurface = Color(0xFF0F172A),
    surfaceVariant = Color(0xFFE2E8F0),
    onSurfaceVariant = Color(0xFF1E293B),
    outline = Color(0xFF64748B)
)


class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (HardwareKeystore.isScreenSecurityEnabled(this)) {
            window.setFlags(
                android.view.WindowManager.LayoutParams.FLAG_SECURE,
                android.view.WindowManager.LayoutParams.FLAG_SECURE
            )
        }
        val initialChat = intent?.getStringExtra("open_chat_id")
        setContent {
            var darkTheme by remember { mutableStateOf(HardwareKeystore.isDarkMode(this)) }
            LaunchedEffect(Unit) { SadaStrings.init(this@MainActivity) }
            val activeLangCode by SadaStrings.langOverride.collectAsState()
            val tr = SadaStrings.current(activeLangCode)
            CompositionLocalProvider(LocalLayoutDirection provides if (tr.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                MaterialTheme(colorScheme = if (darkTheme) TelegramDarkScheme else TelegramLightScheme) {
                    val isUnlocked = appUnlockedState
                    var pinTry by remember { mutableStateOf("") }
                    var pinErr by remember { mutableStateOf(false) }
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        if (!isUnlocked) {
                            var lockoutNotice by remember { mutableStateOf("") }
                            Box(
                                Modifier.fillMaxSize().padding(24.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    Icon(
                                        Icons.Filled.Lock,
                                        contentDescription = null,
                                        modifier = Modifier.size(56.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        tr.lockedTitle,
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold
                                    )
                                    OutlinedTextField(
                                        value = pinTry,
                                        onValueChange = {
                                            if (it.length <= 6 && it.all { ch -> ch.isDigit() }) {
                                                pinTry = it
                                                pinErr = false
                                                lockoutNotice = ""
                                            }
                                        },
                                        label = { Text(tr.enterPin) },
                                        visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                                        singleLine = true,
                                        isError = pinErr
                                    )
                                    if (lockoutNotice.isNotEmpty()) Text(
                                        lockoutNotice,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    else if (pinErr) Text(
                                        tr.wrongPin,
                                        color = MaterialTheme.colorScheme.error,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Button(onClick = {
                                            val remMs =
                                                HardwareKeystore.getPinLockoutRemainingMs(this@MainActivity)
                                            if (remMs > 0L) {
                                                val waitSec =
                                                    ((remMs + 999L) / 1000L).coerceAtLeast(1L)
                                                lockoutNotice = SadaStrings.tr(
                                                    "محاولات خاطئة كثيرة — انتظر $waitSec ثانية",
                                                    "Too many tries — wait ${waitSec}s"
                                                )
                                                pinTry = ""
                                                return@Button
                                            }
                                            if (HardwareKeystore.verifyAppLockPin(
                                                    this@MainActivity,
                                                    pinTry
                                                )
                                            ) {
                                                HardwareKeystore.resetPinFailures(this@MainActivity)
                                                lockoutNotice = ""
                                                appUnlockedState = true
                                            } else {
                                                val delayMs =
                                                    HardwareKeystore.recordPinFailure(this@MainActivity)
                                                if (delayMs > 0L) {
                                                    lockoutNotice = SadaStrings.tr(
                                                        "محاولات خاطئة كثيرة — انتظر ${delayMs / 1000L} ثانية",
                                                        "Too many tries — wait ${delayMs / 1000L}s"
                                                    )
                                                }
                                                pinErr = true
                                                pinTry = ""
                                            }
                                        }) { Text(tr.unlockBtn) }
                                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                                            TextButton(onClick = {
                                                runCatching {
                                                    val builder =
                                                        android.hardware.biometrics.BiometricPrompt.Builder(
                                                            this@MainActivity
                                                        )
                                                            .setTitle(
                                                                SadaStrings.tr(
                                                                    "فتح فارلو بالبصمة",
                                                                    "Unlock Farlo with Biometrics"
                                                                )
                                                            )
                                                            .setNegativeButton(
                                                                "إلغاء",
                                                                mainExecutor
                                                            ) { _, _ -> }
                                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                                                        builder.setAllowedAuthenticators(android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG)
                                                    }
                                                    val prompt = builder.build()
                                                    val bioCrypto =
                                                        HardwareKeystore.createBiometricCryptoObject()
                                                    val cb = object :
                                                        android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                                                        override fun onAuthenticationSucceeded(
                                                            result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?
                                                        ) {
                                                            if (bioCrypto != null) {
                                                                val okCipher = runCatching {
                                                                    result?.cryptoObject?.cipher?.doFinal(
                                                                        "farlo-bio".toByteArray()
                                                                    ) != null
                                                                }.getOrDefault(false)
                                                                if (!okCipher) return
                                                            }
                                                            HardwareKeystore.resetPinFailures(this@MainActivity)
                                                            appUnlockedState = true
                                                        }
                                                    }
                                                    if (bioCrypto != null) {
                                                        prompt.authenticate(
                                                            bioCrypto,
                                                            android.os.CancellationSignal(),
                                                            mainExecutor,
                                                            cb
                                                        )
                                                    } else {
                                                        lockoutNotice = SadaStrings.tr(
                                                            "يرجى فتح التطبيق برمز PIN لإعادة تفعيل البصمة بأمان",
                                                            "Unlock with PIN first to re-enable secure biometrics"
                                                        )
                                                    }
                                                }
                                            }) { Text(tr.biometricBtn) }
                                        }
                                    }

                                }
                            }
                        } else ChatApp(
                            initialChatId = initialChat,
                            isDarkMode = darkTheme,
                            onToggleDarkMode = {
                                darkTheme = it
                                HardwareKeystore.setDarkMode(this, it)
                            }
                        )
                    }
                }
            }
        }
    }

    private var appUnlockedState by mutableStateOf(false)
    private var lastPausedMs: Long = 0L

    override fun onResume() {
        super.onResume()
        if (!HardwareKeystore.isAppLockEnabled(this)) {
            appUnlockedState = true
        } else if (lastPausedMs > 0L && (android.os.SystemClock.elapsedRealtime() - lastPausedMs) >= 3_000L) {
            appUnlockedState = false
        }
        ChatRepository.onUiVisibilityChanged(true)
    }

    override fun onPause() {
        super.onPause()
        lastPausedMs = android.os.SystemClock.elapsedRealtime()
        ChatRepository.onUiVisibilityChanged(false)
    }

    override fun onStop() {
        super.onStop()
        VoiceNoteManager.stopPlayback()
        com.desertcomm.core.EncryptedMediaTransfer.wipeVolatileMediaCache(this)
        runCatching { ChatRepository.flushDedupNow(applicationContext) }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatApp(
    initialChatId: String?,
    isDarkMode: Boolean,
    onToggleDarkMode: (Boolean) -> Unit
) {
    val context = LocalContext.current

    val myId by ChatRepository.myId.collectAsState()
    val conversations by ChatRepository.conversations.collectAsState()
    val savedPeers by ChatRepository.savedPeers.collectAsState()
    val nicknames by ChatRepository.nicknames.collectAsState()
    val myDisplayName by ChatRepository.myDisplayName.collectAsState()
    val peerProfileNames: Map<String, String> by ChatRepository.peerProfileNames.collectAsState(
        initial = emptyMap()
    )
    val hiddenChats by ChatRepository.hiddenChats.collectAsState()
    var homeTab by remember { mutableIntStateOf(0) }
    val showChatInfoDialogState = remember { mutableStateOf(false) };
    var showChatInfoDialog by showChatInfoDialogState
    val confirmChatActionState = remember { mutableStateOf<String?>(null) };
    var confirmChatAction by confirmChatActionState
    val dtnQueuedCount by ChatRepository.dtnQueuedCount.collectAsState()
    val blockedPeers by ChatRepository.blockedPeers.collectAsState()
    val groups by ChatRepository.groups.collectAsState()
    val unreadCounts by ChatRepository.unreadCounts.collectAsState()
    val onlineEnabled by ChatRepository.onlineEnabled.collectAsState()
    val onlineConnected by OnlineBlindRelay.isOnlineConnected.collectAsState()
    val connectedRelays by OnlineBlindRelay.connectedRelayCount.collectAsState()
    val relayStatuses by OnlineBlindRelay.relayStatuses.collectAsState()
    var showRelayDialog by remember { mutableStateOf(false) }
    var showMeshDiagDialog by remember { mutableStateOf(false) }
    val reactions by ChatRepository.reactions.collectAsState()
    val chatLastActivity by ChatRepository.chatLastActivity.collectAsState()
    var replyingToMsg by remember { mutableStateOf<ChatMessage?>(null) }
    var disappearSeconds by remember { mutableStateOf(0) }
    val showSafetyDialogState = remember { mutableStateOf(false) };
    var showSafetyDialog by showSafetyDialogState
    var torProxyEnabled by remember { mutableStateOf(HardwareKeystore.isTorProxyEnabled(context)) }
    val torStatus by com.desertcomm.p2p.EmbeddedTorManager.status.collectAsState()
    var safetyRefreshTick by remember { mutableStateOf(0) }
    val dtnQueued by ChatRepository.dtnQueuedCount.collectAsState()
    val wfdConnectedState by WifiDirectManager.isConnected.collectAsState()
    var showBackupDialog by remember { mutableStateOf(false) }
    var backupRestorePassword by remember { mutableStateOf("") }
    val showPttDialogState = remember { mutableStateOf(false) };
    var showPttDialog by showPttDialogState
    var isPttTalking by remember { mutableStateOf(false) }
    var pttSeconds by remember { mutableStateOf(0) }
    val callState by SadaCallManager.state.collectAsState()
    val livePttState by SadaCallManager.pttState.collectAsState()

    LaunchedEffect(isPttTalking) {
        if (isPttTalking) {
            pttSeconds = 0
            while (isPttTalking && pttSeconds < 25) {
                delay(1_000L)
                pttSeconds++
            }
        }
    }

    val backupRestoreLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            if (uri != null) {
                Thread {
                    val pwdNow = backupRestorePassword; backupRestorePassword =
                    ""; EncryptedBackupManager.restoreEncryptedBackup(context, uri, pwdNow)
                    .onSuccess { cnt ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(
                                context,
                                SadaStrings.tr(
                                    "تمت الاستعادة بنجاح ($cnt عنصر) — أعد فتح التطبيق",
                                    "Restored $cnt items — restart app"
                                ),
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                    .onFailure { err ->
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(
                                context,
                                SadaStrings.tr(
                                    "فشلت الاستعادة: ${err.message}",
                                    "Restore failed: ${err.message}"
                                ),
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        }
    val isOnlineUnlimited = onlineEnabled && onlineConnected
    val voicePlayback by VoiceNoteManager.playback.collectAsState()
    val transferProgress by ChatRepository.transferProgress.collectAsState()

    val bleState by BleManager.bleState.collectAsState()
    val peers by BleManager.peers.collectAsState()
    val bleStatusText by BleManager.statusText.collectAsState()
    val packetProgress by BleManager.packetProgress.collectAsState()
    val stratum by DesertCommFgService.stratum.collectAsState()
    val wfdPeers by WifiDirectManager.peers.collectAsState()
    val wfdStatus by WifiDirectManager.status.collectAsState()

    val activeChatIdState = remember { mutableStateOf(initialChatId) };
    var activeChatId by activeChatIdState
    var searchQuery by remember { mutableStateOf("") }
    var showSearchBar by remember { mutableStateOf(false) }
    var isTacticalMode by remember { mutableStateOf(false) }
    var isMuted by remember { mutableStateOf(HardwareKeystore.isMuted(context)) }
    var appLockEnabled by remember { mutableStateOf(HardwareKeystore.isAppLockEnabled(context)) }
    var showSetPinDialog by remember { mutableStateOf(false) }
    var showDisablePinDialog by remember { mutableStateOf(false) }
    val sendModeState = remember { mutableStateOf(SendTransportMode.LOCAL_DIRECT) };
    var sendMode by sendModeState
    var messageText by remember { mutableStateOf("") }
    val isRecordingState = remember { mutableStateOf(false) };
    var isRecording by isRecordingState
    var recordCancelled by remember { mutableStateOf(false) }
    val recordSecondsState = remember { mutableStateOf(0) };
    var recordSeconds by recordSecondsState
    var isListening8Fsk by remember { mutableStateOf(false) }
    var permissionsGranted by remember { mutableStateOf(false) }

    var showAddChatDialog by remember { mutableStateOf(false) }
    var showMyQrDialog by remember { mutableStateOf(false) }

    var createGroupMode by remember { mutableStateOf(false) }
    var newGroupNameInput by remember { mutableStateOf("") }
    var showSettingsDialog by remember { mutableStateOf(false) }
    var showChatMenu by remember { mutableStateOf(false) }
    var showModeBar by remember { mutableStateOf(false) }
    var newPeerIdInput by remember { mutableStateOf("") }
    var newPeerNickInput by remember { mutableStateOf("") }
    val renameTargetIdState = remember { mutableStateOf<String?>(null) };
    var renameTargetId by renameTargetIdState
    val renameInputState = remember { mutableStateOf("") };
    var renameInput by renameInputState
    var selectedMsg by remember { mutableStateOf<ChatMessage?>(null) }
    val editMsgInputState = remember { mutableStateOf("") };
    var editMsgInput by editMsgInputState
    val forwardMsgContentState = remember { mutableStateOf<String?>(null) };
    var forwardMsgContent by forwardMsgContentState
    val fullScreenImageB64State = remember { mutableStateOf<String?>(null) };
    var fullScreenImageB64 by fullScreenImageB64State
    var fullScreenImageFile by remember { mutableStateOf<java.io.File?>(null) }
    var pendingImageUri by remember { mutableStateOf<Uri?>(null) }
    val showAttachMenuState = remember { mutableStateOf(false) };
    var showAttachMenu by showAttachMenuState
    val showEmojiPickerState = remember { mutableStateOf(false) };
    var showEmojiPicker by showEmojiPickerState
    var showBatteryPrompt by remember {
        mutableStateOf(
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val pm =
                    context.getSystemService(android.content.Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.isIgnoringBatteryOptimizations(context.packageName) == false
            } else false
        )
    }

    // إيماءة الرجوع في الجهاز ترجع من المحادثة إلى قائمة المحادثات بدلاً من إغلاق التطبيق
    LaunchedEffect(activeChatId) {
        val cid = activeChatId
        if (cid != null) ChatRepository.markChatRead(context, cid)
        else ChatRepository.clearOpenChat()
    }

    BackHandler(enabled = activeChatId != null || showSearchBar) {
        if (activeChatId != null) {
            activeChatId = null
        } else if (showSearchBar) {
            showSearchBar = false
            searchQuery = ""
        }
    }

    // عداد ثواني التسجيل الحي (حتى 10 دقائق أونلاين، 29 ثانية أوفلاين)
    LaunchedEffect(isRecording, isOnlineUnlimited) {
        if (isRecording) {
            recordSeconds = 0
            val maxSec = if (isOnlineUnlimited) 600 else 29
            while (isRecording && recordSeconds < maxSec) {
                delay(1_000L)
                recordSeconds++
            }
        }
    }

    val requiredPermissions = remember {
        buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                add(Manifest.permission.BLUETOOTH_SCAN)
                add(Manifest.permission.BLUETOOTH_CONNECT)
                add(Manifest.permission.BLUETOOTH_ADVERTISE)
            } else {
                add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.NEARBY_WIFI_DEVICES)
            }
            add(Manifest.permission.RECORD_AUDIO)
        }.toTypedArray()
    }

    fun hasAllPermissions(): Boolean = requiredPermissions.all {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    fun startFgService(tactical: Boolean) {
        val intent = Intent(context, DesertCommFgService::class.java).apply {
            putExtra(DesertCommFgService.EXTRA_TACTICAL_MODE, tactical)
        }
        runCatching { ContextCompat.startForegroundService(context, intent) }
    }

    var showQrSourceDialog by remember { mutableStateOf(false) }
    val handleQrPayload: (String) -> Boolean = hqr@{ rawIn ->
        if (rawIn.startsWith("GRP|")) {
            val gid = ChatRepository.joinGroupFromCode(context, rawIn)
            if (gid != null) {
                if (gid.isNotBlank()) {
                    activeChatId = gid
                }
                BleManager.setStatus(
                    SadaStrings.tr(
                        "تم الانضمام للمجموعة بنجاح",
                        "Joined group successfully"
                    )
                )
                return@hqr true
            }
            return@hqr false
        }
        val splitIdx = rawIn.indexOf(':')
        val clean = (if (splitIdx > 0) rawIn.substring(0, splitIdx) else rawIn).trim().uppercase()
        if (clean.startsWith("DC-")) {
            val keyOk = if (splitIdx > 0) {
                val kp = rawIn.substring(splitIdx + 1).trim().split('.')
                val xPk = runCatching { Base64.decode(kp[0], Base64.NO_WRAP) }.getOrNull()
                val edPk = kp.getOrNull(1)
                    ?.let { runCatching { Base64.decode(it, Base64.NO_WRAP) }.getOrNull() }
                xPk != null && edPk != null && HardwareKeystore.savePeerKeysV5(
                    context,
                    clean,
                    xPk,
                    edPk
                )
            } else false
            if (!keyOk) {
                val msg = com.desertcomm.ui.SadaStrings.tr(
                    "⚠️ تم رفض QR: المفتاح لا يطابق $clean أو قديم (حدّث التطبيق لدى الطرف الآخر)",
                    "⚠️ QR rejected: key mismatch or legacy QR"
                )
                BleManager.setStatus(msg)
                android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_LONG).show()
                return@hqr false
            }
            ChatRepository.savePeer(context, clean)
            activeChatId = clean
            BleManager.setStatus(
                SadaStrings.tr(
                    "تمت إضافة $clean عبر QR بنجاح",
                    "Added $clean via QR"
                )
            )
            return@hqr true
        } else {
            val msg = com.desertcomm.ui.SadaStrings.tr(
                "رمز QR غير تابع لـ Farlo",
                "Invalid Farlo QR code"
            )
            BleManager.setStatus(msg)
            android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT).show()
            return@hqr false
        }
    }
    val qrImagePickerLauncher =
        rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                val decoded = QrHelper.decodeQrFromUri(context, uri)?.trim()
                if (decoded.isNullOrBlank()) {
                    val msg = com.desertcomm.ui.SadaStrings.tr(
                        "تعذّر قراءة رمز QR من الصورة",
                        "Could not read QR code from image"
                    )
                    BleManager.setStatus(msg)
                    android.widget.Toast.makeText(context, msg, android.widget.Toast.LENGTH_SHORT)
                        .show()
                } else {
                    handleQrPayload(decoded)
                }
            }
        }
    val qrScanLauncher = rememberLauncherForActivityResult(ScanContract()) { result ->
        val rawIn = result.contents?.trim() ?: return@rememberLauncherForActivityResult
        if (handleQrPayload(rawIn)) {
            val scannedId = rawIn.substringBefore(':').trim().uppercase()
            if (scannedId.startsWith("DC-") && HardwareKeystore.getPeerPublicKey(
                    context,
                    scannedId
                ) != null
            ) {
                SafetyNumberHelper.setPeerVerified(context, scannedId, true)
            }
        }
    }

    val mediaFilePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            val chat = activeChatId ?: return@rememberLauncherForActivityResult
            if (uri == null) return@rememberLauncherForActivityResult
            if (!isOnlineUnlimited) {
                android.widget.Toast.makeText(
                    context,
                    SadaStrings.tr(
                        "إرسال الملفات والفيديو يتطلب تفعيل وضع الإنترنت",
                        "Sending files/video requires Online mode"
                    ),
                    android.widget.Toast.LENGTH_LONG
                ).show()
                return@rememberLauncherForActivityResult
            }
            Thread {
                runCatching {
                    val (fileName, sizeBytes) = com.desertcomm.core.EncryptedMediaTransfer.getFileNameAndSize(
                        context,
                        uri
                    )
                    val mime = context.contentResolver.getType(uri) ?: ""
                    val kind = when {
                        mime.startsWith("image/") -> "HDIMG"
                        mime.startsWith("video/") -> "VIDEO"
                        mime.startsWith("audio/") -> "HDVOICE"
                        else -> "FILE"
                    }
                    val maxMediaBytes = 14 * 1024 * 1024
                    if (sizeBytes > maxMediaBytes.toLong()) {
                        android.os.Handler(android.os.Looper.getMainLooper()).post {
                            android.widget.Toast.makeText(
                                context,
                                SadaStrings.tr(
                                    "حجم الملف أكبر من الحد المسموح (14 MB)",
                                    "File exceeds 14 MB limit"
                                ),
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                        return@runCatching
                    }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { ins ->
                        val baos = java.io.ByteArrayOutputStream()
                        val buf = ByteArray(16384)
                        var total = 0
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            total += n
                            if (total > maxMediaBytes) {
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    android.widget.Toast.makeText(
                                        context,
                                        SadaStrings.tr(
                                            "حجم الملف أكبر من الحد المسموح (14 MB)",
                                            "File exceeds 14 MB limit"
                                        ),
                                        android.widget.Toast.LENGTH_LONG
                                    ).show()
                                }
                                return@runCatching
                            }
                            baos.write(buf, 0, n)
                        }
                        baos.toByteArray()
                    } ?: error(SadaStrings.tr("تعذر قراءة الملف", "Could not read file"))
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(
                            context,
                            SadaStrings.tr(
                                "جاري تشفير ورفع: $fileName",
                                "Encrypting & uploading: $fileName"
                            ),
                            android.widget.Toast.LENGTH_SHORT
                        ).show()
                    }
                    val cleanBytes = if (kind == "HDIMG") {
                        val bmp = com.desertcomm.core.ImageHelper.decodeSafeBitmap(bytes) ?: error(
                            SadaStrings.tr(
                                "تعذر تجريد بيانات EXIF من الصورة — تم إلغاء الرفع لحمايتك",
                                "Could not strip EXIF metadata — upload aborted"
                            )
                        );
                        val out = java.io.ByteArrayOutputStream(); try {
                            if (!bmp.compress(
                                    android.graphics.Bitmap.CompressFormat.JPEG,
                                    92,
                                    out
                                )
                            ) error("JPEG re-encode failed")
                        } finally {
                            bmp.recycle()
                        }; out.toByteArray()
                    } else bytes
                    ChatRepository.sendOnlineEncryptedMedia(
                        context,
                        chat,
                        kind,
                        cleanBytes,
                        fileName,
                        sendMode
                    )
                }.onFailure { err ->
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        android.widget.Toast.makeText(
                            context,
                            SadaStrings.tr(
                                "فشل إرسال الملف: ${err.message}",
                                "File send failed: ${err.message}"
                            ),
                            android.widget.Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }.start()
        }

    val imagePickerLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri != null) {
                pendingImageUri = uri
            }
        }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        permissionsGranted = results.values.all { it }
        ChatRepository.startEngine(context)
        startFgService(isTacticalMode)
        if (!permissionsGranted) BleManager.setStatus(
            SadaStrings.tr(
                "يعمل أونلاين — امنح البلوتوث للعمل بدون إنترنت",
                "Online ready — grant Bluetooth for off-grid mode"
            )
        )
    }

    LaunchedEffect(Unit) {
        ChatRepository.startEngine(context)
        startFgService(isTacticalMode)
        if (hasAllPermissions()) {
            permissionsGranted = true
        } else {
            permissionLauncher.launch(requiredPermissions)
        }
    }

    val isSecure = bleState == BleState.CONNECTED_SECURE && ChatRepository.sessionKey != null
    val displayStatus = packetProgress?.let { (s, t) ->
        SadaStrings.tr(
            "جاري الإرسال $s/$t...",
            "Sending $s/$t..."
        )
    } ?: bleStatusText
    val allChatIds =
        (groups.keys + savedPeers + conversations.keys).filterNot { it.startsWith("FARLO-") }
            .distinct()

    // ===================== الحوارات (Dialogs) =====================
    if (showSettingsDialog) {
        SettingsScreen(
            context = context,
            myId = myId,
            myDisplayName = myDisplayName,
            appLockEnabled = appLockEnabled,
            blockedPeers = blockedPeers,
            nicknames = nicknames,
            isDarkMode = isDarkMode,
            onToggleDarkMode = onToggleDarkMode,
            isMuted = isMuted,
            onMutedChange = { isMuted = it },
            onlineEnabled = onlineEnabled,
            onlineConnected = onlineConnected,
            torProxyEnabled = torProxyEnabled,
            torStatus = torStatus,
            onTorProxyChange = { torProxyEnabled = it },
            isTacticalMode = isTacticalMode,
            onTacticalModeChange = {
                isTacticalMode = it; if (permissionsGranted) startFgService(it)
            },
            permissionsGranted = permissionsGranted,
            sendMode = sendMode,
            stratum = stratum,
            dtnQueuedCount = dtnQueuedCount,
            wfdStatus = wfdStatus,
            wfdPeers = wfdPeers,
            onDismiss = { showSettingsDialog = false },
            onOpenMyQr = { showSettingsDialog = false; showMyQrDialog = true },
            onRequestEnablePin = { showSetPinDialog = true },
            onRequestDisablePin = { showDisablePinDialog = true },
            onOpenBackup = { showSettingsDialog = false; showBackupDialog = true },
            onOpenMeshDiag = { showSettingsDialog = false; showMeshDiagDialog = true }
        )
    }
    if (showSetPinDialog) {
        SetPinDialog(
            context = context,
            onDismiss = { showSetPinDialog = false },
            onPinEnabled = { appLockEnabled = true; showSetPinDialog = false })
    }
    if (showDisablePinDialog) {
        DisablePinDialog(
            context = context,
            onDismiss = { showDisablePinDialog = false },
            onPinDisabled = { appLockEnabled = false; showDisablePinDialog = false })
    }

    if (showChatInfoDialog && activeChatId != null) {
        ChatInfoScreen(
            context = context,
            infoChat = activeChatId!!,
            myId = myId,
            nicknames = nicknames,
            groups = groups,
            peerProfileNames = peerProfileNames,
            savedPeers = savedPeers,
            isOnlineUnlimited = isOnlineUnlimited,
            sendMode = sendMode,
            onDismiss = { showChatInfoDialog = false },
            onOpenSafety = { showSafetyDialog = true },
            onOpenPrivateChat = { activeChatId = it },
            onRequestConfirmAction = { confirmChatAction = it }
        )
    }
    if (confirmChatAction != null && activeChatId != null) {
        ConfirmChatActionDialog(
            context = context,
            action = confirmChatAction!!,
            targetId = activeChatId!!,
            sendMode = sendMode,
            onDismiss = { confirmChatAction = null },
            onExitChat = { activeChatId = null }
        )
    }
    if (showQrSourceDialog) {
        QrSourceDialog(
            onDismiss = { showQrSourceDialog = false },
            onScanCamera = {
                showQrSourceDialog = false;
                val opts = ScanOptions().apply {
                    setPrompt(
                        SadaStrings.tr(
                            "امسح رمز QR لإضافة صديق أو مجموعة",
                            "Scan QR to add friend or group"
                        )
                    ); setBeepEnabled(true); setOrientationLocked(false)
                }; qrScanLauncher.launch(opts)
            },
            onImportImage = { showQrSourceDialog = false; qrImagePickerLauncher.launch("image/*") })
    }
    if (showMyQrDialog) {
        MyQrDialog(context = context, myId = myId, onDismiss = { showMyQrDialog = false })
    }



    if (showAddChatDialog) {
        var addChatError by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = { showAddChatDialog = false },
            title = {
                Text(
                    if (createGroupMode) SadaStrings.tr(
                        "إنشاء مجموعة مشفرة",
                        "New Encrypted Group"
                    ) else SadaStrings.tr("محادثة جديدة", "New Chat"), fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    val fieldColors = TextFieldDefaults.colors(
                        focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.78f),
                        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant.copy(
                            alpha = 0.55f
                        ),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent
                    )
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (!createGroupMode) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                    .clickable { createGroupMode = false; addChatError = null }) {
                                Box(
                                    Modifier.padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        SadaStrings.tr("شخص", "Person"),
                                        color = if (!createGroupMode) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = if (createGroupMode) MaterialTheme.colorScheme.primary else Color.Transparent,
                                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                                    .clickable { createGroupMode = true; addChatError = null }) {
                                Box(
                                    Modifier.padding(vertical = 9.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        SadaStrings.tr("مجموعة", "Group"),
                                        color = if (createGroupMode) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                }
                            }
                        }
                    }
                    if (createGroupMode) {
                        TextField(
                            value = newGroupNameInput,
                            onValueChange = { newGroupNameInput = it; addChatError = null },
                            placeholder = {
                                Text(
                                    SadaStrings.tr(
                                        "اسم المجموعة (مثال: العائلة)",
                                        "Group name (e.g. Family)"
                                    )
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        TextField(
                            value = newPeerIdInput,
                            onValueChange = { newPeerIdInput = it.trim(); addChatError = null },
                            placeholder = {
                                Text(
                                    SadaStrings.tr(
                                        "كود الدعوة الكامل (DC-...:key)",
                                        "Full invite code (DC-...:key)"
                                    )
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                        TextField(
                            value = newPeerNickInput,
                            onValueChange = { newPeerNickInput = it },
                            placeholder = {
                                Text(
                                    SadaStrings.tr(
                                        "الاسم المستعار (اختياري)",
                                        "Nickname (optional)"
                                    )
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            colors = fieldColors,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    addChatError?.let { err ->
                        Text(
                            err,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = Color.White
                    ),
                    onClick = {
                        if (createGroupMode) {
                            if (newGroupNameInput.isNotBlank()) {
                                val gid = ChatRepository.createGroup(context, newGroupNameInput)
                                if (gid.isNotBlank()) {
                                    activeChatId = gid
                                }
                                showAddChatDialog = false
                                newGroupNameInput = ""
                            } else {
                                addChatError = SadaStrings.tr(
                                    "أدخل اسم المجموعة أولاً",
                                    "Enter a group name first"
                                )
                            }
                        } else {
                            val rawIn = newPeerIdInput.trim()
                            if (rawIn.startsWith("GRP|")) {
                                ChatRepository.joinGroupFromCode(context, rawIn)
                                    ?.let { activeChatId = it }
                                showAddChatDialog = false
                                newPeerIdInput = ""
                                return@Button
                            }
                            val splitIdx = rawIn.indexOf(':')
                            val clean =
                                (if (splitIdx > 0) rawIn.substring(0, splitIdx) else rawIn).trim()
                                    .uppercase()
                            if (!clean.startsWith("DC-")) {
                                addChatError = SadaStrings.tr(
                                    "أدخل كود دعوة صحيح يبدأ بـ DC-",
                                    "Enter a valid invite code starting with DC-"
                                )
                                return@Button
                            }
                            val alreadyHasKeys = HardwareKeystore.getPeerPublicKey(
                                context,
                                clean
                            ) != null && HardwareKeystore.getPeerEdKey(context, clean) != null
                            val keyOk = if (splitIdx > 0) {
                                val kp = rawIn.substring(splitIdx + 1).trim().split(".", limit = 2)
                                val xPk =
                                    runCatching { Base64.decode(kp[0], Base64.NO_WRAP) }.getOrNull()
                                val edPk = kp.getOrNull(1)?.let {
                                    runCatching {
                                        Base64.decode(
                                            it,
                                            Base64.NO_WRAP
                                        )
                                    }.getOrNull()
                                }
                                xPk != null && edPk != null && HardwareKeystore.savePeerKeysV5(
                                    context,
                                    clean,
                                    xPk,
                                    edPk
                                )
                            } else alreadyHasKeys
                            if (!keyOk) {
                                addChatError = if (splitIdx <= 0) {
                                    SadaStrings.tr(
                                        "هذا الرقم بدون مفاتيح التشفير — اطلب «مشاركة جهة الاتصال» أو امسح كود الـ QR",
                                        "Missing encryption keys — ask for a Share Contact code or scan QR"
                                    )
                                } else {
                                    SadaStrings.tr(
                                        "الكود غير صالح أو يختلف عن المفتاح المثبّت مسبقاً",
                                        "Invalid code or conflicts with pinned key"
                                    )
                                }
                            } else {
                                ChatRepository.savePeer(context, clean)
                                if (newPeerNickInput.isNotBlank()) ChatRepository.setNickname(
                                    context,
                                    clean,
                                    newPeerNickInput
                                )
                                activeChatId = clean
                                showAddChatDialog = false
                                newPeerIdInput = ""
                                newPeerNickInput = ""
                            }
                        }
                    }
                ) {
                    Text(
                        if (createGroupMode) SadaStrings.tr("إنشاء", "Create") else SadaStrings.tr(
                            "بدء",
                            "Start"
                        ), color = Color.White, fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    showAddChatDialog = false
                }) { Text(SadaStrings.current().cancel) }
            }
        )
    }

    renameTargetId?.let { target ->
        AlertDialog(
            onDismissRequest = { renameTargetId = null },
            title = { Text(SadaStrings.tr("تعديل الاسم المستعار", "Edit Nickname")) },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = {
                        Text(
                            SadaStrings.tr(
                                "الاسم المستعار لـ $target",
                                "Nickname for $target"
                            )
                        )
                    },
                    singleLine = true
                )
            },
            confirmButton = {
                Button(onClick = {
                    ChatRepository.setNickname(context, target, renameInput)
                    renameTargetId = null
                }) { Text(SadaStrings.tr("حفظ", "Save")) }
            },
            dismissButton = {
                TextButton(onClick = {
                    renameTargetId = null
                }) { Text(SadaStrings.current().cancel) }
            }
        )
    }

    val editingMsgTargetState = remember { mutableStateOf<com.desertcomm.core.ChatMessage?>(null) };
    var editingMsgTarget by editingMsgTargetState
    editingMsgTarget?.let { emsg ->
        val chatIdNow = activeChatId
        if (chatIdNow != null) {
            AlertDialog(
                onDismissRequest = { editingMsgTarget = null },
                title = {
                    Text(
                        SadaStrings.tr("تعديل الرسالة", "Edit Message"),
                        fontWeight = FontWeight.Bold
                    )
                },
                text = {
                    OutlinedTextField(
                        value = editMsgInput,
                        onValueChange = { editMsgInput = it },
                        label = { Text(SadaStrings.tr("النص الجديد", "New text")) },
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    Button(
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = Color.White
                        ),
                        onClick = {
                            ChatRepository.editSentMessage(
                                context,
                                chatIdNow,
                                emsg.uid,
                                editMsgInput,
                                sendMode
                            )
                            editingMsgTarget = null
                        }
                    ) {
                        Text(
                            SadaStrings.tr("حفظ", "Save"),
                            color = Color.White,
                            fontWeight = FontWeight.Bold
                        )
                    }
                },
                dismissButton = {
                    TextButton(onClick = { editingMsgTarget = null }) {
                        Text(
                            SadaStrings.current().cancel
                        )
                    }
                }
            )
        }
    }
    forwardMsgContent?.let { contentToForward ->
        AlertDialog(
            onDismissRequest = { forwardMsgContent = null },
            title = { Text(SadaStrings.tr("إعادة توجيه إلى...", "Forward to...")) },
            text = {
                if (allChatIds.isEmpty()) {
                    Text(SadaStrings.tr("لا توجد محادثات أخرى محفوظة.", "No other saved chats."))
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 260.dp)) {
                        items(allChatIds) { destId ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        ChatRepository.forwardMessage(
                                            context,
                                            destId,
                                            contentToForward,
                                            sendMode
                                        )
                                        BleManager.setStatus(
                                            SadaStrings.tr(
                                                "تمت إعادة التوجيه إلى ${nicknames[destId] ?: destId}",
                                                "Forwarded to ${nicknames[destId] ?: destId}"
                                            )
                                        )
                                        forwardMsgContent = null
                                    }
                                    .padding(vertical = 10.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier.size(36.dp).clip(CircleShape)
                                        .background(avatarBrushFor(destId)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        (nicknames[destId] ?: destId).take(2),
                                        color = Color.White,
                                        style = MaterialTheme.typography.labelMedium
                                    )
                                }
                                Spacer(Modifier.width(10.dp))
                                Text(nicknames[destId] ?: destId, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(onClick = {
                    forwardMsgContent = null
                }) { Text(SadaStrings.current().cancel) }
            }
        )
    }

    if (showBatteryPrompt) {
        BatteryOptimizationDialog(context = context, onDismiss = { showBatteryPrompt = false })
    }

    SadaCallOverlay(
        callState = if (callState.callId.startsWith("ptt_")) com.desertcomm.p2p.CallUiState() else callState,
        onAccept = { SadaCallManager.acceptIncomingCall(context, sendMode) },
        onEnd = { SadaCallManager.endCall(context, sendMode) },
        onToggleMute = { SadaCallManager.toggleMute() },
        onToggleSpeaker = { SadaCallManager.toggleSpeaker(context) }
    )

    if (showBackupDialog) {
        EncryptedBackupDialog(
            onExport = { pwd ->
                showBackupDialog = false
                Thread {
                    EncryptedBackupManager.exportEncryptedBackup(context, pwd)
                        .onFailure { err ->
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                android.widget.Toast.makeText(
                                    context,
                                    "فشل التصدير: ${err.message}",
                                    android.widget.Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                }.start()
            },
            onPickRestoreFile = { pwd ->
                backupRestorePassword = pwd
                showBackupDialog = false
                backupRestoreLauncher.launch("*/*")
            },
            onDismiss = { showBackupDialog = false }
        )
    }

    if (showPttDialog && activeChatId != null) {
        val targetChat = activeChatId!!
        val targetName = nicknames[targetChat] ?: targetChat
        LaunchedEffect(targetChat) {
            SadaCallManager.openLivePttChannel(context, myId, targetChat)
        }
        androidx.compose.runtime.DisposableEffect(targetChat) {
            onDispose { SadaCallManager.closeLivePttChannel() }
        }
        WalkieTalkieDialog(
            peerName = targetName,
            isTalking = livePttState.isTransmitting,
            isReceiving = livePttState.isReceiving,
            onPressStart = { SadaCallManager.startPttHold(context) },
            onPressEnd = { SadaCallManager.stopPttHoldAndSend(context, targetChat, sendMode) },
            onDismiss = {
                SadaCallManager.closeLivePttChannel()
                showPttDialog = false
            }
        )
    }

    if (showSafetyDialog && activeChatId != null) {
        val targetChat = activeChatId!!
        val targetName = nicknames[targetChat] ?: targetChat
        val snInfo = remember(targetChat, safetyRefreshTick) {
            SafetyNumberHelper.compute(
                context,
                myId,
                targetChat
            )
        }
        SafetyNumberDialog(
            peerName = targetName,
            info = snInfo,
            onToggleVerify = {
                SafetyNumberHelper.setPeerVerified(context, targetChat, !snInfo.isVerified)
                safetyRefreshTick++
                android.widget.Toast.makeText(
                    context,
                    if (!snInfo.isVerified) SadaStrings.tr(
                        "تم توثيق $targetName ✓",
                        "Verified $targetName ✓"
                    ) else SadaStrings.tr("تم إلغاء التوثيق", "Verification removed"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onCopy = {
                val cm = context.getSystemService(ClipboardManager::class.java)
                val clip = ClipData.newPlainText(
                    "SafetyNumber",
                    snInfo.formattedDigits
                ); if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                clip.description.extras = android.os.PersistableBundle()
                    .apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
            }; cm?.setPrimaryClip(clip)
                android.widget.Toast.makeText(
                    context,
                    SadaStrings.tr("تم نسخ رقم الأمان", "Safety number copied"),
                    android.widget.Toast.LENGTH_SHORT
                ).show()
            },
            onDismiss = { showSafetyDialog = false }
        )
    }

    if (showMeshDiagDialog) {
        MeshDiagnosticsDialog(
            myId = myId,
            bleStateLabel = bleState.name,
            nearbyPeersCount = peers.size,
            wifiDirectConnected = wfdConnectedState,
            dtnQueuedCount = dtnQueued,
            connectedRelays = connectedRelays,
            onDismiss = { showMeshDiagDialog = false }
        )
    }

    if (showRelayDialog) {
        RelayConstellationDialog(
            relayStatuses = relayStatuses,
            onAddRelay = { url -> OnlineBlindRelay.addCustomRelay(url) },
            onDismiss = { showRelayDialog = false }
        )
    }

    if (fullScreenImageB64 != null || fullScreenImageFile != null) {
        val bmp = remember(fullScreenImageB64, fullScreenImageFile) {
            when {
                fullScreenImageFile != null -> runCatching {
                    fullScreenImageFile!!.takeIf { it.length() in 1..(25L * 1024L * 1024L) }
                        ?.let { ImageHelper.decodeSafeBitmap(it.readBytes()) }
                }.getOrNull()

                fullScreenImageB64 != null -> ImageHelper.decodeBase64ToBitmap(fullScreenImageB64!!)
                else -> null
            }
        }
        Dialog(
            onDismissRequest = { fullScreenImageB64 = null; fullScreenImageFile = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            var zoomScale by remember { mutableStateOf(1f) }
            var panX by remember { mutableStateOf(0f) }
            var panY by remember { mutableStateOf(0f) }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            val newScale = (zoomScale * zoom).coerceIn(1f, 4f)
                            zoomScale = newScale
                            if (newScale > 1f) {
                                panX += pan.x
                                panY += pan.y
                            } else {
                                panX = 0f; panY = 0f
                            }
                        }
                    }
            ) {
                if (bmp != null) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = "صورة كاملة",
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = panX,
                                translationY = panY
                            ),
                        contentScale = ContentScale.Fit
                    )
                }
                Row(
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (bmp != null) {
                        IconButton(
                            onClick = {
                                val f = fullScreenImageFile
                                if (f != null) MediaActionsHelper.saveToDownloads(context, f)
                                else MediaActionsHelper.saveBitmapToDownloads(context, bmp)
                            },
                            modifier = Modifier.size(42.dp).clip(CircleShape)
                                .background(Color.Black.copy(alpha = 0.6f))
                        ) {
                            Icon(
                                Icons.Filled.Download,
                                contentDescription = "حفظ",
                                tint = Color.White
                            )
                        }
                    }
                    IconButton(
                        onClick = { fullScreenImageB64 = null; fullScreenImageFile = null },
                        modifier = Modifier.size(42.dp).clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.6f))
                    ) {
                        Icon(Icons.Filled.Close, contentDescription = "إغلاق", tint = Color.White)
                    }
                }
            }
        }
    }

    pendingImageUri?.let { uri ->
        val previewBmp = remember(uri) {
            runCatching {
                ImageHelper.readUriBounded(context, uri)?.let { ImageHelper.decodeSafeBitmap(it) }
            }.getOrNull()
        }
        Dialog(
            onDismissRequest = { pendingImageUri = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                if (previewBmp != null) {
                    Image(
                        bitmap = previewBmp.asImageBitmap(),
                        contentDescription = "معاينة الصورة",
                        modifier = Modifier.fillMaxSize().padding(bottom = 84.dp),
                        contentScale = ContentScale.Fit
                    )
                }
                IconButton(
                    onClick = { pendingImageUri = null },
                    modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(14.dp)
                        .size(42.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
                ) {
                    Icon(Icons.Filled.Close, contentDescription = "إلغاء", tint = Color.White)
                }
                Row(
                    modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding()
                        .fillMaxWidth().background(Color.Black.copy(alpha = 0.78f))
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        if (isOnlineUnlimited) SadaStrings.tr(
                            "إرسال بدقة عالية HD (مشفر)",
                            "Send HD (Encrypted)"
                        ) else SadaStrings.tr("إرسال مضغوط للراديو", "Send Compressed (Off-Grid)"),
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Button(
                        onClick = {
                            val chat = activeChatId
                            val selected = uri
                            pendingImageUri = null
                            if (chat != null) {
                                Thread {
                                    if (isOnlineUnlimited) {
                                        runCatching {
                                            val rawBmp =
                                                ImageHelper.readUriBounded(context, selected)
                                                    ?.let { ImageHelper.decodeSafeBitmap(it) }
                                                    ?: error("تعذر فتح الصورة")
                                            val maxDim = 1600
                                            val scale = minOf(
                                                1f,
                                                maxDim.toFloat() / maxOf(
                                                    rawBmp.width,
                                                    rawBmp.height
                                                ).coerceAtLeast(1)
                                            )
                                            val finalBmp = if (scale < 1f) {
                                                android.graphics.Bitmap.createScaledBitmap(
                                                    rawBmp,
                                                    (rawBmp.width * scale).toInt().coerceAtLeast(1),
                                                    (rawBmp.height * scale).toInt()
                                                        .coerceAtLeast(1),
                                                    true
                                                )
                                            } else rawBmp
                                            val out = java.io.ByteArrayOutputStream()
                                            finalBmp.compress(
                                                android.graphics.Bitmap.CompressFormat.JPEG,
                                                85,
                                                out
                                            )
                                            val bytes = out.toByteArray()
                                            ChatRepository.sendOnlineEncryptedMedia(
                                                context,
                                                chat,
                                                "HDIMG",
                                                bytes,
                                                "photo_${System.currentTimeMillis()}.jpg",
                                                sendMode
                                            )
                                        }.onFailure { err ->
                                            android.os.Handler(android.os.Looper.getMainLooper())
                                                .post {
                                                    android.widget.Toast.makeText(
                                                        context,
                                                        "فشل إرسال الصورة: ${err.message}",
                                                        android.widget.Toast.LENGTH_LONG
                                                    ).show()
                                                }
                                        }
                                    } else {
                                        ImageHelper.compressUriToBase64(context, selected)
                                            .onSuccess { b64 ->
                                                ChatRepository.sendImageBase64(
                                                    context,
                                                    chat,
                                                    b64,
                                                    sendMode
                                                )
                                            }
                                            .onFailure { err ->
                                                android.os.Handler(android.os.Looper.getMainLooper())
                                                    .post {
                                                        android.widget.Toast.makeText(
                                                            context,
                                                            "فشل ضغط الصورة: ${err.message}",
                                                            android.widget.Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                            }
                                    }
                                }.start()
                            }
                        }
                    ) {
                        Icon(
                            Icons.AutoMirrored.Filled.Send,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(SadaStrings.current().send)
                    }
                }
            }
        }
    }

    // ===================== الشاشات =====================
    val currentChat = activeChatId
    if (currentChat == null) {
        HomeScreen(
            context = context,
            homeTab = homeTab,
            onHomeTabChange = { homeTab = it },
            showSearchBar = showSearchBar,
            onToggleSearchBar = {
                showSearchBar = !showSearchBar; if (!showSearchBar) searchQuery = ""
            },
            searchQuery = searchQuery,
            onSearchQueryChange = { searchQuery = it },
            allChatIds = allChatIds,
            hiddenChats = hiddenChats,
            savedPeers = savedPeers,
            nicknames = nicknames,
            groups = groups,
            peerProfileNames = peerProfileNames,
            chatLastActivity = chatLastActivity,
            conversations = conversations,
            unreadCounts = unreadCounts,
            blockedPeers = blockedPeers,
            nearbyPeerIds = peers.map { it.id }.toSet(),
            onlineConnected = onlineConnected,
            connectedRelays = connectedRelays,
            onOpenRelayDialog = { showRelayDialog = true },
            onOpenMyQr = { showMyQrDialog = true },
            onOpenQrScanner = { showQrSourceDialog = true },
            onOpenSettings = { showSettingsDialog = true },
            onOpenAddChat = { showAddChatDialog = true },
            onOpenChat = { activeChatId = it },
            onConnectNearbyPeer = { id ->
                val np =
                    peers.firstOrNull { it.id == id }; if (np != null && !isSecure && bleState != BleState.CONNECTING) BleManager.connectToDevice(
                context,
                np.device
            )
            }
        )
    } else {
        ChatScreen(
            context = context,
            currentChat = currentChat,
            isDarkMode = isDarkMode,
            myId = myId,
            conversations = conversations,
            savedPeers = savedPeers,
            nicknames = nicknames,
            peerProfileNames = peerProfileNames,
            blockedPeers = blockedPeers,
            groups = groups,
            onlineConnected = onlineConnected,
            connectedRelays = connectedRelays,
            isOnlineUnlimited = isOnlineUnlimited,
            peers = peers,
            isSecure = isSecure,
            displayStatus = displayStatus,
            activeChatIdState = activeChatIdState,
            showChatInfoDialogState = showChatInfoDialogState,
            confirmChatActionState = confirmChatActionState,
            showSafetyDialogState = showSafetyDialogState,
            showPttDialogState = showPttDialogState,
            sendModeState = sendModeState,
            isRecordingState = isRecordingState,
            recordSecondsState = recordSecondsState,
            renameTargetIdState = renameTargetIdState,
            renameInputState = renameInputState,
            editMsgInputState = editMsgInputState,
            editingMsgTargetState = editingMsgTargetState,
            forwardMsgContentState = forwardMsgContentState,
            fullScreenImageB64State = fullScreenImageB64State,
            showAttachMenuState = showAttachMenuState,
            showEmojiPickerState = showEmojiPickerState,
            onLaunchImagePicker = { imagePickerLauncher.launch("image/*") },
            onLaunchMediaPicker = { mediaFilePickerLauncher.launch("*/*") }
        )
    }
}
