package quest.saigon

import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import quest.saigon.ai.MusicRender
import quest.saigon.auth.RateLimiter
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.SaigonDays
import quest.saigon.town.TownServices
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CurrentStatusBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun statusesSupportExpiryOrderingDeletionAndStatusMessages() = testApplication {
        var now = SaigonDays.startMillis("2023-11-15") + 12 * 60 * 60 * 1000L
        val services = services { now }
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        linh.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0905550301","password":"secretpass"}""")
        }
        minh.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Minh","phone":"0905550302","password":"secretpass"}""")
        }
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()

        now += 1
        val today = linh.post("/api/statuses") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"At the cafe","duration":"today"}""")
        }
        val todayBody = mapper.readTree(today.bodyAsText())
        assertEquals(HttpStatusCode.Created, today.status)
        assertEquals(SaigonDays.startMillis("2023-11-16"), todayBody.path("expiresAt").asLong())

        now += 1
        val week = linh.post("/api/statuses") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Looking for a run","duration":"week"}""")
        }
        val weekBody = mapper.readTree(week.bodyAsText())
        assertEquals(SaigonDays.startMillis("2023-11-20"), weekBody.path("expiresAt").asLong())

        now += 1
        val month = mapper.readTree(
            linh.post("/api/statuses") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"This month","duration":"month"}""")
            }.bodyAsText(),
        )
        assertEquals(SaigonDays.startMillis("2023-12-01"), month.path("expiresAt").asLong())

        now += 1
        val year = mapper.readTree(
            linh.post("/api/statuses") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"This year","duration":"year"}""")
            }.bodyAsText(),
        )
        assertEquals(SaigonDays.startMillis("2024-01-01"), year.path("expiresAt").asLong())

        now += 1
        val minhStatus = mapper.readTree(
            minh.post("/api/statuses") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Visiting Saigon"}""")
            }.bodyAsText(),
        )
        assertTrue(minhStatus.path("expiresAt").isNull)
        val feedStatuses = mapper.readTree(linh.get("/api/statuses").bodyAsText()).path("statuses")
        assertEquals("Visiting Saigon", feedStatuses[0].path("text").asText())
        assertEquals("This year", feedStatuses[1].path("text").asText())
        assertEquals(minhId, feedStatuses[0].path("userId").asText())
        assertTrue((0 until feedStatuses.size()).any { feedStatuses[it].path("text").asText() == "Looking for a run" })
        assertEquals(4, mapper.readTree(linh.get("/api/me/statuses").bodyAsText()).path("statuses").size())

        val invalidText = linh.post("/api/statuses") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"  "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidText.status)
        assertEquals("invalid_status", mapper.readTree(invalidText.bodyAsText()).path("error").asText())

        val tooLongText = linh.post("/api/statuses") {
            contentType(ContentType.Application.Json)
            setBody(mapper.writeValueAsString(mapOf("text" to "x".repeat(141))))
        }
        assertEquals(HttpStatusCode.BadRequest, tooLongText.status)

        val invalidDuration = linh.post("/api/statuses") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Invalid","duration":"forever-ish"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalidDuration.status)
        assertEquals("invalid_status_duration", mapper.readTree(invalidDuration.bodyAsText()).path("error").asText())

        val forbiddenDelete = minh.delete("/api/statuses/${weekBody.path("id").asText()}")
        assertEquals(HttpStatusCode.NotFound, forbiddenDelete.status)
        assertEquals(HttpStatusCode.OK, linh.delete("/api/statuses/${todayBody.path("id").asText()}").status)
        assertEquals(3, mapper.readTree(linh.get("/api/me/statuses").bodyAsText()).path("statuses").size())

        val message = linh.post("/api/statuses/${minhStatus.path("id").asText()}/message") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Hi Minh"}""")
        }
        assertEquals(HttpStatusCode.Created, message.status)
        val chatId = mapper.readTree(message.bodyAsText()).path("id").asText()
        val firstMessage = mapper.readTree(linh.get("/api/chats/$chatId/messages").bodyAsText()).path("messages")[0]
        assertEquals("status", firstMessage.path("attachment").path("type").asText())
        assertEquals(minhStatus.path("id").asText(), firstMessage.path("attachment").path("statusId").asText())
        assertEquals("Visiting Saigon", firstMessage.path("attachment").path("statusText").asText())

        val attachmentOnly = linh.post("/api/statuses/${minhStatus.path("id").asText()}/message") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":""}""")
        }
        assertEquals(HttpStatusCode.Created, attachmentOnly.status)
        val messages = mapper.readTree(linh.get("/api/chats/$chatId/messages").bodyAsText()).path("messages")
        assertEquals(2, messages.size())
        assertFalse(messages[0].path("attachment").isMissingNode)
        assertEquals(linhId, messages[0].path("userId").asText())
    }

    @Test
    fun inactiveStatusesCannotBeMessaged() = testApplication {
        var now = SaigonDays.startMillis("2023-11-15") + 12 * 60 * 60 * 1000L
        val services = services { now }
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val user = createClient { install(HttpCookies) }
        user.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0905550303","password":"secretpass"}""")
        }
        val status = mapper.readTree(
            user.post("/api/statuses") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Today only","duration":"today"}""")
            }.bodyAsText(),
        )
        now = SaigonDays.startMillis("2023-11-16")
        assertEquals(0, mapper.readTree(user.get("/api/statuses").bodyAsText()).path("statuses").size())
        assertEquals(
            HttpStatusCode.NotFound,
            user.post("/api/statuses/${status.path("id").asText()}/message") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Hello"}""")
            }.status,
        )
    }

    private fun services(clock: () -> Long): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-status", "").apply {
            delete()
            mkdirs()
        })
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
            config = AppConfig(uploadDir = uploads.root),
            clock = clock,
            contactLimiter = RateLimiter(1, 60_000, clock),
        )
    }
}