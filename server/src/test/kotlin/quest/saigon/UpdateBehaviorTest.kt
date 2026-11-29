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
import quest.saigon.ai.MusicRender
import quest.saigon.auth.RateLimiter
import quest.saigon.media.UploadStore
import quest.saigon.town.ActivityRecord
import quest.saigon.town.AvatarService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.NotificationType
import quest.saigon.town.TownServices
import quest.saigon.town.UpdateTargetType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class UpdateBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun updatesArePublicTextOnlyAndNotifyRelatedMembers() = testApplication {
        var now = 1_700_000_000_000L
        val services = services { now++ }
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val owner = createClient { install(HttpCookies) }
        val member = createClient { install(HttpCookies) }
        val bystander = createClient { install(HttpCookies) }
        register(owner, "Linh", "0905550301")
        register(member, "Minh", "0905550302")
        register(bystander, "An", "0905550303")
        val ownerId = mapper.readTree(owner.get("/api/me").bodyAsText()).path("id").asText()
        val memberId = mapper.readTree(member.get("/api/me").bodyAsText()).path("id").asText()

        val want = mapper.readTree(
            owner.post("/api/wants") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Go hiking"}""")
            }.bodyAsText(),
        )
        val wantId = want.path("id").asText()
        assertEquals(HttpStatusCode.OK, member.post("/api/wants/$wantId/join").status)

        val activity = services.repo.insertActivity(
            ActivityRecord(
                id = "",
                createdBy = ownerId,
                emoji = "🥾",
                name = "Hiking",
                description = "",
                locationName = "District 1",
                createdAt = now,
            ),
        )
        services.repo.addActivityInterest(activity.id, ownerId, now)
        services.repo.addActivityInterest(activity.id, memberId, now + 1)

        val guest = createClient { }
        val emptyWantUpdates = guest.get("/api/wants/$wantId/updates")
        assertEquals(HttpStatusCode.OK, emptyWantUpdates.status)
        assertEquals(0, mapper.readTree(emptyWantUpdates.bodyAsText()).path("updates").size())
        assertEquals(
            HttpStatusCode.Unauthorized,
            guest.post("/api/wants/$wantId/updates") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"hello"}""")
            }.status,
        )

        val wantPost = owner.post("/api/wants/$wantId/updates") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Trail is open"}""")
        }
        assertEquals(HttpStatusCode.Created, wantPost.status)
        val memberWantNotes = mapper.readTree(member.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(1, memberWantNotes.size())
        assertEquals(NotificationType.WANT_UPDATE, memberWantNotes.path(0).path("type").asText())
        assertEquals(wantId, memberWantNotes.path(0).path("postId").asText())
        val ownerWantNotes = mapper.readTree(owner.get("/api/notifications").bodyAsText()).path("notifications")
        assertFalse((0 until ownerWantNotes.size()).any { ownerWantNotes.path(it).path("type").asText() == NotificationType.WANT_UPDATE })

        val activityPost = member.post("/api/activities/${activity.id}/updates") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Meet at 8"}""")
        }
        assertEquals(HttpStatusCode.Created, activityPost.status)
        val activityNotes = mapper.readTree(owner.get("/api/notifications").bodyAsText()).path("notifications")
        val activityUpdateNotes = (0 until activityNotes.size()).map { activityNotes.path(it) }
            .filter { it.path("type").asText() == NotificationType.ACTIVITY_UPDATE }
        assertEquals(1, activityUpdateNotes.size)
        assertEquals(activity.id, activityUpdateNotes.single().path("postId").asText())
        assertEquals(1, mapper.readTree(member.get("/api/notifications").bodyAsText()).path("notifications").size())
        assertEquals(0, mapper.readTree(bystander.get("/api/notifications").bodyAsText()).path("notifications").size())

        val locationPath = "/api/places/updates?name=District%201&placeId=place-1"
        val locationPost = owner.post(locationPath) {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"The cafe is open"}""")
        }
        assertEquals(HttpStatusCode.Created, locationPost.status)
        val locationUpdates = mapper.readTree(guest.get(locationPath).bodyAsText()).path("updates")
        assertEquals(1, locationUpdates.size())
        assertEquals("The cafe is open", locationUpdates.path(0).path("text").asText())
        assertEquals(
            0,
            mapper.readTree(guest.get("/api/places/updates?name=District%201&placeId=place-2").bodyAsText())
                .path("updates").size(),
        )
        val ownerLocationNotes = mapper.readTree(owner.get("/api/notifications").bodyAsText()).path("notifications")
        val memberLocationNotes = mapper.readTree(member.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(1, (0 until ownerLocationNotes.size()).count { ownerLocationNotes.path(it).path("type").asText() == NotificationType.ACTIVITY_UPDATE })
        assertEquals(1, (0 until memberLocationNotes.size()).count { memberLocationNotes.path(it).path("type").asText() == NotificationType.WANT_UPDATE })
        assertEquals(0, mapper.readTree(bystander.get("/api/notifications").bodyAsText()).path("notifications").size())

        val invalid = member.post("/api/activities/${activity.id}/updates") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"   "}""")
        }
        assertEquals(HttpStatusCode.BadRequest, invalid.status)
        val tooLong = member.post("/api/activities/${activity.id}/updates") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"${"x".repeat(Limits.UPDATE_MAX + 1)}"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, tooLong.status)

        now += 1
        val secondActivityPost = owner.post("/api/activities/${activity.id}/updates") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"See you there"}""")
        }
        assertEquals(HttpStatusCode.Created, secondActivityPost.status)
        val listed = mapper.readTree(guest.get("/api/activities/${activity.id}/updates").bodyAsText()).path("updates")
        assertEquals(listOf("Meet at 8", "See you there"), (0 until listed.size()).map { listed.path(it).path("text").asText() })
        assertFalse(listed.path(0).path("authorName").asText().isBlank())
        assertTrue(listed.path(0).path("createdAt").asLong() <= listed.path(1).path("createdAt").asLong())

        services.repo.deleteActivity(activity.id)
        services.repo.deleteWant(wantId)
        assertEquals(0, services.repo.updatesFor(UpdateTargetType.ACTIVITY, activity.id, Limits.UPDATE_PAGE_SIZE).items.size)
        assertEquals(0, services.repo.updatesFor(UpdateTargetType.WANT, wantId, Limits.UPDATE_PAGE_SIZE).items.size)
    }

    private suspend fun register(client: io.ktor.client.HttpClient, name: String, phone: String) {
        client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","phone":"$phone","password":"secretpass"}""")
        }
    }

    private fun services(clock: () -> Long): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-updates", "").apply {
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
                renderer = { _, _, _ -> MusicRender(byteArrayOf(1, 2, 3, 4), "Song") },
                configured = false,
                executor = { it.run() },
                clock = clock,
            ),
            config = AppConfig(uploadDir = uploads.root, qwenApiKey = null),
            clock = clock,
            contactLimiter = RateLimiter(1, 60_000, clock),
        )
    }
}