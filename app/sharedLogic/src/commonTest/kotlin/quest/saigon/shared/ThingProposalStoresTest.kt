package quest.saigon.shared

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteReadChannel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import quest.saigon.shared.model.ChatAttachmentDto
import quest.saigon.shared.model.CreateThingRequest
import quest.saigon.shared.model.MeDto
import quest.saigon.shared.model.NotificationDto
import quest.saigon.shared.model.ProposalDto
import quest.saigon.shared.network.TownApiClient
import quest.saigon.shared.platform.InMemoryTokenStorage
import quest.saigon.shared.store.NotificationStore
import quest.saigon.shared.store.ProposalStore
import quest.saigon.shared.store.ThingStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class ThingProposalStoresTest {
    private val jsonHeaders = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())

    private val thing1Json =
        """{"id":"t1","createdBy":"u2","authorName":"An","authorPhotoUrl":"/api/users/u2/photo","text":"Coffee crawl","topicId":"tp1","topicName":"Coffee","photoUrl":"/media/t1.jpg","interestedCount":2,"interested":false,"interestedPeople":[{"id":"u2","name":"An","photoUrl":"/api/users/u2/photo","location":"D1"}],"createdAt":10}"""
    private val thing2Json =
        """{"id":"t2","createdBy":"u3","authorName":"Binh","text":"Board games","topicId":"tp1","topicName":"Coffee","interestedCount":1,"interested":true,"createdAt":20}"""

    @Test
    fun thingStoreLoadsFiltersCreatesAndTogglesInterest() = runTest {
        val requests = mutableListOf<Triple<HttpMethod, String, String>>()
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                requests += Triple(req.method, path, req.url.encodedQuery)
                when {
                    req.method == HttpMethod.Get && path == "/api/things" -> {
                        val topics = req.url.parameters["topics"].orEmpty()
                        val things = if (topics.contains("tp1")) listOf(thing2Json) else listOf(thing1Json, thing2Json)
                        respond("""{"things":[${things.joinToString(",")}],"nextCursor":null}""", HttpStatusCode.OK, jsonHeaders)
                    }
                    req.method == HttpMethod.Get && path == "/api/topics" -> respond(
                        """{"topics":[{"id":"tp1","name":"Coffee","slug":"coffee","thingCount":2}]}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/things" -> respond(
                        """{"id":"t3","createdBy":"u1","authorName":"Me","text":"New thing","interestedCount":1,"interested":true,"createdAt":30}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/things/t1/interest" -> respond(
                        thing1Json.replace("\"interestedCount\":2", "\"interestedCount\":3").replace("\"interested\":false", "\"interested\":true"),
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Delete && path == "/api/things/t1/interest" -> respond(
                        thing1Json,
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/things/t2/interest" -> respond(
                        """{"error":"account_paused"}""",
                        HttpStatusCode.Forbidden,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Get && path == "/api/things/t1/interested" -> respond(
                        """{"people":[{"id":"u2","name":"An","photoUrl":"/api/users/u2/photo","location":"D1"}],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val store = ThingStore(api, CoroutineScope(UnconfinedTestDispatcher(testScheduler)))

        store.loadTopics()
        store.loadThings()
        advanceUntilIdle()
        assertEquals(2, store.state.value.things.size)
        assertEquals("Coffee", store.state.value.topics.single().name)
        val t1 = store.state.value.things.first()
        assertEquals("https://saigon.town/media/t1.jpg", t1.photoUrl)
        assertEquals("https://saigon.town/api/users/u2/photo", t1.authorPhotoUrl)
        assertEquals("https://saigon.town/api/users/u2/photo", t1.interestedPeople.single().photoUrl)
        assertTrue(store.state.value.popular)

        store.toggleTopic("tp1")
        advanceUntilIdle()
        assertEquals(listOf("t2"), store.state.value.things.map { it.id })
        assertTrue(requests.any { it.second == "/api/things" && it.third.contains("topics=tp1") })

        store.setPopular(false)
        advanceUntilIdle()
        assertTrue(requests.any { it.second == "/api/things" && it.third.contains("popular=false") })
        store.toggleTopic("tp1")
        store.setPopular(true)
        advanceUntilIdle()

        val joined = store.toggleInterest("t1", currentlyInterested = false)
        assertTrue(joined?.interested == true)
        assertEquals(3L, store.state.value.things.first { it.id == "t1" }.interestedCount)
        val left = store.toggleInterest("t1", currentlyInterested = true)
        assertFalse(left?.interested == true)
        assertEquals(2L, store.state.value.things.first { it.id == "t1" }.interestedCount)

        val before = store.state.value.things.first { it.id == "t2" }
        val failed = store.toggleInterest("t2", currentlyInterested = true)
        assertNull(failed)
        assertEquals(before, store.state.value.things.first { it.id == "t2" })
        assertNotNull(store.state.value.error)
        store.clearError()
        assertNull(store.state.value.error)

        val created = store.createThing(CreateThingRequest(text = "New thing"))
        assertEquals("t3", created?.id)
        assertEquals("t3", store.state.value.things.first().id)
        advanceUntilIdle()

        val people = store.interested("t1")
        assertEquals("D1", people?.people?.single()?.location)
        assertEquals("https://saigon.town/api/users/u2/photo", people?.people?.single()?.photoUrl)
    }

    @Test
    fun toggleInterestOptimisticallyUpdatesFaces() = runTest {
        val joinGate = CompletableDeferred<Unit>()
        val leaveGate = CompletableDeferred<Unit>()
        val me = MeDto(id = "u1", name = "Me", photoUrl = "/api/users/u1/photo", location = "D2", intro = "Hi")
        val joinedJson =
            """{"id":"t1","createdBy":"u2","authorName":"An","text":"Coffee crawl","interestedCount":3,"interested":true,"interestedPeople":[{"id":"u1","name":"Me","photoUrl":"/api/users/u1/photo","location":"D2","intro":"Hi"},{"id":"u2","name":"An","location":"D1"}],"createdAt":10}"""
        val leftJson =
            """{"id":"t1","createdBy":"u2","authorName":"An","text":"Coffee crawl","interestedCount":2,"interested":false,"interestedPeople":[{"id":"u2","name":"An","location":"D1"}],"createdAt":10}"""
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    req.method == HttpMethod.Get && path == "/api/things" -> respond(
                        """{"things":[$thing1Json],"nextCursor":null}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/things/t1/interest" -> {
                        joinGate.await()
                        respond(joinedJson, HttpStatusCode.OK, jsonHeaders)
                    }
                    req.method == HttpMethod.Delete && path == "/api/things/t1/interest" -> {
                        leaveGate.await()
                        respond(leftJson, HttpStatusCode.OK, jsonHeaders)
                    }
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val unconfined = UnconfinedTestDispatcher(testScheduler)
        val store = ThingStore(api, CoroutineScope(unconfined), meProvider = { me })

        store.loadThings()
        advanceUntilIdle()
        assertEquals(listOf("u2"), store.state.value.things.single().interestedPeople.map { it.id })

        val join = async(unconfined) { store.toggleInterest("t1", currentlyInterested = false) }
        val optimisticJoin = store.state.value.things.single()
        assertTrue(optimisticJoin.interested)
        assertEquals(3L, optimisticJoin.interestedCount)
        assertEquals(listOf("u1", "u2"), optimisticJoin.interestedPeople.map { it.id })
        assertEquals("Me", optimisticJoin.interestedPeople.first().name)
        joinGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("u1", "u2"), join.await()?.interestedPeople?.map { it.id })

        val leave = async(unconfined) { store.toggleInterest("t1", currentlyInterested = true) }
        val optimisticLeave = store.state.value.things.single()
        assertFalse(optimisticLeave.interested)
        assertEquals(2L, optimisticLeave.interestedCount)
        assertEquals(listOf("u2"), optimisticLeave.interestedPeople.map { it.id })
        leaveGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf("u2"), leave.await()?.interestedPeople?.map { it.id })
    }

    @Test
    fun proposalStoreLoadsBoxesAndHandlesActions() = runTest {
        var p1Accepted = false
        var p2Cancelled = false
        val p1Json =
            """{"id":"p1","thingId":"t1","thingText":"Coffee crawl","senderId":"u2","senderName":"An","senderPhotoUrl":"/api/users/u2/photo","note":"Saturday?","createdAt":10,"expiresAt":999999,"chatId":"","cancelled":false,"people":[{"id":"u1","name":"Me","photoUrl":"/api/users/u1/photo","location":"D2","status":"pending"}]}"""
        val acceptedP1Json = acceptedP1Json()
        val p2Json =
            """{"id":"p2","thingId":"t2","thingText":"Board games","senderId":"u1","senderName":"Me","note":"","createdAt":20,"expiresAt":999999,"chatId":"","cancelled":false,"people":[{"id":"u3","name":"Binh","status":"pending"}]}"""
        val p4Json =
            """{"id":"p4","thingId":"t1","thingText":"Coffee crawl","senderId":"u3","senderName":"Binh","note":"Later?","createdAt":30,"expiresAt":999999,"chatId":"","cancelled":false,"people":[{"id":"u1","name":"Me","status":"pending"}]}"""
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    req.method == HttpMethod.Get && path == "/api/notifications" -> respond(
                        """{"notifications":[{"id":"n1","type":"proposal_received","postId":"p1","proposalStatus":"pending","peopleNames":["An","Me"]}],"nextCursor":null,"unreadCount":1}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Get && path == "/api/me/proposals" -> {
                        val box = req.url.parameters["box"]
                        val proposals = when (box) {
                            "outgoing" -> listOf(p2Json.replace("\"cancelled\":false", "\"cancelled\":$p2Cancelled"))
                            "plans" -> if (p1Accepted) listOf(acceptedP1Json) else emptyList()
                            else -> listOfNotNull(if (p1Accepted) null else p1Json, p4Json)
                        }
                        respond("""{"proposals":[${proposals.joinToString(",")}]}""", HttpStatusCode.OK, jsonHeaders)
                    }
                    req.method == HttpMethod.Post && path == "/api/proposals/p1/accept" -> {
                        p1Accepted = true
                        respond(acceptedP1Json, HttpStatusCode.OK, jsonHeaders)
                    }
                    req.method == HttpMethod.Post && path == "/api/proposals/p4/decline" -> respond(
                        p4Json.replace("\"status\":\"pending\"", "\"status\":\"declined\""),
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Post && path == "/api/proposals/p2/cancel" -> {
                        p2Cancelled = true
                        respond(p2Json.replace("\"cancelled\":false", "\"cancelled\":true"), HttpStatusCode.OK, jsonHeaders)
                    }
                    req.method == HttpMethod.Post && path == "/api/things/t1/proposals" -> respond(
                        """{"id":"p3","thingId":"t1","thingText":"Coffee crawl","senderId":"u1","senderName":"Me","note":"Join?","createdAt":40,"expiresAt":999999,"chatId":"","cancelled":false,"people":[{"id":"u2","name":"An","status":"pending"}]}""",
                        HttpStatusCode.Created,
                        jsonHeaders,
                    )
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val notifications = NotificationStore(api, storeScope)
        val proposals = ProposalStore(api, storeScope, notifications)

        notifications.loadInitial()
        proposals.refresh()
        advanceUntilIdle()
        assertEquals(listOf("p1", "p4"), proposals.state.value.incoming.map { it.id })
        assertEquals(listOf("p2"), proposals.state.value.outgoing.map { it.id })
        assertTrue(proposals.state.value.plans.isEmpty())
        assertEquals("https://saigon.town/api/users/u2/photo", proposals.state.value.incoming.first().senderPhotoUrl)
        assertEquals("https://saigon.town/api/users/u1/photo", proposals.state.value.incoming.first().people.single().photoUrl)
        assertEquals(listOf("An", "Me"), notifications.state.value.items.single().peopleNames)

        val accepted = proposals.accept("p1")
        assertEquals("chat1", accepted?.chatId)
        assertEquals(listOf("p4"), proposals.state.value.incoming.map { it.id })
        assertEquals(listOf("p1"), proposals.state.value.plans.map { it.id })
        val receivedRow = notifications.state.value.items.single()
        assertEquals("accepted", receivedRow.proposalStatus)
        assertEquals("chat1", receivedRow.chatId)

        val declined = proposals.decline("p4")
        assertEquals("declined", declined?.people?.single()?.status)
        assertTrue(proposals.state.value.incoming.isEmpty())

        val cancelled = proposals.cancel("p2")
        assertTrue(cancelled?.cancelled == true)
        assertTrue(proposals.state.value.outgoing.single().cancelled)

        val created = proposals.createProposal("t1", "Join?", listOf("u2"))
        assertEquals("p3", created?.id)
        assertEquals(listOf("p3", "p2"), proposals.state.value.outgoing.map { it.id })
    }

    private fun acceptedP1Json(): String =
        """{"id":"p1","thingId":"t1","thingText":"Coffee crawl","senderId":"u2","senderName":"An","note":"Saturday?","createdAt":10,"expiresAt":999999,"chatId":"chat1","cancelled":false,"people":[{"id":"u1","name":"Me","status":"accepted"}]}"""

    @Test
    fun proposalSseNotificationsTriggerRefreshButOtherTypesDoNot() = runTest {
        var proposalBoxRequests = 0
        var streamAttempt = 0
        val engine = MockEngine(MockEngineConfig().apply {
            dispatcher = StandardTestDispatcher(testScheduler)
            addHandler { req ->
                val path = req.url.encodedPath
                when {
                    path == "/api/notifications/stream" -> {
                        streamAttempt += 1
                        if (streamAttempt == 1) {
                            respond(
                                content = ByteReadChannel(
                                    "data: {\"id\":\"n10\",\"type\":\"post_comment\"}\n\n" +
                                        "data: {\"id\":\"n9\",\"type\":\"proposal_accepted\",\"postId\":\"p1\",\"chatId\":\"chat1\"}\n\n",
                                ),
                                status = HttpStatusCode.OK,
                                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
                            )
                        } else {
                            respond("""{"error":"unauthorized"}""", HttpStatusCode.Unauthorized, jsonHeaders)
                        }
                    }
                    req.method == HttpMethod.Get && path == "/api/notifications" -> respond(
                        """{"notifications":[],"nextCursor":null,"unreadCount":0}""",
                        HttpStatusCode.OK,
                        jsonHeaders,
                    )
                    req.method == HttpMethod.Get && path == "/api/me/proposals" -> {
                        proposalBoxRequests += 1
                        respond("""{"proposals":[]}""", HttpStatusCode.OK, jsonHeaders)
                    }
                    else -> respond("""{"error":"not_found"}""", HttpStatusCode.NotFound, jsonHeaders)
                }
            }
        })
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })
        val storeScope = CoroutineScope(UnconfinedTestDispatcher(testScheduler))
        val notifications = NotificationStore(api, storeScope)
        val proposals = ProposalStore(api, storeScope, notifications)

        notifications.connect()
        advanceUntilIdle()

        assertEquals("n9", notifications.state.value.latestNotification?.id)
        assertEquals(3, proposalBoxRequests)
    }

    @Test
    fun newDtoFieldsDeserializeWithDefaultsForOldPayloads() = runTest {
        val engine = MockEngine { respond("{}", HttpStatusCode.OK, jsonHeaders) }
        val api = TownApiClient(engine = engine, tokenStorage = InMemoryTokenStorage("tok"), serverOriginProvider = { "https://saigon.town" })

        val notification = api.json.decodeFromString(
            NotificationDto.serializer(),
            """{"id":"n1","type":"proposal_received","postId":"p1","proposalStatus":"pending","peopleNames":["An","Binh"]}""",
        )
        assertEquals("pending", notification.proposalStatus)
        assertEquals(listOf("An", "Binh"), notification.peopleNames)
        val oldNotification = api.json.decodeFromString(NotificationDto.serializer(), """{"id":"n2","type":"post_comment"}""")
        assertEquals("", oldNotification.proposalStatus)
        assertTrue(oldNotification.peopleNames.isEmpty())

        val attachment = api.json.decodeFromString(
            ChatAttachmentDto.serializer(),
            """{"type":"thing","thingId":"t1","thingText":"Coffee crawl"}""",
        )
        assertEquals("t1", attachment.thingId)
        assertEquals("Coffee crawl", attachment.thingText)
        val oldAttachment = api.json.decodeFromString(ChatAttachmentDto.serializer(), """{"type":"activity","activityId":"a1"}""")
        assertNull(oldAttachment.thingId)

        val proposal = api.json.decodeFromString(
            ProposalDto.serializer(),
            """{"id":"p1","thingId":"t1","people":[{"id":"u1","status":"accepted"}]}""",
        )
        assertEquals("accepted", proposal.people.single().status)
        assertFalse(proposal.cancelled)
    }
}
