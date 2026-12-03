package quest.saigon.shared

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.http.content.OutgoingContent
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import quest.saigon.Language
import quest.saigon.shared.model.CreateActivityRequest
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient
import quest.saigon.shared.platform.InMemoryTokenStorage
import quest.saigon.shared.store.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FeatureStoresTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    @Test
    fun discoverStoreLoadsDiscoveryCommunitiesAndLocationDetails() = runTest {
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/events/summary" -> respond("""{"today":2,"tomorrow":1,"week":5}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/events" -> respond(
                        """{"events":[{"id":"e1","message":"Meetup","location":"D1","photoUrl":"/media/e1.jpg","eventStartAt":1000}],"locations":[{"id":"loc1","name":"Bitexco","lat":10.77,"lng":106.70}],"people":[{"id":"u1","name":"An"}],"nextPeopleCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/checkins" -> respond("""{"checkIns":[{"postId":"ci1","authorName":"Linh","location":"Ben Thanh","untilAt":9999}]}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/communities" -> respond("""{"communities":[{"id":"c1","name":"Coffee","emoji":"☕","memberCount":4,"joined":false}]}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/communities/c1/join" -> respond("""{"id":"c1","name":"Coffee","emoji":"☕","memberCount":5,"joined":true}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/places/description" -> respond("""{"description":"Great view"}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/places/photos" -> respond("""{"photos":[{"id":"ph1","url":"/media/ph1.jpg","userId":"u1","canDelete":true}]}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/activities" -> respond("""{"activities":[{"id":"a1","name":"Sketching","locationName":"Bitexco","emoji":"🎨"}],"nextCursor":null}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/places/posts" -> respond("""{"posts":[{"id":"p1","message":"Hi","location":"Bitexco","photoUrl":"/media/p1.jpg"}],"nextCursor":null,"count":1}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val discover = DiscoverStore(api, storeScope)

        discover.loadAll()
        advanceUntilIdle()
        assertEquals(2L, discover.state.value.summary.today)
        assertEquals(1, discover.state.value.events.size)
        assertEquals(1, discover.state.value.checkIns.size)
        assertEquals("Coffee", discover.state.value.communities.first().name)

        val joined = discover.toggleCommunityMembership("c1", currentlyJoined = false)
        assertTrue(joined?.joined == true)
        assertEquals(5L, discover.state.value.communities.first().memberCount)

        discover.openLocation(name = "Bitexco", locationId = "loc1")
        advanceUntilIdle()
        val detail = discover.state.value.locationDetail
        assertNotNull(detail)
        assertEquals("Great view", detail.description)
        assertEquals("https://saigon.town/media/ph1.jpg", detail.photos.first().url)
        assertEquals("Sketching", detail.activities.first().name)
        assertEquals(1, detail.posts.size)
    }

    @Test
    fun currentStatusStoreLoadsCreatesDeletesAndMessagesStatuses() = runTest {
        val requests = mutableListOf<Pair<HttpMethod, String>>()
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                requests += req.method to path
                when {
                    req.method == HttpMethod.Get && path == "/api/statuses" -> respond(
                        """{"statuses":[{"id":"s1","userId":"u2","userName":"Minh","photoUrl":"/api/users/u2/photo","text":"At the cafe","createdAt":10,"translations":{"status":"ready","en":{"text":"At the cafe"},"vi":{"text":"Ở quán cà phê"}}}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Get && path == "/api/me/statuses" -> respond(
                        """{"statuses":[{"id":"s2","userId":"u1","userName":"Linh","text":"Running","createdAt":20}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/statuses" -> respond(
                        """{"id":"s3","userId":"u1","userName":"Linh","text":"Coffee time","createdAt":30,"expiresAt":40}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Delete && path == "/api/statuses/s3" -> respond(
                        """{"ok":true}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/statuses/s1/message" -> respond(
                        """{"id":"chat1","type":"direct","peerId":"u2"}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val store = CurrentStatusStore(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        store.loadFeed()
        advanceUntilIdle()
        assertEquals("Minh", store.state.value.statuses.single().userName)
        assertEquals("https://saigon.town/api/users/u2/photo", store.state.value.statuses.single().photoUrl)
        assertEquals("At the cafe", CurrentStatusStore.localizedText(store.state.value.statuses.single(), Language.EN))
        assertEquals("Minh đang Ở quán cà phê", CurrentStatusStore.chipLabel(store.state.value.statuses.single(), Language.VI))
        assertEquals(
            "Minh is having coffee",
            CurrentStatusStore.chipLabel(
                store.state.value.statuses.single().copy(text = "is having coffee", translations = null),
                Language.EN,
            ),
        )
        assertEquals(
            "Minh đang uống cà phê",
            CurrentStatusStore.chipLabel(
                store.state.value.statuses.single().copy(text = "ĐANG uống cà phê", translations = null),
                Language.VI,
            ),
        )
        assertEquals(
            "Minh is island tour",
            CurrentStatusStore.chipLabel(
                store.state.value.statuses.single().copy(text = "island tour", translations = null),
                Language.EN,
            ),
        )

        store.loadMine()
        advanceUntilIdle()
        assertEquals("s2", store.state.value.myStatuses.single().id)

        val created = store.create("Coffee time", "today")
        assertEquals("s3", created?.id)
        assertEquals(listOf("s3", "s1"), store.state.value.statuses.map { it.id })
        assertEquals("s3", store.state.value.myStatuses.first().id)
        assertTrue(store.delete("s3"))
        assertEquals(listOf("s2"), store.state.value.myStatuses.map { it.id })
        assertEquals("chat1", store.message("s1", "Hi")?.id)
        assertEquals(
            listOf(
                HttpMethod.Get to "/api/statuses",
                HttpMethod.Get to "/api/me/statuses",
                HttpMethod.Post to "/api/statuses",
                HttpMethod.Delete to "/api/statuses/s3",
                HttpMethod.Post to "/api/statuses/s1/message",
            ),
            requests,
        )
    }

    @Test
    fun discoverSearchesUpdateOnlyTheirListsAndActivitiesSendQuery() = runTest {
        val requests = mutableListOf<Pair<String, String?>>()
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                val query = req.url.parameters["q"]
                if (path == "/api/events" || path == "/api/activities" || path == "/api/communities") {
                    requests += path to query
                }
                when (path) {
                    "/api/events/summary" -> respond("""{}""", HttpStatusCode.OK, jsonHeaders)
                    "/api/events" -> when (query) {
                        "river" -> respond(
                            """{"events":[{"id":"searched-event","message":"River meetup"}],"people":[],"locations":[],"nextPeopleCursor":null}""",
                            HttpStatusCode.OK,
                            jsonHeaders,
                        )
                        "linh" -> respond(
                            """{"events":[],"people":[{"id":"searched-person","name":"Linh"}],"locations":[],"nextPeopleCursor":null}""",
                            HttpStatusCode.OK,
                            jsonHeaders,
                        )
                        else -> respond(
                            """{"events":[{"id":"initial-event","message":"Meetup"}],"people":[{"id":"initial-person","name":"An"}],"locations":[],"nextPeopleCursor":null}""",
                            HttpStatusCode.OK,
                            jsonHeaders,
                        )
                    }
                    "/api/checkins" -> respond("""{"checkIns":[]}""", HttpStatusCode.OK, jsonHeaders)
                    "/api/communities" -> respond(
                        if (query == "coffee") """{"communities":[{"id":"c2","name":"Coffee"}]}"""
                        else """{"communities":[{"id":"c1","name":"Initial"}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    "/api/activities" -> respond(
                        """{"activities":[{"id":"a1","name":"Morning walk"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val discover = DiscoverStore(api, storeScope)
        val activities = ActivityStore(api, storeScope)

        discover.loadAll()
        advanceUntilIdle()
        discover.searchEvents("river")
        advanceUntilIdle()
        assertEquals("searched-event", discover.state.value.events.single().id)
        assertEquals("initial-person", discover.state.value.people.single().id)

        discover.searchPeople("linh")
        advanceUntilIdle()
        assertEquals("searched-event", discover.state.value.events.single().id)
        assertEquals("searched-person", discover.state.value.people.single().id)

        discover.searchCommunities("coffee")
        activities.loadActivities(query = "walk")
        advanceUntilIdle()
        assertEquals("Coffee", discover.state.value.communities.single().name)
        assertEquals("a1", activities.state.value.activities.single().id)
        assertTrue(requests.any { it.first == "/api/events" && it.second == "river" })
        assertTrue(requests.any { it.first == "/api/events" && it.second == "linh" })
        assertTrue(requests.any { it.first == "/api/communities" && it.second == "coffee" })
        assertTrue(requests.any { it.first == "/api/activities" && it.second == "walk" })
    }

    @Test
    fun shopAndActivityStoresCreateMutateAndLocalize() = runTest {
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/products/search" -> respond(
                        """{"products":[{"id":"pr1","name":"Matcha","price":65000,"category":"drink","photoUrls":["/media/m.jpg"]}],"count":1,"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/products/pr1/orders" -> respond(
                        """{"id":"o1","productId":"pr1","productName":"Matcha","price":65000,"contactMethod":"messages","message":"2 cups","contactChatId":"ch9","resolved":false}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    path == "/api/activities" && req.method == HttpMethod.Post -> respond(
                        """{"id":"a1","emoji":"🏃","name":"Morning Run","description":"5k park loop","locationName":"Tao Dan","interested":true,"interestedCount":1,"translations":{"status":"ready","en":{"name":"Morning Run"},"vi":{"name":"Chạy buổi sáng"}}}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    path == "/api/activities/a1/leave" -> respond(
                        """{"id":"a1","emoji":"🏃","name":"Morning Run","description":"5k park loop","locationName":"Tao Dan","interested":false,"interestedCount":0}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val shop = ShopStore(api, storeScope)
        val activities = ActivityStore(api, storeScope)

        shop.loadInitial()
        advanceUntilIdle()
        assertEquals(1, shop.state.value.products.size)
        val order = shop.placeOrder("pr1", "messages", "2 cups")
        assertEquals("ch9", order?.contactChatId)

        val createdAct = activities.createActivity(CreateActivityRequest(name = "Morning Run", locationName = "Tao Dan"))
        assertNotNull(createdAct)
        assertEquals("Chạy buổi sáng", ActivityStore.localizedName(createdAct, Language.VI))
        val left = activities.toggleInterest("a1", currentlyInterested = true)
        assertFalse(left?.interested == true)
    }

    @Test
    fun composerStorePollsGeneratingAvatarAndSubmitsPostIntoFeedStore() = runTest {
        var avatarPolls = 0
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/avatars" && req.method == HttpMethod.Post -> respond(
                        """{"id":"av1","prompt":"neon cyber","status":"generating"}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    path == "/api/avatars/av1" -> {
                        avatarPolls += 1
                        if (avatarPolls < 2) {
                            respond("""{"id":"av1","prompt":"neon cyber","status":"generating"}""", HttpStatusCode.OK, jsonHeaders)
                        } else {
                            respond("""{"id":"av1","prompt":"neon cyber","status":"ready","imageUrl":"/media/av1.png"}""", HttpStatusCode.OK, jsonHeaders)
                        }
                    }
                    path == "/api/posts" && req.method == HttpMethod.Post -> respond(
                        """{"id":"p_new","authorName":"An","message":"Fresh post","location":"D1","photoUrl":"/media/p_new.jpg"}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val feed = FeedStore(api, storeScope)
        val composer = ComposerStore(api, feed, storeScope, pollIntervalMs = 1L)

        val avatar = composer.createAvatar("neon cyber")
        assertEquals("generating", avatar?.status)
        advanceUntilIdle()
        val ready = composer.state.value.avatars.firstOrNull { it.id == "av1" }
        assertEquals("ready", ready?.status)
        assertEquals("av1", composer.state.value.selectedAvatarId)

        val createdPost = composer.submitPost(mapOf("message" to "Fresh post", "location" to "D1"), listOf(byteArrayOf(1, 2, 3)))
        assertEquals("p_new", createdPost?.id)
        assertEquals("p_new", feed.state.value.posts.first().id)
        composer.stopPolling()
    }

    @Test
    fun messagesStoreStreamsEventsHandlesReactionsAndDeletesMessages() = runTest {
        var streamCalls = 0
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/chats" && req.url.parameters["limit"] == "1" -> respond(
                        """{"chats":[],"unreadCount":1}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/chats/stream" -> {
                        streamCalls += 1
                        if (streamCalls == 1) {
                            respond(
                                content = ByteReadChannel(
                                    "data: {\"type\":\"message\",\"unreadCount\":2,\"chat\":{\"id\":\"ch1\",\"type\":\"direct\",\"name\":\"Minh\",\"lastMessageAt\":50,\"unreadCount\":1},\"message\":{\"id\":\"m2\",\"chatId\":\"ch1\",\"userId\":\"u2\",\"authorName\":\"Minh\",\"text\":\"Ping\",\"createdAt\":50}}\n\n",
                                ),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
                            )
                        } else {
                            respond("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized, jsonHeaders)
                        }
                    }
                    path == "/api/chats/ch1" -> respond(
                        """{"id":"ch1","type":"direct","name":"Minh","defaultReactions":["👍","❤️"]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/chats/ch1/messages" && req.method == HttpMethod.Get -> respond(
                        """{"messages":[{"id":"m1","chatId":"ch1","userId":"u1","authorName":"An","text":"Hi","createdAt":10}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/chats/ch1/read" -> respond("""{"ok":true,"unreadCount":0}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/chats/ch1/messages/m1/reactions" && req.method == HttpMethod.Post -> respond(
                        """{"reactions":[{"emoji":"👍","count":1,"mine":true}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/chats/ch1/messages/m1" && req.method == HttpMethod.Delete -> respond(
                        """{"ok":true}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val messages = MessagesStore(api, storeScope)

        messages.openChat("ch1")
        advanceUntilIdle()
        assertEquals("ch1", messages.state.value.activeChat?.id)
        assertEquals(1, messages.state.value.messages.size)

        messages.connectStream()
        advanceUntilIdle()
        assertEquals(2, messages.state.value.messages.size)
        assertEquals("m2", messages.state.value.messages.first().id)

        messages.toggleReaction("ch1", "m1", "👍", currentlyMine = false)
        assertTrue(messages.state.value.messages.first { it.id == "m1" }.reactions.first().mine)

        assertTrue(messages.deleteMessage("ch1", "m1"))
        assertNull(messages.state.value.messages.firstOrNull { it.id == "m1" })
        messages.disconnectStream()
        assertEquals("ch1", messages.state.value.activeChat?.id)
        assertEquals(listOf("m2"), messages.state.value.messages.map { it.id })
        messages.clearState()
        assertNull(messages.state.value.activeChat)
        assertTrue(messages.state.value.messages.isEmpty())
    }

    @Test
    fun profileStatsAndAdminStoresLoadAndMutate() = runTest {
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/me/orders" -> respond(
                        """{"orders":[{"id":"ord1","productName":"Hat","price":100000,"resolved":false}],"nextCursor":null,"openCount":1}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/orders/ord1" -> respond(
                        """{"id":"ord1","productName":"Hat","price":100000,"resolved":true}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/features" -> respond(
                        """{"features":[{"id":"f1","text":"Dark mode","voteCount":3,"voted":false}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/features/f1/vote" -> respond(
                        """{"id":"f1","text":"Dark mode","voteCount":4,"voted":true}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/stats" -> respond(
                        """{"timezone":"UTC+7","totalUsers":42,"totalPosts":100,"days":[{"day":"2026-11-17","userVisits":10}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/admin/me" -> respond("""{"admin":true}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/admin/users" -> respond(
                        """{"users":[{"id":"u2","name":"Minh","paused":false}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/admin/users/u2/pause" -> respond("""{"id":"u2","paused":true}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/admin/wants" && req.method == HttpMethod.Get -> respond(
                        """{"wants":[{"id":"w1","name":"Go hiking","photoUrl":"/media/wants/hike.jpg","memberCount":2,"joined":false}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/admin/wants/w1" && req.method == HttpMethod.Delete -> respond("""{"ok":true}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/admin/doing-nows" && req.method == HttpMethod.Get -> respond(
                        """{"doingNows":[{"id":"dn1","name":"Coffee","emoji":"☕","memberCount":3,"totalJoins":4} ],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/admin/doing-nows/dn1" && req.method == HttpMethod.Delete -> respond("""{"ok":true}""", HttpStatusCode.OK, jsonHeaders)
                    path == "/api/admin/rooms" && req.method == HttpMethod.Get -> respond(
                        """{"rooms":[{"id":"r1","name":"Weekend hikes","photoUrl":"/media/rooms/hike.jpg","memberCount":3} ],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/admin/rooms/r1" && req.method == HttpMethod.Delete -> respond("""{"ok":true}""", HttpStatusCode.OK, jsonHeaders)
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val profile = ProfileStore(api, storeScope)
        val stats = StatsStore(api, storeScope)
        val admin = AdminStore(api, storeScope)

        profile.loadMyOrders()
        profile.loadFeatures()
        advanceUntilIdle()
        assertEquals(1L, profile.state.value.openOrdersCount)
        assertTrue(profile.resolveOrder("ord1", true))
        assertEquals(0L, profile.state.value.openOrdersCount)
        assertTrue(profile.voteFeature("f1")?.voted == true)

        stats.load()
        advanceUntilIdle()
        assertEquals(42L, stats.state.value.stats?.totalUsers)

        assertTrue(admin.verifyAdmin())
        admin.loadUsers()
        admin.loadWants()
        admin.loadDoingNows()
        admin.loadRooms()
        advanceUntilIdle()
        assertTrue(admin.setUserPaused("u2", true))
        assertTrue(admin.state.value.users.first().paused)
        assertEquals(1, admin.state.value.wants.size)
        assertEquals("https://saigon.town/media/wants/hike.jpg", admin.state.value.wants.first().photoUrl)
        assertTrue(admin.deleteWant("w1"))
        assertTrue(admin.state.value.wants.isEmpty())
        assertEquals("Coffee", admin.state.value.doingNows.single().name)
        assertTrue(admin.deleteDoingNow("dn1"))
        assertTrue(admin.state.value.doingNows.isEmpty())
        assertEquals(1, admin.state.value.rooms.size)
        assertEquals("https://saigon.town/media/rooms/hike.jpg", admin.state.value.rooms.first().photoUrl)
        assertTrue(admin.deleteRoom("r1"))
        assertTrue(admin.state.value.rooms.isEmpty())
    }

    @Test
    fun composerStoreHandlesCommunitySuggestionAndCreation() = runTest {
        var failSuggest = false
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/communities/suggest" -> if (failSuggest) {
                        respond("""{"error":"unavailable"}""", HttpStatusCode.ServiceUnavailable, jsonHeaders)
                    } else {
                        respond("""{"emoji":"☕","name":"Specialty Coffee","communityId":null}""", HttpStatusCode.OK, jsonHeaders)
                    }
                    path == "/api/communities" && req.method == HttpMethod.Post -> respond(
                        """{"id":"c9","name":"Specialty Coffee","emoji":"☕","memberCount":1,"joined":true}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val feed = FeedStore(api, storeScope)
        val composer = ComposerStore(api, feed, storeScope)

        val suggested = composer.suggestCommunity("Great espresso bar in District 1")
        assertNotNull(suggested)
        assertEquals("Specialty Coffee", composer.state.value.communitySuggestion?.name)
        assertNull(composer.state.value.communitySuggestion?.communityId)
        assertNull(composer.state.value.error)

        failSuggest = true
        assertNull(composer.suggestCommunity("Another long message text"))
        assertNull(composer.state.value.error)

        val created = composer.createCommunity("Specialty Coffee", "☕")
        assertNotNull(created)
        assertEquals("c9", created.id)
        assertEquals("c9", composer.state.value.communitySuggestion?.communityId)

        composer.clearCommunitySuggestion()
        assertNull(composer.state.value.communitySuggestion)
    }

    @Test
    fun wantsStoreLoadsAllWantsNormalizesPhotoUrlsAndTogglesMembershipInPlace() = runTest {
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/wants" && req.method == HttpMethod.Get -> respond(
                        """{"wants":[{"id":"w1","name":"Go hiking","photoUrl":"/media/wants/hike.jpg","memberCount":2,"joined":false,"members":[{"id":"u1","name":"Linh"}],"translations":{"status":"ready","en":{"name":"Hiking"},"vi":{"name":"Đi leo núi"}}},{"id":"w2","name":"Learn pottery","photoUrl":null,"memberCount":1,"joined":true}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/wants/w1/join" && req.method == HttpMethod.Post -> respond(
                        """{"id":"w1","name":"Go hiking","photoUrl":"/media/wants/hike.jpg","memberCount":3,"joined":true,"members":[{"id":"u2","name":"Minh"},{"id":"u1","name":"Linh"}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/wants/w2/leave" && req.method == HttpMethod.Post -> respond(
                        """{"id":"w2","name":"Learn pottery","photoUrl":null,"memberCount":0,"joined":false,"members":[]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val wants = WantsStore(api, storeScope)

        wants.loadAll()
        advanceUntilIdle()
        assertEquals(2, wants.state.value.wants.size)
        assertEquals(1L, wants.state.value.loadGeneration)
        assertEquals("https://saigon.town/media/wants/hike.jpg", wants.state.value.wants[0].photoUrl)
        assertEquals("Hiking", WantsStore.localizedName(wants.state.value.wants[0], Language.EN))
        assertEquals("Đi leo núi", WantsStore.localizedName(wants.state.value.wants[0], Language.VI))
        assertNull(wants.state.value.wants[1].photoUrl)

        val joined = wants.toggleJoin("w1", currentlyJoined = false)
        assertTrue(joined?.joined == true)
        assertEquals(3L, wants.state.value.wants[0].memberCount)
        assertEquals("w1", wants.state.value.wants[0].id)

        val left = wants.toggleJoin("w2", currentlyJoined = true)
        assertFalse(left?.joined == true)
        assertEquals(0L, wants.state.value.wants[1].memberCount)
    }

    @Test
    fun roomsStorePinsOpenedRoomPagesAndUpdatesMembershipWithoutReordering() = runTest {
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/rooms" && req.method == HttpMethod.Get && req.url.parameters["cursor"] == null -> respond(
                        """{"rooms":[{"id":"r1","name":"Room one","photoUrl":"/media/rooms/one.jpg","members":[{"id":"u1","name":"Linh","photoUrl":"/api/users/u1/photo"}]},{"id":"r2","name":"Room two"}],"nextCursor":"cursor-1"}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms" && req.method == HttpMethod.Get -> respond(
                        """{"rooms":[{"id":"r3","name":"Room three"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r0" && req.method == HttpMethod.Get -> respond(
                        """{"id":"r0","name":"Cafe circle","description":"Meet to draw","photoUrl":"/media/rooms/cafe.jpg","joined":false,"members":[{"id":"u2","name":"Minh","photoUrl":"/api/users/u2/photo"}],"actions":[{"id":"a1","text":"Grab coffee together","translations":{"status":"ready","en":{"text":"Grab coffee together"},"vi":{"text":"Hẹn uống cà phê"}}},{"id":"a2","text":"Visit the market"}],"translations":{"status":"ready","en":{"name":"Cafe circle","description":"Meet to draw"},"vi":{"name":"Nhóm cà phê","description":"Gặp nhau để vẽ"}}}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r0/join" -> respond(
                        """{"id":"r0","name":"Cafe circle","joined":true,"memberCount":3,"members":[]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r1/leave" -> respond(
                        """{"id":"r1","name":"Room one","joined":false,"memberCount":0,"members":[]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/me/rooms" && req.method == HttpMethod.Get -> respond(
                        """{"rooms":[{"id":"r4","name":"Owned room","photoUrl":"/media/rooms/owned.jpg"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r4" && req.method == HttpMethod.Delete -> respond(
                        """{"ok":true}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val rooms = RoomsStore(api, storeScope)

        rooms.loadFirst(openedRoomId = "r0")
        advanceUntilIdle()
        assertEquals(listOf("r0", "r1", "r2"), rooms.state.value.rooms.map { it.id })
        assertEquals("https://saigon.town/media/rooms/cafe.jpg", rooms.state.value.rooms.first().photoUrl)
        assertEquals("https://saigon.town/api/users/u2/photo", rooms.state.value.rooms.first().members.first().photoUrl)
        assertEquals("Nhóm cà phê", RoomsStore.localizedName(rooms.state.value.rooms.first(), Language.VI))
        assertEquals("Meet to draw", RoomsStore.localizedDescription(rooms.state.value.rooms.first(), Language.EN))
        assertEquals("Hẹn uống cà phê", RoomsStore.localizedText(rooms.state.value.rooms.first().actions[0], Language.VI))
        assertEquals("Grab coffee together", RoomsStore.localizedText(rooms.state.value.rooms.first().actions[0], Language.EN))
        assertEquals("Visit the market", RoomsStore.localizedText(rooms.state.value.rooms.first().actions[1], Language.VI))

        rooms.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("r0", "r1", "r2", "r3"), rooms.state.value.rooms.map { it.id })

        rooms.loadFirst(openedRoomId = "r0")
        advanceUntilIdle()
        assertEquals(listOf("r0", "r1", "r2", "r3"), rooms.state.value.rooms.map { it.id })

        assertTrue(rooms.toggleMembership("r0", currentlyJoined = false)?.joined == true)
        assertEquals("r0", rooms.state.value.rooms.first().id)
        assertEquals(3L, rooms.state.value.rooms.first().memberCount)
        assertFalse(rooms.toggleMembership("r1", currentlyJoined = true)?.joined == true)
        assertEquals(listOf("r0", "r1", "r2", "r3"), rooms.state.value.rooms.map { it.id })

        rooms.loadMine()
        advanceUntilIdle()
        assertEquals(listOf("r4"), rooms.state.value.myRooms.map { it.id })
        assertEquals("https://saigon.town/media/rooms/owned.jpg", rooms.state.value.myRooms.single().photoUrl)
        assertTrue(rooms.deleteMyRoom("r4"))
        assertTrue(rooms.state.value.myRooms.isEmpty())
    }

    @Test
    fun roomsStoreIgnoresOlderUnscopedLoadAfterOpeningRoom() = runTest {
        val firstListStarted = CompletableDeferred<Unit>()
        val releaseFirstList = CompletableDeferred<Unit>()
        var firstPageCalls = 0
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/rooms" && req.method == HttpMethod.Get && req.url.parameters["cursor"] == null -> {
                        firstPageCalls++
                        if (firstPageCalls == 1) {
                            firstListStarted.complete(Unit)
                            releaseFirstList.await()
                            respond(
                                """{"rooms":[{"id":"stale","name":"Stale room"}],"nextCursor":null}""",
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        } else {
                            respond(
                                """{"rooms":[{"id":"other","name":"Other room"}],"nextCursor":null}""",
                                HttpStatusCode.OK,
                                jsonHeaders,
                            )
                        }
                    }
                    path == "/api/rooms/tapped" -> respond(
                        """{"id":"tapped","name":"Tapped room"}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val rooms = RoomsStore(api, CoroutineScope(StandardTestDispatcher(testScheduler)))

        rooms.loadFirst()
        runCurrent()
        assertTrue(firstListStarted.isCompleted)

        rooms.loadFirst(openedRoomId = "tapped")
        runCurrent()
        assertEquals("tapped", rooms.state.value.rooms.first().id)

        releaseFirstList.complete(Unit)
        advanceUntilIdle()
        assertEquals("tapped", rooms.state.value.rooms.first().id)
        assertEquals(listOf("tapped", "other"), rooms.state.value.rooms.map { it.id })
    }

    @Test
    fun roomsStoreKeepsLocationRoomsSeparateAndReflectsOwnerEdits() = runTest {
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                when {
                    req.url.encodedPath == "/api/rooms" && req.method == HttpMethod.Get && req.url.parameters["placeId"] == "park-1" -> respond(
                        """{"rooms":[{"id":"location-room","name":"Park room","locationName":"Central Park","placeId":"park-1"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.url.encodedPath == "/api/rooms" && req.method == HttpMethod.Get -> respond(
                        """{"rooms":[{"id":"global-room","name":"Global room"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.url.encodedPath == "/api/me/rooms" -> respond(
                        """{"rooms":[{"id":"owned","name":"Old name","createdBy":"u1"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.url.encodedPath == "/api/rooms/owned" && req.method == HttpMethod.Patch -> respond(
                        """{"id":"owned","name":"New name","description":"Updated","createdBy":"u1"}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val rooms = RoomsStore(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        rooms.loadFirst()
        advanceUntilIdle()
        rooms.loadLocation("Central Park", placeId = "park-1")
        advanceUntilIdle()
        assertEquals(listOf("global-room"), rooms.state.value.rooms.map { it.id })
        assertEquals(listOf("location-room"), rooms.state.value.locationRooms.map { it.id })

        rooms.loadMine()
        advanceUntilIdle()
        val updated = rooms.editMyRoom("owned", "New name", "Updated")
        assertEquals("New name", updated?.name)
        assertEquals("New name", rooms.state.value.myRooms.single().name)
        assertEquals(listOf("global-room"), rooms.state.value.rooms.map { it.id })
    }

    @Test
    fun roomsStoreMutatesActionsAndSendsSelectedActionIdsToChatStart() = runTest {
        var chatRequest = ""
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/rooms" && req.method == HttpMethod.Get -> respond(
                        """{"rooms":[{"id":"r1","name":"Room","createdBy":"u1"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/me/rooms" -> respond(
                        """{"rooms":[{"id":"r1","name":"Room","createdBy":"u1"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r1/actions" && req.method == HttpMethod.Post -> respond(
                        """{"id":"r1","name":"Room","createdBy":"u1","actions":[{"id":"a1","roomId":"r1","text":"Coffee","createdAt":1}]}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r1/actions/a1" && req.method == HttpMethod.Patch -> respond(
                        """{"id":"r1","name":"Room","createdBy":"u1","actions":[{"id":"a1","roomId":"r1","text":"Walk","createdAt":1}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r1/actions/a1" && req.method == HttpMethod.Delete -> respond(
                        """{"id":"r1","name":"Room","createdBy":"u1","actions":[]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    path == "/api/rooms/r1/chat" && req.method == HttpMethod.Post -> {
                        chatRequest = (req.body as OutgoingContent.ByteArrayContent).bytes().decodeToString()
                        respond("""{"id":"c1","type":"direct"}""", HttpStatusCode.Created, jsonHeaders)
                    }
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val rooms = RoomsStore(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        rooms.loadFirst()
        rooms.loadMine()
        advanceUntilIdle()
        val added = rooms.addMyRoomAction("r1", "Coffee")
        assertEquals("Coffee", added?.actions?.single()?.text)
        assertEquals("Coffee", rooms.state.value.myRooms.single().actions.single().text)

        val edited = rooms.editMyRoomAction("r1", "a1", "Walk")
        assertEquals("Walk", edited?.actions?.single()?.text)
        assertEquals("Walk", rooms.state.value.rooms.single().actions.single().text)

        val deleted = rooms.deleteMyRoomAction("r1", "a1")
        assertTrue(deleted?.actions?.isEmpty() == true)
        assertTrue(rooms.state.value.myRooms.single().actions.isEmpty())

        assertTrue(rooms.startChat("r1", listOf("u2"), listOf("a1")) is ApiResult.Success)
        assertTrue(chatRequest.contains("\"actionIds\":[\"a1\"]"), chatRequest)
    }

    @Test
    fun friendAndRoomMessageClientCallsUseExpectedMethodsAndPayloads() = runTest {
        val requests = mutableListOf<Triple<HttpMethod, String, String>>()
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val body = (req.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
                requests += Triple(req.method, req.url.encodedPath, body)
                respond("""{"ok":true}""", HttpStatusCode.OK, jsonHeaders)
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val rooms = RoomsStore(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        assertTrue(api.addFriend("u2") is ApiResult.Success)
        assertTrue(api.removeFriend("u2") is ApiResult.Success)
        assertTrue(rooms.say("r1", "Hello room"))

        assertEquals(HttpMethod.Post, requests[0].first)
        assertEquals("/api/users/u2/friend", requests[0].second)
        assertEquals(HttpMethod.Delete, requests[1].first)
        assertEquals("/api/users/u2/friend", requests[1].second)
        assertEquals(HttpMethod.Post, requests[2].first)
        assertEquals("/api/rooms/r1/say", requests[2].second)
        assertTrue(requests[2].third.contains("\"text\":\"Hello room\""), requests[2].third)
        assertNull(rooms.state.value.sendingRoomMessageId)
    }

    @Test
    fun doingNowStoreLoadsPagesSharesTogglesNotificationsAndOpensGroupChat() = runTest {
        val requests = mutableListOf<Triple<HttpMethod, String, String>>()
        val doingNowCursors = mutableListOf<String?>()
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val body = (req.body as? OutgoingContent.ByteArrayContent)?.bytes()?.decodeToString().orEmpty()
                requests += Triple(req.method, req.url.encodedPath, body)
                if (req.method == HttpMethod.Get && req.url.encodedPath == "/api/doing-nows") {
                    doingNowCursors += req.url.parameters["cursor"]
                }
                when {
                    req.method == HttpMethod.Get && req.url.encodedPath == "/api/doing-nows" && req.url.parameters["cursor"] == null -> respond(
                        """{"doingNows":[{"id":"dn1","name":"Coffee","emoji":"☕","memberCount":2,"totalJoins":5,"notificationsEnabled":false}],"nextCursor":"page-2"}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Get && req.url.encodedPath == "/api/doing-nows" -> respond(
                        """{"doingNows":[{"id":"dn1","name":"Duplicate"},{"id":"dn2","name":"Walk"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && req.url.encodedPath == "/api/doing-nows" -> respond(
                        """{"id":"dn2","name":"Cafe","emoji":"✨","memberCount":1,"totalJoins":1,"shareId":"share-1","created":true}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && req.url.encodedPath == "/api/doing-nows/dn1/notifications" -> respond(
                        """{"id":"dn1","name":"Coffee","emoji":"☕","memberCount":1,"totalJoins":5,"notificationsEnabled":false}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && req.url.encodedPath == "/api/doing-now-shares/share-1/chat" -> respond(
                        """{"id":"chat-1","type":"group","name":"Cafe"}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val store = DoingNowStore(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        store.loadFirst()
        advanceUntilIdle()
        assertEquals(listOf("dn1"), store.state.value.doingNows.map { it.id })
        assertEquals(5L, store.state.value.doingNows.single().totalJoins)

        store.loadMore()
        advanceUntilIdle()
        assertEquals(listOf("dn1", "dn2"), store.state.value.doingNows.map { it.id })

        val share = store.share("  Cafe   ")
        assertEquals("share-1", share?.shareId)
        assertEquals("Cafe", requests[2].third.substringAfter("\"name\":\"").substringBefore("\""))
        assertTrue(store.state.value.doingNows.first { it.id == "dn2" }.notificationsEnabled)

        val disabled = store.toggleNotifications("dn1", enabled = false)
        assertFalse(disabled?.notificationsEnabled ?: true)
        assertTrue(requests[3].third.contains("\"enabled\":false"), requests[3].third)

        val chat = store.openGroupChat("share-1")
        assertEquals("chat-1", chat?.id)
        assertEquals("/api/doing-nows", requests[1].second)
        assertEquals(listOf(null, "page-2"), doingNowCursors)
        assertEquals("/api/doing-now-shares/share-1/chat", requests[4].second)
    }
}
