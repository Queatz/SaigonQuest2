package quest.saigon.android.ui.admin

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.Limits
import quest.saigon.PostAge
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.ui.components.LinkifiedText
import quest.saigon.android.ui.components.SaigonCard
import quest.saigon.android.ui.components.SaigonConfirmDialog
import quest.saigon.android.ui.components.SaigonDialog
import quest.saigon.android.ui.components.SaigonPageShell
import quest.saigon.android.ui.components.SaigonPillChip
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonSpinner
import quest.saigon.android.ui.components.SaigonTextButton
import quest.saigon.android.ui.components.SaigonTextField
import quest.saigon.android.ui.components.SaigonTinyPill
import quest.saigon.android.ui.components.UserAvatar
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.AdminPostDto
import quest.saigon.shared.model.CommentCardDto
import quest.saigon.shared.model.DoingNowDto
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.model.ThingDto
import quest.saigon.shared.model.TopicDto
import quest.saigon.shared.model.WantDto
import quest.saigon.shared.platform.currentTimeMillis

private enum class AdminTab { USERS, POSTS, COMMENTS, WANTS, DOING_NOWS, ROOMS, THINGS, TOPICS }

@Composable
fun AdminScreen(
    shared: TownSharedClient,
    onBack: () -> Unit,
) {
    val lang = shared.session.state.collectAsState().value.language
    val state by shared.admin.state.collectAsState()
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(AdminTab.USERS) }
    var pendingDeletePost by remember { mutableStateOf<AdminPostDto?>(null) }
    var pendingDeleteComment by remember { mutableStateOf<CommentCardDto?>(null) }
    var pendingDeleteWant by remember { mutableStateOf<WantDto?>(null) }
    var pendingDeleteDoingNow by remember { mutableStateOf<DoingNowDto?>(null) }
    var pendingDeleteRoom by remember { mutableStateOf<RoomDto?>(null) }
    var pendingDeleteThing by remember { mutableStateOf<ThingDto?>(null) }
    var pendingDeleteTopic by remember { mutableStateOf<TopicDto?>(null) }
    var editingThing by remember { mutableStateOf<ThingDto?>(null) }

    LaunchedEffect(Unit) {
        if (shared.admin.verifyAdmin()) {
            shared.admin.loadUsers()
            shared.admin.loadPosts()
            shared.admin.loadComments()
            shared.admin.loadWants()
            shared.admin.loadDoingNows()
            shared.admin.loadRooms()
            shared.admin.loadThings()
            shared.admin.loadTopics()
        }
    }

    SaigonPageShell(
        title = Copy.text(lang, "admin"),
        onBack = onBack,
        backContentDescription = Copy.text(lang, "back"),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            if (!state.checked || (state.isLoading && !state.isAdmin)) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    SaigonSpinner()
                }
            } else if (!state.isAdmin) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(Copy.text(lang, "notFound"), color = tokens.muted)
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                ) {
                    SaigonPillChip(selected = tab == AdminTab.USERS, onClick = { tab = AdminTab.USERS }, label = Copy.text(lang, "adminUsers"))
                    SaigonPillChip(selected = tab == AdminTab.POSTS, onClick = { tab = AdminTab.POSTS }, label = Copy.text(lang, "adminPosts"))
                    SaigonPillChip(selected = tab == AdminTab.COMMENTS, onClick = { tab = AdminTab.COMMENTS }, label = Copy.text(lang, "adminComments"))
                    SaigonPillChip(selected = tab == AdminTab.WANTS, onClick = { tab = AdminTab.WANTS }, label = Copy.text(lang, "adminWants"))
                    SaigonPillChip(selected = tab == AdminTab.DOING_NOWS, onClick = { tab = AdminTab.DOING_NOWS }, label = Copy.text(lang, "adminDoingNows"))
                    SaigonPillChip(selected = tab == AdminTab.ROOMS, onClick = { tab = AdminTab.ROOMS }, label = Copy.text(lang, "adminRooms"))
                    SaigonPillChip(selected = tab == AdminTab.THINGS, onClick = { tab = AdminTab.THINGS }, label = Copy.text(lang, "adminThings"))
                    SaigonPillChip(selected = tab == AdminTab.TOPICS, onClick = { tab = AdminTab.TOPICS }, label = Copy.text(lang, "adminTopics"))
                }

                when (tab) {
                    AdminTab.USERS -> if (state.isLoading && state.users.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.users.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "noUsers"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.users, key = { it.id }) { user ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        UserAvatar(photoUrl = user.photoUrl, name = user.name, size = 44.dp, borderWidth = 0.dp)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text(user.name, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                                if (user.paused) {
                                                    SaigonTinyPill(label = Copy.text(lang, "paused"), danger = true)
                                                }
                                            }
                                            if (user.intro.isNotBlank()) {
                                                Text(user.intro, fontSize = 13.sp, color = tokens.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            }
                                            Text(
                                                Copy.text(lang, "postCount", mapOf("count" to user.postCount.toString())),
                                                fontSize = 13.sp,
                                                color = tokens.muted,
                                            )
                                        }
                                        SaigonTinyPill(
                                            label = Copy.text(lang, if (user.paused) "unpauseUser" else "pauseUser"),
                                            danger = !user.paused,
                                            onClick = { scope.launch { shared.admin.setUserPaused(user.id, !user.paused) } },
                                        )
                                    }
                                }
                            }
                            if (state.usersNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadUsers(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.POSTS -> if (state.isLoading && state.posts.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.posts.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "noPosts"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.posts, key = { it.id }) { post ->
                                SaigonCard(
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
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                UserAvatar(photoUrl = post.authorPhotoUrl, name = post.authorName, size = 28.dp, borderWidth = 0.dp)
                                                Text(post.authorName, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                            }
                                            Text(post.message, color = tokens.text, maxLines = 3, overflow = TextOverflow.Ellipsis, fontSize = 14.sp)
                                            if (!post.musicName.isNullOrBlank()) {
                                                Text("🎵 ${post.musicName}", color = tokens.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                            SaigonTinyPill(
                                                label = Copy.text(lang, "delete"),
                                                danger = true,
                                                onClick = { pendingDeletePost = post },
                                            )
                                        }
                                    }
                                }
                            }
                            if (state.postsNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadPosts(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.COMMENTS -> if (state.isLoading && state.comments.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.comments.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "noComments"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.comments, key = { it.id }) { comment ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.Top,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        UserAvatar(photoUrl = comment.authorPhotoUrl, name = comment.authorName, size = 44.dp, borderWidth = 0.dp)
                                        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                Text(comment.authorName, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                                if (comment.createdAt > 0L) {
                                                    val age = PostAge.relative(comment.createdAt, currentTimeMillis(), lang)
                                                    if (!age.isNullOrBlank()) {
                                                        Text(
                                                            age,
                                                            fontSize = 12.sp,
                                                            color = tokens.muted,
                                                        )
                                                    }
                                                }
                                            }
                                            val replyText = comment.replyToText.orEmpty()
                                            if (replyText.isNotBlank()) {
                                                val quoteShape = RoundedCornerShape(topStart = 3.dp, topEnd = 8.dp, bottomEnd = 8.dp, bottomStart = 3.dp)
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(quoteShape)
                                                        .background(tokens.accent.copy(alpha = 0.1f))
                                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                                ) {
                                                    Box(Modifier.width(3.dp).height(14.dp).background(tokens.accent))
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(
                                                        "@${comment.replyToAuthorName.orEmpty()}: $replyText",
                                                        fontSize = 12.sp,
                                                        color = tokens.muted,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            LinkifiedText(text = comment.text, color = tokens.text)
                                            val postSnippet = comment.postText.orEmpty()
                                            if (postSnippet.isNotBlank()) {
                                                val quoteShape = RoundedCornerShape(topStart = 3.dp, topEnd = 8.dp, bottomEnd = 8.dp, bottomStart = 3.dp)
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(quoteShape)
                                                        .background(tokens.bg)
                                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                                ) {
                                                    Box(Modifier.width(3.dp).height(28.dp).background(tokens.line))
                                                    Spacer(Modifier.width(8.dp))
                                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                        Text(
                                                            Copy.text(lang, "onPost").uppercase(),
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.ExtraBold,
                                                            color = tokens.muted,
                                                        )
                                                        Text(
                                                            postSnippet,
                                                            fontSize = 12.sp,
                                                            color = tokens.muted,
                                                            maxLines = 2,
                                                            overflow = TextOverflow.Ellipsis,
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                        SaigonTinyPill(
                                            label = Copy.text(lang, "delete"),
                                            danger = true,
                                            onClick = { pendingDeleteComment = comment },
                                        )
                                    }
                                }
                            }
                            if (state.commentsNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadComments(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.WANTS -> if (state.isLoading && state.wants.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.wants.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "noWants"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.wants, key = { it.id }) { want ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        if (!want.photoUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = want.photoUrl,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(width = 64.dp, height = 44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(tokens.line),
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                            Text(want.name, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                            Text(
                                                Copy.text(lang, "wantMembersCount", mapOf("count" to want.memberCount.toString())),
                                                fontSize = 13.sp,
                                                color = tokens.muted,
                                            )
                                        }
                                        SaigonTinyPill(
                                            label = Copy.text(lang, "delete"),
                                            danger = true,
                                            onClick = { pendingDeleteWant = want },
                                        )
                                    }
                                }
                            }
                            if (state.wantsNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadWants(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.DOING_NOWS -> if (state.isLoading && state.doingNows.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.doingNows.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "noDoingNows"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.doingNows, key = { it.id }) { doingNow ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Text(doingNow.emoji, fontSize = 25.sp)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                            Text(doingNow.name, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                            Text(
                                                Copy.text(lang, "wantMembersCount", mapOf("count" to doingNow.memberCount.toString())),
                                                fontSize = 13.sp,
                                                color = tokens.muted,
                                            )
                                        }
                                        SaigonTinyPill(
                                            label = Copy.text(lang, "delete"),
                                            danger = true,
                                            onClick = { pendingDeleteDoingNow = doingNow },
                                        )
                                    }
                                }
                            }
                            if (state.doingNowsNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadDoingNows(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.ROOMS -> if (state.isLoading && state.rooms.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.rooms.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "noRooms"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.rooms, key = { it.id }) { room ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        if (!room.photoUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = room.photoUrl,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(width = 64.dp, height = 44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(tokens.line),
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                            Text(room.name, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                            Text(
                                                Copy.text(lang, "wantMembersCount", mapOf("count" to room.memberCount.toString())),
                                                fontSize = 13.sp,
                                                color = tokens.muted,
                                            )
                                        }
                                        SaigonTinyPill(
                                            label = Copy.text(lang, "delete"),
                                            danger = true,
                                            onClick = { pendingDeleteRoom = room },
                                        )
                                    }
                                }
                            }
                            if (state.roomsNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadRooms(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.THINGS -> if (state.isLoading && state.things.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.things.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "thingsEmpty"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.things, key = { it.id }) { thing ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        if (!thing.photoUrl.isNullOrBlank()) {
                                            AsyncImage(
                                                model = thing.photoUrl,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier
                                                    .size(width = 64.dp, height = 44.dp)
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(tokens.line),
                                            )
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                            Text(thing.text, color = tokens.text, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            ) {
                                                UserAvatar(photoUrl = thing.authorPhotoUrl, name = thing.authorName, size = 20.dp, borderWidth = 0.dp)
                                                Text(thing.authorName, fontSize = 13.sp, color = tokens.muted)
                                                Text(
                                                    text = thing.topicName.orEmpty().ifBlank { Copy.text(lang, "other") },
                                                    fontSize = 13.sp,
                                                    color = tokens.muted,
                                                )
                                            }
                                            Text(
                                                Copy.text(lang, "interestedCount", mapOf("count" to thing.interestedCount.toString())),
                                                fontSize = 13.sp,
                                                color = tokens.muted,
                                            )
                                        }
                                        Column(
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                            horizontalAlignment = Alignment.End,
                                        ) {
                                            SaigonTinyPill(
                                                label = Copy.text(lang, "edit"),
                                                onClick = {
                                                    shared.admin.clearError()
                                                    shared.admin.loadTopics()
                                                    editingThing = thing
                                                },
                                            )
                                            SaigonTinyPill(
                                                label = Copy.text(lang, "delete"),
                                                danger = true,
                                                onClick = { pendingDeleteThing = thing },
                                            )
                                        }
                                    }
                                }
                            }
                            if (state.thingsNextCursor != null) {
                                item {
                                    SaigonTextButton(
                                        text = Copy.text(lang, "loadMore"),
                                        onClick = { shared.admin.loadThings(loadMore = true) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                        }
                    }

                    AdminTab.TOPICS -> if (state.isLoading && state.topics.isEmpty()) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { SaigonSpinner() }
                    } else if (state.topics.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text(Copy.text(lang, "topicsEmpty"), color = tokens.muted)
                        }
                    } else {
                        LazyColumn(
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.navigationBarsPadding(),
                        ) {
                            items(state.topics, key = { it.id }) { topic ->
                                SaigonCard(
                                    borderWidth = 1.dp,
                                    cornerRadius = 16.dp,
                                    contentPadding = PaddingValues(10.dp),
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                                            Text(topic.name, color = tokens.text, fontWeight = FontWeight.ExtraBold)
                                            Text(
                                                Copy.text(lang, "topicThingCount", mapOf("count" to topic.thingCount.toString())),
                                                fontSize = 13.sp,
                                                color = tokens.muted,
                                            )
                                        }
                                        SaigonTinyPill(
                                            label = Copy.text(lang, "delete"),
                                            danger = true,
                                            onClick = { pendingDeleteTopic = topic },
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

    pendingDeletePost?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deletePostAsk"),
            hint = Copy.text(lang, "deletePostHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deletePost(target.id)) {
                        pendingDeletePost = null
                    }
                }
            },
            onDismiss = { pendingDeletePost = null },
        )
    }

    pendingDeleteComment?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteCommentAsk"),
            hint = Copy.text(lang, "deleteCommentHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deleteComment(target.id)) {
                        pendingDeleteComment = null
                    }
                }
            },
            onDismiss = { pendingDeleteComment = null },
        )
    }

    pendingDeleteWant?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteWantAsk"),
            hint = Copy.text(lang, "deleteWantHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deleteWant(target.id)) {
                        pendingDeleteWant = null
                    }
                }
            },
            onDismiss = { pendingDeleteWant = null },
        )
    }

    pendingDeleteDoingNow?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteDoingNowAsk"),
            hint = Copy.text(lang, "deleteDoingNowHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deleteDoingNow(target.id)) {
                        pendingDeleteDoingNow = null
                    }
                }
            },
            onDismiss = { pendingDeleteDoingNow = null },
        )
    }

    pendingDeleteRoom?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteRoomAsk"),
            hint = Copy.text(lang, "deleteRoomHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deleteRoom(target.id)) {
                        pendingDeleteRoom = null
                    }
                }
            },
            onDismiss = { pendingDeleteRoom = null },
        )
    }

    pendingDeleteThing?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteThingAsk"),
            hint = Copy.text(lang, "deleteThingHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deleteThing(target.id)) {
                        pendingDeleteThing = null
                    }
                }
            },
            onDismiss = { pendingDeleteThing = null },
        )
    }

    pendingDeleteTopic?.let { target ->
        SaigonConfirmDialog(
            title = Copy.text(lang, "deleteTopicAsk"),
            hint = Copy.text(lang, "deleteTopicHint"),
            confirmLabel = Copy.text(lang, "delete"),
            cancelLabel = Copy.text(lang, "cancel"),
            loading = state.isMutating,
            onConfirm = {
                scope.launch {
                    if (shared.admin.deleteTopic(target.id)) {
                        pendingDeleteTopic = null
                    }
                }
            },
            onDismiss = { pendingDeleteTopic = null },
        )
    }

    editingThing?.let { target ->
        AdminEditThingDialog(
            thing = target,
            topics = state.topics,
            language = lang,
            loading = state.isMutating,
            error = state.error,
            onSave = { text, topicId ->
                if (text == null && topicId == null) {
                    editingThing = null
                } else {
                    scope.launch {
                        if (shared.admin.updateThing(target.id, text, topicId)) {
                            editingThing = null
                        }
                    }
                }
            },
            onDismiss = { editingThing = null },
        )
    }
}

@Composable
private fun AdminEditThingDialog(
    thing: ThingDto,
    topics: List<TopicDto>,
    language: Language,
    loading: Boolean,
    error: String?,
    onSave: (text: String?, topicId: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    var text by remember(thing.id) { mutableStateOf(thing.text) }
    var selectedTopicId by remember(thing.id) { mutableStateOf(thing.topicId) }

    SaigonDialog(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = Copy.text(language, "editThing"),
                color = tokens.text,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(end = 36.dp),
            )
            SaigonTextField(
                value = text,
                onValueChange = { if (it.length <= Limits.THING_TEXT_MAX) text = it },
                singleLine = false,
                minLines = 2,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(Copy.text(language, "pickTopic"), color = tokens.muted, fontSize = 13.sp)
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
            ) {
                SaigonPillChip(
                    selected = selectedTopicId == null,
                    onClick = { selectedTopicId = null },
                    label = Copy.text(language, "other"),
                )
                topics.forEach { topic ->
                    SaigonPillChip(
                        selected = selectedTopicId == topic.id,
                        onClick = { selectedTopicId = topic.id },
                        label = topic.name,
                    )
                }
            }
            if (!error.isNullOrBlank()) {
                Text(error, color = tokens.danger, fontSize = 13.sp)
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                SaigonTextButton(
                    text = Copy.text(language, "cancel"),
                    onClick = onDismiss,
                    enabled = !loading,
                    modifier = Modifier.weight(1f),
                )
                SaigonPrimaryButton(
                    text = Copy.text(language, "save"),
                    enabled = text.isNotBlank() && !loading,
                    loading = loading,
                    onClick = {
                        val trimmed = text.trim()
                        val newText = trimmed.takeIf { it != thing.text }
                        val newTopicId = if (selectedTopicId != thing.topicId) selectedTopicId ?: "" else null
                        onSave(newText, newTopicId)
                    },
                    modifier = Modifier.weight(1.4f),
                )
            }
        }
    }
}
