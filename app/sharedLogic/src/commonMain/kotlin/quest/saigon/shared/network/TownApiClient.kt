package quest.saigon.shared.network

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.delete
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.json.Json
import quest.saigon.Language
import quest.saigon.shared.model.*
import quest.saigon.shared.platform.TokenStorage
import quest.saigon.shared.platform.clientPlatform
import quest.saigon.shared.platform.createHttpClientEngine
import quest.saigon.shared.platform.createPlatformTokenStorage
import quest.saigon.shared.platform.defaultServerOrigin
import quest.saigon.shared.platform.includeCookieHeaderOnRequests
import kotlin.coroutines.cancellation.CancellationException

data class UploadPart(
    val fieldName: String,
    val fileName: String,
    val contentType: String = "image/jpeg",
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is UploadPart) return false
        return fieldName == other.fieldName && fileName == other.fileName && contentType == other.contentType && bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = fieldName.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + contentType.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }
}

class TownApiClient(
    engine: HttpClientEngine = createHttpClientEngine(),
    val tokenStorage: TokenStorage = createPlatformTokenStorage(),
    private val serverOriginProvider: () -> String = { defaultServerOrigin() },
    private val languageProvider: () -> Language = { Language.EN },
    private val onUnauthorized: suspend () -> Unit = {},
) {
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    val httpClient = HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) {
            json(json)
        }
    }

    val sse = SseClient(
        httpClient = httpClient,
        tokenStorage = tokenStorage,
        resolveUrl = ::resolveUrl,
        onUnauthorized = {
            tokenStorage.writeSessionToken(null)
            onUnauthorized()
        },
    )

    fun resolveUrl(path: String): String {
        if (path.isBlank()) return path
        if (
            path.startsWith("http://") ||
            path.startsWith("https://") ||
            path.startsWith("data:") ||
            path.startsWith("blob:")
        ) {
            return path
        }
        val origin = serverOriginProvider().trim().trimEnd('/')
        if (origin.isEmpty() || !path.startsWith("/")) return path
        return origin + path
    }

    private fun normalizePostUrls(post: PostCardDto): PostCardDto = post.copy(
        authorPhotoUrl = post.authorPhotoUrl?.let(::resolveUrl),
        photoUrl = post.photoUrl?.let(::resolveUrl),
        photoUrls = post.photoUrls.map(::resolveUrl),
        avatarUrl = post.avatarUrl?.let(::resolveUrl),
        musicUrl = post.musicUrl?.let(::resolveUrl),
        comments = post.comments.map(::normalizeCommentUrls),
        attendees = post.attendees.map(::normalizePersonUrls),
        pollOptions = post.pollOptions.map { option ->
            option.copy(voters = option.voters.map(::normalizePersonUrls))
        },
    )

    private fun normalizeCommentUrls(comment: CommentCardDto): CommentCardDto =
        comment.copy(authorPhotoUrl = comment.authorPhotoUrl?.let(::resolveUrl))

    private fun normalizeUpdate(update: UpdateDto): UpdateDto =
        update.copy(authorPhotoUrl = update.authorPhotoUrl?.let(::resolveUrl))

    private fun normalizeUpdates(updates: UpdatesResponse): UpdatesResponse =
        updates.copy(updates = updates.updates.map(::normalizeUpdate))

    private fun normalizePersonUrls(person: EventPersonDto): EventPersonDto = person.copy(
        photoUrl = person.photoUrl?.let(::resolveUrl),
        latestPostPhotoUrl = person.latestPostPhotoUrl?.let(::resolveUrl),
    )

    private fun normalizeMeUrls(me: MeDto): MeDto = me.copy(
        photoUrl = me.photoUrl?.let(::resolveUrl),
    )

    // --- Auth & Session ---

    suspend fun getConfig(): ApiResult<ConfigDto> =
        get("/api/config", ConfigDto.serializer(), notifyOnUnauthorized = false)

    suspend fun recordVisit(): ApiResult<OkResponse> =
        postJson("/api/stats/visit", OkResponse.serializer(), Unit, EmptySerializer, notifyOnUnauthorized = false)

    suspend fun getMe(): ApiResult<MeDto> =
        get("/api/me", MeDto.serializer(), notifyOnUnauthorized = false).map(::normalizeMeUrls)

    suspend fun register(name: String, phone: String, password: String): ApiResult<MeDto> {
        var cookieToken: String? = null
        val result = postJson(
            "/api/auth/register",
            MeDto.serializer(),
            RegisterRequest(name, phone, password),
            RegisterRequest.serializer(),
            notifyOnUnauthorized = false,
            onResponse = { response -> cookieToken = extractSessionCookie(response) },
        )
        if (result is ApiResult.Success) {
            val resolvedToken = result.value.token?.takeIf { it.isNotBlank() } ?: cookieToken
            resolvedToken?.let { tokenStorage.writeSessionToken(it) }
        }
        return result.map(::normalizeMeUrls)
    }

    suspend fun login(phone: String, password: String): ApiResult<MeDto> {
        var cookieToken: String? = null
        val result = postJson(
            "/api/auth/login",
            MeDto.serializer(),
            LoginRequest(phone, password),
            LoginRequest.serializer(),
            notifyOnUnauthorized = false,
            onResponse = { response -> cookieToken = extractSessionCookie(response) },
        )
        if (result is ApiResult.Success) {
            val resolvedToken = result.value.token?.takeIf { it.isNotBlank() } ?: cookieToken
            resolvedToken?.let { tokenStorage.writeSessionToken(it) }
        }
        return result.map(::normalizeMeUrls)
    }

    suspend fun logout(): ApiResult<OkResponse> {
        val result = postJson("/api/auth/logout", OkResponse.serializer(), Unit, EmptySerializer, notifyOnUnauthorized = false)
        tokenStorage.writeSessionToken(null)
        return result
    }

    suspend fun patchMe(request: UpdateMeRequest): ApiResult<MeDto> =
        patchJson("/api/me", MeDto.serializer(), request, UpdateMeRequest.serializer()).map(::normalizeMeUrls)

    suspend fun uploadProfilePhoto(photoBytes: ByteArray): ApiResult<MeDto> =
        postMultipart(
            "/api/me/photo",
            MeDto.serializer(),
            parts = listOf(UploadPart("photo", "profile.jpg", "image/jpeg", photoBytes)),
        ).map(::normalizeMeUrls)

    suspend fun getUserProfile(userId: String): ApiResult<UserProfileDto> =
        get("/api/users/$userId", UserProfileDto.serializer()).map {
            it.copy(photoUrl = it.photoUrl?.let(::resolveUrl))
        }

    suspend fun addFriend(userId: String): ApiResult<OkResponse> =
        postJson("/api/users/$userId/friend", OkResponse.serializer(), Unit, EmptySerializer)

    suspend fun removeFriend(userId: String): ApiResult<OkResponse> =
        delete("/api/users/$userId/friend", OkResponse.serializer())

    suspend fun getUserPosts(userId: String, cursor: String? = null, limit: Int = 24): ApiResult<FeedPageDto> =
        get(
            buildQuery("/api/users/$userId/posts", mapOf("cursor" to cursor, "limit" to limit.toString())),
            FeedPageDto.serializer(),
        ).map { page -> page.copy(posts = page.posts.map(::normalizePostUrls)) }

    // --- Feed & Posts ---

    suspend fun getFeed(cursor: String? = null, limit: Int? = null): ApiResult<FeedPageDto> =
        get(
            buildQuery("/api/posts", mapOf("cursor" to cursor, "limit" to limit?.toString())),
            FeedPageDto.serializer(),
        ).map { page -> page.copy(posts = page.posts.map(::normalizePostUrls)) }

    suspend fun searchPosts(query: String, cursor: String? = null, limit: Int = 24): ApiResult<FeedPageDto> =
        get(
            buildQuery("/api/posts/search", mapOf("q" to query, "cursor" to cursor, "limit" to limit.toString())),
            FeedPageDto.serializer(),
        ).map { page -> page.copy(posts = page.posts.map(::normalizePostUrls)) }

    suspend fun getPost(postId: String): ApiResult<PostCardDto> =
        get("/api/posts/$postId", PostCardDto.serializer()).map(::normalizePostUrls)

    suspend fun createPost(
        fields: Map<String, String>,
        photos: List<ByteArray>,
    ): ApiResult<PostCardDto> = postMultipart(
        "/api/posts",
        PostCardDto.serializer(),
        fields = fields,
        parts = photos.mapIndexed { index, bytes ->
            UploadPart("photo", "photo_$index.jpg", "image/jpeg", bytes)
        },
    ).map(::normalizePostUrls)

    suspend fun patchPost(postId: String, message: String): ApiResult<PatchPostResponse> =
        patchJson("/api/posts/$postId", PatchPostResponse.serializer(), PatchPostRequest(message), PatchPostRequest.serializer())

    suspend fun deletePost(postId: String): ApiResult<OkResponse> =
        delete("/api/posts/$postId", OkResponse.serializer())

    suspend fun recordPostView(postId: String): ApiResult<OkResponse> =
        postJson("/api/posts/$postId/view", OkResponse.serializer(), Unit, EmptySerializer, notifyOnUnauthorized = false)

    suspend fun recordPostShare(postId: String): ApiResult<OkResponse> =
        postJson("/api/posts/$postId/share", OkResponse.serializer(), Unit, EmptySerializer, notifyOnUnauthorized = false)

    suspend fun contactPostAuthor(postId: String): ApiResult<ContactZaloResponse> =
        postJson("/api/posts/$postId/contact", ContactZaloResponse.serializer(), Unit, EmptySerializer, notifyOnUnauthorized = false)

    suspend fun joinEvent(postId: String): ApiResult<PostCardDto> =
        postJson("/api/posts/$postId/join", PostCardDto.serializer(), Unit, EmptySerializer).map(::normalizePostUrls)

    suspend fun leaveEvent(postId: String): ApiResult<PostCardDto> =
        postJson("/api/posts/$postId/leave", PostCardDto.serializer(), Unit, EmptySerializer).map(::normalizePostUrls)

    suspend fun joinOpenChat(postId: String): ApiResult<ChatDto> =
        postJson("/api/posts/$postId/open-chat", ChatDto.serializer(), Unit, EmptySerializer).map(::normalizeChatUrls)

    suspend fun getEventAttendees(postId: String, cursor: String? = null, limit: Int = 30): ApiResult<AttendeesPageDto> =
        get(
            buildQuery("/api/posts/$postId/attendees", mapOf("cursor" to cursor, "limit" to limit.toString())),
            AttendeesPageDto.serializer(),
        ).map { page -> page.copy(attendees = page.attendees.map(::normalizePersonUrls)) }

    suspend fun votePoll(postId: String, optionIndex: Int): ApiResult<PostCardDto> =
        postJson("/api/posts/$postId/poll/$optionIndex", PostCardDto.serializer(), Unit, EmptySerializer).map(::normalizePostUrls)

    suspend fun getPollVoters(postId: String): ApiResult<PollVotersResponse> =
        get("/api/posts/$postId/voters", PollVotersResponse.serializer()).map { res ->
            res.copy(options = res.options.map { it.copy(voters = it.voters.map(::normalizePersonUrls)) })
        }

    suspend fun answerQuestion(postId: String, text: String): ApiResult<PostCardDto> =
        postJson(
            "/api/posts/$postId/answers",
            PostCardDto.serializer(),
            QuestionAnswerRequest(text),
            QuestionAnswerRequest.serializer(),
        ).map(::normalizePostUrls)

    suspend fun getQuestionAnswers(postId: String): ApiResult<QuestionAnswersResponse> =
        get("/api/posts/$postId/answers", QuestionAnswersResponse.serializer()).map { res ->
            res.copy(answers = res.answers.map { it.copy(photoUrl = it.photoUrl?.let(::resolveUrl)) })
        }

    suspend fun getCheckIns(): ApiResult<CheckInsResponse> =
        get("/api/checkins", CheckInsResponse.serializer()).map { res ->
            res.copy(
                checkIns = res.checkIns.map {
                    it.copy(
                        authorPhotoUrl = it.authorPhotoUrl?.let(::resolveUrl),
                        photoUrl = it.photoUrl?.let(::resolveUrl),
                    )
                },
            )
        }

    suspend fun updateCheckIn(postId: String, minutes: Int): ApiResult<CheckInUpdateResponse> =
        patchJson(
            "/api/posts/$postId/checkin",
            CheckInUpdateResponse.serializer(),
            CheckInUpdateRequest(minutes),
            CheckInUpdateRequest.serializer(),
        )

    suspend fun deleteCheckIn(postId: String): ApiResult<OkResponse> =
        delete("/api/posts/$postId/checkin", OkResponse.serializer())

    // --- Comments ---

    suspend fun getComments(postId: String, cursor: String? = null, limit: Int? = null): ApiResult<CommentsPageDto> =
        get(
            buildQuery("/api/posts/$postId/comments", mapOf("cursor" to cursor, "limit" to limit?.toString())),
            CommentsPageDto.serializer(),
        ).map { page -> page.copy(comments = page.comments.map(::normalizeCommentUrls)) }

    suspend fun addComment(postId: String, text: String, replyToId: String? = null): ApiResult<CommentCardDto> =
        postJson(
            "/api/posts/$postId/comments",
            CommentCardDto.serializer(),
            CreateCommentRequest(text, replyToId),
            CreateCommentRequest.serializer(),
        ).map(::normalizeCommentUrls)

    suspend fun deleteComment(postId: String, commentId: String): ApiResult<OkResponse> =
        delete("/api/posts/$postId/comments/$commentId", OkResponse.serializer())

    // --- Notifications & Push ---

    suspend fun getNotifications(cursor: String? = null, limit: Int = 50): ApiResult<NotificationsPageDto> =
        get(
            buildQuery("/api/notifications", mapOf("cursor" to cursor, "limit" to limit.toString())),
            NotificationsPageDto.serializer(),
        ).map { page -> page.copy(notifications = page.notifications.map(::normalizeNotificationUrls)) }

    suspend fun markNotificationRead(id: String): ApiResult<NotificationDto> =
        postJson("/api/notifications/$id/read", NotificationDto.serializer(), Unit, EmptySerializer)
            .map(::normalizeNotificationUrls)

    suspend fun markAllNotificationsRead(): ApiResult<ReadAllResponse> =
        postJson("/api/notifications/read-all", ReadAllResponse.serializer(), Unit, EmptySerializer)

    suspend fun registerFcmToken(token: String, language: String = "system"): ApiResult<OkResponse> =
        postJson(
            "/api/push/fcm",
            OkResponse.serializer(),
            FcmTokenRequest(token, language),
            FcmTokenRequest.serializer(),
        )

    suspend fun deleteFcmToken(token: String): ApiResult<OkResponse> =
        deleteWithBody(
            "/api/push/fcm",
            OkResponse.serializer(),
            FcmTokenRequest(token),
            FcmTokenRequest.serializer(),
        )

    // --- Avatars & Music ---

    suspend fun getAvatars(): ApiResult<AvatarsResponse> =
        get("/api/avatars", AvatarsResponse.serializer()).map { res ->
            res.copy(avatars = res.avatars.map { it.copy(imageUrl = it.imageUrl?.let(::resolveUrl)) })
        }

    suspend fun getAvatar(id: String): ApiResult<AvatarDto> =
        get("/api/avatars/$id", AvatarDto.serializer()).map { it.copy(imageUrl = it.imageUrl?.let(::resolveUrl)) }

    suspend fun createAvatar(prompt: String): ApiResult<AvatarDto> =
        postJson("/api/avatars", AvatarDto.serializer(), CreateAvatarRequest(prompt), CreateAvatarRequest.serializer())
            .map { it.copy(imageUrl = it.imageUrl?.let(::resolveUrl)) }

    suspend fun retryAvatar(id: String): ApiResult<AvatarDto> =
        postJson("/api/avatars/$id/retry", AvatarDto.serializer(), Unit, EmptySerializer)
            .map { it.copy(imageUrl = it.imageUrl?.let(::resolveUrl)) }

    suspend fun deleteAvatar(id: String): ApiResult<OkResponse> =
        delete("/api/avatars/$id", OkResponse.serializer())

    suspend fun searchMusic(query: String = "", cursor: String? = null, limit: Int = 20): ApiResult<MusicPageDto> =
        get(
            buildQuery("/api/music", mapOf("q" to query, "cursor" to cursor, "limit" to limit.toString())),
            MusicPageDto.serializer(),
        ).map { page -> page.copy(music = page.music.map { it.copy(audioUrl = it.audioUrl?.let(::resolveUrl)) }) }

    suspend fun getMyMusic(): ApiResult<MusicPageDto> =
        get("/api/me/music", MusicPageDto.serializer()).map { page ->
            page.copy(music = page.music.map { it.copy(audioUrl = it.audioUrl?.let(::resolveUrl)) })
        }

    suspend fun getMusic(id: String): ApiResult<MusicDto> =
        get("/api/music/$id", MusicDto.serializer()).map { it.copy(audioUrl = it.audioUrl?.let(::resolveUrl)) }

    suspend fun createMusic(prompt: String, gender: String? = null, instrumental: Boolean = false): ApiResult<MusicDto> =
        postJson(
            "/api/music",
            MusicDto.serializer(),
            CreateMusicRequest(prompt, gender, instrumental),
            CreateMusicRequest.serializer(),
        ).map { it.copy(audioUrl = it.audioUrl?.let(::resolveUrl)) }

    suspend fun retryMusic(id: String): ApiResult<MusicDto> =
        postJson("/api/music/$id/retry", MusicDto.serializer(), Unit, EmptySerializer)
            .map { it.copy(audioUrl = it.audioUrl?.let(::resolveUrl)) }

    suspend fun renameMusic(id: String, name: String): ApiResult<MusicDto> =
        patchJson("/api/music/$id", MusicDto.serializer(), RenameMusicRequest(name), RenameMusicRequest.serializer())
            .map { it.copy(audioUrl = it.audioUrl?.let(::resolveUrl)) }

    suspend fun deleteMusic(id: String): ApiResult<OkResponse> =
        delete("/api/music/$id", OkResponse.serializer())

    // --- Discover, Places, Events, Communities ---

    suspend fun getEventsSummary(): ApiResult<EventsSummaryDto> =
        get("/api/events/summary", EventsSummaryDto.serializer())

    suspend fun getDiscovery(cursor: String? = null, query: String? = null): ApiResult<EventsDiscoveryResponse> =
        get(buildQuery("/api/events", mapOf("cursor" to cursor, "q" to query?.takeIf { it.isNotBlank() })), EventsDiscoveryResponse.serializer()).map { res ->
            res.copy(
                events = res.events.map(::normalizePostUrls),
                locations = res.locations.map(::normalizePlaceUrls),
                people = res.people.map(::normalizeCommunityMemberUrls),
            )
        }

    suspend fun searchPlaces(query: String, communityId: String? = null): ApiResult<PlacesSearchResponse> =
        get(
            buildQuery("/api/places", mapOf("q" to query, "communityId" to communityId)),
            PlacesSearchResponse.serializer(),
        ).map { res ->
            res.copy(
                recent = res.recent.map(::normalizePlaceUrls),
                places = res.places.map(::normalizePlaceUrls),
            )
        }

    suspend fun createPlace(name: String, lat: Double, lng: Double): ApiResult<PlaceSuggestionDto> =
        postJson("/api/places", PlaceSuggestionDto.serializer(), CreatePlaceRequest(name, lat, lng), CreatePlaceRequest.serializer())
            .map(::normalizePlaceUrls)

    suspend fun getPlace(idOrToken: String): ApiResult<PlaceSuggestionDto> =
        get("/api/places/$idOrToken", PlaceSuggestionDto.serializer()).map(::normalizePlaceUrls)

    suspend fun getPlaceDetails(placeId: String): ApiResult<PlaceSuggestionDto> =
        get(buildQuery("/api/places/details", mapOf("id" to placeId)), PlaceSuggestionDto.serializer()).map(::normalizePlaceUrls)

    suspend fun getPlacePosts(
        name: String,
        placeId: String? = null,
        locationId: String? = null,
        cursor: String? = null,
        limit: Int = 24,
    ): ApiResult<FeedPageDto> = get(
        buildQuery(
            "/api/places/posts",
            mapOf(
                "name" to name,
                "placeId" to placeId,
                "locationId" to locationId,
                "cursor" to cursor,
                "limit" to limit.toString(),
            ),
        ),
        FeedPageDto.serializer(),
    ).map { page -> page.copy(posts = page.posts.map(::normalizePostUrls)) }

    suspend fun getPlaceDescription(
        name: String,
        placeId: String? = null,
        locationId: String? = null,
    ): ApiResult<LocationDescriptionResponse> = get(
        buildQuery("/api/places/description", mapOf("name" to name, "placeId" to placeId, "locationId" to locationId)),
        LocationDescriptionResponse.serializer(),
    )

    suspend fun updatePlaceDescription(
        name: String,
        placeId: String? = null,
        locationId: String? = null,
        description: String,
    ): ApiResult<LocationDescriptionResponse> = patchJson(
        "/api/places/description",
        LocationDescriptionResponse.serializer(),
        UpdateLocationDescriptionRequest(name, placeId, locationId, description),
        UpdateLocationDescriptionRequest.serializer(),
    )

    suspend fun getPlacePhotos(
        name: String,
        placeId: String? = null,
        locationId: String? = null,
        limit: Int = 20,
    ): ApiResult<UserPhotosResponse> = get(
        buildQuery(
            "/api/places/photos",
            mapOf("name" to name, "placeId" to placeId, "locationId" to locationId, "limit" to limit.toString()),
        ),
        UserPhotosResponse.serializer(),
    ).map { res -> res.copy(photos = res.photos.map { it.copy(url = resolveUrl(it.url)) }) }

    suspend fun uploadPlacePhotos(
        name: String,
        placeId: String? = null,
        locationId: String? = null,
        photos: List<ByteArray>,
    ): ApiResult<UserPhotosResponse> = postMultipart(
        "/api/places/photos",
        UserPhotosResponse.serializer(),
        fields = buildMap {
            put("name", name)
            if (!placeId.isNullOrBlank()) put("placeId", placeId)
            if (!locationId.isNullOrBlank()) put("locationId", locationId)
        },
        parts = photos.mapIndexed { idx, bytes -> UploadPart("photos", "place_$idx.jpg", "image/jpeg", bytes) },
    ).map { res -> res.copy(photos = res.photos.map { it.copy(url = resolveUrl(it.url)) }) }

    suspend fun deletePlacePhoto(photoId: String): ApiResult<OkResponse> =
        delete("/api/places/photos/$photoId", OkResponse.serializer())

    suspend fun getCommunities(query: String = "", limit: Int = 30): ApiResult<CommunitiesResponse> =
        get(
            buildQuery("/api/communities", mapOf("q" to query.takeIf { it.isNotBlank() }, "limit" to limit.toString())),
            CommunitiesResponse.serializer(),
        ).map { res -> res.copy(communities = res.communities.map(::normalizeCommunityUrls)) }

    suspend fun suggestCommunity(text: String): ApiResult<CommunitySuggestResponse> =
        postJson("/api/communities/suggest", CommunitySuggestResponse.serializer(), SuggestCommunityRequest(text), SuggestCommunityRequest.serializer())

    suspend fun suggestCommunityEmoji(name: String): ApiResult<EmojiResponse> =
        postJson("/api/communities/emoji", EmojiResponse.serializer(), EmojiForNameRequest(name), EmojiForNameRequest.serializer())

    suspend fun createCommunity(name: String, emoji: String = ""): ApiResult<CommunityDto> =
        postJson("/api/communities", CommunityDto.serializer(), CreateCommunityRequest(name, emoji), CreateCommunityRequest.serializer())
            .map(::normalizeCommunityUrls)

    suspend fun getCommunity(id: String): ApiResult<CommunityDto> =
        get("/api/communities/$id", CommunityDto.serializer()).map(::normalizeCommunityUrls)

    suspend fun updateCommunityDescription(id: String, description: String): ApiResult<CommunityDto> =
        patchJson(
            "/api/communities/$id",
            CommunityDto.serializer(),
            UpdateCommunityDescriptionRequest(description),
            UpdateCommunityDescriptionRequest.serializer(),
        ).map(::normalizeCommunityUrls)

    suspend fun joinCommunity(id: String): ApiResult<CommunityDto> =
        postJson("/api/communities/$id/join", CommunityDto.serializer(), Unit, EmptySerializer).map(::normalizeCommunityUrls)

    suspend fun leaveCommunity(id: String): ApiResult<CommunityDto> =
        postJson("/api/communities/$id/leave", CommunityDto.serializer(), Unit, EmptySerializer).map(::normalizeCommunityUrls)

    suspend fun getCommunityMembers(id: String, cursor: String? = null, limit: Int = 30): ApiResult<CommunityMembersResponse> =
        get(
            buildQuery("/api/communities/$id/members", mapOf("cursor" to cursor, "limit" to limit.toString())),
            CommunityMembersResponse.serializer(),
        ).map { res -> res.copy(members = res.members.map(::normalizeCommunityMemberUrls)) }

    suspend fun getCommunityPosts(id: String, cursor: String? = null, limit: Int? = null): ApiResult<FeedPageDto> =
        get(
            buildQuery("/api/communities/$id/posts", mapOf("cursor" to cursor, "limit" to limit?.toString())),
            FeedPageDto.serializer(),
        ).map { page -> page.copy(posts = page.posts.map(::normalizePostUrls)) }

    suspend fun getMyCommunities(): ApiResult<CommunitiesResponse> =
        get("/api/me/communities", CommunitiesResponse.serializer()).map { res ->
            res.copy(communities = res.communities.map(::normalizeCommunityUrls))
        }

    suspend fun getUserCommunities(userId: String): ApiResult<CommunitiesResponse> =
        get("/api/users/$userId/communities", CommunitiesResponse.serializer()).map { res ->
            res.copy(communities = res.communities.map(::normalizeCommunityUrls))
        }

    suspend fun getAllWants(): ApiResult<WantsResponse> =
        get("/api/wants", WantsResponse.serializer()).map(::normalizeWantsUrls)

    suspend fun getDoingNows(cursor: String? = null, limit: Int = 50): ApiResult<DoingNowsPageDto> =
        get(buildQuery("/api/doing-nows", mapOf("cursor" to cursor, "limit" to limit.toString())), DoingNowsPageDto.serializer())

    suspend fun shareDoingNow(name: String): ApiResult<DoingNowShareDto> =
        postJson(
            "/api/doing-nows",
            DoingNowShareDto.serializer(),
            CreateDoingNowRequest(name),
            CreateDoingNowRequest.serializer(),
        )

    suspend fun setDoingNowNotifications(id: String, enabled: Boolean): ApiResult<DoingNowDto> =
        postJson(
            "/api/doing-nows/$id/notifications",
            DoingNowDto.serializer(),
            DoingNowNotificationsRequest(enabled),
            DoingNowNotificationsRequest.serializer(),
        )

    suspend fun openDoingNowChat(shareId: String): ApiResult<ChatDto> =
        postJson("/api/doing-now-shares/$shareId/chat", ChatDto.serializer(), Unit, EmptySerializer).map(::normalizeChatUrls)

    suspend fun createWant(name: String): ApiResult<WantDto> =
        postJson("/api/wants", WantDto.serializer(), CreateWantRequest(name), CreateWantRequest.serializer()).map(::normalizeWantUrls)

    suspend fun joinWant(id: String): ApiResult<WantDto> =
        postJson("/api/wants/$id/join", WantDto.serializer(), Unit, EmptySerializer).map(::normalizeWantUrls)

    suspend fun leaveWant(id: String): ApiResult<WantDto> =
        postJson("/api/wants/$id/leave", WantDto.serializer(), Unit, EmptySerializer).map(::normalizeWantUrls)

    suspend fun getWant(id: String): ApiResult<WantDto> =
        get("/api/wants/$id", WantDto.serializer()).map(::normalizeWantUrls)

    suspend fun getWantUpdates(id: String): ApiResult<UpdatesResponse> =
        get("/api/wants/$id/updates", UpdatesResponse.serializer()).map(::normalizeUpdates)

    suspend fun addWantUpdate(id: String, text: String): ApiResult<UpdateDto> =
        postJson(
            "/api/wants/$id/updates",
            UpdateDto.serializer(),
            CreateUpdateRequest(text),
            CreateUpdateRequest.serializer(),
        ).map(::normalizeUpdate)

    suspend fun startWantChat(id: String, userIds: List<String>): ApiResult<ChatDto> =
        postJson("/api/wants/$id/chat", ChatDto.serializer(), WantStartChatRequest(userIds), WantStartChatRequest.serializer())
            .map(::normalizeChatUrls)

    suspend fun getMyWants(): ApiResult<WantsResponse> =
        get("/api/me/wants", WantsResponse.serializer()).map(::normalizeWantsUrls)

    suspend fun getUserWants(userId: String): ApiResult<WantsResponse> =
        get("/api/users/$userId/wants", WantsResponse.serializer()).map(::normalizeWantsUrls)

    suspend fun getMyRooms(): ApiResult<RoomsPageDto> =
        get("/api/me/rooms", RoomsPageDto.serializer()).map(::normalizeRoomsUrls)

    suspend fun getUserSharedRooms(userId: String): ApiResult<RoomsPageDto> =
        get("/api/users/$userId/shared-rooms", RoomsPageDto.serializer()).map(::normalizeRoomsUrls)

    suspend fun getRooms(
        cursor: String? = null,
        limit: Int = 10,
        locationName: String? = null,
        placeId: String? = null,
        locationId: String? = null,
    ): ApiResult<RoomsPageDto> =
        get(
            buildQuery(
                "/api/rooms",
                mapOf(
                    "cursor" to cursor,
                    "limit" to limit.toString(),
                    "locationName" to locationName?.takeIf { it.isNotBlank() },
                    "placeId" to placeId?.takeIf { it.isNotBlank() },
                    "locationId" to locationId?.takeIf { it.isNotBlank() },
                ),
            ),
            RoomsPageDto.serializer(),
        ).map(::normalizeRoomsUrls)

    suspend fun createRoom(
        name: String,
        description: String,
        locationName: String = "",
        placeId: String? = null,
        locationId: String? = null,
    ): ApiResult<RoomDto> =
        postJson(
            "/api/rooms",
            RoomDto.serializer(),
            CreateRoomRequest(name, description, locationName, placeId, locationId),
            CreateRoomRequest.serializer(),
        ).map(::normalizeRoomUrls)

    suspend fun updateRoom(id: String, name: String, description: String): ApiResult<RoomDto> =
        patchJson(
            "/api/rooms/$id",
            RoomDto.serializer(),
            UpdateRoomRequest(name, description),
            UpdateRoomRequest.serializer(),
        ).map(::normalizeRoomUrls)

    suspend fun getRoom(id: String): ApiResult<RoomDto> =
        get("/api/rooms/$id", RoomDto.serializer()).map(::normalizeRoomUrls)

    suspend fun deleteRoom(id: String): ApiResult<OkResponse> =
        delete("/api/rooms/$id", OkResponse.serializer())

    suspend fun joinRoom(id: String): ApiResult<RoomDto> =
        postJson("/api/rooms/$id/join", RoomDto.serializer(), Unit, EmptySerializer).map(::normalizeRoomUrls)

    suspend fun leaveRoom(id: String): ApiResult<RoomDto> =
        postJson("/api/rooms/$id/leave", RoomDto.serializer(), Unit, EmptySerializer).map(::normalizeRoomUrls)

    suspend fun updateMyRoomMemberName(id: String, name: String): ApiResult<RoomDto> =
        patchJson(
            "/api/rooms/$id/members/me/name",
            RoomDto.serializer(),
            RoomMemberNameRequest(name),
            RoomMemberNameRequest.serializer(),
        ).map(::normalizeRoomUrls)

    suspend fun sayInRoom(id: String, text: String): ApiResult<OkResponse> =
        postJson(
            "/api/rooms/$id/say",
            OkResponse.serializer(),
            RoomMessageRequest(text),
            RoomMessageRequest.serializer(),
        )

    suspend fun createRoomAction(id: String, text: String): ApiResult<RoomDto> =
        postJson(
            "/api/rooms/$id/actions",
            RoomDto.serializer(),
            RoomActionRequest(text),
            RoomActionRequest.serializer(),
        ).map(::normalizeRoomUrls)

    suspend fun updateRoomAction(id: String, actionId: String, text: String): ApiResult<RoomDto> =
        patchJson(
            "/api/rooms/$id/actions/$actionId",
            RoomDto.serializer(),
            RoomActionRequest(text),
            RoomActionRequest.serializer(),
        ).map(::normalizeRoomUrls)

    suspend fun deleteRoomAction(id: String, actionId: String): ApiResult<RoomDto> =
        delete("/api/rooms/$id/actions/$actionId", RoomDto.serializer()).map(::normalizeRoomUrls)

    suspend fun startRoomChat(id: String, userIds: List<String>, actionIds: List<String> = emptyList()): ApiResult<ChatDto> =
        postJson(
            "/api/rooms/$id/chat",
            ChatDto.serializer(),
            RoomStartChatRequest(userIds, actionIds),
            RoomStartChatRequest.serializer(),
        )
            .map(::normalizeChatUrls)

    // --- Shop & Products ---

    suspend fun searchProducts(query: String = "", cursor: String? = null, limit: Int = 50): ApiResult<ProductsPageDto> =
        get(
            buildQuery("/api/products/search", mapOf("q" to query.takeIf { it.isNotBlank() }, "cursor" to cursor, "limit" to limit.toString())),
            ProductsPageDto.serializer(),
        ).map { page -> page.copy(products = page.products.map(::normalizeProductUrls)) }

    suspend fun getMyProducts(cursor: String? = null, limit: Int = 20): ApiResult<ProductsPageDto> =
        get(
            buildQuery("/api/me/products", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ProductsPageDto.serializer(),
        ).map { page -> page.copy(products = page.products.map(::normalizeProductUrls)) }

    suspend fun getUserProducts(userId: String, cursor: String? = null, limit: Int = 20): ApiResult<ProductsPageDto> =
        get(
            buildQuery("/api/users/$userId/products", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ProductsPageDto.serializer(),
        ).map { page -> page.copy(products = page.products.map(::normalizeProductUrls)) }

    suspend fun getProduct(productId: String): ApiResult<ProductDto> =
        get("/api/products/$productId", ProductDto.serializer()).map(::normalizeProductUrls)

    suspend fun createProduct(
        name: String,
        price: String,
        category: String,
        description: String,
        photos: List<ByteArray>,
    ): ApiResult<ProductDto> = postMultipart(
        "/api/products",
        ProductDto.serializer(),
        fields = mapOf(
            "name" to name,
            "price" to price,
            "category" to category,
            "description" to description,
        ),
        parts = photos.mapIndexed { idx, bytes -> UploadPart("photos", "product_$idx.jpg", "image/jpeg", bytes) },
    ).map(::normalizeProductUrls)

    suspend fun updateProduct(
        productId: String,
        name: String,
        price: String,
        category: String,
        description: String,
        photoOrderJson: String?,
        newPhotos: List<ByteArray>,
    ): ApiResult<ProductDto> = patchMultipart(
        "/api/products/$productId",
        ProductDto.serializer(),
        fields = buildMap {
            put("name", name)
            put("price", price)
            put("category", category)
            put("description", description)
            if (photoOrderJson != null) put("photoOrder", photoOrderJson)
        },
        parts = newPhotos.mapIndexed { idx, bytes -> UploadPart("photos", "product_$idx.jpg", "image/jpeg", bytes) },
    ).map(::normalizeProductUrls)

    suspend fun deleteProduct(productId: String): ApiResult<OkResponse> =
        delete("/api/products/$productId", OkResponse.serializer())

    suspend fun orderProduct(productId: String, contactMethod: String, message: String): ApiResult<ProductOrderDto> =
        postJson(
            "/api/products/$productId/orders",
            ProductOrderDto.serializer(),
            CreateProductOrderRequest(contactMethod, message),
            CreateProductOrderRequest.serializer(),
        )

    suspend fun getMyOrders(cursor: String? = null, limit: Int = 20): ApiResult<OrdersPageDto> =
        get(
            buildQuery("/api/me/orders", mapOf("cursor" to cursor, "limit" to limit.toString())),
            OrdersPageDto.serializer(),
        ).map { page -> page.copy(orders = page.orders.map { it.copy(buyerPhotoUrl = it.buyerPhotoUrl?.let(::resolveUrl)) }) }

    suspend fun resolveOrder(orderId: String, resolved: Boolean): ApiResult<ProductOrderDto> =
        patchJson("/api/orders/$orderId", ProductOrderDto.serializer(), ResolveOrderRequest(resolved), ResolveOrderRequest.serializer())
            .map { it.copy(buyerPhotoUrl = it.buyerPhotoUrl?.let(::resolveUrl)) }

    // --- Activities ---

    suspend fun getActivities(
        name: String? = null,
        placeId: String? = null,
        locationId: String? = null,
        cursor: String? = null,
        limit: Int = 30,
        query: String? = null,
    ): ApiResult<ActivitiesPageDto> = get(
        buildQuery(
            "/api/activities",
            mapOf("name" to name, "placeId" to placeId, "locationId" to locationId, "cursor" to cursor, "limit" to limit.toString(), "q" to query?.takeIf { it.isNotBlank() }),
        ),
        ActivitiesPageDto.serializer(),
    ).map { page -> page.copy(activities = page.activities.map(::normalizeActivityUrls)) }

    suspend fun getMyActivities(cursor: String? = null, limit: Int = 20): ApiResult<ActivitiesPageDto> =
        get(
            buildQuery("/api/me/activities", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ActivitiesPageDto.serializer(),
        ).map { page -> page.copy(activities = page.activities.map(::normalizeActivityUrls)) }

    suspend fun getUserActivities(userId: String, cursor: String? = null, limit: Int = 20): ApiResult<ActivitiesPageDto> =
        get(
            buildQuery("/api/users/$userId/activities", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ActivitiesPageDto.serializer(),
        ).map { page -> page.copy(activities = page.activities.map(::normalizeActivityUrls)) }

    suspend fun getActivity(id: String): ApiResult<ActivityDto> =
        get("/api/activities/$id", ActivityDto.serializer()).map(::normalizeActivityUrls)

    suspend fun getActivityUpdates(id: String): ApiResult<UpdatesResponse> =
        get("/api/activities/$id/updates", UpdatesResponse.serializer()).map(::normalizeUpdates)

    suspend fun addActivityUpdate(id: String, text: String): ApiResult<UpdateDto> =
        postJson(
            "/api/activities/$id/updates",
            UpdateDto.serializer(),
            CreateUpdateRequest(text),
            CreateUpdateRequest.serializer(),
        ).map(::normalizeUpdate)

    suspend fun getLocationUpdates(name: String, placeId: String?, locationId: String?): ApiResult<UpdatesResponse> =
        get(
            buildQuery("/api/places/updates", mapOf("name" to name, "placeId" to placeId, "locationId" to locationId)),
            UpdatesResponse.serializer(),
        ).map(::normalizeUpdates)

    suspend fun addLocationUpdate(name: String, placeId: String?, locationId: String?, text: String): ApiResult<UpdateDto> =
        postJson(
            buildQuery("/api/places/updates", mapOf("name" to name, "placeId" to placeId, "locationId" to locationId)),
            UpdateDto.serializer(),
            CreateUpdateRequest(text),
            CreateUpdateRequest.serializer(),
        ).map(::normalizeUpdate)

    suspend fun createActivity(request: CreateActivityRequest): ApiResult<ActivityDto> =
        postJson("/api/activities", ActivityDto.serializer(), request, CreateActivityRequest.serializer()).map(::normalizeActivityUrls)

    suspend fun updateActivity(id: String, request: UpdateActivityRequest): ApiResult<ActivityDto> =
        patchJson("/api/activities/$id", ActivityDto.serializer(), request, UpdateActivityRequest.serializer()).map(::normalizeActivityUrls)

    suspend fun deleteActivity(id: String): ApiResult<OkResponse> =
        delete("/api/activities/$id", OkResponse.serializer())

    suspend fun joinActivity(id: String): ApiResult<ActivityDto> =
        postJson("/api/activities/$id/join", ActivityDto.serializer(), Unit, EmptySerializer).map(::normalizeActivityUrls)

    suspend fun leaveActivity(id: String): ApiResult<ActivityDto> =
        postJson("/api/activities/$id/leave", ActivityDto.serializer(), Unit, EmptySerializer).map(::normalizeActivityUrls)

    suspend fun startActivityChat(id: String, userIds: List<String>): ApiResult<ChatDto> =
        postJson("/api/activities/$id/chat", ChatDto.serializer(), ActivityStartChatRequest(userIds), ActivityStartChatRequest.serializer())
            .map(::normalizeChatUrls)

    suspend fun suggestActivityEmoji(name: String): ApiResult<EmojiResponse> =
        postJson("/api/activities/emoji", EmojiResponse.serializer(), EmojiForNameRequest(name), EmojiForNameRequest.serializer())

    suspend fun getActivityPhotos(id: String, limit: Int = 20): ApiResult<UserPhotosResponse> =
        get(buildQuery("/api/activities/$id/photos", mapOf("limit" to limit.toString())), UserPhotosResponse.serializer())
            .map { res -> res.copy(photos = res.photos.map { it.copy(url = resolveUrl(it.url)) }) }

    suspend fun uploadActivityPhotos(id: String, photos: List<ByteArray>): ApiResult<UserPhotosResponse> =
        postMultipart(
            "/api/activities/$id/photos",
            UserPhotosResponse.serializer(),
            parts = photos.mapIndexed { idx, bytes -> UploadPart("photos", "activity_$idx.jpg", "image/jpeg", bytes) },
        ).map { res -> res.copy(photos = res.photos.map { it.copy(url = resolveUrl(it.url)) }) }

    suspend fun deleteActivityPhoto(activityId: String, photoId: String): ApiResult<OkResponse> =
        delete("/api/activities/$activityId/photos/$photoId", OkResponse.serializer())

    // --- Things & Proposals ---

    suspend fun getThings(
        topicIds: List<String> = emptyList(),
        popular: Boolean = true,
        cursor: String? = null,
        limit: Int = 20,
    ): ApiResult<ThingsPageDto> = get(
        buildQuery(
            "/api/things",
            mapOf(
                "topics" to topicIds.joinToString(",").takeIf { it.isNotBlank() },
                "popular" to if (popular) null else "false",
                "cursor" to cursor,
                "limit" to limit.toString(),
            ),
        ),
        ThingsPageDto.serializer(),
    ).map { page -> page.copy(things = page.things.map(::normalizeThingUrls)) }

    suspend fun createThing(request: CreateThingRequest): ApiResult<ThingDto> =
        postJson("/api/things", ThingDto.serializer(), request, CreateThingRequest.serializer()).map(::normalizeThingUrls)

    suspend fun getThing(id: String): ApiResult<ThingDto> =
        get("/api/things/$id", ThingDto.serializer()).map(::normalizeThingUrls)

    suspend fun deleteThing(id: String): ApiResult<OkResponse> =
        delete("/api/things/$id", OkResponse.serializer())

    suspend fun joinThing(id: String): ApiResult<ThingDto> =
        postJson("/api/things/$id/interest", ThingDto.serializer(), Unit, EmptySerializer).map(::normalizeThingUrls)

    suspend fun leaveThing(id: String): ApiResult<ThingDto> =
        delete("/api/things/$id/interest", ThingDto.serializer()).map(::normalizeThingUrls)

    suspend fun getThingInterested(id: String, cursor: String? = null, limit: Int = 50): ApiResult<ThingInterestedResponse> =
        get(
            buildQuery("/api/things/$id/interested", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ThingInterestedResponse.serializer(),
        ).map { res -> res.copy(people = res.people.map(::normalizePersonUrls)) }

    suspend fun uploadThingPhoto(id: String, photo: ByteArray): ApiResult<ThingDto> =
        postMultipart(
            "/api/things/$id/photos",
            ThingDto.serializer(),
            parts = listOf(UploadPart("photo", "thing.jpg", "image/jpeg", photo)),
        ).map(::normalizeThingUrls)

    suspend fun getMyThings(cursor: String? = null, limit: Int = 20): ApiResult<ThingsPageDto> =
        get(
            buildQuery("/api/me/things", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ThingsPageDto.serializer(),
        ).map { page -> page.copy(things = page.things.map(::normalizeThingUrls)) }

    suspend fun getMyInterests(cursor: String? = null, limit: Int = 20): ApiResult<ThingsPageDto> =
        get(
            buildQuery("/api/me/interests", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ThingsPageDto.serializer(),
        ).map { page -> page.copy(things = page.things.map(::normalizeThingUrls)) }

    suspend fun getTopics(limit: Int = 30): ApiResult<TopicsResponse> =
        get(buildQuery("/api/topics", mapOf("limit" to limit.toString())), TopicsResponse.serializer())

    suspend fun createProposal(thingId: String, note: String, userIds: List<String>): ApiResult<ProposalDto> =
        postJson(
            "/api/things/$thingId/proposals",
            ProposalDto.serializer(),
            CreateProposalRequest(note, userIds),
            CreateProposalRequest.serializer(),
        ).map(::normalizeProposalUrls)

    suspend fun getMyProposals(box: String? = null, limit: Int = 20): ApiResult<ProposalsResponse> =
        get(
            buildQuery("/api/me/proposals", mapOf("box" to box, "limit" to limit.toString())),
            ProposalsResponse.serializer(),
        ).map { res -> res.copy(proposals = res.proposals.map(::normalizeProposalUrls)) }

    suspend fun acceptProposal(id: String): ApiResult<ProposalDto> =
        postJson("/api/proposals/$id/accept", ProposalDto.serializer(), Unit, EmptySerializer).map(::normalizeProposalUrls)

    suspend fun declineProposal(id: String): ApiResult<ProposalDto> =
        postJson("/api/proposals/$id/decline", ProposalDto.serializer(), Unit, EmptySerializer).map(::normalizeProposalUrls)

    suspend fun cancelProposal(id: String): ApiResult<ProposalDto> =
        postJson("/api/proposals/$id/cancel", ProposalDto.serializer(), Unit, EmptySerializer).map(::normalizeProposalUrls)

    // --- Chats & People ---

    suspend fun getChats(cursor: String? = null, limit: Int = 50, type: String? = null): ApiResult<ChatsPageDto> =
        get(
            buildQuery("/api/chats", mapOf("cursor" to cursor, "limit" to limit.toString(), "type" to type)),
            ChatsPageDto.serializer(),
        ).map { page -> page.copy(chats = page.chats.map(::normalizeChatUrls)) }

    suspend fun getCurrentStatuses(): ApiResult<CurrentStatusesResponse> =
        get("/api/statuses", CurrentStatusesResponse.serializer()).map(::normalizeCurrentStatusUrls)

    suspend fun getMyCurrentStatuses(): ApiResult<CurrentStatusesResponse> =
        get("/api/me/statuses", CurrentStatusesResponse.serializer()).map(::normalizeCurrentStatusUrls)

    suspend fun createCurrentStatus(text: String, duration: String?): ApiResult<CurrentStatusDto> =
        postJson(
            "/api/statuses",
            CurrentStatusDto.serializer(),
            CreateCurrentStatusRequest(text, duration),
            CreateCurrentStatusRequest.serializer(),
        ).map(::normalizeCurrentStatusUrl)

    suspend fun deleteCurrentStatus(statusId: String): ApiResult<OkResponse> =
        delete("/api/statuses/$statusId", OkResponse.serializer())

    suspend fun messageCurrentStatus(statusId: String, text: String): ApiResult<ChatDto> =
        postJson(
            "/api/statuses/$statusId/message",
            ChatDto.serializer(),
            MessageCurrentStatusRequest(text),
            MessageCurrentStatusRequest.serializer(),
        ).map(::normalizeChatUrls)

    suspend fun getDirectChat(userId: String): ApiResult<ChatDto> =
        get("/api/chats/direct/$userId", ChatDto.serializer()).map(::normalizeChatUrls)

    suspend fun createDirectChat(userId: String, initialText: String = ""): ApiResult<ChatDto> =
        postJson("/api/chats", ChatDto.serializer(), CreateChatRequest(userId = userId, text = initialText), CreateChatRequest.serializer())
            .map(::normalizeChatUrls)

    suspend fun createGroupChat(name: String = ""): ApiResult<ChatDto> =
        postJson("/api/chats", ChatDto.serializer(), CreateChatRequest(name = name), CreateChatRequest.serializer())
            .map(::normalizeChatUrls)

    suspend fun getChat(chatId: String): ApiResult<ChatDto> =
        get("/api/chats/$chatId", ChatDto.serializer()).map(::normalizeChatUrls)

    suspend fun markChatRead(chatId: String): ApiResult<UnreadCountResponse> =
        postJson("/api/chats/$chatId/read", UnreadCountResponse.serializer(), Unit, EmptySerializer)

    suspend fun markChatNoticesRead(): ApiResult<UnreadCountResponse> =
        postJson("/api/chats/notices/read", UnreadCountResponse.serializer(), Unit, EmptySerializer)

    suspend fun leaveChat(chatId: String): ApiResult<OkResponse> =
        postJson("/api/chats/$chatId/leave", OkResponse.serializer(), Unit, EmptySerializer)

    suspend fun deleteChat(chatId: String): ApiResult<OkResponse> =
        delete("/api/chats/$chatId", OkResponse.serializer())

    suspend fun renameChat(chatId: String, name: String): ApiResult<ChatDto> =
        patchJson("/api/chats/$chatId", ChatDto.serializer(), RenameChatRequest(name), RenameChatRequest.serializer())
            .map(::normalizeChatUrls)

    suspend fun getChatMembers(chatId: String): ApiResult<ChatMembersResponse> =
        get("/api/chats/$chatId/members", ChatMembersResponse.serializer()).map { res ->
            res.copy(members = res.members.map { it.copy(photoUrl = it.photoUrl?.let(::resolveUrl)) })
        }

    suspend fun addChatMember(chatId: String, userId: String): ApiResult<ChatDto> =
        postJson("/api/chats/$chatId/members", ChatDto.serializer(), AddChatMemberRequest(userId), AddChatMemberRequest.serializer())
            .map(::normalizeChatUrls)

    suspend fun removeChatMember(chatId: String, userId: String): ApiResult<ChatDto> =
        delete("/api/chats/$chatId/members/$userId", ChatDto.serializer()).map(::normalizeChatUrls)

    suspend fun makeChatOwner(chatId: String, userId: String): ApiResult<ChatDto> =
        postJson("/api/chats/$chatId/members/$userId/owner", ChatDto.serializer(), Unit, EmptySerializer).map(::normalizeChatUrls)

    suspend fun getChatMessages(chatId: String, cursor: String? = null, limit: Int = 50): ApiResult<ChatMessagesPageDto> =
        get(
            buildQuery("/api/chats/$chatId/messages", mapOf("cursor" to cursor, "limit" to limit.toString())),
            ChatMessagesPageDto.serializer(),
        ).map { page -> page.copy(messages = page.messages.map(::normalizeChatMessageUrls)) }

    suspend fun sendChatMessage(chatId: String, text: String, photos: List<ByteArray> = emptyList()): ApiResult<ChatMessageDto> =
        if (photos.isEmpty()) {
            postJson(
                "/api/chats/$chatId/messages",
                ChatMessageDto.serializer(),
                SendChatMessageRequest(text),
                SendChatMessageRequest.serializer(),
            ).map(::normalizeChatMessageUrls)
        } else {
            postMultipart(
                "/api/chats/$chatId/messages",
                ChatMessageDto.serializer(),
                fields = mapOf("text" to text),
                parts = photos.mapIndexed { idx, bytes -> UploadPart("photo", "chat_$idx.jpg", "image/jpeg", bytes) },
            ).map(::normalizeChatMessageUrls)
        }

    suspend fun deleteChatMessage(chatId: String, messageId: String): ApiResult<OkResponse> =
        delete("/api/chats/$chatId/messages/$messageId", OkResponse.serializer())

    suspend fun getMessageReactionDetails(chatId: String, messageId: String): ApiResult<ReactionDetailsResponse> =
        get("/api/chats/$chatId/messages/$messageId/reactions", ReactionDetailsResponse.serializer()).map { res ->
            res.copy(reactions = res.reactions.map { it.copy(photoUrl = it.photoUrl?.let(::resolveUrl)) })
        }

    suspend fun addMessageReaction(chatId: String, messageId: String, emoji: String): ApiResult<ReactionsResponse> =
        postJson(
            "/api/chats/$chatId/messages/$messageId/reactions",
            ReactionsResponse.serializer(),
            ReactMessageRequest(emoji),
            ReactMessageRequest.serializer(),
        )

    suspend fun removeMessageReaction(chatId: String, messageId: String, emoji: String): ApiResult<ReactionsResponse> =
        deleteWithBody(
            "/api/chats/$chatId/messages/$messageId/reactions",
            ReactionsResponse.serializer(),
            ReactMessageRequest(emoji),
            ReactMessageRequest.serializer(),
        )

    suspend fun sendChatTyping(chatId: String): ApiResult<OkResponse> =
        postJson("/api/chats/$chatId/typing", OkResponse.serializer(), Unit, EmptySerializer, notifyOnUnauthorized = false)

    suspend fun searchPeople(query: String = ""): ApiResult<PeopleResponse> =
        get(buildQuery("/api/people", mapOf("q" to query)), PeopleResponse.serializer()).map { res ->
            res.copy(people = res.people.map(::normalizePersonUrls))
        }

    suspend fun searchChatPeopleToAdd(chatId: String, query: String = ""): ApiResult<PeopleResponse> =
        get(buildQuery("/api/chats/$chatId/people", mapOf("q" to query)), PeopleResponse.serializer()).map { res ->
            res.copy(people = res.people.map(::normalizePersonUrls))
        }

    // --- Profile extras, Features, Stats, Admin ---

    suspend fun getMyPosts(cursor: String? = null, limit: Int = 20): ApiResult<OwnedPostsPageDto> =
        get(buildQuery("/api/me/posts", mapOf("cursor" to cursor, "limit" to limit.toString())), OwnedPostsPageDto.serializer())
            .map { page ->
                page.copy(
                    posts = page.posts.map {
                        it.copy(photoUrl = resolveUrl(it.photoUrl), avatarUrl = it.avatarUrl?.let(::resolveUrl))
                    },
                )
            }

    suspend fun getFeatures(limit: Int = 200, openOnly: Boolean = false): ApiResult<FeaturesResponse> =
        get(
            buildQuery("/api/features", mapOf("limit" to limit.toString(), "open" to if (openOnly) "1" else null)),
            FeaturesResponse.serializer(),
        )

    suspend fun createFeature(text: String): ApiResult<FeatureSuggestionDto> =
        postJson("/api/features", FeatureSuggestionDto.serializer(), CreateFeatureRequest(text), CreateFeatureRequest.serializer())

    suspend fun voteFeature(id: String): ApiResult<FeatureSuggestionDto> =
        postJson("/api/features/$id/vote", FeatureSuggestionDto.serializer(), Unit, EmptySerializer)

    suspend fun resolveFeature(id: String): ApiResult<FeatureSuggestionDto> =
        postJson("/api/features/$id/resolve", FeatureSuggestionDto.serializer(), Unit, EmptySerializer)

    suspend fun deleteFeature(id: String): ApiResult<OkResponse> =
        delete("/api/features/$id", OkResponse.serializer())

    suspend fun getStats(): ApiResult<StatsResponse> =
        get("/api/stats", StatsResponse.serializer())

    suspend fun claimOrCheckAdmin(): ApiResult<AdminMeResponse> =
        get("/api/admin/me", AdminMeResponse.serializer())

    suspend fun getAdminUsers(cursor: String? = null, limit: Int = 20): ApiResult<AdminUsersPageDto> =
        get(buildQuery("/api/admin/users", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminUsersPageDto.serializer())
            .map { page -> page.copy(users = page.users.map { it.copy(photoUrl = it.photoUrl?.let(::resolveUrl)) }) }

    suspend fun pauseUser(userId: String): ApiResult<PauseUserResponse> =
        postJson("/api/admin/users/$userId/pause", PauseUserResponse.serializer(), Unit, EmptySerializer)

    suspend fun unpauseUser(userId: String): ApiResult<PauseUserResponse> =
        postJson("/api/admin/users/$userId/unpause", PauseUserResponse.serializer(), Unit, EmptySerializer)

    suspend fun getAdminPosts(cursor: String? = null, limit: Int = 20): ApiResult<AdminPostsPageDto> =
        get(buildQuery("/api/admin/posts", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminPostsPageDto.serializer())
            .map { page ->
                page.copy(
                    posts = page.posts.map {
                        it.copy(
                            authorPhotoUrl = it.authorPhotoUrl?.let(::resolveUrl),
                            photoUrl = resolveUrl(it.photoUrl),
                            avatarUrl = it.avatarUrl?.let(::resolveUrl),
                        )
                    },
                )
            }

    suspend fun deleteAdminPost(postId: String): ApiResult<OkResponse> =
        delete("/api/admin/posts/$postId", OkResponse.serializer())

    suspend fun getAdminComments(cursor: String? = null, limit: Int = 50): ApiResult<AdminCommentsPageDto> =
        get(buildQuery("/api/admin/comments", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminCommentsPageDto.serializer())
            .map { page -> page.copy(comments = page.comments.map(::normalizeCommentUrls)) }

    suspend fun deleteAdminComment(commentId: String): ApiResult<OkResponse> =
        delete("/api/admin/comments/$commentId", OkResponse.serializer())

    suspend fun getAdminWants(cursor: String? = null, limit: Int = 50): ApiResult<AdminWantsPageDto> =
        get(buildQuery("/api/admin/wants", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminWantsPageDto.serializer())
            .map { page -> page.copy(wants = page.wants.map(::normalizeWantUrls)) }

    suspend fun deleteAdminWant(wantId: String): ApiResult<OkResponse> =
        delete("/api/admin/wants/$wantId", OkResponse.serializer())

    suspend fun getAdminDoingNows(cursor: String? = null, limit: Int = 50): ApiResult<AdminDoingNowsPageDto> =
        get(buildQuery("/api/admin/doing-nows", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminDoingNowsPageDto.serializer())

    suspend fun deleteAdminDoingNow(doingNowId: String): ApiResult<OkResponse> =
        delete("/api/admin/doing-nows/$doingNowId", OkResponse.serializer())

    suspend fun getAdminRooms(cursor: String? = null, limit: Int = 20): ApiResult<AdminRoomsPageDto> =
        get(buildQuery("/api/admin/rooms", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminRoomsPageDto.serializer())
            .map { page -> page.copy(rooms = page.rooms.map(::normalizeRoomUrls)) }

    suspend fun deleteAdminRoom(roomId: String): ApiResult<OkResponse> =
        delete("/api/admin/rooms/$roomId", OkResponse.serializer())

    suspend fun getAdminThings(cursor: String? = null, limit: Int = 50): ApiResult<AdminThingsPageDto> =
        get(buildQuery("/api/admin/things", mapOf("cursor" to cursor, "limit" to limit.toString())), AdminThingsPageDto.serializer())
            .map { page -> page.copy(things = page.things.map(::normalizeThingUrls)) }

    suspend fun deleteAdminThing(thingId: String): ApiResult<OkResponse> =
        delete("/api/admin/things/$thingId", OkResponse.serializer())

    suspend fun updateAdminThing(thingId: String, request: UpdateAdminThingRequest): ApiResult<ThingDto> =
        patchJson("/api/admin/things/$thingId", ThingDto.serializer(), request, UpdateAdminThingRequest.serializer())
            .map(::normalizeThingUrls)

    suspend fun getAdminTopics(): ApiResult<TopicsResponse> =
        get("/api/admin/topics", TopicsResponse.serializer())

    suspend fun deleteAdminTopic(topicId: String): ApiResult<OkResponse> =
        delete("/api/admin/topics/$topicId", OkResponse.serializer())

    // --- URL normalization helpers ---

    private fun normalizePlaceUrls(place: PlaceSuggestionDto): PlaceSuggestionDto = place.copy(
        photoUrl = place.photoUrl?.let(::resolveUrl),
        googlePhotoUrl = place.googlePhotoUrl?.let(::resolveUrl),
    )

    private fun normalizeCommunityUrls(community: CommunityDto): CommunityDto = community.copy(
        latestPosts = community.latestPosts.map { it.copy(photoUrl = resolveUrl(it.photoUrl)) },
        members = community.members.map { it.copy(photoUrl = it.photoUrl?.let(::resolveUrl)) },
    )

    private fun normalizeCommunityMemberUrls(member: CommunityMemberDto): CommunityMemberDto = member.copy(
        photoUrl = member.photoUrl?.let(::resolveUrl),
        latestPostPhotoUrl = member.latestPostPhotoUrl?.let(::resolveUrl),
    )

    private fun normalizeWantUrls(want: WantDto): WantDto = want.copy(
        photoUrl = want.photoUrl?.let(::resolveUrl),
        members = want.members.map { member -> member.copy(photoUrl = member.photoUrl?.let(::resolveUrl)) },
    )

    private fun normalizeWantsUrls(response: WantsResponse): WantsResponse = response.copy(
        wants = response.wants.map(::normalizeWantUrls),
    )

    private fun normalizeRoomUrls(room: RoomDto): RoomDto = room.copy(
        photoUrl = room.photoUrl?.let(::resolveUrl),
        members = room.members.map { member -> member.copy(photoUrl = member.photoUrl?.let(::resolveUrl)) },
    )

    private fun normalizeRoomsUrls(response: RoomsPageDto): RoomsPageDto = response.copy(
        rooms = response.rooms.map(::normalizeRoomUrls),
    )

    private fun normalizeProductUrls(product: ProductDto): ProductDto = product.copy(
        photoUrls = product.photoUrls.map(::resolveUrl),
        sellerPhotoUrl = product.sellerPhotoUrl?.let(::resolveUrl),
    )

    private fun normalizeActivityUrls(activity: ActivityDto): ActivityDto = activity.copy(
        host = activity.host?.let(::normalizePersonUrls),
        interestedPeople = activity.interestedPeople.map(::normalizePersonUrls),
        photoUrls = activity.photoUrls.map(::resolveUrl),
        locationPhotoUrl = activity.locationPhotoUrl?.let(::resolveUrl),
    )

    private fun normalizeThingUrls(thing: ThingDto): ThingDto = thing.copy(
        authorPhotoUrl = thing.authorPhotoUrl?.let(::resolveUrl),
        photoUrl = thing.photoUrl?.let(::resolveUrl),
        interestedPeople = thing.interestedPeople.map(::normalizePersonUrls),
    )

    private fun normalizeProposalUrls(proposal: ProposalDto): ProposalDto = proposal.copy(
        senderPhotoUrl = proposal.senderPhotoUrl?.let(::resolveUrl),
        people = proposal.people.map { person -> person.copy(photoUrl = person.photoUrl?.let(::resolveUrl)) },
    )

    private fun normalizeNotificationUrls(notification: NotificationDto): NotificationDto = notification.copy(
        people = notification.people.map { person ->
            person.copy(photoUrl = person.photoUrl.takeIf { it.isNotBlank() }?.let(::resolveUrl).orEmpty())
        },
    )

    private fun normalizeChatUrls(chat: ChatDto): ChatDto = chat.copy(
        photos = chat.photos.map { it.copy(photoUrl = it.photoUrl?.let(::resolveUrl)) },
    )

    private fun normalizeCurrentStatusUrls(response: CurrentStatusesResponse): CurrentStatusesResponse =
        response.copy(statuses = response.statuses.map(::normalizeCurrentStatusUrl))

    private fun normalizeCurrentStatusUrl(status: CurrentStatusDto): CurrentStatusDto =
        status.copy(photoUrl = status.photoUrl?.let(::resolveUrl))

    private fun normalizeChatMessageUrls(msg: ChatMessageDto): ChatMessageDto = msg.copy(
        authorPhotoUrl = msg.authorPhotoUrl?.let(::resolveUrl),
        photoUrls = msg.photoUrls.map(::resolveUrl),
        attachment = msg.attachment?.copy(photoUrl = msg.attachment.photoUrl?.let(::resolveUrl)),
    )

    // --- Low-level HTTP helpers ---

    private suspend fun <T> get(
        path: String,
        deserializer: DeserializationStrategy<T>,
        notifyOnUnauthorized: Boolean = true,
    ): ApiResult<T> = execute(deserializer, notifyOnUnauthorized) {
        httpClient.get(resolveUrl(path)) {
            attachAuth()
        }
    }

    private suspend fun <Req, Res> postJson(
        path: String,
        deserializer: DeserializationStrategy<Res>,
        body: Req,
        serializer: SerializationStrategy<Req>,
        notifyOnUnauthorized: Boolean = true,
        onResponse: (HttpResponse) -> Unit = {},
    ): ApiResult<Res> = execute(deserializer, notifyOnUnauthorized, onResponse) {
        httpClient.post(resolveUrl(path)) {
            attachAuth()
            contentType(ContentType.Application.Json)
            if (serializer === EmptySerializer) {
                setBody("{}")
            } else {
                setBody(json.encodeToString(serializer, body))
            }
        }
    }

    private suspend fun <Req, Res> patchJson(
        path: String,
        deserializer: DeserializationStrategy<Res>,
        body: Req,
        serializer: SerializationStrategy<Req>,
        notifyOnUnauthorized: Boolean = true,
    ): ApiResult<Res> = execute(deserializer, notifyOnUnauthorized) {
        httpClient.patch(resolveUrl(path)) {
            attachAuth()
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(serializer, body))
        }
    }

    private suspend fun <Res> delete(
        path: String,
        deserializer: DeserializationStrategy<Res>,
        notifyOnUnauthorized: Boolean = true,
    ): ApiResult<Res> = execute(deserializer, notifyOnUnauthorized) {
        httpClient.delete(resolveUrl(path)) {
            attachAuth()
        }
    }

    private suspend fun <Req, Res> deleteWithBody(
        path: String,
        deserializer: DeserializationStrategy<Res>,
        body: Req,
        serializer: SerializationStrategy<Req>,
        notifyOnUnauthorized: Boolean = true,
    ): ApiResult<Res> = execute(deserializer, notifyOnUnauthorized) {
        httpClient.delete(resolveUrl(path)) {
            attachAuth()
            contentType(ContentType.Application.Json)
            setBody(json.encodeToString(serializer, body))
        }
    }

    private suspend fun <Res> postMultipart(
        path: String,
        deserializer: DeserializationStrategy<Res>,
        fields: Map<String, String> = emptyMap(),
        parts: List<UploadPart> = emptyList(),
    ): ApiResult<Res> = execute(deserializer, notifyOnUnauthorized = true) {
        httpClient.post(resolveUrl(path)) {
            attachAuth()
            setBody(multipartBody(fields, parts))
        }
    }

    private suspend fun <Res> patchMultipart(
        path: String,
        deserializer: DeserializationStrategy<Res>,
        fields: Map<String, String> = emptyMap(),
        parts: List<UploadPart> = emptyList(),
    ): ApiResult<Res> = execute(deserializer, notifyOnUnauthorized = true) {
        httpClient.patch(resolveUrl(path)) {
            attachAuth()
            setBody(multipartBody(fields, parts))
        }
    }

    private fun multipartBody(fields: Map<String, String>, parts: List<UploadPart>): MultiPartFormDataContent =
        MultiPartFormDataContent(
            formData {
                fields.forEach { (key, value) ->
                    append(key, value)
                }
                parts.forEach { part ->
                    append(
                        part.fieldName,
                        part.bytes,
                        Headers.build {
                            append(HttpHeaders.ContentType, part.contentType)
                            append(HttpHeaders.ContentDisposition, "filename=\"${part.fileName}\"")
                        },
                    )
                }
            },
        )

    private suspend fun HttpRequestBuilder.attachAuth() {
        header("X-Saigon-Client", clientPlatform)
        val token = tokenStorage.readSessionToken()
        if (!token.isNullOrBlank()) {
            header(HttpHeaders.Authorization, "Bearer $token")
            if (includeCookieHeaderOnRequests) {
                header(HttpHeaders.Cookie, "sq_session=$token")
            }
        }
    }

    private fun extractSessionCookie(response: HttpResponse): String? {
        val cookies = response.headers.getAll(HttpHeaders.SetCookie) ?: return null
        for (raw in cookies) {
            val match = SESSION_COOKIE_REGEX.find(raw)
            val value = match?.groupValues?.getOrNull(1)?.trim()
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private suspend fun <Res> execute(
        deserializer: DeserializationStrategy<Res>,
        notifyOnUnauthorized: Boolean,
        onResponse: (HttpResponse) -> Unit = {},
        call: suspend () -> HttpResponse,
    ): ApiResult<Res> {
        val response = try {
            call()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            return ApiErrorMapper.toFailure(0, "", languageProvider())
        }
        onResponse(response)
        val text = try {
            response.bodyAsText()
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Throwable) {
            ""
        }
        if (response.status == HttpStatusCode.Unauthorized && notifyOnUnauthorized) {
            tokenStorage.writeSessionToken(null)
            onUnauthorized()
        }
        if (!response.status.isSuccess()) {
            return ApiErrorMapper.toFailure(response.status.value, text, languageProvider())
        }
        return try {
            ApiResult.Success(json.decodeFromString(deserializer, text))
        } catch (_: Throwable) {
            ApiErrorMapper.toFailure(response.status.value, text, languageProvider())
        }
    }

    private fun buildQuery(path: String, params: Map<String, String?>): String {
        val pairs = params.entries
            .filter { !it.value.isNullOrBlank() }
            .map { "${it.key}=${it.value!!.encodeURLParameter()}" }
        return if (pairs.isEmpty()) path else "$path?${pairs.joinToString("&")}"
    }

    private object EmptySerializer : SerializationStrategy<Unit> {
        override val descriptor = OkResponse.serializer().descriptor
        override fun serialize(encoder: kotlinx.serialization.encoding.Encoder, value: Unit) {}
    }

    private companion object {
        val SESSION_COOKIE_REGEX = Regex("\\bsq_session=([^;\\s]+)")
    }
}
