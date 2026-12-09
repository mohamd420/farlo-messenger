package com.desertcomm.ui.screens

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.desertcomm.core.ChatMessage
import com.desertcomm.core.ChatRepository
import com.desertcomm.core.ImageHelper
import com.desertcomm.ui.SadaPulsePill
import com.desertcomm.ui.SadaStrings
import com.desertcomm.ui.avatarBrushFor
import kotlinx.coroutines.launch

@Composable
internal fun HomeScreen(
    context: Context,
    homeTab: Int,
    onHomeTabChange: (Int) -> Unit,
    showSearchBar: Boolean,
    onToggleSearchBar: () -> Unit,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    allChatIds: Collection<String>,
    hiddenChats: Set<String>,
    savedPeers: List<String>,
    nicknames: Map<String, String>,
    groups: Map<String, String>,
    peerProfileNames: Map<String, String>,
    chatLastActivity: Map<String, Long>,
    conversations: Map<String, List<ChatMessage>>,
    unreadCounts: Map<String, Int>,
    blockedPeers: Set<String>,
    nearbyPeerIds: Set<String>,
    onlineConnected: Boolean,
    connectedRelays: Int,
    onOpenRelayDialog: () -> Unit,
    onOpenMyQr: () -> Unit,
    onOpenQrScanner: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenAddChat: () -> Unit,
    onOpenChat: (String) -> Unit,
    onConnectNearbyPeer: (String) -> Unit
) {
    LaunchedEffect(Unit) { ChatRepository.ensureProfilesLoaded(context) }
    val homeAvatars by ChatRepository.peerAvatars.collectAsState()
    val homeLastSeen by ChatRepository.peerLastSeenMs.collectAsState()
    val pagerScope = rememberCoroutineScope()
    val pagerState = rememberPagerState(initialPage = homeTab, pageCount = { 2 })
    LaunchedEffect(pagerState.currentPage) { onHomeTabChange(pagerState.currentPage) }

    val filteredChats = allChatIds.filter { id ->
        if (hiddenChats.contains(id.uppercase())) return@filter false
        if (id.startsWith("DC-") && id.length < 35 && !savedPeers.contains(id)) return@filter false
        val q = searchQuery.trim()
        val pName = peerProfileNames[id.uppercase()]
        q.isEmpty() || id.contains(q, ignoreCase = true) || (nicknames[id]?.contains(
            q,
            ignoreCase = true
        ) == true) || (pName?.contains(q, ignoreCase = true) == true)
    }.sortedWith(
        compareByDescending<String> { chatLastActivity[it] ?: 0L }
            .thenByDescending { conversations[it]?.lastOrNull()?.timeText ?: "" }
    )
    val contactsList = savedPeers.filter { id ->
        if (id.startsWith("GRP-")) return@filter false
        val q = searchQuery.trim()
        val pName = peerProfileNames[id.uppercase()]
        q.isEmpty() || id.contains(q, ignoreCase = true) || (nicknames[id]?.contains(
            q,
            ignoreCase = true
        ) == true) || (pName?.contains(q, ignoreCase = true) == true)
    }.sortedBy { (nicknames[it] ?: peerProfileNames[it.uppercase()] ?: it).lowercase() }

    Scaffold(
        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(),
        topBar = {
            Surface(color = MaterialTheme.colorScheme.surface, shadowElevation = 4.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            val activeLangCode by SadaStrings.langOverride.collectAsState()
                            val t = SadaStrings.current(activeLangCode)
                            val unreadChats = unreadCounts.count { it.value > 0 }
                            Text(
                                if (unreadChats > 0) "${t.appTitle} ($unreadChats)" else t.appTitle,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                            SadaPulsePill(
                                onlineConnected = onlineConnected,
                                connectedRelays = connectedRelays,
                                onClick = onOpenRelayDialog
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Surface(
                                onClick = onToggleSearchBar,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.Search,
                                        contentDescription = "بحث",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Surface(
                                onClick = onOpenMyQr,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.16f),
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.QrCode2,
                                        contentDescription = "بطاقتي QR",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            Surface(
                                onClick = onOpenQrScanner,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.QrCodeScanner,
                                        contentDescription = "مسح QR",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                            Surface(
                                onClick = onOpenSettings,
                                shape = CircleShape,
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                modifier = Modifier.size(38.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Filled.Settings,
                                        contentDescription = "الإعدادات",
                                        modifier = Modifier.size(20.dp),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                    if (showSearchBar) {
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            placeholder = {
                                Text(
                                    SadaStrings.tr(
                                        "ابحث بالاسم أو الرقم...",
                                        "Search by name or ID..."
                                    )
                                )
                            },
                            singleLine = true,
                            shape = RoundedCornerShape(24.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onOpenAddChat,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = Color.White,
                shape = RoundedCornerShape(18.dp),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = {
                    Text(
                        SadaStrings.tr("محادثة جديدة", "New Chat"),
                        fontWeight = FontWeight.Bold
                    )
                })
        }
    ) { padding ->
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            TabRow(
                selectedTabIndex = pagerState.currentPage,
                containerColor = MaterialTheme.colorScheme.surface
            ) {
                Tab(
                    selected = pagerState.currentPage == 0,
                    onClick = { pagerScope.launch { pagerState.animateScrollToPage(0) } },
                    text = {
                        Text(
                            SadaStrings.tr(
                                "الدردشات (${filteredChats.size})",
                                "Chats (${filteredChats.size})"
                            ), fontWeight = FontWeight.SemiBold
                        )
                    })
                Tab(
                    selected = pagerState.currentPage == 1,
                    onClick = { pagerScope.launch { pagerState.animateScrollToPage(1) } },
                    text = {
                        Text(
                            SadaStrings.tr(
                                "جهات الاتصال (${contactsList.size})",
                                "Contacts (${contactsList.size})"
                            ), fontWeight = FontWeight.SemiBold
                        )
                    })
            }
            HorizontalPager(state = pagerState, modifier = Modifier.fillMaxSize()) { page ->
                if (page == 1) {
                    if (contactsList.isEmpty()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(24.dp)
                            ) {
                                Text(
                                    SadaStrings.tr(
                                        "لا توجد جهات اتصال محفوظة بعد",
                                        "No saved contacts yet"
                                    ),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    SadaStrings.tr(
                                        "امسح رمز QR أو اضغط محادثة جديدة لإضافة صديق",
                                        "Scan a QR code or tap New Chat to add a friend"
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline
                                )
                            }
                        }
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(contactsList, key = { "contact_$it" }) { peerId ->
                                val cName =
                                    nicknames[peerId] ?: peerProfileNames[peerId.uppercase()]
                                    ?: peerId
                                val cAv = homeAvatars[peerId.uppercase()]
                                val cBmp = remember(cAv) {
                                    if (!cAv.isNullOrEmpty()) ImageHelper.decodeBase64ToBitmap(cAv) else null
                                }
                                val cSeen =
                                    ChatRepository.formatLastSeen(homeLastSeen[peerId.uppercase()])
                                Row(
                                    modifier = Modifier.fillMaxWidth().clickable {
                                        ChatRepository.unhideChat(
                                            context,
                                            peerId
                                        ); onOpenChat(peerId)
                                    }.padding(horizontal = 16.dp, vertical = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier.size(46.dp).clip(CircleShape)
                                            .background(avatarBrushFor(peerId)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (cBmp != null) Image(
                                            bitmap = cBmp.asImageBitmap(),
                                            contentDescription = cName,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                        else Text(
                                            cName.take(2),
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    Spacer(Modifier.width(12.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            cName,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            cSeen ?: "${peerId.take(18)}...",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    IconButton(onClick = {
                                        ChatRepository.removeContactPermanently(
                                            context,
                                            peerId
                                        ); Toast.makeText(
                                        context,
                                        SadaStrings.tr("تم حذف جهة الاتصال", "Contact removed"),
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    }) {
                                        Icon(
                                            Icons.Filled.Delete,
                                            contentDescription = SadaStrings.tr(
                                                "حذف جهة الاتصال",
                                                "Remove Contact"
                                            ),
                                            tint = MaterialTheme.colorScheme.error
                                        )
                                    }
                                }
                                HorizontalDivider(
                                    thickness = 0.5.dp,
                                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                                )
                            }
                        }
                    }
                } else if (filteredChats.isEmpty()) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(
                                SadaStrings.current().noChats,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                SadaStrings.tr(
                                    "امسح رمز QR لصديقك أو اضغط محادثة جديدة للبدء",
                                    "Scan a friend's QR code or tap New Chat to start"
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(filteredChats, key = { it }) { chatId ->
                            val alias = nicknames[chatId]
                            val displayName =
                                if (chatId.startsWith("GRP-")) (groups[chatId] ?: alias
                                ?: chatId) else (alias ?: peerProfileNames[chatId.uppercase()]
                                ?: chatId)
                            val avB64 = homeAvatars[chatId.uppercase()]
                            val avBmp = remember(avB64) {
                                if (!avB64.isNullOrEmpty()) ImageHelper.decodeBase64ToBitmap(avB64) else null
                            }
                            val lastObj = conversations[chatId]?.lastOrNull()
                            val preview = when {
                                lastObj == null -> SadaStrings.tr(
                                    "محادثة مشفرة من طرف لطرف",
                                    "End-to-end encrypted chat"
                                )

                                lastObj.text.startsWith("VOICE:") || lastObj.text.startsWith("HDVOICE|") -> SadaStrings.tr(
                                    "🎤 رسالة صوتية",
                                    "🎤 Voice message"
                                )

                                lastObj.text.startsWith("IMG:") || lastObj.text.startsWith("HDIMG|") -> SadaStrings.tr(
                                    "📷 صورة",
                                    "📷 Photo"
                                )

                                lastObj.text.startsWith("FILE|") || lastObj.text.startsWith("VIDEO|") -> SadaStrings.tr(
                                    "📎 ملف",
                                    "📎 File"
                                )

                                lastObj.text.startsWith("LOC:") -> SadaStrings.tr(
                                    "📍 موقع جغرافي",
                                    "📍 Location"
                                )

                                else -> lastObj.text
                            }
                            val isNearby = nearbyPeerIds.contains(chatId)
                            val isOnlineNow =
                                homeLastSeen[chatId.uppercase()]?.let { System.currentTimeMillis() - it < 90_000L } == true
                            val isBlocked = blockedPeers.contains(chatId.uppercase())
                            Row(
                                modifier = Modifier.fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surface).clickable {
                                    onOpenChat(chatId); if (isNearby) onConnectNearbyPeer(chatId)
                                }.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(modifier = Modifier.size(52.dp)) {
                                    Box(
                                        modifier = Modifier.fillMaxSize().clip(CircleShape)
                                            .background(avatarBrushFor(chatId)),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (avBmp != null) Image(
                                            bitmap = avBmp.asImageBitmap(),
                                            contentDescription = displayName,
                                            modifier = Modifier.fillMaxSize(),
                                            contentScale = ContentScale.Crop
                                        )
                                        else Text(
                                            displayName.take(2),
                                            color = Color.White,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    if (isNearby || isOnlineNow) {
                                        Box(
                                            modifier = Modifier.size(14.dp)
                                                .align(Alignment.BottomEnd).clip(CircleShape)
                                                .background(MaterialTheme.colorScheme.surface)
                                                .padding(2.dp).clip(CircleShape)
                                                .background(Color(0xFF34D399))
                                        )
                                    }
                                }
                                Spacer(Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    val isMsgRequest =
                                        !chatId.startsWith("GRP-") && savedPeers.none {
                                            it.equals(
                                                chatId,
                                                ignoreCase = true
                                            )
                                        }
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Text(
                                                displayName + if (isBlocked) SadaStrings.tr(
                                                    " (محظور)",
                                                    " (Blocked)"
                                                ) else "",
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            if (isMsgRequest) Surface(
                                                shape = RoundedCornerShape(6.dp),
                                                color = Color(0xFFF59E0B).copy(alpha = 0.2f)
                                            ) {
                                                Text(
                                                    SadaStrings.tr("طلب مراسلة", "Request"),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color(0xFFF59E0B),
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(
                                                        horizontal = 5.dp,
                                                        vertical = 1.dp
                                                    )
                                                )
                                            }
                                        }
                                        if (lastObj != null) Text(
                                            lastObj.timeText,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    val unread = unreadCounts.entries.firstOrNull {
                                        it.key.equals(
                                            chatId,
                                            ignoreCase = true
                                        )
                                    }?.value ?: 0
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            preview,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (unread > 0) {
                                            Spacer(Modifier.width(8.dp))
                                            Box(
                                                modifier = Modifier.defaultMinSize(
                                                    minWidth = 22.dp,
                                                    minHeight = 22.dp
                                                ).clip(CircleShape)
                                                    .background(MaterialTheme.colorScheme.primary)
                                                    .padding(horizontal = 6.dp, vertical = 2.dp),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Text(
                                                    unread.toString(),
                                                    color = Color.White,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    fontWeight = FontWeight.Bold
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            HorizontalDivider(
                                thickness = 0.5.dp,
                                color = MaterialTheme.colorScheme.outline.copy(alpha = 0.14f)
                            )
                        }
                    }
                }
            }
        }
    }
}
