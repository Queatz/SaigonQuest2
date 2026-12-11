package quest.saigon.android.ui.rooms

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import quest.saigon.android.ui.components.saigonBorder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Limits
import quest.saigon.Language
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.theme.SaigonBrushes
import quest.saigon.android.ui.components.SaigonDialog
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonTextButton
import quest.saigon.android.ui.components.SaigonTextField
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.RoomActionDto
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.store.RoomsStore

@Composable
fun RoomCardsRow(
    rooms: List<RoomDto>,
    language: Language,
    onCreateRoom: () -> Unit,
    onRoomClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 14.dp,
    enabled: Boolean = true,
    includeCreateCard: Boolean = true,
) {
    val scrollState = rememberScrollState()
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding)
            .horizontalScroll(scrollState, enabled = enabled),
    ) {
        if (includeCreateCard) {
            CreateRoomCard(language = language, enabled = enabled, onClick = onCreateRoom)
        }
        rooms.forEach { room ->
            RoomCard(room = room, language = language, enabled = enabled, onClick = { onRoomClick(room.id) })
        }
    }
}

@Composable
private fun CreateRoomCard(language: Language, enabled: Boolean = true, onClick: () -> Unit) {
    val tokens = LocalSaigonTokens.current
    val shape = RoundedCornerShape(15.dp)
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier
            .width(90.dp)
            .aspectRatio(3f / 4f)
            .clip(shape)
            .background(tokens.surface.copy(alpha = 0.6f), shape)
            .saigonBorder(1.5.dp, tokens.line, shape)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(12.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(tokens.accent.copy(alpha = 0.12f)),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = tokens.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = Copy.text(language, "createRoom"),
            color = tokens.text,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun RoomCard(room: RoomDto, language: Language, enabled: Boolean = true, onClick: () -> Unit) {
    val tokens = LocalSaigonTokens.current
    val shape = RoundedCornerShape(15.dp)
    val title = RoomsStore.localizedName(room, language)
    Box(
        modifier = Modifier
            .width(90.dp)
            .aspectRatio(3f / 4f)
            .shadow(8.dp, shape)
            .clip(shape)
            .background(SaigonBrushes.primaryGradient)
            .clickable(enabled = enabled, onClick = onClick),
    ) {
        room.photoUrl?.takeIf { it.isNotBlank() }?.let { photoUrl ->
            AsyncImage(
                model = photoUrl,
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(Color.Black.copy(alpha = 0.12f), Color.Transparent, Color.Black.copy(alpha = 0.72f)),
                    ),
                ),
        )
        Text(
            text = title,
            color = Color.White,
            fontSize = 14.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.ExtraBold,
            textAlign = TextAlign.Center,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            style = androidx.compose.ui.text.TextStyle(shadow = Shadow(Color.Black.copy(alpha = 0.9f), Offset(0f, 2f), 5f)),
            modifier = Modifier
                .align(Alignment.Center)
                .padding(horizontal = 7.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy((-8).dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(start = 11.dp, end = 8.dp, bottom = 10.dp),
        ) {
            room.members.take(5).forEach { member ->
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .size(21.dp)
                        .shadow(2.dp, CircleShape)
                        .clip(CircleShape)
                        .background(tokens.surface)
                        .border(1.dp, Color.White, CircleShape),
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
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CreateRoomDialog(
    shared: TownSharedClient,
    language: Language,
    onDismiss: () -> Unit,
    onCreated: (RoomDto) -> Unit,
    locationName: String = "",
    placeId: String? = null,
    locationId: String? = null,
    existingRoom: RoomDto? = null,
) {
    val state by shared.rooms.state.collectAsState()
    val scope = rememberCoroutineScope()
    var name by androidx.compose.runtime.remember(existingRoom?.id) { androidx.compose.runtime.mutableStateOf(existingRoom?.name.orEmpty()) }
    var description by androidx.compose.runtime.remember(existingRoom?.id) { androidx.compose.runtime.mutableStateOf(existingRoom?.description.orEmpty()) }
    val tokens = LocalSaigonTokens.current

    SaigonDialog(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = Copy.text(language, if (existingRoom == null) "createRoomTitle" else "editRoomTitle"),
                color = tokens.text,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            Text(Copy.text(language, "createRoomPrompt"), color = tokens.muted, fontSize = 14.sp)
            SaigonTextField(
                value = name,
                onValueChange = { name = it },
                label = Copy.text(language, "roomName"),
                placeholder = Copy.text(language, "roomNameHint"),
                singleLine = true,
            )
            SaigonTextField(
                value = description,
                onValueChange = { description = it },
                label = Copy.text(language, "roomDescription"),
                placeholder = Copy.text(language, "roomDescriptionHint"),
                singleLine = false,
                minLines = 3,
                maxLines = 5,
            )
            state.error?.let { Text(it, color = tokens.danger, fontSize = 13.sp) }
            SaigonPrimaryButton(
                text = Copy.text(language, if (existingRoom == null) "createRoom" else "save"),
                enabled = name.isNotBlank() && !state.isCreating && existingRoom?.id !in state.mutatingRoomIds,
                loading = state.isCreating || existingRoom?.id in state.mutatingRoomIds,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        val saved = if (existingRoom != null) {
                            shared.rooms.editMyRoom(existingRoom.id, name, description)
                        } else {
                            shared.rooms.createRoom(name, description, locationName, placeId, locationId)
                        }
                        saved?.let(onCreated)
                    }
                },
            )
            SaigonTextButton(text = Copy.text(language, "cancel"), onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}

@Composable
fun RoomActionDialog(
    shared: TownSharedClient,
    language: Language,
    roomId: String,
    onDismiss: () -> Unit,
    existingAction: RoomActionDto? = null,
) {
    val state by shared.rooms.state.collectAsState()
    val scope = rememberCoroutineScope()
    var text by androidx.compose.runtime.remember(existingAction?.id) {
        androidx.compose.runtime.mutableStateOf(existingAction?.text.orEmpty())
    }
    val tokens = LocalSaigonTokens.current
    val mutating = roomId in state.mutatingRoomIds

    SaigonDialog(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                text = Copy.text(language, if (existingAction == null) "addRoomActionTitle" else "editRoomAction"),
                color = tokens.text,
                fontSize = 21.sp,
                fontWeight = FontWeight.ExtraBold,
            )
            if (existingAction == null) {
                Text(Copy.text(language, "addRoomActionHint"), color = tokens.muted, fontSize = 14.sp)
            }
            SaigonTextField(
                value = text,
                onValueChange = { if (it.length <= Limits.ROOM_ACTION_TEXT_MAX) text = it },
                label = Copy.text(language, "addRoomAction"),
                placeholder = Copy.text(language, "roomActionPlaceholder"),
                singleLine = true,
            )
            state.error?.let { Text(it, color = tokens.danger, fontSize = 13.sp) }
            SaigonPrimaryButton(
                text = Copy.text(language, if (existingAction == null) "addRoomActionButton" else "save"),
                enabled = text.isNotBlank() && !mutating,
                loading = mutating,
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    scope.launch {
                        val saved = if (existingAction == null) {
                            shared.rooms.addMyRoomAction(roomId, text)
                        } else {
                            shared.rooms.editMyRoomAction(roomId, existingAction.id, text)
                        }
                        if (saved != null) onDismiss()
                    }
                },
            )
            SaigonTextButton(text = Copy.text(language, "cancel"), onClick = onDismiss, modifier = Modifier.align(Alignment.CenterHorizontally))
        }
    }
}
