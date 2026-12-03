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
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.CommentRecord
import quest.saigon.town.EventService
import quest.saigon.town.FriendNotifications
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.NotificationHub
import quest.saigon.town.NotificationType
import quest.saigon.town.PollService
import quest.saigon.town.PostRecord
import quest.saigon.town.TownServices
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FriendBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun profileFriendRoutesExposeDirectionalAndMutualRelationships() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550201")
        register(minh, "Minh", "0905550202")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()

        assertEquals(HttpStatusCode.OK, linh.post("/api/users/$minhId/friend").status)
        var linhView = mapper.readTree(linh.get("/api/users/$minhId").bodyAsText())
        var minhView = mapper.readTree(minh.get("/api/users/$linhId").bodyAsText())
        assertTrue(linhView.path("isFriend").asBoolean())
        assertFalse(linhView.path("addedYou").asBoolean())
        assertFalse(minhView.path("isFriend").asBoolean())
        assertTrue(minhView.path("addedYou").asBoolean())

        assertEquals(HttpStatusCode.OK, minh.post("/api/users/$linhId/friend").status)
        linhView = mapper.readTree(linh.get("/api/users/$minhId").bodyAsText())
        assertTrue(linhView.path("isFriend").asBoolean())
        assertTrue(linhView.path("addedYou").asBoolean())

        assertEquals(HttpStatusCode.OK, linh.delete("/api/users/$minhId/friend").status)
        linhView = mapper.readTree(linh.get("/api/users/$minhId").bodyAsText())
        assertFalse(linhView.path("isFriend").asBoolean())
        assertTrue(linhView.path("addedYou").asBoolean())
        assertEquals(HttpStatusCode.BadRequest, linh.post("/api/users/$linhId/friend").status)
    }

    @Test
    fun friendNotificationsAreDirectionalAndSkipPeopleWhoAlreadyCommented() {
        val repo = InMemoryTownRepository()
        val actor = repo.createUser("actor", "hash", "Linh", 1)
        val freshFollower = repo.createUser("fresh", "hash", "Minh", 1)
        val previousCommenter = repo.createUser("commenter", "hash", "An", 1)
        val unrelated = repo.createUser("unrelated", "hash", "Binh", 1)
        assertTrue(repo.addFriend(freshFollower.id, actor.id))
        assertTrue(repo.addFriend(previousCommenter.id, actor.id))
        repo.insertComment(CommentRecord("", "post-1", previousCommenter.id, "Already commented", null, 2))

        FriendNotifications.notifyFollowers(
            repo = repo,
            hub = NotificationHub(),
            pusher = quest.saigon.town.NoNotificationPush,
            clock = { 3L },
            actor = actor,
            type = NotificationType.FRIEND_POST_COMMENT,
            postId = "post-1",
            preview = "A new comment",
            onlyIfNotCommented = true,
        )

        val freshNotes = repo.notificationsFor(freshFollower.id, null, 10).items
        assertEquals(1, freshNotes.size)
        assertEquals(NotificationType.FRIEND_POST_COMMENT, freshNotes.single().type)
        assertTrue(repo.notificationsFor(previousCommenter.id, null, 10).items.isEmpty())
        assertTrue(repo.notificationsFor(unrelated.id, null, 10).items.isEmpty())
        assertTrue(repo.notificationsFor(actor.id, null, 10).items.isEmpty())
    }

    @Test
    fun friendPlanAndPollNoticesSkipUsersWithMoreSpecificPlanNotices() {
        val repo = InMemoryTownRepository()
        var now = 10L
        val owner = repo.createUser("plan-owner", "hash", "Owner", 1)
        val actor = repo.createUser("actor", "hash", "Linh", 1)
        val freshFollower = repo.createUser("fresh", "hash", "Minh", 1)
        val planAttendee = repo.createUser("attendee", "hash", "An", 1)
        repo.addFriend(freshFollower.id, actor.id)
        repo.addFriend(planAttendee.id, actor.id)
        val plan = repo.insertPost(
            PostRecord(
                id = "",
                userId = owner.id,
                photoPath = "",
                message = "Coffee walk",
                location = "District 1",
                createdAt = now,
                eventStartAt = now + 60_000,
            ),
        )
        repo.joinEvent(plan.id, planAttendee.id, now++)
        EventService(repo, NotificationHub(), clock = { now++ }).join(actor, plan.id)

        val freshPlanNotes = repo.notificationsFor(freshFollower.id, null, 10).items
        assertEquals(listOf(NotificationType.FRIEND_PLAN_JOINED), freshPlanNotes.map { it.type })
        val attendeePlanNotes = repo.notificationsFor(planAttendee.id, null, 10).items
        assertTrue(attendeePlanNotes.any { it.type == NotificationType.EVENT_FRIEND_JOINED })
        assertFalse(attendeePlanNotes.any { it.type == NotificationType.FRIEND_PLAN_JOINED })

        val pollOwner = repo.createUser("poll-owner", "hash", "Poll owner", 1)
        val pollActor = repo.createUser("poll-actor", "hash", "Binh", 1)
        val pollFollower = repo.createUser("poll-follower", "hash", "Chi", 1)
        repo.addFriend(pollFollower.id, pollActor.id)
        val poll = repo.insertPost(
            PostRecord(
                id = "",
                userId = pollOwner.id,
                photoPath = "",
                message = "Lunch?",
                location = "",
                createdAt = now,
                pollOptions = listOf("Yes", "No"),
            ),
        )
        PollService(repo, NotificationHub(), clock = { now++ }).vote(pollActor, poll.id, 0)
        val pollNotes = repo.notificationsFor(pollFollower.id, null, 10).items
        assertEquals(listOf(NotificationType.FRIEND_POLL_VOTED), pollNotes.map { it.type })
        assertEquals(poll.id, pollNotes.single().postId)
    }

    private suspend fun register(client: io.ktor.client.HttpClient, name: String, phone: String) {
        client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","phone":"$phone","password":"secretpass"}""")
        }
    }

    private fun services(): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-friends", "").apply {
            delete()
            mkdirs()
        })
        val clock: () -> Long = { 1_700_000_000_000L }
        return TownServices(
            repo = repo,
            uploads = uploads,
            avatars = AvatarService(repo, uploads, { _, _ -> byteArrayOf(1) }, configured = false, executor = { it.run() }, clock = clock),
            music = MusicService(repo, uploads, { _, _, _ -> MusicRender(byteArrayOf(1), "Song") }, configured = false, executor = { it.run() }, clock = clock),
            config = AppConfig(uploadDir = uploads.root),
            clock = clock,
        )
    }
}