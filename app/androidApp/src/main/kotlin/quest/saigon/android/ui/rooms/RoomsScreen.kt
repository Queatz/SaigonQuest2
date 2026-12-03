package quest.saigon.android.ui.rooms

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import android.widget.Toast
import quest.saigon.AppRoute
import quest.saigon.Copy
import quest.saigon.Limits
import quest.saigon.Language
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.theme.SaigonBrushes
import quest.saigon.android.ui.components.LinkifiedText
import quest.saigon.android.ui.components.AndroidIntents
import quest.saigon.android.ui.components.SaigonIconButton
import quest.saigon.android.ui.components.SaigonDialog
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonTextButton
import quest.saigon.android.ui.components.SaigonTextField
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.model.RoomActionDto
import quest.saigon.shared.model.RoomMemberDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.store.RoomsStore
import kotlin.math.absoluteValue

@Composable
fun RoomsScreen(
    roomId: String,
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onRequireAuth: () -> Unit,
    onBack: () -> Unit,
) {
    val sessionState by shared.session.state.collectAsState()
    val roomsState by shared.rooms.state.collectAsState()
    val lang = sessionState.language
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val roomHowToPreferences = remember(context) { context.getSharedPreferences("room_how_to", 0) }
    var showRoomHowTo by remember { mutableStateOf(false) }
    var selectedUserIds by remember(roomId) { mutableStateOf(emptySet<String>()) }
    var selectedActionIds by remember(roomId) { mutableStateOf(emptySet<String>()) }
    var startingChat by remember { mutableStateOf(false) }
    var chatError by remember { mutableStateOf<String?>(null) }
    var showAddActionDialog by remember { mutableStateOf(false) }
    var editingMemberName by remember { mutableStateOf(false) }
    var memberNameText by remember { mutableStateOf("") }
    var roomPositioned by remember(roomId) {
        mutableStateOf(roomId.isBlank() || roomsState.rooms.any { it.id == roomId })
    }

    val initialRoomPage = roomsState.rooms.indexOfFirst { it.id == roomId }.coerceAtLeast(0)
    val pagerState = rememberPagerState(
        initialPage = initialRoomPage,
        pageCount = { roomsState.rooms.size.coerceAtLeast(1) },
    )
    val currentRoom = roomsState.rooms.getOrNull(pagerState.currentPage)
    var roomMessageText by remember(roomId) { mutableStateOf("") }

    fun sendRoomMessage() {
        val room = currentRoom ?: return
        val text = roomMessageText.trim()
        if (text.isEmpty() || room.id in roomsState.mutatingRoomIds || roomsState.sendingRoomMessageId == room.id) return
        if (sessionState.me == null) {
            onRequireAuth()
            return
        }
        scope.launch {
            if (shared.rooms.say(room.id, text)) {
                roomMessageText = ""
                Toast.makeText(context, Copy.text(lang, "roomMessageSent"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(roomPositioned, currentRoom?.id, sessionState.me?.id) {
        showRoomHowTo = roomPositioned && currentRoom != null && !roomHowToPreferences.getBoolean("seen", false)
    }

    LaunchedEffect(roomId) {
        selectedUserIds = emptySet()
        selectedActionIds = emptySet()
        shared.rooms.loadFirst(roomId.takeIf { it.isNotBlank() })
    }

    LaunchedEffect(roomId, roomsState.rooms.map { it.id }) {
        if (roomId.isBlank()) {
            roomPositioned = true
            return@LaunchedEffect
        }
        val targetPage = roomsState.rooms.indexOfFirst { it.id == roomId }
        if (targetPage >= 0) {
            if (pagerState.currentPage != targetPage) pagerState.scrollToPage(targetPage)
            roomPositioned = true
        }
    }

    LaunchedEffect(currentRoom?.id) {
        selectedUserIds = emptySet()
        selectedActionIds = emptySet()
        chatError = null
        currentRoom?.let { shared.rooms.getRoom(it.id) }
    }

    LaunchedEffect(currentRoom?.id, currentRoom?.photoUrl, currentRoom?.photoBlocked) {
        val room = currentRoom ?: return@LaunchedEffect
        if (!room.photoUrl.isNullOrBlank() || room.photoBlocked) return@LaunchedEffect
        while (true) {
            delay(4_000L)
            val refreshed = shared.rooms.getRoom(room.id) ?: return@LaunchedEffect
            if (!refreshed.photoUrl.isNullOrBlank() || refreshed.photoBlocked) return@LaunchedEffect
        }
    }

    LaunchedEffect(pagerState.currentPage, roomsState.rooms.size) {
        shared.rooms.loadMoreIfNeeded(pagerState.currentPage)
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (roomsState.rooms.isNotEmpty() && roomPositioned) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                key = { index -> roomsState.rooms.getOrNull(index)?.id ?: "room_page_$index" },
            ) { page ->
                val room = roomsState.rooms.getOrNull(page)
                if (room != null) {
                    RoomScene(
                        room = room,
                        language = lang,
                        currentUserId = sessionState.me?.id,
                        selectedUserIds = selectedUserIds,
                        selectedActionIds = selectedActionIds,
                        canAddActions = sessionState.me?.id == room.createdBy,
                        onRenameMember = { member ->
                            memberNameText = member.name
                            editingMemberName = true
                        },
                        onTogglePerson = { id ->
                            selectedUserIds = if (id in selectedUserIds) selectedUserIds - id else selectedUserIds + id
                            chatError = null
                        },
                        onToggleAction = { id ->
                            selectedActionIds = if (id in selectedActionIds) selectedActionIds - id else selectedActionIds + id
                            chatError = null
                        },
                        onAddAction = {
                            if (room.actions.size >= Limits.ROOM_ACTION_LIMIT) {
                                chatError = Copy.text(lang, "roomActionsFull")
                            } else {
                                showAddActionDialog = true
                            }
                        },
                    )
                }
            }
        } else if (roomsState.isLoading || !roomPositioned) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.align(Alignment.Center),
                color = Color.White,
            )
        } else {
            Text(
                text = roomsState.error ?: Copy.text(lang, "noRooms"),
                color = Color.White,
                modifier = Modifier.align(Alignment.Center),
            )
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(230.dp)
                .align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent))),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(start = 16.dp, end = 16.dp, top = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                SaigonIconButton(onClick = onBack, overlay = true) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = Copy.text(lang, "back"), modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.weight(1f))
                if (roomsState.isLoadingMore) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = Color.White,
                        strokeWidth = 2.dp,
                    )
                }
                currentRoom?.let { room ->
                    SaigonIconButton(
                        onClick = { AndroidIntents.copyPathLink(context, "/rooms/${room.id}", lang) },
                        overlay = true,
                    ) {
                        Icon(Icons.Default.Link, contentDescription = Copy.text(lang, "copyLink"), modifier = Modifier.size(20.dp))
                    }
                }
            }
            Text(
                text = currentRoom?.let { RoomsStore.localizedName(it, lang) } ?: Copy.text(lang, "rooms"),
                color = Color.White,
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black, Offset(0f, 2f), 5f)),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            if (currentRoom?.joined == true) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                ) {
                    SaigonTextField(
                        value = roomMessageText,
                        onValueChange = { roomMessageText = it.take(Limits.ROOM_MESSAGE_MAX) },
                        placeholder = Copy.text(lang, "saySomethingInRoom", mapOf("name" to RoomsStore.localizedName(currentRoom, lang))),
                        enabled = roomsState.sendingRoomMessageId != currentRoom.id,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(onSend = { sendRoomMessage() }),
                        modifier = Modifier.weight(1f),
                        containerColor = Color.White.copy(alpha = 0.96f),
                    )
                    AnimatedVisibility(
                        visible = roomMessageText.isNotBlank(),
                        enter = scaleIn(animationSpec = tween(220)) + fadeIn(animationSpec = tween(180)),
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .size(46.dp)
                                .clip(CircleShape)
                                .background(tokens.accent)
                                .clickable(enabled = roomsState.sendingRoomMessageId != currentRoom.id) { sendRoomMessage() },
                        ) {
                            Text("➤", color = Color.White, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(330.dp)
                .align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.9f)))),
        )
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp),
        ) {
            if (selectedUserIds.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 2.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                        currentRoom?.members.orEmpty()
                            .filter { it.id in selectedUserIds }
                            .forEach { member -> SmallPersonAvatar(member) { onNavigate(AppRoute.User(member.id)) } }
                    }
                    Text(
                        text = "${selectedUserIds.size}",
                        color = Color.White,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 13.sp,
                    )
                }
            }
            currentRoom?.let { room ->
                val description = RoomsStore.localizedDescription(room, lang)
                if (description.isNotBlank()) {
                    LinkifiedText(
                        text = description,
                        color = Color.White,
                        style = androidx.compose.ui.text.TextStyle(
                            fontSize = 17.sp,
                            lineHeight = 22.sp,
                            shadow = Shadow(Color.Black, Offset(0f, 1f), 4f),
                        ),
                        modifier = Modifier.widthIn(max = 520.dp),
                    )
                }
            }
            chatError?.let {
                Text(it, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            }
            val isMutating = currentRoom?.id?.let { it in roomsState.mutatingRoomIds } ?: false
            val isChatSelected = selectedUserIds.isNotEmpty()
            val buttonText = when {
                isChatSelected -> Copy.text(lang, "startRoomChat")
                currentRoom?.joined == true -> Copy.text(lang, "leaveRoom")
                else -> Copy.text(lang, "enterRoom")
            }
            SaigonPrimaryButton(
                text = buttonText,
                enabled = currentRoom != null && !isMutating && !startingChat && (!isChatSelected || selectedUserIds.isNotEmpty()),
                loading = isMutating || startingChat,
                onClick = {
                    val room = currentRoom ?: return@SaigonPrimaryButton
                    if (sessionState.me == null) {
                        onRequireAuth()
                    } else if (selectedUserIds.isNotEmpty()) {
                        startingChat = true
                        scope.launch {
                            when (val result = shared.rooms.startChat(room.id, selectedUserIds.toList(), selectedActionIds.toList())) {
                                is ApiResult.Success -> onNavigate(AppRoute.Chat(result.value.id))
                                is ApiResult.Failure -> chatError = result.message
                            }
                            startingChat = false
                        }
                    } else {
                        scope.launch { shared.rooms.toggleMembership(room.id, room.joined) }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (showRoomHowTo) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.fillMaxSize(),
            ) {
                RoomHowToBubble(lang) {
                    roomHowToPreferences.edit().putBoolean("seen", true).apply()
                    showRoomHowTo = false
                }
            }
        }
    }
    if (showAddActionDialog) {
        currentRoom?.let { room ->
            RoomActionDialog(
                shared = shared,
                language = lang,
                roomId = room.id,
                onDismiss = { showAddActionDialog = false },
            )
        }
    }
    if (editingMemberName) {
        currentRoom?.let { room ->
            SaigonDialog(onDismiss = { editingMemberName = false }) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(Copy.text(lang, "roomRenameMember"), fontWeight = FontWeight.ExtraBold)
                    Text(
                        Copy.text(lang, "roomMainName", mapOf("name" to (sessionState.me?.name.orEmpty()))),
                        color = tokens.muted,
                        fontSize = 13.sp,
                    )
                    SaigonTextField(
                        value = memberNameText,
                        onValueChange = { if (it.length <= Limits.ROOM_MEMBER_NAME_MAX) memberNameText = it },
                        placeholder = Copy.text(lang, "roomNameInRoom"),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SaigonPrimaryButton(
                        text = Copy.text(lang, "saveRoomMemberName"),
                        enabled = memberNameText.isNotBlank() && room.id !in roomsState.mutatingRoomIds,
                        loading = room.id in roomsState.mutatingRoomIds,
                        onClick = {
                            scope.launch {
                                if (shared.rooms.updateMyMemberName(room.id, memberNameText.trim())) editingMemberName = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SaigonTextButton(
                        text = Copy.text(lang, "clearRoomMemberName"),
                        onClick = {
                            scope.launch {
                                if (shared.rooms.updateMyMemberName(room.id, "")) editingMemberName = false
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SaigonTextButton(
                        text = Copy.text(lang, "cancel"),
                        onClick = { editingMemberName = false },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomHowToBubble(language: Language, onDismiss: () -> Unit) {
    val tokens = LocalSaigonTokens.current
    val shape = RoundedCornerShape(22.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp)
            .clip(shape)
            .background(tokens.surface)
            .border(2.dp, tokens.line, shape)
            .padding(18.dp),
    ) {
        Box(Modifier.fillMaxWidth()) {
            Text("🏠", fontSize = 34.sp, modifier = Modifier.align(Alignment.TopCenter))
            Text(
                text = "×",
                color = tokens.muted,
                fontSize = 24.sp,
                modifier = Modifier.align(Alignment.TopEnd).clickable(onClick = onDismiss).padding(horizontal = 6.dp),
            )
        }
        Text(Copy.text(language, "howToRooms"), color = tokens.text, fontSize = 16.sp, lineHeight = 22.sp)
        SaigonPrimaryButton(
            text = Copy.text(language, "howToGotIt"),
            onClick = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RoomScene(
    room: RoomDto,
    language: Language,
    currentUserId: String?,
    selectedUserIds: Set<String>,
    selectedActionIds: Set<String>,
    canAddActions: Boolean,
    onRenameMember: (RoomMemberDto) -> Unit,
    onTogglePerson: (String) -> Unit,
    onToggleAction: (String) -> Unit,
    onAddAction: () -> Unit,
) {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(SaigonBrushes.primaryGradient)
            .pointerInput(room.id, canAddActions) {
                if (canAddActions) detectTapGestures(onTap = { onAddAction() })
            },
    ) {
        room.photoUrl?.takeIf { it.isNotBlank() }?.let { photoUrl ->
            AsyncImage(
                model = photoUrl,
                contentDescription = RoomsStore.localizedName(room, language),
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        room.members.forEachIndexed { index, member ->
            val isCurrentUser = member.id == currentUserId
            val (x, y) = personPosition(member.id, index)
            val personAreaTop = 190.dp
            val personAreaBottom = (maxHeight - 360.dp).coerceAtLeast(personAreaTop + 72.dp)
            PersonBubble(
                member = member,
                selected = !isCurrentUser && member.id in selectedUserIds,
                onClick = { if (!isCurrentUser) onTogglePerson(member.id) },
                enabled = !isCurrentUser,
                isCurrentUser = isCurrentUser,
                onNameClick = { onRenameMember(member) },
                modifier = Modifier.offset(
                    x = maxWidth * x,
                    y = personAreaTop + (personAreaBottom - personAreaTop) * y,
                ),
            )
        }
        room.actions.forEachIndexed { index, action ->
            val (x, y) = actionPosition(action.id, index)
            val actionAreaTop = 190.dp
            val actionAreaBottom = (maxHeight - 360.dp).coerceAtLeast(actionAreaTop + 72.dp)
            RoomActionBubble(
                action = action,
                language = language,
                selected = action.id in selectedActionIds,
                onClick = { onToggleAction(action.id) },
                modifier = Modifier.offset(
                    x = maxWidth * x,
                    y = actionAreaTop + (actionAreaBottom - actionAreaTop) * y,
                ),
            )
        }
    }
}

@Composable
private fun RoomActionBubble(
    action: RoomActionDto,
    language: Language,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSaigonTokens.current
    val transition = rememberInfiniteTransition(label = "room-action-${action.id}")
    val float by transition.animateFloat(
        initialValue = 0f,
        targetValue = -5f,
        animationSpec = infiniteRepeatable(animation = tween(1900), repeatMode = RepeatMode.Reverse),
        label = "room-action-float-${action.id}",
    )
    Text(
        text = RoomsStore.localizedText(action, language),
        color = Color(0xFF252331),
        fontSize = 12.sp,
        lineHeight = 15.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .widthIn(max = 142.dp)
            .offset(y = float.dp)
            .shadow(7.dp, RoundedCornerShape(18.dp))
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White)
            .border(if (selected) 3.dp else 1.dp, if (selected) tokens.accent else Color.White, RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
    )
}

@Composable
private fun PersonBubble(
    member: RoomMemberDto,
    selected: Boolean,
    onClick: () -> Unit,
    enabled: Boolean,
    isCurrentUser: Boolean,
    onNameClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSaigonTokens.current
    val transition = rememberInfiniteTransition(label = "room-person-${member.id}")
    val pulse by transition.animateFloat(
        initialValue = 0.98f,
        targetValue = 1.04f,
        animationSpec = infiniteRepeatable(animation = tween(1800), repeatMode = RepeatMode.Reverse),
        label = "room-person-pulse-${member.id}",
    )
    val interactionSource = remember { MutableInteractionSource() }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
        modifier = modifier
            .widthIn(max = 92.dp)
            .graphicsLayer { scaleX = pulse; scaleY = pulse }
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            ),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp)
                .shadow(8.dp, CircleShape)
                .clip(CircleShape)
                .background(tokens.surface)
                .border(if (selected) 3.dp else 2.dp, if (selected) tokens.accent else Color.White, CircleShape),
        ) {
            if (!member.photoUrl.isNullOrBlank()) {
                AsyncImage(
                    model = member.photoUrl,
                    contentDescription = member.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                )
            } else {
                Text(
                    text = member.name.firstOrNull()?.uppercase() ?: "•",
                    color = tokens.text,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
            }
        }
        Text(
            text = member.name,
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black, Offset(0f, 1f), 4f)),
            modifier = Modifier.clickable(enabled = isCurrentUser, onClick = onNameClick),
        )
        member.userName?.let { mainName ->
            Text(
                text = mainName,
                color = Color.White.copy(alpha = 0.72f),
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black, Offset(0f, 1f), 4f)),
            )
        }
    }
}

@Composable
private fun SmallPersonAvatar(member: RoomMemberDto, onClick: () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(34.dp)
            .shadow(3.dp, CircleShape)
            .clip(CircleShape)
            .background(Color.White)
            .border(1.5.dp, Color.White, CircleShape)
            .clickable { onClick() },
    ) {
        if (!member.photoUrl.isNullOrBlank()) {
            AsyncImage(
                model = member.photoUrl,
                contentDescription = member.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
            )
        } else {
            Text(member.name.firstOrNull()?.uppercase() ?: "•", color = Color.Black, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

private fun personPosition(id: String, index: Int): Pair<Float, Float> {
    val hash = id.hashCode().toLong().absoluteValue
    val x = 0.04f + ((hash + index * 29) % 64).toFloat() / 100f
    val y = ((hash / 97 + index * 17) % 100).toFloat() / 100f
    return x.coerceIn(0.04f, 0.68f) to y
}

private fun actionPosition(id: String, index: Int): Pair<Float, Float> {
    val hash = id.hashCode().toLong().absoluteValue
    val x = 0.06f + ((hash + index * 37) % 46).toFloat() / 100f
    val y = ((hash / 113 + index * 23) % 100).toFloat() / 100f
    return x.coerceIn(0.06f, 0.52f) to y
}