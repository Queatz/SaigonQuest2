package quest.saigon

import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import quest.saigon.ai.MusicRender
import quest.saigon.ai.UnsafeWantPromptException
import quest.saigon.ai.WantPhotoRenderer
import quest.saigon.auth.RateLimiter
import quest.saigon.media.ImageOps
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.ChatService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.NotificationHub
import quest.saigon.town.RoomService
import quest.saigon.town.TranslationService
import quest.saigon.town.Translator
import quest.saigon.town.TownServices
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RoomBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun roomsCreateJoinLeaveValidateAndPageInTens() = testApplication {
        var timestamp = 1_700_000_000_000L
        val services = services(clock = { timestamp++ })
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550101")
        register(minh, "Minh", "0905550102")

        val roomIds = (1..12).map { index ->
            val response = linh.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Room $index","description":"Description $index"}""")
            }
            assertEquals(HttpStatusCode.Created, response.status)
            val payload = mapper.readTree(response.bodyAsText())
            assertTrue(payload.path("joined").asBoolean())
            assertEquals(1, payload.path("memberCount").asInt())
            payload.path("id").asText()
        }

        val firstPage = mapper.readTree(linh.get("/api/rooms?limit=10").bodyAsText())
        assertEquals(10, firstPage.path("rooms").size())
        assertTrue(firstPage.path("nextCursor").asText().isNotBlank())
        val cursor = URLEncoder.encode(firstPage.path("nextCursor").asText(), StandardCharsets.UTF_8)
        val secondPage = mapper.readTree(linh.get("/api/rooms?limit=10&cursor=$cursor").bodyAsText())
        assertEquals(2, secondPage.path("rooms").size())
        val pagedIds = (0 until firstPage.path("rooms").size()).map { firstPage.path("rooms").path(it).path("id").asText() } +
            (0 until secondPage.path("rooms").size()).map { secondPage.path("rooms").path(it).path("id").asText() }
        assertEquals(roomIds.toSet(), pagedIds.toSet())
        assertEquals(roomIds.size, pagedIds.distinct().size)

        val roomId = roomIds.first()
        assertEquals(0, mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").size())
        val joined = minh.post("/api/rooms/$roomId/join")
        assertEquals(HttpStatusCode.OK, joined.status)
        assertTrue(mapper.readTree(joined.bodyAsText()).path("joined").asBoolean())
        assertEquals(2, mapper.readTree(joined.bodyAsText()).path("memberCount").asInt())
        val joinNotification = mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").path(0)
        assertEquals("room_joined", joinNotification.path("type").asText())
        assertEquals("Minh", joinNotification.path("actorName").asText())
        assertEquals("Room 1", joinNotification.path("preview").asText())
        assertEquals(roomId, joinNotification.path("postId").asText())
        val renamed = minh.patch("/api/rooms/$roomId/members/me/name") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Minh in this room"}""")
        }
        assertEquals(HttpStatusCode.OK, renamed.status)
        val renamedMember = mapper.readTree(renamed.bodyAsText()).path("members").first { it.path("name").asText() == "Minh in this room" }
        assertEquals("Minh in this room", renamedMember.path("name").asText())
        assertEquals("Minh", renamedMember.path("userName").asText())
        val invalidRoomName = minh.patch("/api/rooms/$roomId/members/me/name") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"${"x".repeat(41)}"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidRoomName.status)
        val joinedAgain = minh.post("/api/rooms/$roomId/join")
        assertEquals(2, mapper.readTree(joinedAgain.bodyAsText()).path("memberCount").asInt())
        assertEquals(1, mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").size())

        val left = minh.post("/api/rooms/$roomId/leave")
        assertFalse(mapper.readTree(left.bodyAsText()).path("joined").asBoolean())
        assertEquals(1, mapper.readTree(left.bodyAsText()).path("memberCount").asInt())

        val blankName = minh.post("/api/rooms") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"  ","description":""}""")
        }
        assertEquals(HttpStatusCode.BadRequest, blankName.status)
        assertEquals("invalid_room", mapper.readTree(blankName.bodyAsText()).path("error").asText())

        val tooLongDescription = minh.post("/api/rooms") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Okay","description":"${"x".repeat(281)}"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, tooLongDescription.status)
    }

    @Test
    fun roomEditsAreOwnerOnlyRegeneratePhotosAndKeepLocationScope() = testApplication {
        val pendingJobs = mutableListOf<Runnable>()
        val pendingTranslations = mutableListOf<Runnable>()
        val renderedNames = mutableListOf<String>()
        val translatedFields = mutableListOf<Map<String, String>>()
        val sampleJpeg = ImageOps().writeJpeg(
            BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB).apply {
                createGraphics().apply {
                    color = Color(220, 140, 110)
                    fillRect(0, 0, 16, 12)
                    dispose()
                }
            },
            0.85f,
        )
        val services = services(
            roomConfigured = true,
            roomExecutor = Executor { pendingJobs += it },
            roomTranslations = TranslationService(
                translator = Translator { fields, locales ->
                    translatedFields += fields
                    locales.associateWith { locale -> fields.mapValues { (_, value) -> if (locale == "vi") "VI $value" else value } }
                },
                configured = true,
                executor = Executor { pendingTranslations += it },
            ),
            roomRenderer = WantPhotoRenderer { name ->
                renderedNames += name
                sampleJpeg
            },
        )
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550107")
        register(minh, "Minh", "0905550108")

        val created = mapper.readTree(
            linh.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Dog park","description":"Dogs meet","locationName":"Central Park","placeId":"park-1"}""")
            }.bodyAsText(),
        )
        val roomId = created.path("id").asText()
        assertEquals("Central Park", created.path("locationName").asText())
        assertEquals("park-1", created.path("placeId").asText())
        assertEquals(1, pendingTranslations.size)
        assertEquals(1, mapper.readTree(linh.get("/api/rooms?locationName=Central%20Park&placeId=park-1").bodyAsText()).path("rooms").size())
        assertEquals(0, mapper.readTree(linh.get("/api/rooms?locationName=Central%20Park&placeId=park-2").bodyAsText()).path("rooms").size())

        val denied = minh.patch("/api/rooms/$roomId") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Not your room","description":"No"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, denied.status)

        val edited = linh.patch("/api/rooms/$roomId") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Dog park friends","description":"A shady place to meet"}""")
        }
        assertEquals(HttpStatusCode.OK, edited.status)
        val editedPayload = mapper.readTree(edited.bodyAsText())
        assertEquals("Dog park friends", editedPayload.path("name").asText())
        assertEquals("A shady place to meet", editedPayload.path("description").asText())
        assertTrue(editedPayload.path("photoUrl").isNull)
        assertEquals(2, pendingJobs.size)
        assertEquals(2, pendingTranslations.size)
        pendingJobs.removeAt(0).run()
        assertTrue(renderedNames.isEmpty())
        pendingJobs.removeAt(0).run()
        assertEquals(listOf("Dog park friends"), renderedNames)
        pendingTranslations.removeAt(0).run()
        pendingTranslations.removeAt(0).run()
        assertTrue(mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText()).path("photoUrl").asText().startsWith("/media/rooms/"))
        val translatedRoom = mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText())
        assertEquals("Dog park friends", translatedRoom.path("translations").path("en").path("name").asText())
        assertEquals("VI Dog park friends", translatedRoom.path("translations").path("vi").path("name").asText())
        assertTrue(translatedFields.any { it["name"] == "Dog park friends" && it["description"] == "A shady place to meet" })
        val stillScoped = mapper.readTree(linh.get("/api/rooms?placeId=park-1").bodyAsText()).path("rooms")
        assertEquals(listOf("Dog park friends"), (0 until stillScoped.size()).map { stillScoped.path(it).path("name").asText() })
    }

    @Test
    fun roomActionTranslationsAreGeneratedAndRegeneratedOnEdit() = testApplication {
        val pendingTranslations = mutableListOf<Runnable>()
        val translatedFields = mutableListOf<Map<String, String>>()
        val services = services(
            roomTranslations = TranslationService(
                translator = Translator { fields, locales ->
                    translatedFields += fields
                    locales.associateWith { locale ->
                        fields.mapValues { (_, value) -> "$locale $value" }
                    }
                },
                configured = true,
                executor = Executor { pendingTranslations += it },
            ),
        )
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550109")
        val roomId = createRoom(linh, "Coffee circle")
        pendingTranslations.removeAt(0).run()

        val added = linh.post("/api/rooms/$roomId/actions") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Grab coffee together"}""")
        }
        assertEquals(HttpStatusCode.Created, added.status)
        val addedAction = mapper.readTree(added.bodyAsText()).path("actions").path(0)
        val actionId = addedAction.path("id").asText()
        assertEquals("Grab coffee together", addedAction.path("text").asText())
        assertEquals(TranslationService.STATUS_PENDING, addedAction.path("translations").path("status").asText())
        pendingTranslations.removeAt(0).run()

        val translated = mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText()).path("actions").path(0)
        assertEquals("en Grab coffee together", translated.path("translations").path("en").path("text").asText())
        assertEquals("vi Grab coffee together", translated.path("translations").path("vi").path("text").asText())

        val edited = linh.patch("/api/rooms/$roomId/actions/$actionId") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Visit the night market"}""")
        }
        assertEquals(HttpStatusCode.OK, edited.status)
        val editedAction = mapper.readTree(edited.bodyAsText()).path("actions").path(0)
        assertEquals("Visit the night market", editedAction.path("text").asText())
        assertEquals(TranslationService.STATUS_PENDING, editedAction.path("translations").path("status").asText())
        pendingTranslations.removeAt(0).run()

        val regenerated = mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText()).path("actions").path(0)
        assertEquals("en Visit the night market", regenerated.path("translations").path("en").path("text").asText())
        assertEquals("vi Visit the night market", regenerated.path("translations").path("vi").path("text").asText())
        assertTrue(translatedFields.any { it == mapOf("text" to "Grab coffee together") })
        assertTrue(translatedFields.any { it == mapOf("text" to "Visit the night market") })
    }

    @Test
    fun selectedRoomMembersStartDirectAndGroupChatsWithRoomAttachment() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        val outsider = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550111")
        register(minh, "Minh", "0905550112")
        register(an, "An", "0905550113")
        register(outsider, "Bao", "0905550114")
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()
        val outsiderId = mapper.readTree(outsider.get("/api/me").bodyAsText()).path("id").asText()
        val room = mapper.readTree(
            linh.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Coffee circle","description":"Meet to chat"}""")
            }.bodyAsText(),
        )
        val roomId = room.path("id").asText()
        minh.post("/api/rooms/$roomId/join")
        an.post("/api/rooms/$roomId/join")

        val direct = linh.post("/api/rooms/$roomId/chat") {
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["$minhId"]}""")
        }
        assertEquals(HttpStatusCode.Created, direct.status)
        val directBody = mapper.readTree(direct.bodyAsText())
        assertEquals("direct", directBody.path("type").asText())
        val directMessage = mapper.readTree(
            linh.get("/api/chats/${directBody.path("id").asText()}/messages").bodyAsText(),
        ).path("messages").path(0).path("attachment")
        assertEquals("room", directMessage.path("type").asText())
        assertEquals(roomId, directMessage.path("roomId").asText())
        assertEquals("Coffee circle", directMessage.path("roomName").asText())

        val group = linh.post("/api/rooms/$roomId/chat") {
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["$minhId","$anId"]}""")
        }
        assertEquals(HttpStatusCode.Created, group.status)
        assertEquals("group", mapper.readTree(group.bodyAsText()).path("type").asText())

        val invalidChat = linh.post("/api/rooms/$roomId/chat") {
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["$outsiderId"]}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidChat.status)
        assertEquals("no_chat_members", mapper.readTree(invalidChat.bodyAsText()).path("error").asText())
    }

    @Test
    fun roomActionsAreCreatorManagedAndIncludedInStartedChat() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550181")
        register(minh, "Minh", "0905550182")
        val memberId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val roomId = createRoom(linh, "Coffee circle")
        minh.post("/api/rooms/$roomId/join")

        val first = linh.post("/api/rooms/$roomId/actions") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"  Grab   coffee\n together "}""")
        }
        assertEquals(HttpStatusCode.Created, first.status)
        val firstAction = mapper.readTree(first.bodyAsText()).path("actions").path(0)
        assertEquals("Grab coffee together", firstAction.path("text").asText())
        val firstMemberNotifications = mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(1, (0 until firstMemberNotifications.size()).count { firstMemberNotifications.path(it).path("type").asText() == "room_action" })
        val actionNotification = (0 until firstMemberNotifications.size())
            .map { firstMemberNotifications.path(it) }
            .first { it.path("type").asText() == "room_action" }
        assertEquals("Coffee circle", actionNotification.path("actorName").asText())
        assertEquals("Grab coffee together", actionNotification.path("preview").asText())
        assertEquals(roomId, actionNotification.path("postId").asText())
        val creatorNotifications = mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(0, (0 until creatorNotifications.size()).count { creatorNotifications.path(it).path("type").asText() == "room_action" })
        val firstActionId = firstAction.path("id").asText()

        val second = linh.post("/api/rooms/$roomId/actions") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Try the night market"}""")
        }
        assertEquals(HttpStatusCode.Created, second.status)
        val memberNotificationsAfterSecond = mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(2, (0 until memberNotificationsAfterSecond.size()).count { memberNotificationsAfterSecond.path(it).path("type").asText() == "room_action" })
        val secondAction = mapper.readTree(second.bodyAsText()).path("actions").let { actions ->
            actions.path((0 until actions.size()).first { actions.path(it).path("text").asText() == "Try the night market" })
        }
        val secondActionId = secondAction.path("id").asText()

        val forbiddenAdd = minh.post("/api/rooms/$roomId/actions") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Not mine"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenAdd.status)
        val blankAction = linh.post("/api/rooms/$roomId/actions") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"  "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, blankAction.status)
        assertEquals("invalid_room_action", mapper.readTree(blankAction.bodyAsText()).path("error").asText())

        val edited = linh.patch("/api/rooms/$roomId/actions/$firstActionId") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"  Book   tickets "}""")
        }
        assertEquals(HttpStatusCode.OK, edited.status)
        val editedActions = mapper.readTree(edited.bodyAsText()).path("actions")
        assertTrue((0 until editedActions.size()).any { editedActions.path(it).path("text").asText() == "Book tickets" })
        val memberNotificationsAfterEdit = mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(2, (0 until memberNotificationsAfterEdit.size()).count { memberNotificationsAfterEdit.path(it).path("type").asText() == "room_action" })
        val forbiddenEdit = minh.patch("/api/rooms/$roomId/actions/$firstActionId") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Not mine"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, forbiddenEdit.status)

        val roomActions = mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText()).path("actions")
        val selectedIds = (0 until roomActions.size()).map { roomActions.path(it).path("id").asText() }
        val expectedMessage = (0 until roomActions.size()).joinToString("\n") { index ->
            "• ${roomActions.path(index).path("text").asText()}"
        }
        val chat = linh.post("/api/rooms/$roomId/chat") {
            contentType(ContentType.Application.Json)
            setBody("""{"userIds":["$memberId"],"actionIds":["${selectedIds[0]}","${selectedIds[1]}","foreign-action"]}""")
        }
        assertEquals(HttpStatusCode.Created, chat.status)
        val chatId = mapper.readTree(chat.bodyAsText()).path("id").asText()
        val initialMessage = mapper.readTree(linh.get("/api/chats/$chatId/messages").bodyAsText()).path("messages").path(0)
        assertEquals(expectedMessage, initialMessage.path("text").asText())
        assertEquals("room", initialMessage.path("attachment").path("type").asText())

        assertEquals(HttpStatusCode.Forbidden, minh.delete("/api/rooms/$roomId/actions/$firstActionId").status)
        assertEquals(HttpStatusCode.OK, linh.delete("/api/rooms/$roomId/actions/$firstActionId").status)
        assertEquals(1, mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText()).path("actions").size())
    }

    @Test
    fun creatorsCanListAndDeleteOnlyTheirOwnRooms() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550115")
        register(minh, "Minh", "0905550116")

        val linhRoom = createRoom(linh, "Linh's room")
        val minhRoom = createRoom(minh, "Minh's room")
        val linhRooms = mapper.readTree(linh.get("/api/me/rooms").bodyAsText()).path("rooms")
        val minhRooms = mapper.readTree(minh.get("/api/me/rooms").bodyAsText()).path("rooms")
        assertEquals(listOf(linhRoom), (0 until linhRooms.size()).map { linhRooms.path(it).path("id").asText() })
        assertEquals(listOf(minhRoom), (0 until minhRooms.size()).map { minhRooms.path(it).path("id").asText() })

        assertEquals(HttpStatusCode.Forbidden, minh.delete("/api/rooms/$linhRoom").status)
        val deleted = linh.delete("/api/rooms/$linhRoom")
        assertEquals(HttpStatusCode.OK, deleted.status)
        assertTrue(mapper.readTree(deleted.bodyAsText()).path("ok").asBoolean())
        assertEquals(0, mapper.readTree(linh.get("/api/me/rooms").bodyAsText()).path("rooms").size())
        assertEquals(HttpStatusCode.NotFound, linh.get("/api/rooms/$linhRoom").status)
    }

    @Test
    fun sharedRoomsIncludeOnlyMutualMemberships() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550117")
        register(minh, "Minh", "0905550118")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val sharedRoom = createRoom(linh, "Coffee circle")
        minh.post("/api/rooms/$sharedRoom/join")
        createRoom(minh, "Minh's room")
        createRoom(linh, "Linh's room")

        val shared = mapper.readTree(linh.get("/api/users/$minhId/shared-rooms").bodyAsText()).path("rooms")
        assertEquals(listOf(sharedRoom), (0 until shared.size()).map { shared.path(it).path("id").asText() })
        assertTrue(shared.path(0).path("joined").asBoolean())
        val reverse = mapper.readTree(minh.get("/api/users/$linhId/shared-rooms").bodyAsText()).path("rooms")
        assertEquals(listOf(sharedRoom), (0 until reverse.size()).map { reverse.path(it).path("id").asText() })

        val anonymous = createClient { }
        assertEquals(0, mapper.readTree(anonymous.get("/api/users/$minhId/shared-rooms").bodyAsText()).path("rooms").size())
        assertEquals(0, mapper.readTree(linh.get("/api/users/$linhId/shared-rooms").bodyAsText()).path("rooms").size())
        assertEquals(HttpStatusCode.NotFound, linh.get("/api/users/missing/shared-rooms").status)

        minh.post("/api/rooms/$sharedRoom/leave")
        assertEquals(0, mapper.readTree(linh.get("/api/users/$minhId/shared-rooms").bodyAsText()).path("rooms").size())
    }

    @Test
    fun roomPhotosAreQueuedAndPersistedInRoomsDirectory() = testApplication {
        val pendingJobs = mutableListOf<Runnable>()
        val renderedNames = mutableListOf<String>()
        val sampleJpeg = ImageOps().writeJpeg(
            BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB).apply {
                createGraphics().apply {
                    color = Color(220, 140, 110)
                    fillRect(0, 0, 16, 12)
                    dispose()
                }
            },
            0.85f,
        )
        val services = services(
            roomConfigured = true,
            roomExecutor = Executor { pendingJobs += it },
            roomRenderer = WantPhotoRenderer { name ->
                renderedNames += name
                sampleJpeg
            },
        )
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550121")

        val created = mapper.readTree(
            linh.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Sketching friends","description":"Draw together"}""")
            }.bodyAsText(),
        )
        val roomId = created.path("id").asText()
        assertTrue(created.path("photoUrl").isNull)
        assertEquals(1, pendingJobs.size)
        pendingJobs.removeAt(0).run()
        assertEquals(listOf("Sketching friends"), renderedNames)
        val detail = mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText())
        val photoUrl = detail.path("photoUrl").asText()
        assertTrue(photoUrl.startsWith("/media/rooms/"))
        assertEquals(HttpStatusCode.OK, linh.get(photoUrl).status)
    }

    @Test
    fun failedRoomPhotoGenerationRetriesWhenRoomIsOpenedAgain() = testApplication {
        var timestamp = 1_700_000_000_000L
        var attempts = 0
        val sampleJpeg = ImageOps().writeJpeg(
            BufferedImage(16, 12, BufferedImage.TYPE_INT_RGB).apply {
                createGraphics().apply {
                    color = Color(220, 140, 110)
                    fillRect(0, 0, 16, 12)
                    dispose()
                }
            },
            0.85f,
        )
        val services = services(
            clock = { timestamp },
            roomConfigured = true,
            roomRenderer = WantPhotoRenderer {
                attempts++
                if (attempts == 1) throw IllegalStateException("temporary generation failure")
                sampleJpeg
            },
        )
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550123")
        val roomId = createRoom(linh, "Dog park")
        assertEquals(1, attempts)
        assertTrue(mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText()).path("photoUrl").isNull)

        timestamp += 2 * 60_000L
        linh.get("/api/rooms/$roomId")
        assertEquals(2, attempts)
        val detail = mapper.readTree(linh.get("/api/rooms/$roomId").bodyAsText())
        assertTrue(detail.path("photoUrl").asText().startsWith("/media/rooms/"))
    }

    @Test
    fun roomMessagesNotifyOnlyOtherRoomMembersAndRequireMembership() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550191")
        register(minh, "Minh", "0905550192")
        register(an, "An", "0905550193")
        val roomId = createRoom(linh, "Coffee room")
        assertEquals(HttpStatusCode.OK, minh.post("/api/rooms/$roomId/join").status)

        val sent = linh.post("/api/rooms/$roomId/say") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Coffee after work?"}""")
        }
        assertEquals(HttpStatusCode.OK, sent.status)
        assertTrue(mapper.readTree(sent.bodyAsText()).path("ok").asBoolean())
        val minhNote = mapper.readTree(minh.get("/api/notifications").bodyAsText())
            .path("notifications").first { it.path("type").asText() == "room_message" }
        assertEquals(roomId, minhNote.path("postId").asText())
        assertEquals("Coffee room", minhNote.path("contextName").asText())
        assertEquals("Linh: Coffee after work?", minhNote.path("preview").asText())
        assertTrue(mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").none { it.path("type").asText() == "room_message" })

        assertEquals(
            HttpStatusCode.Forbidden,
            an.post("/api/rooms/$roomId/say") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Not a member"}""")
            }.status,
        )
        assertEquals(
            HttpStatusCode.BadRequest,
            linh.post("/api/rooms/$roomId/say") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"  "}""")
            }.status,
        )
    }

    private suspend fun createRoom(client: io.ktor.client.HttpClient, name: String): String =
        mapper.readTree(
            client.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"$name","description":"Description"}""")
            }.bodyAsText(),
        ).path("id").asText()

    private suspend fun register(client: io.ktor.client.HttpClient, name: String, phone: String) {
        client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","phone":"$phone","password":"secretpass"}""")
        }
    }

    private fun services(
        clock: () -> Long = { 1_700_000_000_000L },
        roomConfigured: Boolean = false,
        roomExecutor: Executor = Executor { it.run() },
        roomRenderer: WantPhotoRenderer? = null,
        roomTranslations: TranslationService = TranslationService(),
    ): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-room", "").apply {
            delete()
            mkdirs()
        })
        val hub = NotificationHub()
        val chats = ChatService(repo, NotificationHub(), clock)
        return TownServices(
            repo = repo,
            uploads = uploads,
            avatars = AvatarService(
                repo = repo,
                uploads = uploads,
                renderer = { _, _ -> byteArrayOf(1) },
                configured = false,
                executor = { it.run() },
                clock = clock,
            ),
            music = MusicService(
                repo = repo,
                uploads = uploads,
                renderer = { _, _, _ -> MusicRender(byteArrayOf(1), "Song") },
                configured = false,
                executor = { it.run() },
                clock = clock,
            ),
            hub = hub,
            chats = chats,
            rooms = RoomService(
                repo = repo,
                chats = chats,
                uploads = uploads,
                renderer = roomRenderer,
                configured = roomConfigured,
                executor = roomExecutor,
                translations = roomTranslations,
                clock = clock,
                hub = hub,
            ),
            config = AppConfig(uploadDir = uploads.root),
            clock = clock,
            contactLimiter = RateLimiter(1, 60_000, clock),
        )
    }
}