package quest.saigon.android.ui.profile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import quest.saigon.android.ui.components.saigonBorder
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import quest.saigon.AppRoute
import quest.saigon.Copy
import quest.saigon.Limits
import quest.saigon.android.media.AudioPreviewPlayer
import quest.saigon.android.media.ImagePreparer
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.theme.SaigonBrushes
import quest.saigon.android.theme.SaigonColors
import quest.saigon.android.ui.components.ActivityCard
import quest.saigon.android.ui.components.ActivityEditorDialog
import quest.saigon.android.ui.components.AndroidIntents
import quest.saigon.android.ui.components.LinkifiedText
import quest.saigon.android.ui.components.LocationInputRow
import quest.saigon.android.ui.components.LocationPickerDialog
import quest.saigon.android.ui.components.CurrentStatusDeleteDialog
import quest.saigon.android.ui.components.DiscoverActivityCard
import quest.saigon.android.ui.components.DiscoverProductCard
import quest.saigon.android.ui.components.PhotoViewerDialog
import quest.saigon.android.ui.components.ProfileCoverPhoto
import quest.saigon.android.ui.components.PostGridRows
import quest.saigon.android.ui.components.SaigonCard
import quest.saigon.android.ui.components.SaigonConfirmDialog
import quest.saigon.android.ui.components.SaigonDialog
import quest.saigon.android.ui.components.SaigonIconButton
import quest.saigon.android.ui.components.SaigonOutlinedPillButton
import quest.saigon.android.ui.components.SaigonPageShell
import quest.saigon.android.ui.components.SaigonPillChip
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonSecondaryButton
import quest.saigon.android.ui.components.SaigonSpinner
import quest.saigon.android.ui.components.SaigonTextButton
import quest.saigon.android.ui.components.SaigonTextField
import quest.saigon.android.ui.components.SaigonTinyPill
import quest.saigon.android.ui.components.UserAvatar
import quest.saigon.android.ui.components.WantCardPrefix
import quest.saigon.android.ui.components.WantNotebookCard
import quest.saigon.android.ui.components.WantMemberFaceStack
import quest.saigon.android.ui.components.WantSheet
import quest.saigon.android.ui.components.formatVnd
import quest.saigon.android.ui.components.openLocationDestination
import quest.saigon.android.ui.components.rememberDirectMessageOpener
import quest.saigon.android.ui.shop.ProductEditorDialog
import quest.saigon.android.ui.rooms.CreateRoomDialog
import quest.saigon.android.ui.rooms.RoomActionDialog
import quest.saigon.android.ui.rooms.RoomCardsRow
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.ActivityDto
import quest.saigon.shared.model.FeatureSuggestionDto
import quest.saigon.shared.model.MusicDto
import quest.saigon.shared.model.OwnedPostDto
import quest.saigon.shared.model.PlaceSuggestionDto
import quest.saigon.shared.model.ProductDto
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.model.RoomActionDto
import quest.saigon.shared.model.UpdateMeRequest
import quest.saigon.shared.model.WantDto
import quest.saigon.shared.model.ThingDto
import quest.saigon.shared.store.ThingStore
import quest.saigon.android.ui.home.InterestedUsersSheet
import quest.saigon.android.ui.home.InterestedFaceStack
import quest.saigon.android.ui.home.PeekSheet
import quest.saigon.shared.store.WantsStore
import quest.saigon.shared.store.RoomsStore

@Composable
fun ProfileScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val sessionState by shared.session.state.collectAsState()
    val profileState by shared.profile.state.collectAsState()
    val composerState by shared.composer.state.collectAsState()
    val statusState by shared.currentStatuses.state.collectAsState()
    val me = sessionState.me
    val lang = sessionState.language
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var name by remember(me?.id, me?.name) { mutableStateOf(me?.name.orEmpty()) }
    var phone by remember(me?.id, me?.phone) { mutableStateOf(me?.phone.orEmpty()) }
    var location by remember(me?.id, me?.location) { mutableStateOf(me?.location.orEmpty()) }
    var selectedPlace by remember(me?.id, me?.location, me?.placeId, me?.locationId, me?.lat, me?.lng) {
        mutableStateOf(
            if (me != null && me.location.isNotBlank() && me.lat != null && me.lng != null) {
                PlaceSuggestionDto(
                    id = me.locationId,
                    name = me.location,
                    placeId = me.placeId,
                    lat = me.lat,
                    lng = me.lng,
                    custom = me.locationId != null,
                )
            } else {
                null
            },
        )
    }
    var intro by remember(me?.id, me?.intro) { mutableStateOf(me?.intro.orEmpty()) }
    var wantName by remember(me?.id) { mutableStateOf("") }
    var pendingWantLeave by remember { mutableStateOf<WantDto?>(null) }
    var wantSheetId by remember { mutableStateOf<String?>(null) }
    var savedMessage by remember { mutableStateOf<String?>(null) }
    var showLocationDialog by remember { mutableStateOf(false) }
    var statusToDelete by remember { mutableStateOf<quest.saigon.shared.model.CurrentStatusDto?>(null) }
    var myInterests by remember(me?.id) { mutableStateOf<List<ThingDto>>(emptyList()) }
    var interestedThing by remember { mutableStateOf<ThingDto?>(null) }
    var showPlansPeek by remember { mutableStateOf(false) }

    LaunchedEffect(me?.id) {
        shared.composer.searchPlaces("")
        if (me != null) {
            shared.profile.loadMyOrders()
            shared.profile.loadMyWants()
            shared.currentStatuses.loadMine()
            myInterests = shared.things.myInterests()?.things.orEmpty()
        }
    }

    val avatarPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            ImagePreparer.prepareAvatarPhoto(context, uri)?.let { bytes ->
                shared.session.uploadProfilePhoto(bytes)
            }
        }
    }

    SaigonPageShell(
        title = Copy.text(lang, "profile"),
        onBack = onBack,
        backContentDescription = Copy.text(lang, "back"),
        topActions = {
            if (me != null) {
                SaigonIconButton(
                    onClick = { AndroidIntents.copyPathLink(context, "/u/${me.id}", lang) },
                    overlay = false,
                ) {
                    Icon(Icons.Default.Link, contentDescription = Copy.text(lang, "copyLink"), modifier = Modifier.size(20.dp))
                }
            }
        },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(96.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {
                                avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            },
                        ),
                ) {
                    UserAvatar(
                        photoUrl = me?.photoUrl,
                        name = me?.name.orEmpty(),
                        size = 96.dp,
                        borderColor = tokens.line,
                        borderWidth = 2.dp,
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 2.dp, y = 2.dp)
                            .size(26.dp)
                            .shadow(3.dp, CircleShape)
                            .clip(CircleShape)
                            .background(SaigonBrushes.primaryGradient),
                    ) {
                        Icon(Icons.Default.Edit, contentDescription = Copy.text(lang, "changePhoto"), tint = Color.White, modifier = Modifier.size(14.dp))
                    }
                }
                Text(me?.name.orEmpty(), color = tokens.text, style = MaterialTheme.typography.titleLarge)
            }

            val hasCoordinates = selectedPlace?.lat != null &&
                selectedPlace?.lng != null &&
                (selectedPlace?.name ?: location).isNotBlank()
            val hasEdits = me != null && (
                name.trim() != me.name.trim() ||
                    phone.trim() != me.phone.trim() ||
                    location.trim() != me.location.trim() ||
                    intro.trim() != me.intro.trim() ||
                    selectedPlace?.placeId != me.placeId ||
                    selectedPlace?.id != me.locationId ||
                    selectedPlace?.lat != me.lat ||
                    selectedPlace?.lng != me.lng
                )

            SaigonTextField(
                value = name,
                onValueChange = { if (it.length <= Limits.NAME_MAX) { name = it; savedMessage = null; shared.session.clearError() } },
                label = Copy.text(lang, "yourName"),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            SaigonTextField(
                value = phone,
                onValueChange = { phone = it; savedMessage = null; shared.session.clearError() },
                label = Copy.text(lang, "phone"),
                placeholder = Copy.text(lang, "phoneHint"),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LocationInputRow(
                label = Copy.text(lang, "yourLocation"),
                value = location,
                onValueChange = { typed ->
                    location = typed
                    if (selectedPlace != null && !typed.trim().equals(selectedPlace?.name?.trim(), ignoreCase = false)) {
                        selectedPlace = null
                    }
                    savedMessage = null
                    shared.session.clearError()
                },
                hasCoordinates = hasCoordinates,
                language = lang,
                onOpenMapPicker = { showLocationDialog = true },
                modifier = Modifier.fillMaxWidth(),
            )
            SaigonTextField(
                value = intro,
                onValueChange = { if (it.length <= Limits.INTRO_MAX) { intro = it; savedMessage = null; shared.session.clearError() } },
                label = Copy.text(lang, "introduceYourself"),
                placeholder = Copy.text(lang, "introduceYourselfHint"),
                singleLine = false,
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )

            if (me != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(Copy.text(lang, "yourWants"), color = tokens.text, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    SaigonTextField(
                        value = wantName,
                        onValueChange = { wantName = it.take(Limits.WANT_NAME_MAX) },
                        placeholder = Copy.text(lang, "wantPlaceholder"),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SaigonPrimaryButton(
                        text = Copy.text(lang, "addWant"),
                        enabled = wantName.isNotBlank() && !profileState.isMutating,
                        onClick = {
                            scope.launch {
                                if (shared.profile.createMyWant(wantName.trim()) != null) wantName = ""
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (profileState.myWants.isEmpty()) {
                        Text(Copy.text(lang, "noWants"), color = tokens.muted, fontSize = 13.sp)
                    } else {
                        profileState.myWants.forEach { want ->
                            WantNotebookCard(
                                photoUrl = want.photoUrl,
                                modifier = Modifier.fillMaxWidth().clickable { wantSheetId = want.id },
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    WantCardPrefix(lang)
                                    Text(
                                        text = WantsStore.localizedName(want, lang),
                                        color = tokens.text,
                                        fontWeight = FontWeight.Bold,
                                        fontStyle = FontStyle.Italic,
                                    )
                                    if (want.memberCount >= 2L) WantMemberFaceStack(want.members)
                                }
                                SaigonTinyPill(
                                    label = Copy.text(lang, "leaveWant"),
                                    danger = true,
                                    onClick = { if (!profileState.isMutating) pendingWantLeave = want },
                                )
                            }
                        }
                    }
                    profileState.error?.let { Text(it, color = tokens.danger, fontSize = 13.sp) }
                }
            }

            if (me != null) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    Text(Copy.text(lang, "yourInterests"), color = tokens.text, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                    if (myInterests.isEmpty()) {
                        Text(Copy.text(lang, "noInterests"), color = tokens.muted, fontSize = 13.sp)
                    } else {
                        myInterests.forEach { thing ->
                            SaigonCard(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { interestedThing = thing },
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = ThingStore.localizedTopicName(thing, lang).ifBlank { Copy.text(lang, "other") },
                                            color = tokens.accent,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                        )
                                        Text(
                                            text = ThingStore.localizedText(thing, lang),
                                            color = tokens.text,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    InterestedFaceStack(thing.interestedPeople)
                                }
                            }
                        }
                    }
                }
            }

            if (hasEdits) {
                SaigonPrimaryButton(
                    text = Copy.text(lang, "save"),
                    enabled = !sessionState.isSubmitting && name.isNotBlank(),
                    loading = sessionState.isSubmitting,
                    onClick = {
                        savedMessage = null
                        scope.launch {
                            val ok = shared.session.updateProfile(
                                UpdateMeRequest(
                                    name = name.trim(),
                                    phone = phone.trim().takeIf { it != me.phone.trim() },
                                    location = location.trim(),
                                    placeId = selectedPlace?.placeId,
                                    locationId = selectedPlace?.id,
                                    lat = selectedPlace?.lat,
                                    lng = selectedPlace?.lng,
                                    intro = intro.trim(),
                                ),
                            )
                            if (ok) savedMessage = Copy.text(lang, "saved")
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            Text(Copy.text(lang, "language"), color = tokens.text, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                listOf(
                    "system" to Copy.text(lang, "languageSystem"),
                    "en" to Copy.text(lang, "languageEn"),
                    "vi" to Copy.text(lang, "languageVi"),
                ).forEach { (code, label) ->
                    SaigonPillChip(
                        selected = sessionState.languagePreference == code,
                        onClick = { scope.launch { shared.session.setLanguagePreference(code) } },
                        label = label,
                    )
                }
            }

            savedMessage?.let { Text(it, color = tokens.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp) }
            sessionState.error?.let { Text(it, color = tokens.danger, fontWeight = FontWeight.Bold, fontSize = 14.sp) }

            HorizontalDivider(color = tokens.line, thickness = 1.dp)

            Text(Copy.text(lang, "currentStatusTitle"), color = tokens.text, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            if (statusState.myStatuses.isEmpty()) {
                Text(Copy.text(lang, "noCurrentStatuses"), color = tokens.muted, fontSize = 13.sp)
            } else {
                statusState.myStatuses.forEach { status ->
                    SaigonCard(
                        onClick = {},
                        borderWidth = 1.dp,
                        cornerRadius = 14.dp,
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                status.text,
                                color = tokens.text,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f),
                            )
                            SaigonIconButton(
                                onClick = { statusToDelete = status },
                                overlay = false,
                            ) {
                                Icon(Icons.Default.Delete, contentDescription = Copy.text(lang, "delete"), tint = tokens.danger)
                            }
                        }
                    }
                }
            }

            val ordersLabel = if (profileState.openOrdersCount > 0) {
                Copy.text(lang, "productOrdersCount", mapOf("count" to profileState.openOrdersCount.toString()))
            } else {
                Copy.text(lang, "productOrders")
            }
            val links = buildList {
                add(Copy.text(lang, "yourPosts") to AppRoute.MyPosts)
                add(Copy.text(lang, "yourCommunities") to AppRoute.MyCommunities)
                add(Copy.text(lang, "yourMusic") to AppRoute.MyMusic)
                add(Copy.text(lang, "yourLessons") to AppRoute.MyProducts)
                add(ordersLabel to AppRoute.MyOrders)
                add(Copy.text(lang, "myActivities") to AppRoute.MyActivities)
                add(Copy.text(lang, "myRooms") to AppRoute.MyRooms)
                add(Copy.text(lang, "suggestFeature") to AppRoute.FeatureSuggestions)
                add(Copy.text(lang, "stats") to AppRoute.Stats)
                if (me?.admin == true) add(Copy.text(lang, "admin") to AppRoute.Admin)
            }

            links.forEach { (label, route) ->
                SaigonCard(
                    onClick = { onNavigate(route) },
                    borderWidth = 2.dp,
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(label, color = tokens.text, fontWeight = FontWeight.ExtraBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = tokens.muted)
                    }
                }
            }

            SaigonTextButton(
                text = Copy.text(lang, "signOut"),
                danger = true,
                onClick = {
                    scope.launch {
                        shared.session.logout()
                        shared.onSignedOut()
                        onBack()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    wantSheetId?.let { wantId ->
        val seedWant = profileState.myWants.firstOrNull { it.id == wantId }
        WantSheet(
            wantId = wantId,
            shared = shared,
            language = lang,
            initialPhotoUrl = seedWant?.photoUrl,
            onNavigate = onNavigate,
            onRequireAuth = {},
            onDismiss = { wantSheetId = null },
        )
    }

    interestedThing?.let { thing ->
        InterestedUsersSheet(
            shared = shared,
            thing = thing,
            language = lang,
            onDismiss = { interestedThing = null },
            onLeft = {
                myInterests = myInterests.filterNot { it.id == thing.id }
                interestedThing = null
            },
            onOpenPlans = {
                interestedThing = null
                showPlansPeek = true
            },
            onOpenProfile = { onNavigate(AppRoute.User(it)) },
        )
    }

    if (showPlansPeek) {
        PeekSheet(
            shared = shared,
            language = lang,
            onDismiss = { showPlansPeek = false },
            onOpenChat = { onNavigate(AppRoute.Chat(it)) },
            onOpenProfile = { onNavigate(AppRoute.User(it)) },
        )
    }

    pendingWantLeave?.let { want ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "leaveWantAsk", mapOf("want" to WantsStore.localizedName(want, lang))),
            hint = Copy.text(lang, "leaveWantHint"),
            confirmLabel = Copy.text(lang, "leaveWant"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = profileState.isMutating,
            onConfirm = {
                scope.launch {
                    shared.profile.leaveMyWant(want.id)
                    pendingWantLeave = null
                }
            },
            onDismiss = { pendingWantLeave = null },
        )
    }

    if (showLocationDialog) {
        LocationPickerDialog(
            initialQuery = "",
            currentPlace = selectedPlace,
            recent = composerState.recentPlaces,
            results = composerState.placeResults,
            mapsApiKey = sessionState.mapsKey,
            language = lang,
            onSearch = { q -> shared.composer.searchPlaces(q, null) },
            onResolvePlaceDetails = { placeId -> shared.composer.resolvePlaceDetails(placeId) },
            onCreateCustomPlace = { placeName, lat, lng -> shared.composer.createCustomPlace(placeName, lat, lng) },
            onSelectPlace = { place ->
                selectedPlace = place
                location = place.name
                savedMessage = null
                showLocationDialog = false
            },
            onDismiss = { showLocationDialog = false },
        )
    }

    statusToDelete?.let { status ->
        CurrentStatusDeleteDialog(
            statusText = status.text,
            language = lang,
            loading = statusState.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.currentStatuses.delete(status.id)) statusToDelete = null
                }
            },
            onDismiss = { statusToDelete = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PublicUserProfileScreen(
    userId: String,
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onRequireAuth: () -> Unit,
    onBack: () -> Unit,
) {
    val sessionState by shared.session.state.collectAsState()
    val profileState by shared.profile.state.collectAsState()
    val activityState by shared.activity.state.collectAsState()
    val lang = sessionState.language
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var zoomPhoto by remember { mutableStateOf<String?>(null) }
    var pendingWantLeave by remember { mutableStateOf<WantDto?>(null) }
    var wantSheetId by remember { mutableStateOf<String?>(null) }
    val openDirectMessage = rememberDirectMessageOpener(
        shared = shared,
        onNavigate = onNavigate,
        onRequireAuth = onRequireAuth,
    )

    LaunchedEffect(userId, sessionState.me?.id) {
        shared.profile.loadUserProfile(userId)
    }

    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    SaigonPageShell(
        title = profileState.viewedUser?.name ?: Copy.text(lang, "profile"),
        onBack = onBack,
        backContentDescription = Copy.text(lang, "back"),
        topActions = {
            profileState.viewedUser?.let { u ->
                SaigonIconButton(
                    onClick = { AndroidIntents.copyPathLink(context, "/u/${u.id}", lang) },
                    overlay = false,
                ) {
                    Icon(Icons.Default.Link, contentDescription = Copy.text(lang, "copyLink"), modifier = Modifier.size(20.dp))
                }
            }
        },
    ) {
        val user = profileState.viewedUser
        if (profileState.isLoading && user == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (user != null) {
            val coverPhotoUrl = profileState.viewedUserPosts.firstOrNull()?.allPhotoUrls()?.firstOrNull()
            LazyColumn(
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 28.dp + bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                item {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Box(modifier = Modifier.fillMaxWidth().height(180.dp)) {
                            ProfileCoverPhoto(
                                photoUrl = coverPhotoUrl,
                                gradientKey = user.id,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(132.dp)
                                    .align(Alignment.TopCenter)
                                    .clip(RoundedCornerShape(18.dp)),
                            )
                            UserAvatar(
                                photoUrl = user.photoUrl,
                                name = user.name,
                                size = 96.dp,
                                borderWidth = 0.dp,
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .clip(CircleShape)
                                    .then(
                                        if (!user.photoUrl.isNullOrBlank()) {
                                            Modifier.clickable { zoomPhoto = user.photoUrl }
                                        } else {
                                            Modifier
                                        },
                                    ),
                            )
                        }
                        Text(user.name, color = tokens.text, style = MaterialTheme.typography.titleLarge)
                        if (user.location.isNotBlank()) {
                            Text(user.location, color = tokens.muted, fontWeight = FontWeight.Bold)
                        }
                        if (user.intro.isNotBlank()) {
                            LinkifiedText(text = user.intro, color = tokens.text)
                        }
                        if (sessionState.me?.id != user.id) {
                            if (user.addedYou) {
                                Text(
                                    text = Copy.text(
                                        lang,
                                        if (user.isFriend) "bothAddedEachOtherAsFriends" else "addedYouAsFriend",
                                        mapOf("name" to user.name),
                                    ),
                                    color = tokens.muted,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            SaigonOutlinedPillButton(
                                text = Copy.text(lang, if (user.isFriend) "removeFriend" else "addFriend"),
                                enabled = !profileState.isFriendActionLoading,
                                onClick = {
                                    if (sessionState.me == null) {
                                        onRequireAuth()
                                    } else {
                                        scope.launch { shared.profile.setFriend(user.id, !user.isFriend) }
                                    }
                                },
                            )
                        }
                        if (profileState.viewedUserCommunities.isNotEmpty()) {
                            Text(
                                text = Copy.text(lang, "communitiesJoined", mapOf("name" to user.name)),
                                color = tokens.text,
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 4.dp),
                            ) {
                                profileState.viewedUserCommunities.forEach { comm ->
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(999.dp))
                                            .background(tokens.surface)
                                            .saigonBorder(1.dp, tokens.line, RoundedCornerShape(999.dp))
                                            .clickable { onNavigate(AppRoute.Community(comm.id)) }
                                            .padding(horizontal = 10.dp, vertical = 5.dp),
                                    ) {
                                        Text(
                                            text = "${comm.emoji} ${comm.name}".trim(),
                                            color = tokens.text,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                        )
                                    }
                                }
                            }
                        }
                        if (profileState.viewedUserSharedRooms.isNotEmpty()) {
                            Text(
                                text = Copy.text(lang, "sharedRooms"),
                                color = tokens.text,
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            RoomCardsRow(
                                rooms = profileState.viewedUserSharedRooms,
                                language = lang,
                                onCreateRoom = {},
                                onRoomClick = { onNavigate(AppRoute.Room(it)) },
                                horizontalPadding = 0.dp,
                                includeCreateCard = false,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        if (profileState.viewedUserWants.isNotEmpty()) {
                            Text(
                                text = Copy.text(lang, "wantsTo", mapOf("name" to user.name)),
                                color = tokens.text,
                                style = MaterialTheme.typography.titleMedium,
                                textAlign = TextAlign.Center,
                            )
                            Column(
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                            ) {
                                profileState.viewedUserWants.forEach { want ->
                                    WantNotebookCard(
                                        photoUrl = want.photoUrl,
                                        modifier = Modifier.fillMaxWidth().clickable { wantSheetId = want.id },
                                    ) {
                                        Column(modifier = Modifier.weight(1f)) {
                                            WantCardPrefix(lang)
                                            Text(
                                                text = WantsStore.localizedName(want, lang),
                                                color = tokens.text,
                                                fontWeight = FontWeight.Bold,
                                                fontStyle = FontStyle.Italic,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (want.memberCount >= 2L) WantMemberFaceStack(want.members)
                                        }
                                        SaigonPillChip(
                                            label = Copy.text(lang, if (want.joined) "wantJoined" else "wantJoin"),
                                            selected = want.joined,
                                            enabled = !profileState.isMutating,
                                            onClick = {
                                                if (sessionState.me == null) {
                                                    onRequireAuth()
                                                } else if (want.joined) {
                                                    pendingWantLeave = want
                                                } else {
                                                    scope.launch {
                                                        shared.profile.toggleUserWant(user.id, want.id, false)
                                                    }
                                                }
                                            },
                                        )
                                    }
                                }
                            }
                        }
                        if (sessionState.me?.id != user.id) {
                            Spacer(Modifier.height(6.dp))
                            SaigonPrimaryButton(
                                text = Copy.text(lang, "messageUser", mapOf("name" to user.name)),
                                onClick = { openDirectMessage(user.id, user.name) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }

                // User's activities
                if (profileState.viewedUserActivities.isNotEmpty()) {
                    item {
                        Text(
                            Copy.text(lang, "activitiesInterestedIn", mapOf("name" to user.name)),
                            color = tokens.text,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(profileState.viewedUserActivities, key = { it.id }) { act ->
                        DiscoverActivityCard(
                            activity = act,
                            language = lang,
                            showLocation = true,
                            isMutating = activityState.isMutating,
                            onClick = { onNavigate(AppRoute.Activity(act.id)) },
                            onAction = {
                                if (sessionState.me == null) {
                                    onRequireAuth()
                                } else {
                                    scope.launch {
                                        if (shared.activity.toggleInterest(act.id, act.interested) != null) {
                                            shared.profile.loadUserProfile(userId)
                                        }
                                    }
                                }
                            },
                        )
                    }
                }

                // User's lessons
                if (profileState.viewedUserProducts.isNotEmpty()) {
                    item {
                        Text(
                            Copy.text(lang, "lessonsOffered", mapOf("name" to user.name)),
                            color = tokens.text,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    items(profileState.viewedUserProducts, key = { it.id }) { product ->
                        DiscoverProductCard(
                            product = product,
                            language = lang,
                            onClick = { onNavigate(AppRoute.Product(product.id)) },
                        )
                    }
                }

                // User's posts (3-column 9:16 grid, never "Your posts")
                if (profileState.viewedUserPosts.isNotEmpty()) {
                    item {
                        Text(
                            Copy.text(lang, "latestUpdatesFrom", mapOf("name" to user.name)),
                            color = tokens.text,
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                    item {
                        PostGridRows(
                            posts = profileState.viewedUserPosts,
                            showAuthor = false,
                            onPostClick = { onNavigate(AppRoute.Post(it.id)) },
                        )
                    }
                    if (profileState.viewedUserPostsNextCursor != null) {
                        item {
                            SaigonTextButton(
                                text = Copy.text(lang, "loadMore"),
                                onClick = { shared.profile.loadMoreUserPosts(userId) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
    }

    zoomPhoto?.let { PhotoViewerDialog(photoUrl = it, onDismiss = { zoomPhoto = null }) }
    wantSheetId?.let { wantId ->
        val seedWant = profileState.viewedUserWants.firstOrNull { it.id == wantId }
        WantSheet(
            wantId = wantId,
            shared = shared,
            language = lang,
            initialPhotoUrl = seedWant?.photoUrl,
            onNavigate = onNavigate,
            onRequireAuth = onRequireAuth,
            onDismiss = { wantSheetId = null },
        )
    }
    pendingWantLeave?.let { want ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "leaveWantAsk", mapOf("want" to WantsStore.localizedName(want, lang))),
            hint = Copy.text(lang, "leaveWantHint"),
            confirmLabel = Copy.text(lang, "leaveWant"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = profileState.isMutating,
            onConfirm = {
                scope.launch {
                    shared.profile.toggleUserWant(userId, want.id, true)
                    pendingWantLeave = null
                }
            },
            onDismiss = { pendingWantLeave = null },
        )
    }
}

@Composable
fun MyPostsScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val lang = shared.session.state.collectAsState().value.language
    val state by shared.profile.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var editingId by remember { mutableStateOf<String?>(null) }
    var editingText by remember { mutableStateOf("") }
    var pendingDeletePost by remember { mutableStateOf<OwnedPostDto?>(null) }

    LaunchedEffect(Unit) { shared.profile.loadMyPosts() }

    SaigonPageShell(
        title = Copy.text(lang, "yourPosts"),
        onBack = onBack,
    ) {
        if (state.isLoading && state.myPosts.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myPosts.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noPosts"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myPosts, key = { it.id }) { post ->
                    SaigonCard(
                        onClick = { onNavigate(AppRoute.Post(post.id)) },
                        borderWidth = 2.dp,
                        cornerRadius = 16.dp,
                        contentPadding = PaddingValues(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            AsyncImage(
                                model = post.photoUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(width = 72.dp, height = 96.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(tokens.line),
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                Text(post.message, color = tokens.text, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                if (post.location.isNotBlank()) {
                                    Text("📍 ${post.location}", fontSize = 13.sp, color = tokens.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                if (!post.communityId.isNullOrBlank() && !post.communityName.isNullOrBlank()) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        SaigonTinyPill(
                                            label = "${post.communityEmoji ?: "✨"} ${post.communityName}".trim(),
                                            onClick = { onNavigate(AppRoute.Community(post.communityId!!)) },
                                        )
                                        if (post.communityOnly) {
                                            Text(Copy.text(lang, "communityOnly"), fontSize = 11.sp, fontWeight = FontWeight.Bold, color = tokens.muted)
                                        }
                                    }
                                }
                                if (!post.musicName.isNullOrBlank()) {
                                    Text("🎵 ${post.musicName}", fontSize = 13.sp, color = tokens.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(
                                    text = buildAnnotatedString {
                                        withStyle(SpanStyle(color = tokens.text, fontWeight = FontWeight.ExtraBold)) { append("${post.views}") }
                                        append(" ${Copy.text(lang, "views")} · ")
                                        withStyle(SpanStyle(color = tokens.text, fontWeight = FontWeight.ExtraBold)) { append("${post.replyClicks}") }
                                        append(" ${Copy.text(lang, "repliesClicked")} · ")
                                        withStyle(SpanStyle(color = tokens.text, fontWeight = FontWeight.ExtraBold)) { append("${post.shareClicks}") }
                                        append(" ${Copy.text(lang, "shareClicked")}")
                                    },
                                    fontSize = 12.sp,
                                    color = tokens.muted,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    SaigonTinyPill(
                                        label = Copy.text(lang, "edit"),
                                        onClick = { editingId = post.id; editingText = post.message },
                                    )
                                    SaigonTinyPill(
                                        label = Copy.text(lang, "delete"),
                                        danger = true,
                                        onClick = { pendingDeletePost = post },
                                    )
                                }
                            }
                        }
                    }
                }
                if (state.myPostsNextCursor != null) {
                    item {
                        SaigonTextButton(
                            text = Copy.text(lang, "loadMore"),
                            onClick = { shared.profile.loadMyPosts(loadMore = true) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    editingId?.let { postId ->
        SaigonDialog(onDismiss = { editingId = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(Copy.text(lang, "edit"), color = tokens.text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(end = 36.dp))
                SaigonTextField(
                    value = editingText,
                    onValueChange = { if (it.length <= Limits.MESSAGE_MAX) editingText = it },
                    singleLine = false,
                    minLines = 3,
                    modifier = Modifier.fillMaxWidth(),
                )
                SaigonPrimaryButton(
                    text = Copy.text(lang, "save"),
                    onClick = {
                        scope.launch {
                            if (shared.profile.editMyPost(postId, editingText.trim())) editingId = null
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                SaigonTextButton(text = Copy.text(lang, "cancel"), onClick = { editingId = null }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    pendingDeletePost?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deletePostAsk"),
            hint = Copy.text(lang, "deletePostHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.profile.deleteMyPost(target.id)) {
                        pendingDeletePost = null
                    }
                }
            },
            onDismiss = { pendingDeletePost = null },
        )
    }
}

@Composable
fun MyCommunitiesScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val lang = shared.session.state.collectAsState().value.language
    val state by shared.profile.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { shared.profile.loadMyCommunities() }

    SaigonPageShell(
        title = Copy.text(lang, "communities"),
        onBack = onBack,
    ) {
        if (state.isLoading && state.myCommunities.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myCommunities.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noCommunities"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myCommunities, key = { it.id }) { comm ->
                    SaigonCard(
                        onClick = { onNavigate(AppRoute.Community(comm.id)) },
                        borderWidth = 1.dp,
                        cornerRadius = 14.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("${comm.emoji} ${comm.name}", color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                Text("${comm.memberCount} ${Copy.text(lang, "communityMembers")}", fontSize = 12.sp, color = tokens.muted)
                            }
                            SaigonTinyPill(
                                label = Copy.text(lang, "leaveCommunity"),
                                danger = true,
                                onClick = { scope.launch { shared.profile.leaveMyCommunity(comm.id) } },
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MyMusicScreen(
    shared: TownSharedClient,
    audioPlayer: AudioPreviewPlayer,
    onBack: () -> Unit,
) {
    val lang = shared.session.state.collectAsState().value.language
    val state by shared.profile.state.collectAsState()
    val audioState by audioPlayer.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var pendingDeleteId by remember { mutableStateOf<String?>(null) }
    var renamingTrack by remember { mutableStateOf<MusicDto?>(null) }
    var renameText by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var expandedLyricsIds by remember { mutableStateOf<Set<String>>(emptySet()) }

    LaunchedEffect(Unit) { shared.profile.loadMyMusic() }

    SaigonPageShell(
        title = Copy.text(lang, "yourMusic"),
        onBack = onBack,
    ) {
        if (state.isLoading && state.myMusic.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myMusic.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noMusicYet"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myMusic, key = { it.id }) { track ->
                    val lyricsText = track.lyrics.orEmpty()
                    val showLyrics = track.id in expandedLyricsIds
                    SaigonCard(
                        borderWidth = 2.dp,
                        cornerRadius = 16.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "🎵 ${track.name.ifBlank { track.prompt }}",
                                color = tokens.text,
                                fontWeight = FontWeight.ExtraBold,
                            )
                            when (track.status) {
                                "failed" -> {
                                    val errText = track.error?.takeIf { it.isNotBlank() }?.let {
                                        Copy.text(lang, "musicFailedDetail", mapOf("reason" to it))
                                    } ?: Copy.text(lang, "musicFailed")
                                    Text(errText, fontSize = 12.sp, color = tokens.danger)
                                }
                                "generating" -> {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        SaigonSpinner(size = 18.dp)
                                        Text(Copy.text(lang, "generatingMusic"), fontSize = 12.sp, color = tokens.muted)
                                    }
                                }
                                else -> {
                                    if (track.prompt.isNotBlank()) {
                                        Text(track.prompt, fontSize = 12.sp, color = tokens.muted)
                                    }
                                }
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val audioUrl = track.audioUrl
                                if (track.status == "ready" && !audioUrl.isNullOrBlank()) {
                                    val playing = audioState.isPlaying && audioState.currentUrl == audioUrl
                                    SaigonTinyPill(
                                        label = Copy.text(lang, if (playing) "pause" else "preview"),
                                        selected = playing,
                                        onClick = { audioPlayer.toggle(audioUrl) },
                                    )
                                }
                                if (track.status != "generating") {
                                    SaigonTinyPill(
                                        label = Copy.text(lang, "rename"),
                                        onClick = {
                                            renamingTrack = track
                                            renameText = track.name
                                            renameError = null
                                        },
                                    )
                                }
                                if (lyricsText.isNotBlank()) {
                                    SaigonTinyPill(
                                        label = Copy.text(lang, "lyrics"),
                                        selected = showLyrics,
                                        onClick = {
                                            expandedLyricsIds = if (showLyrics) {
                                                expandedLyricsIds - track.id
                                            } else {
                                                expandedLyricsIds + track.id
                                            }
                                        },
                                    )
                                }
                                if (track.status == "failed") {
                                    SaigonTinyPill(
                                        label = Copy.text(lang, "retry"),
                                        onClick = {
                                            scope.launch {
                                                shared.profile.retryMyMusic(track.id)
                                            }
                                        },
                                    )
                                }
                                if (track.status != "generating") {
                                    SaigonTinyPill(
                                        label = Copy.text(lang, "delete"),
                                        danger = true,
                                        onClick = { pendingDeleteId = track.id },
                                    )
                                }
                            }
                            if (showLyrics && lyricsText.isNotBlank()) {
                                Text(
                                    lyricsText,
                                    color = tokens.muted,
                                    fontSize = 13.sp,
                                    lineHeight = 18.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    renamingTrack?.let { target ->
        SaigonDialog(onDismiss = { renamingTrack = null }) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    Copy.text(lang, "rename"),
                    color = tokens.text,
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(end = 36.dp),
                )
                SaigonTextField(
                    value = renameText,
                    onValueChange = {
                        if (it.length <= Limits.MUSIC_NAME_MAX) {
                            renameText = it
                            renameError = null
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                (renameError ?: state.error)?.let {
                    Text(it, color = tokens.danger, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                SaigonPrimaryButton(
                    text = Copy.text(lang, "save"),
                    enabled = !state.isMutating,
                    loading = state.isMutating,
                    onClick = {
                        val clean = renameText.trim()
                        if (clean.isEmpty()) {
                            renameError = Copy.text(lang, "invalidMusicName")
                            return@SaigonPrimaryButton
                        }
                        scope.launch {
                            if (shared.profile.renameMyMusic(target.id, clean) != null) {
                                renamingTrack = null
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                SaigonTextButton(
                    text = Copy.text(lang, "cancel"),
                    onClick = { renamingTrack = null },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }

    pendingDeleteId?.let { targetId ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "dismissMusicAsk"),
            hint = Copy.text(lang, "dismissMusicHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.profile.deleteMyMusic(targetId)) {
                        pendingDeleteId = null
                    }
                }
            },
            onDismiss = { pendingDeleteId = null },
        )
    }
}

@Composable
fun MyProductsScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val lang = shared.session.state.collectAsState().value.language
    val state by shared.profile.state.collectAsState()
    val shopState by shared.shop.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingProduct by remember { mutableStateOf<ProductDto?>(null) }
    var pendingDeleteProduct by remember { mutableStateOf<ProductDto?>(null) }

    LaunchedEffect(Unit) { shared.profile.loadMyProducts() }

    SaigonPageShell(
        title = Copy.text(lang, "yourLessons"),
        onBack = onBack,
        topActions = {
            SaigonIconButton(onClick = { showCreateDialog = true }, overlay = false) {
                Icon(Icons.Default.Add, contentDescription = Copy.text(lang, "createProduct"), modifier = Modifier.size(20.dp))
            }
        },
    ) {
        if (state.isLoading && state.myProducts.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myProducts.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noProducts"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myProducts, key = { it.id }) { product ->
                    SaigonCard(
                        onClick = { onNavigate(AppRoute.Product(product.id)) },
                        borderWidth = 2.dp,
                        cornerRadius = 16.dp,
                        contentPadding = PaddingValues(10.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                val photo = product.photoUrls.firstOrNull()
                                if (!photo.isNullOrBlank()) {
                                    AsyncImage(
                                        model = photo,
                                        contentDescription = product.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier
                                            .size(84.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(SaigonColors.Card),
                                    )
                                } else {
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(84.dp)
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(SaigonColors.Card),
                                    ) {
                                        Text("🛍️", fontSize = 26.sp)
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.weight(1f)) {
                                    Text(product.name, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                    Text(formatVnd(product.price), color = tokens.accent, fontWeight = FontWeight.ExtraBold)
                                    if (product.description.isNotBlank()) {
                                        Text(
                                            product.description,
                                            color = tokens.muted,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SaigonTinyPill(
                                    label = Copy.text(lang, "edit"),
                                    onClick = { editingProduct = product },
                                )
                                SaigonTinyPill(
                                    label = Copy.text(lang, "delete"),
                                    danger = true,
                                    onClick = { pendingDeleteProduct = product },
                                )
                            }
                        }
                    }
                }
                if (state.myProductsNextCursor != null) {
                    item {
                        SaigonTextButton(
                            text = Copy.text(lang, "loadMore"),
                            onClick = { shared.profile.loadMyProducts(loadMore = true) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        ProductEditorDialog(
            existing = null,
            shared = shared,
            language = lang,
            onSaved = { shared.profile.loadMyProducts() },
            onDismiss = { showCreateDialog = false },
        )
    }

    editingProduct?.let { target ->
        ProductEditorDialog(
            existing = target,
            shared = shared,
            language = lang,
            onSaved = { shared.profile.loadMyProducts() },
            onDismiss = { editingProduct = null },
        )
    }

    pendingDeleteProduct?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteProductAsk"),
            hint = Copy.text(lang, "deleteProductHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = shopState.isSubmitting,
            onConfirm = {
                scope.launch {
                    if (shared.shop.deleteProduct(target.id)) {
                        pendingDeleteProduct = null
                        shared.profile.loadMyProducts()
                    }
                }
            },
            onDismiss = { pendingDeleteProduct = null },
        )
    }
}

@Composable
fun MyRoomsScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val sessionState by shared.session.state.collectAsState()
    val state by shared.rooms.state.collectAsState()
    val lang = sessionState.language
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var pendingDelete by remember { mutableStateOf<RoomDto?>(null) }
    var pendingEdit by remember { mutableStateOf<RoomDto?>(null) }
    var pendingEditAction by remember { mutableStateOf<Pair<RoomDto, RoomActionDto>?>(null) }
    var pendingDeleteAction by remember { mutableStateOf<Pair<RoomDto, RoomActionDto>?>(null) }

    LaunchedEffect(Unit) { shared.rooms.loadMine() }

    SaigonPageShell(
        title = Copy.text(lang, "myRooms"),
        onBack = onBack,
    ) {
        if (state.isLoadingMine && state.myRooms.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myRooms.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noMyRooms"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myRooms, key = { it.id }) { room ->
                    SaigonCard(
                        onClick = { onNavigate(AppRoute.Room(room.id)) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(SaigonBrushes.primaryGradient),
                                ) {
                                    room.photoUrl?.takeIf { it.isNotBlank() }?.let { photoUrl ->
                                        AsyncImage(
                                            model = photoUrl,
                                            contentDescription = RoomsStore.localizedName(room, lang),
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = RoomsStore.localizedName(room, lang),
                                        color = tokens.text,
                                        fontWeight = FontWeight.ExtraBold,
                                        fontSize = 16.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = RoomsStore.localizedDescription(room, lang).ifBlank { "${room.memberCount} ${Copy.text(lang, "roomPeople")}" },
                                        color = tokens.muted,
                                        fontSize = 13.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                SaigonIconButton(onClick = { pendingEdit = room }, overlay = false) {
                                    Icon(Icons.Default.Edit, contentDescription = Copy.text(lang, "edit"), tint = tokens.accent)
                                }
                                SaigonIconButton(onClick = { pendingDelete = room }, overlay = false) {
                                    Icon(Icons.Default.Delete, contentDescription = Copy.text(lang, "delete"), tint = tokens.danger)
                                }
                            }
                            if (room.actions.isNotEmpty()) {
                                Text(
                                    text = Copy.text(lang, "roomActions"),
                                    color = tokens.muted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(start = 4.dp),
                                )
                                room.actions.forEach { action ->
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        modifier = Modifier.fillMaxWidth().padding(start = 4.dp),
                                    ) {
                                        Text(
                                            text = RoomsStore.localizedText(action, lang),
                                            color = tokens.text,
                                            fontSize = 14.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                        SaigonIconButton(onClick = { pendingEditAction = room to action }, overlay = false) {
                                            Icon(Icons.Default.Edit, contentDescription = Copy.text(lang, "edit"), tint = tokens.accent)
                                        }
                                        SaigonIconButton(onClick = { pendingDeleteAction = room to action }, overlay = false) {
                                            Icon(Icons.Default.Delete, contentDescription = Copy.text(lang, "delete"), tint = tokens.danger)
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

    pendingDelete?.let { room ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteRoomAsk"),
            hint = Copy.text(lang, "deleteRoomHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = room.id in state.deletingRoomIds,
            onConfirm = {
                scope.launch {
                    if (shared.rooms.deleteMyRoom(room.id)) pendingDelete = null
                }
            },
            onDismiss = { pendingDelete = null },
        )
    }

    pendingEdit?.let { room ->
        CreateRoomDialog(
            shared = shared,
            language = lang,
            existingRoom = room,
            onDismiss = { pendingEdit = null },
            onCreated = { pendingEdit = null },
        )
    }

    pendingEditAction?.let { (room, action) ->
        RoomActionDialog(
            shared = shared,
            language = lang,
            roomId = room.id,
            existingAction = action,
            onDismiss = { pendingEditAction = null },
        )
    }

    pendingDeleteAction?.let { (room, action) ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteRoomActionAsk"),
            hint = Copy.text(lang, "deleteRoomActionHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = room.id in state.mutatingRoomIds,
            onConfirm = {
                scope.launch {
                    if (shared.rooms.deleteMyRoomAction(room.id, action.id) != null) pendingDeleteAction = null
                }
            },
            onDismiss = { pendingDeleteAction = null },
        )
    }
}

@Composable
fun MyActivitiesScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val sessionState by shared.session.state.collectAsState()
    val lang = sessionState.language
    val state by shared.profile.state.collectAsState()
    val activityState by shared.activity.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var editingActivity by remember { mutableStateOf<ActivityDto?>(null) }
    var deletingActivity by remember { mutableStateOf<ActivityDto?>(null) }
    var zoomPhoto by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(Unit) { shared.profile.loadMyActivities() }

    SaigonPageShell(
        title = Copy.text(lang, "myActivities"),
        onBack = onBack,
    ) {
        if (state.isLoading && state.myActivities.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myActivities.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noActivities"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myActivities, key = { it.id }) { act ->
                    ActivityCard(
                        activity = act,
                        language = lang,
                        viewerId = sessionState.me?.id,
                        showLocation = true,
                        isMutating = activityState.isMutating,
                        onOpen = { onNavigate(AppRoute.Activity(act.id)) },
                        onToggleInterest = {
                            scope.launch {
                                if (shared.activity.toggleInterest(act.id, act.interested) != null) {
                                    shared.profile.loadMyActivities()
                                }
                            }
                        },
                        onOpenLocation = {
                            val token = openLocationDestination(
                                shared = shared,
                                name = act.locationName,
                                placeId = act.placeId,
                                locationId = act.locationId,
                                lat = act.lat,
                                lng = act.lng,
                            )
                            onNavigate(AppRoute.Location(token))
                        },
                        onOpenPhoto = { url -> zoomPhoto = url },
                        footer = {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                SaigonTinyPill(
                                    label = Copy.text(lang, "edit"),
                                    onClick = { editingActivity = act },
                                )
                                SaigonTinyPill(
                                    label = Copy.text(lang, "delete"),
                                    danger = true,
                                    onClick = { deletingActivity = act },
                                )
                            }
                        },
                    )
                }
            }
        }
    }

    editingActivity?.let { act ->
        ActivityEditorDialog(
            existing = act,
            locationName = act.locationName,
            locationId = act.locationId,
            placeId = act.placeId,
            lat = act.lat,
            lng = act.lng,
            shared = shared,
            language = lang,
            onSaved = {
                editingActivity = null
                shared.profile.loadMyActivities()
            },
            onDismiss = { editingActivity = null },
        )
    }

    deletingActivity?.let { act ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteActivityAsk"),
            hint = Copy.text(lang, "deleteActivityHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = activityState.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.activity.deleteActivity(act.id)) {
                        deletingActivity = null
                        shared.profile.loadMyActivities()
                    }
                }
            },
            onDismiss = { deletingActivity = null },
        )
    }

    zoomPhoto?.let { PhotoViewerDialog(photoUrl = it, onDismiss = { zoomPhoto = null }) }
}

@Composable
fun MyOrdersScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onBack: () -> Unit,
) {
    val lang = shared.session.state.collectAsState().value.language
    val state by shared.profile.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { shared.profile.loadMyOrders() }

    SaigonPageShell(
        title = Copy.text(lang, "productOrdersCount", mapOf("count" to state.openOrdersCount.toString())),
        onBack = onBack,
    ) {
        if (state.isLoading && state.myOrders.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                SaigonSpinner()
            }
        } else if (state.myOrders.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(Copy.text(lang, "noProductOrders"), color = tokens.muted)
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            ) {
                items(state.myOrders, key = { it.id }) { order ->
                    SaigonCard(
                        borderColor = if (!order.resolved) tokens.accent else if (tokens.isDark) tokens.line else null,
                        borderWidth = 2.dp,
                        cornerRadius = 16.dp,
                        contentPadding = PaddingValues(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .alpha(if (order.resolved) 0.75f else 1f),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(order.productName, color = tokens.text, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
                                Text(formatVnd(order.price), color = tokens.accent, fontWeight = FontWeight.ExtraBold)
                            }
                            Text(
                                "${order.buyerName.orEmpty()} · ${order.buyerPhone.orEmpty()}".uppercase(),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.ExtraBold,
                                color = tokens.muted,
                            )
                            if (order.message.isNotBlank()) Text(order.message, color = tokens.text)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                order.contactChatId?.let { chatId ->
                                    SaigonOutlinedPillButton(
                                        text = Copy.text(lang, "openChat"),
                                        onClick = { onNavigate(AppRoute.Chat(chatId)) },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                                if (order.contactMethod == "zalo" && !order.buyerPhone.isNullOrBlank()) {
                                    SaigonOutlinedPillButton(
                                        text = "Zalo",
                                        onClick = { AndroidIntents.openExternalUrl(context, "https://zalo.me/${order.buyerPhone}") },
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    )
                                }
                                SaigonSecondaryButton(
                                    text = Copy.text(lang, if (order.resolved) "markUnresolved" else "markResolved"),
                                    onClick = { scope.launch { shared.profile.resolveOrder(order.id, !order.resolved) } },
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
                if (state.myOrdersNextCursor != null) {
                    item {
                        SaigonTextButton(
                            text = Copy.text(lang, "loadMore"),
                            onClick = { shared.profile.loadMyOrders(loadMore = true) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FeatureSuggestionsScreen(
    shared: TownSharedClient,
    onBack: () -> Unit,
) {
    val sessionState by shared.session.state.collectAsState()
    val state by shared.profile.state.collectAsState()
    val lang = sessionState.language
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var input by remember { mutableStateOf("") }
    var pendingDeleteFeature by remember { mutableStateOf<FeatureSuggestionDto?>(null) }

    LaunchedEffect(Unit) { shared.profile.loadFeatures() }

    SaigonPageShell(
        title = Copy.text(lang, "allFeatures"),
        onBack = onBack,
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(horizontal = 18.dp, vertical = 10.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SaigonTextField(
                    value = input,
                    onValueChange = { if (it.length <= Limits.FEATURE_MAX) input = it },
                    placeholder = Copy.text(lang, "suggestFeatureHint"),
                    singleLine = false,
                    minLines = 2,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SaigonPrimaryButton(
                        text = Copy.text(lang, "submitFeature"),
                        enabled = input.isNotBlank() && !state.isMutating,
                        dimWhenDisabled = false,
                        onClick = {
                            val text = input.trim()
                            scope.launch {
                                if (shared.profile.createFeature(text) != null) input = ""
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (state.isLoading && state.features.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SaigonSpinner()
                }
            } else if (state.features.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                    Text(Copy.text(lang, "noFeatures"), color = tokens.muted)
                }
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.navigationBarsPadding(),
                ) {
                    items(state.features, key = { it.id }) { feat ->
                        SaigonCard(
                            borderWidth = 2.dp,
                            cornerRadius = 14.dp,
                            modifier = Modifier
                                .fillMaxWidth()
                                .alpha(if (feat.resolved) 0.72f else 1f),
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                    modifier = Modifier
                                        .width(58.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(if (feat.voted) tokens.accent else tokens.surface)
                                        .border(
                                            2.dp,
                                            if (feat.voted) tokens.accent else tokens.line,
                                            RoundedCornerShape(12.dp),
                                        )
                                        .clickable { scope.launch { shared.profile.voteFeature(feat.id) } }
                                        .padding(horizontal = 8.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        "▲",
                                        fontSize = 13.sp,
                                        lineHeight = 14.sp,
                                        color = if (feat.voted) Color.White else tokens.text,
                                    )
                                    Text(
                                        feat.voteCount.toString(),
                                        fontSize = 16.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (feat.voted) Color.White else tokens.text,
                                    )
                                    Text(
                                        Copy.text(lang, if (feat.voted) "voted" else "vote").uppercase(),
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        color = if (feat.voted) Color.White else tokens.muted,
                                    )
                                }
                                Column(
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    if (feat.resolved) {
                                        Text(
                                            Copy.text(lang, "featureResolved").uppercase(),
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            color = tokens.accent,
                                        )
                                    }
                                    Text(feat.text, color = tokens.text, fontWeight = FontWeight.Medium)
                                    if (sessionState.me?.admin == true) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            itemVerticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            if (!feat.resolved) {
                                                SaigonTinyPill(
                                                    label = Copy.text(lang, "resolveFeature"),
                                                    onClick = { scope.launch { shared.profile.resolveFeature(feat.id) } },
                                                )
                                            }
                                            SaigonTinyPill(
                                                label = Copy.text(lang, "delete"),
                                                danger = true,
                                                onClick = { pendingDeleteFeature = feat },
                                            )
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

    pendingDeleteFeature?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteFeatureAsk"),
            hint = Copy.text(lang, "deleteFeatureHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.profile.deleteFeature(target.id)) {
                        pendingDeleteFeature = null
                    }
                }
            },
            onDismiss = { pendingDeleteFeature = null },
        )
    }
}
