package quest.saigon

import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import quest.saigon.ai.DoingNowEmojiSuggester
import quest.saigon.ai.DoingNowPrompts
import quest.saigon.ai.MusicRender
import quest.saigon.auth.RateLimiter
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.ChatService
import quest.saigon.town.DoingNowService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.NotificationHub
import quest.saigon.town.TownServices
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DoingNowBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun emojiAiFailureFallsBackWithoutBlockingShare() = testApplication {
        val services = services(emojiSuggester = DoingNowEmojiSuggester { throw IllegalStateException("AI unavailable") })
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val client = createClient { install(HttpCookies) }
        register(client, "Linh", "0905550104")

        val response = client.post("/api/doing-nows") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Running by the river"}""")
        }
        assertEquals(HttpStatusCode.Created, response.status)
        assertEquals("✨", mapper.readTree(response.bodyAsText()).path("emoji").asText())
        assertEquals("☕", DoingNowPrompts.parseEmoji("""{"emoji":"☕"}"""))
    }

    @Test
    fun sharesReuseCleanedNamesNotifyOnlySubscribersAndOpenOneGroupChat() = testApplication {
        var timestamp = 1_700_000_000_000L
        val services = services(clock = { timestamp++ })
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550101")
        register(minh, "Minh", "0905550102")
        register(an, "An", "0905550103")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()

        val created = linh.post("/api/doing-nows") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"  Coffee   walk  "}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val first = mapper.readTree(created.bodyAsText())
        val doingNowId = first.path("id").asText()
        assertEquals("Coffee walk", first.path("name").asText())
        assertEquals("✨", first.path("emoji").asText())
        assertEquals(1, first.path("memberCount").asInt())
        assertEquals(1, first.path("totalJoins").asInt())
        val enabled = minh.post("/api/doing-nows/$doingNowId/notifications") {
            contentType(ContentType.Application.Json)
            setBody("""{"enabled":true}""")
        }
        assertEquals(HttpStatusCode.OK, enabled.status)
        assertEquals(2, mapper.readTree(enabled.bodyAsText()).path("memberCount").asInt())

        val shared = an.post("/api/doing-nows") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Coffee walk"}""")
        }
        assertEquals(HttpStatusCode.OK, shared.status)
        val second = mapper.readTree(shared.bodyAsText())
        assertEquals(doingNowId, second.path("id").asText())
        assertEquals(3, second.path("memberCount").asInt())
        assertEquals(3, second.path("totalJoins").asInt())
        val secondShareId = second.path("shareId").asText()

        val linhNotes = mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications")
        val minhNotes = mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications")
        val anNotes = mapper.readTree(an.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(1, linhNotes.size())
        assertEquals("doing_now", linhNotes.path(0).path("type").asText())
        assertEquals("An", linhNotes.path(0).path("actorName").asText())
        assertEquals("Coffee walk", linhNotes.path(0).path("preview").asText())
        assertEquals(1, minhNotes.size())
        assertEquals(0, anNotes.size())

        val left = minh.post("/api/doing-nows/$doingNowId/notifications") {
            contentType(ContentType.Application.Json)
            setBody("""{"enabled":false}""")
        }
        val disabled = mapper.readTree(left.bodyAsText())
        assertFalse(disabled.path("notificationsEnabled").asBoolean())
        assertEquals(2, disabled.path("memberCount").asInt())
        assertEquals(3, disabled.path("totalJoins").asInt())
        assertTrue(mapper.readTree(minh.get("/api/doing-nows?limit=50").bodyAsText()).path("doingNows").path(0).path("notificationsEnabled").asBoolean().not())

        val group = linh.post("/api/doing-now-shares/$secondShareId/chat")
        assertEquals(HttpStatusCode.Created, group.status)
        val firstChat = mapper.readTree(group.bodyAsText())
        assertEquals("group", firstChat.path("type").asText())
        val existingGroup = minh.post("/api/doing-now-shares/$secondShareId/chat")
        assertEquals(HttpStatusCode.OK, existingGroup.status)
        assertEquals(firstChat.path("id").asText(), mapper.readTree(existingGroup.bodyAsText()).path("id").asText())
        assertTrue(services.repo.findChatMember(firstChat.path("id").asText(), linhId) != null)
        assertTrue(services.repo.findChatMember(firstChat.path("id").asText(), minhId) != null)
        assertTrue(services.repo.findChatMember(firstChat.path("id").asText(), anId) != null)

        val invalid = an.post("/api/doing-nows") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"${"x".repeat(121)}"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        assertFalse(mapper.readTree(invalid.bodyAsText()).path("error").asText().isBlank())

        val maxLength = an.post("/api/doing-nows") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"${"x".repeat(120)}"}""")
        }
        assertEquals(HttpStatusCode.Created, maxLength.status)
    }

    private suspend fun register(client: io.ktor.client.HttpClient, name: String, phone: String) {
        client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","phone":"$phone","password":"secretpass"}""")
        }
    }

    private fun services(
        clock: () -> Long = System::currentTimeMillis,
        emojiSuggester: DoingNowEmojiSuggester = DoingNowEmojiSuggester { DoingNowPrompts.FALLBACK_EMOJI },
    ): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-doing-now", "").apply {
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
            doingNows = DoingNowService(repo, hub, clock, chats = chats, emojiSuggester = emojiSuggester),
            config = AppConfig(uploadDir = uploads.root),
            clock = clock,
            contactLimiter = RateLimiter(1, 60_000, clock),
        )
    }
}