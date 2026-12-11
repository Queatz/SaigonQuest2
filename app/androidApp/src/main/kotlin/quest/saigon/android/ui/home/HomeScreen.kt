package quest.saigon.android.ui.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.Handshake
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import quest.saigon.AppRoute
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.Limits
import quest.saigon.android.media.ImagePreparer
import quest.saigon.android.media.UiSounds
import quest.saigon.android.theme.LivvicFontFamily
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.theme.SaigonColors
import quest.saigon.android.ui.components.NotificationBellButton
import quest.saigon.android.ui.components.NotificationsSheet
import quest.saigon.android.ui.components.SaigonCard
import quest.saigon.android.ui.components.SaigonIconButton
import quest.saigon.android.ui.components.SaigonPillChip
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonSecondaryButton
import quest.saigon.android.ui.components.SaigonSpinner
import quest.saigon.android.ui.components.SaigonTextField
import quest.saigon.android.ui.components.UserAvatar
import quest.saigon.android.ui.components.ViewerButton
import quest.saigon.android.ui.components.rememberDirectMessageOpener
import quest.saigon.android.ui.components.saigonSoftShadow
import quest.saigon.android.ui.profile.MiniProfileSheet
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.CreateThingRequest
import quest.saigon.shared.model.EventPersonDto
import quest.saigon.shared.model.MeDto
import quest.saigon.shared.model.PostCardDto
import quest.saigon.shared.model.ThingDto
import quest.saigon.shared.model.TopicDto
import quest.saigon.shared.store.ThingStore
import town.saigon.R

@Composable
fun HomeScreen(
    shared: TownSharedClient,
    onNavigate: (AppRoute) -> Unit,
    onNavigatePath: (String) -> Unit,
    onRequireAuth: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val sessionState by shared.session.state.collectAsState()
    val thingState by shared.things.state.collectAsState()
    val feedState by shared.feed.state.collectAsState()
    val msgState by shared.messages.state.collectAsState()
    val notifState by shared.notifications.state.collectAsState()
    val proposalState by shared.proposals.state.collectAsState()
    val lang = sessionState.language
    val me = sessionState.me
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var showNotifications by remember { mutableStateOf(false) }
    var interestedThing by remember { mutableStateOf<ThingDto?>(null) }
    var peekDismissed by remember(me?.id) { mutableStateOf(false) }
    var showPlans by remember { mutableStateOf(false) }
    var miniProfileUserId by remember { mutableStateOf<String?>(null) }
    val openDirectMessage = rememberDirectMessageOpener(shared, onNavigate, onRequireAuth)

    LaunchedEffect(me?.id) {
        shared.things.loadTopics()
        shared.things.loadThings()
        shared.feed.loadInitial()
        if (me != null) shared.proposals.refresh()
    }

    val activePlans = proposalState.plans.filter { it.chatId.isNotBlank() && !it.cancelled }
    val showPeek = me != null && !peekDismissed && !showNotifications && interestedThing == null &&
        (proposalState.incoming.isNotEmpty() || activePlans.isNotEmpty())

    val stories = feedState.posts.take(Limits.STORIES_LIMIT)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(tokens.bg)
            .statusBarsPadding()
            .imePadding(),
    ) {
        HomeHeader(
            lang = lang,
            me = me,
            unreadMessages = msgState.unreadCount,
            unreadNotifications = notifState.unreadCount,
            onMessages = { onNavigate(AppRoute.Messages) },
            onNotifications = { showNotifications = true },
            onDiscover = {
                UiSounds.tap()
                onNavigate(AppRoute.Discover)
            },
            onPlans = {
                UiSounds.tap()
                showPlans = true
            },
            hasPendingProposals = proposalState.incoming.isNotEmpty(),
            onProfile = { onNavigate(AppRoute.Profile) },
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 40.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "stories") {
                StoriesRow(
                    posts = stories,
                    lang = lang,
                    onPost = { onNavigate(AppRoute.Post(it)) },
                    onAdd = {
                        if (me == null) {
                            onRequireAuth()
                        } else {
                            UiSounds.tap()
                            onNavigate(AppRoute.NewPost)
                        }
                    },
                    onSeeAll = {
                        UiSounds.tap()
                        onNavigate(AppRoute.Feed)
                    },
                )
            }
            item(key = "interests-header") {
                Text(
                    text = Copy.text(lang, "interestsHeader"),
                    color = tokens.text,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 16.sp,
                )
            }
            item(key = "start") {
                StartThingInput(
                    shared = shared,
                    lang = lang,
                    me = me,
                    signedIn = me != null,
                    isMutating = thingState.isMutating,
                    topics = thingState.topics,
                    onRequireAuth = onRequireAuth,
                )
            }
            item(key = "topics") {
                TopicChipsRow(
                    lang = lang,
                    popular = thingState.popular,
                    topics = thingState.topics,
                    selectedTopicIds = thingState.selectedTopicIds,
                    onPopular = {
                        UiSounds.toggle()
                        shared.things.setPopular(!thingState.popular)
                    },
                    onToggleTopic = {
                        UiSounds.toggle()
                        shared.things.toggleTopic(it)
                    },
                )
            }
            if (thingState.isLoading && thingState.things.isEmpty()) {
                item(key = "loading") {
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                    ) { SaigonSpinner() }
                }
            } else if (thingState.things.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = Copy.text(lang, "thingsEmpty"),
                        color = tokens.muted,
                        fontSize = 15.sp,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(thingState.things, key = { it.id }) { thing ->
                ThingCard(
                    thing = thing,
                    lang = lang,
                    busy = thingState.isMutating,
                    onToggleInterest = {
                        if (me == null) {
                            onRequireAuth()
                        } else {
                            UiSounds.tap()
                            scope.launch { shared.things.toggleInterest(thing.id, thing.interested) }
                        }
                    },
                    onSeeInterested = {
                        UiSounds.tap()
                        interestedThing = thing
                    },
                )
            }
            if (thingState.nextCursor != null) {
                item(key = "more") {
                    LaunchedEffect(Unit) { shared.things.loadMore() }
                    Row(
                        horizontalArrangement = Arrangement.Center,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 16.dp),
                    ) { SaigonSpinner() }
                }
            }
        }
    }

    if (showNotifications) {
        NotificationsSheet(
            store = shared.notifications,
            language = lang,
            onDismiss = { showNotifications = false },
            onNavigatePath = onNavigatePath,
            onOpenDirectMessage = openDirectMessage,
            onOpenDoingNowGroup = { shareId ->
                if (me == null) {
                    onRequireAuth()
                } else {
                    scope.launch {
                        shared.doingNows.openGroupChat(shareId)?.let { chat ->
                            showNotifications = false
                            onNavigate(AppRoute.Chat(chat.id))
                        }
                    }
                }
            },
            proposals = shared.proposals,
            onOpenThing = { thingId ->
                scope.launch {
                    val thing = shared.things.get(thingId)
                    if (thing != null) {
                        interestedThing = thing
                    } else {
                        android.widget.Toast.makeText(context, Copy.text(lang, "thingUnavailable"), android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            },
        )
    }

    interestedThing?.let { thing ->
        InterestedUsersSheet(
            shared = shared,
            thing = thing,
            language = lang,
            onDismiss = { interestedThing = null },
            onLeft = { interestedThing = null },
            onOpenPlans = {
                interestedThing = null
                showPlans = true
            },
            onOpenProfile = { miniProfileUserId = it },
        )
    }

    if (showPeek || showPlans) {
        PeekSheet(
            shared = shared,
            language = lang,
            onDismiss = {
                peekDismissed = true
                showPlans = false
            },
            onOpenChat = { onNavigate(AppRoute.Chat(it)) },
            onOpenProfile = { miniProfileUserId = it },
        )
    }

    miniProfileUserId?.let { userId ->
        MiniProfileSheet(
            userId = userId,
            shared = shared,
            language = lang,
            onNavigate = onNavigate,
            onRequireAuth = onRequireAuth,
            onDismiss = { miniProfileUserId = null },
        )
    }
}

@Composable
private fun rememberAppIconPainter(): Painter {
    val context = LocalContext.current
    return remember(context) {
        val px = 192
        val bmp = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
        context.getDrawable(R.mipmap.ic_launcher)?.let {
            it.setBounds(0, 0, px, px)
            it.draw(Canvas(bmp))
        }
        BitmapPainter(bmp.asImageBitmap())
    }
}

@Composable
private fun HomeHeader(
    lang: Language,
    me: MeDto?,
    unreadMessages: Long,
    unreadNotifications: Long,
    onMessages: () -> Unit,
    onNotifications: () -> Unit,
    onDiscover: () -> Unit,
    onPlans: () -> Unit,
    hasPendingProposals: Boolean,
    onProfile: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = Modifier.weight(1f),
        ) {
            Image(
                painter = rememberAppIconPainter(),
                contentDescription = Copy.text(lang, "appName"),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape),
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (me != null) {
                Box(modifier = Modifier.size(44.dp)) {
                    SaigonIconButton(onClick = onMessages, overlay = false) {
                        Icon(
                            Icons.Outlined.ChatBubbleOutline,
                            contentDescription = Copy.text(lang, "openMessages"),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (unreadMessages > 0L) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .size(if (unreadMessages > 99L) 26.dp else 22.dp)
                                .clip(CircleShape)
                                .background(SaigonColors.NotifyRed)
                                .border(2.dp, Color.White, CircleShape),
                        ) {
                            Text(
                                text = if (unreadMessages > 99) "99+" else unreadMessages.toString(),
                                color = Color.White,
                                fontSize = if (unreadMessages > 99L) 9.sp else 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                            )
                        }
                    }
                }
                NotificationBellButton(
                    unreadCount = unreadNotifications,
                    label = Copy.text(lang, "openNotifications"),
                    onClick = onNotifications,
                    overlay = false,
                )
                Box(modifier = Modifier.size(44.dp)) {
                    SaigonIconButton(onClick = onPlans, overlay = false) {
                        Icon(
                            Icons.Outlined.Handshake,
                            contentDescription = Copy.text(lang, "activePlans"),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    if (hasPendingProposals) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .offset(x = 4.dp, y = (-4).dp)
                                .size(12.dp)
                                .clip(CircleShape)
                                .background(SaigonColors.NotifyRed)
                                .border(2.dp, Color.White, CircleShape),
                        )
                    }
                }
            }
            SaigonIconButton(onClick = onDiscover, overlay = false) {
                Icon(
                    Icons.Outlined.Explore,
                    contentDescription = Copy.text(lang, "discover"),
                    modifier = Modifier.size(20.dp),
                )
            }
            ViewerButton(
                me = me,
                language = lang,
                toComposer = false,
                overlay = false,
                showSignedOutBubble = false,
                onClick = onProfile,
            )
        }
    }
}

@Composable
private fun StoriesRow(
    posts: List<PostCardDto>,
    lang: Language,
    onPost: (String) -> Unit,
    onAdd: () -> Unit,
    onSeeAll: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = Copy.text(lang, "stories"),
            color = tokens.text,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 16.sp,
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "add-story") {
                val shape = RoundedCornerShape(16.dp)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .width(96.dp)
                        .aspectRatio(9f / 16f)
                        .clip(shape)
                        .border(2.dp, tokens.line, shape)
                        .clickable(onClick = onAdd),
                ) {
                    Text(
                        text = "+",
                        color = tokens.accent,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                    Text(
                        text = Copy.text(lang, "addStory"),
                        color = tokens.muted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            items(posts, key = { it.id }) { post ->
                StoryTile(post = post, onClick = { onPost(post.id) })
            }
            item(key = "see-all") {
                val shape = RoundedCornerShape(16.dp)
                val gridPosts = posts.takeLast(4)
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .width(96.dp)
                        .aspectRatio(9f / 16f)
                        .clip(shape)
                        .border(2.dp, tokens.line, shape)
                        .clickable(onClick = onSeeAll),
                ) {
                    if (gridPosts.isNotEmpty()) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(4.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .graphicsLayer { alpha = 0.3f },
                        ) {
                            gridPosts.chunked(2).forEach { pair ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth(),
                                ) {
                                    pair.forEach { post ->
                                        val thumb = post.allPhotoUrls().firstOrNull()
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .fillMaxHeight()
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(tokens.line),
                                        ) {
                                            if (thumb != null) {
                                                AsyncImage(
                                                    model = thumb,
                                                    contentDescription = null,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            }
                                        }
                                    }
                                    if (pair.size == 1) Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                    Text(
                        text = Copy.text(lang, "seeAll"),
                        color = tokens.accent,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }
        }
    }
}

@Composable
private fun StoryTile(post: PostCardDto, onClick: () -> Unit) {
    val tokens = LocalSaigonTokens.current
    val thumb = post.allPhotoUrls().firstOrNull()
    val shape = RoundedCornerShape(16.dp)
    Box(
        modifier = Modifier
            .width(96.dp)
            .aspectRatio(9f / 16f)
            .saigonSoftShadow(shape, 4.dp)
            .clip(shape)
            .background(tokens.card)
            .clickable(onClick = onClick),
    ) {
        if (thumb != null) {
            AsyncImage(
                model = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f)),
                    ),
                )
                .padding(horizontal = 6.dp, vertical = 6.dp),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (post.message.isNotBlank()) {
                    Text(
                        text = post.message,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 12.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    UserAvatar(
                        photoUrl = post.authorPhotoUrl,
                        name = post.authorName,
                        size = 18.dp,
                        borderWidth = 0.dp,
                    )
                    Text(
                        text = post.authorName,
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TopicChipsRow(
    lang: Language,
    popular: Boolean,
    topics: List<TopicDto>,
    selectedTopicIds: Set<String>,
    onPopular: () -> Unit,
    onToggleTopic: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val visibleTopics = if (expanded) topics else topics.take(Limits.TOPICS_PREVIEW_COUNT)
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
    ) {
        SaigonPillChip(
            label = Copy.text(lang, "popular"),
            selected = popular,
            onClick = onPopular,
        )
        visibleTopics.forEach { topic ->
            SaigonPillChip(
                label = if (topic.id == Limits.OTHER_TOPIC_ID) Copy.text(lang, "other") else ThingStore.localizedTopicName(topic, lang),
                selected = topic.id in selectedTopicIds,
                onClick = { onToggleTopic(topic.id) },
                count = topic.thingCount,
            )
        }
        if (topics.size > Limits.TOPICS_PREVIEW_COUNT) {
            SaigonPillChip(
                label = Copy.text(lang, if (expanded) "seeLess" else "seeMore"),
                selected = false,
                onClick = { expanded = !expanded },
            )
        }
    }
}

@Composable
private fun StartThingInput(
    shared: TownSharedClient,
    lang: Language,
    me: MeDto?,
    signedIn: Boolean,
    isMutating: Boolean,
    topics: List<TopicDto>,
    onRequireAuth: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var selectedTopicId by remember { mutableStateOf<String?>(null) }
    var newTopicMode by remember { mutableStateOf(false) }
    var newTopicName by remember { mutableStateOf("") }
    var photoBytes by remember { mutableStateOf<ByteArray?>(null) }

    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) {
            scope.launch { photoBytes = ImagePreparer.prepareSquareOrOriginal(context, uri) }
        }
    }

    val revealed = text.trim().length >= Limits.THING_MIN_CHARS

    SaigonCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.animateContentSize(),
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (me != null) {
                    UserAvatar(photoUrl = me.photoUrl, name = me.name, size = 36.dp)
                }
                SaigonTextField(
                    value = text,
                    onValueChange = { if (it.length <= Limits.THING_TEXT_MAX) text = it },
                    placeholder = Copy.text(lang, "whatToDo"),
                    singleLine = false,
                    minLines = 1,
                    maxLines = 4,
                    containerColor = tokens.card,
                    modifier = Modifier.weight(1f),
                )
            }
            if (revealed) {
                Text(
                    text = Copy.text(lang, "pickTopic"),
                    color = tokens.muted,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    topics.forEach { topic ->
                        if (topic.id == Limits.OTHER_TOPIC_ID) return@forEach
                        SaigonPillChip(
                            label = ThingStore.localizedTopicName(topic, lang),
                            selected = !newTopicMode && selectedTopicId == topic.id,
                            onClick = {
                                UiSounds.toggle()
                                newTopicMode = false
                                selectedTopicId = if (selectedTopicId == topic.id) null else topic.id
                            },
                        )
                    }
                    SaigonPillChip(
                        label = Copy.text(lang, "newTopic"),
                        selected = newTopicMode,
                        onClick = {
                            UiSounds.toggle()
                            newTopicMode = !newTopicMode
                            if (newTopicMode) selectedTopicId = null
                        },
                    )
                }
                if (newTopicMode) {
                    SaigonTextField(
                        value = newTopicName,
                        onValueChange = { if (it.length <= Limits.TOPIC_NAME_MAX) newTopicName = it },
                        placeholder = Copy.text(lang, "newTopic"),
                        containerColor = tokens.card,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    val bytes = photoBytes
                    if (bytes != null) {
                        Box(modifier = Modifier.size(56.dp)) {
                            val bitmap = remember(bytes) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                            if (bitmap != null) {
                                Image(
                                    bitmap = bitmap.asImageBitmap(),
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .clip(RoundedCornerShape(12.dp)),
                                )
                            }
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .offset(x = 6.dp, y = (-6).dp)
                                    .size(22.dp)
                                    .clip(CircleShape)
                                    .background(Color.Black.copy(alpha = 0.65f))
                                    .clickable { photoBytes = null },
                            ) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = Copy.text(lang, "removePhoto"),
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp),
                                )
                            }
                        }
                    } else {
                        SaigonSecondaryButton(
                            text = Copy.text(lang, "addPhoto"),
                            onClick = {
                                photoPicker.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                )
                            },
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                        )
                    }
                    Spacer(modifier = Modifier.weight(1f))
                    SaigonPrimaryButton(
                        text = Copy.text(lang, "addThisActivity"),
                        loading = isMutating,
                        enabled = !isMutating,
                        onClick = {
                            if (!signedIn) {
                                onRequireAuth()
                                return@SaigonPrimaryButton
                            }
                            val trimmed = text.trim()
                            if (trimmed.length < Limits.THING_MIN_CHARS) return@SaigonPrimaryButton
                            val topicName = if (selectedTopicId == null) {
                                newTopicName.trim().takeIf { it.isNotBlank() }
                            } else {
                                null
                            }
                            val request = CreateThingRequest(
                                text = trimmed,
                                topicId = selectedTopicId,
                                topicName = topicName,
                            )
                            val pendingPhoto = photoBytes
                            scope.launch {
                                val created = shared.things.createThing(request)
                                if (created != null) {
                                    if (pendingPhoto != null) {
                                        shared.things.uploadPhoto(created.id, pendingPhoto)
                                    }
                                    val createdTopicId = created.topicId
                                    if (topicName != null && createdTopicId != null &&
                                        createdTopicId !in shared.things.state.value.selectedTopicIds
                                    ) {
                                        shared.things.toggleTopic(createdTopicId)
                                    }
                                    UiSounds.success()
                                    text = ""
                                    selectedTopicId = null
                                    newTopicMode = false
                                    newTopicName = ""
                                    photoBytes = null
                                }
                            }
                        },
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ThingCard(
    thing: ThingDto,
    lang: Language,
    busy: Boolean,
    onToggleInterest: () -> Unit,
    onSeeInterested: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    var initialized by remember { mutableStateOf(false) }
    val ctaScale = remember { Animatable(1f) }
    LaunchedEffect(thing.interested) {
        if (!initialized) {
            initialized = true
            return@LaunchedEffect
        }
        ctaScale.snapTo(0.9f)
        ctaScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
    }

    val cardInteraction = remember { MutableInteractionSource() }
    val cardPressed by cardInteraction.collectIsPressedAsState()
    SaigonCard(
        modifier = Modifier
            .fillMaxWidth()
            .graphicsLayer {
                val scale = if (cardPressed) 0.99f else 1f
                scaleX = scale
                scaleY = scale
            },
        onClick = onSeeInterested,
        interactionSource = cardInteraction,
    ) {
        Text(
            text = ThingStore.localizedTopicName(thing, lang).ifBlank { Copy.text(lang, "other") },
            color = tokens.accent,
            fontSize = 12.sp,
            fontWeight = FontWeight.ExtraBold,
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = ThingStore.localizedText(thing, lang),
            color = tokens.text,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
            lineHeight = 23.sp,
        )
        if (!thing.photoUrl.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(10.dp))
            AsyncImage(
                model = thing.photoUrl,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 10f)
                    .clip(RoundedCornerShape(16.dp)),
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            InterestedFaceStack(people = thing.interestedPeople)
            if (thing.interestedCount > 0L) {
                Text(
                    text = thing.interestedCount.toString(),
                    color = tokens.muted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(modifier = Modifier.weight(1f))
            Box(modifier = Modifier.graphicsLayer { scaleX = ctaScale.value; scaleY = ctaScale.value }) {
                if (thing.interested) {
                    SaigonSecondaryButton(
                        text = Copy.text(lang, "seeInterested"),
                        onClick = onSeeInterested,
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    )
                } else {
                    SaigonPrimaryButton(
                        text = Copy.text(lang, "countMeIn"),
                        onClick = onToggleInterest,
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun InterestedFaceStack(
    people: List<EventPersonDto>,
    modifier: Modifier = Modifier,
) {
    val faces = people.take(Limits.WANT_CARD_MEMBER_LIMIT)
    if (faces.isEmpty()) return
    val tokens = LocalSaigonTokens.current
    val faceSize = 26.dp
    val overlap = 18.dp
    Box(
        modifier = modifier
            .width(faceSize + overlap * (faces.size - 1).toFloat())
            .height(faceSize),
    ) {
        faces.forEachIndexed { index, person ->
            UserAvatar(
                photoUrl = person.photoUrl,
                name = person.name,
                size = faceSize,
                borderColor = tokens.surface,
                borderWidth = 2.dp,
                modifier = Modifier
                    .offset(x = overlap * index.toFloat())
                    .zIndex(index.toFloat()),
            )
        }
    }
}
