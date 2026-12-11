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
import quest.saigon.auth.RateLimiter
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.AvatarStatus
import quest.saigon.town.CommentRecord
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.PostRecord
import quest.saigon.town.TownServices
import quest.saigon.town.TranslationBlob
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AdminBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun firstVisitorBecomesAdminAndLaterUsersAreRejected() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val guest = createClient { }
        assertEquals(HttpStatusCode.Unauthorized, guest.get("/api/admin/me").status)
        assertEquals(HttpStatusCode.Unauthorized, guest.get("/api/admin/users").status)

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        val claimed = admin.get("/api/admin/me")
        assertEquals(HttpStatusCode.OK, claimed.status)
        assertTrue(mapper.readTree(claimed.bodyAsText()).path("admin").asBoolean())
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val other = createClient { install(HttpCookies) }
        other.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Mai","phone":"0902223344","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/admin/me").status)
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/admin/users").status)
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/admin/posts").status)
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/admin/comments").status)
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/admin/wants").status)
        assertEquals(HttpStatusCode.Forbidden, other.get("/api/admin/rooms").status)
        assertEquals(HttpStatusCode.Forbidden, other.post("/api/admin/users/missing/pause").status)
        assertEquals(HttpStatusCode.Forbidden, other.delete("/api/admin/comments/missing").status)
        assertEquals(HttpStatusCode.Forbidden, other.delete("/api/admin/wants/missing").status)
        assertEquals(HttpStatusCode.Forbidden, other.delete("/api/admin/rooms/missing").status)
    }

    @Test
    fun adminListsUsersAndPostsAndCanPauseOrDelete() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val older = services.repo.createUser("0901000001", "hash", "Old", 100).copy(intro = "Lives in Cát Lái")
        services.repo.updateUser(older)
        val newer = services.repo.createUser("0901000002", "hash", "New", 200)
        val avatar = services.repo.insertAvatar(newer.id, "smiling", 10)
        services.repo.updateAvatar(avatar.id, AvatarStatus.READY, "avatars/ready.png", null)
        val post = services.repo.insertPost(
            PostRecord("", newer.id, avatar.id, "posts/x.jpg", "Hello town", "Thảo Điền", 50L, views = 3, replyClicks = 2, shareClicks = 1),
        )

        val page = admin.get("/api/admin/users?limit=2")
        assertEquals(HttpStatusCode.OK, page.status)
        val listed = mapper.readTree(page.bodyAsText())
        assertEquals(2, listed.path("users").size())
        assertEquals("Linh", listed.path("users").path(0).path("name").asText())
        assertEquals("New", listed.path("users").path(1).path("name").asText())
        assertEquals(1, listed.path("users").path(1).path("postCount").asInt())
        assertTrue(listed.path("nextCursor").asText().isNotBlank())
        assertFalse(page.bodyAsText().contains("phone"))
        assertFalse(page.bodyAsText().contains("password"))

        val rest = mapper.readTree(admin.get("/api/admin/users?limit=2&cursor=${listed.path("nextCursor").asText()}").bodyAsText())
        assertEquals("Old", rest.path("users").path(0).path("name").asText())
        assertEquals("Lives in Cát Lái", rest.path("users").path(0).path("intro").asText())
        assertEquals(0, rest.path("users").path(0).path("postCount").asInt())
        assertTrue(rest.path("nextCursor").isNull)

        val member = createClient { install(HttpCookies) }
        val registered = member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }
        val memberId = mapper.readTree(registered.bodyAsText()).path("id").asText()
        assertFalse(mapper.readTree(member.get("/api/me").bodyAsText()).path("paused").asBoolean())

        val paused = admin.post("/api/admin/users/$memberId/pause")
        assertEquals(HttpStatusCode.OK, paused.status)
        assertTrue(mapper.readTree(paused.bodyAsText()).path("paused").asBoolean())
        assertTrue(mapper.readTree(member.get("/api/me").bodyAsText()).path("paused").asBoolean())

        val blocked = member.post("/api/posts")
        assertEquals(HttpStatusCode.Forbidden, blocked.status)
        assertTrue(blocked.bodyAsText().contains("account_paused"))

        val resumed = admin.post("/api/admin/users/$memberId/unpause")
        assertEquals(HttpStatusCode.OK, resumed.status)
        assertFalse(mapper.readTree(resumed.bodyAsText()).path("paused").asBoolean())
        assertFalse(mapper.readTree(member.get("/api/me").bodyAsText()).path("paused").asBoolean())

        val posts = mapper.readTree(admin.get("/api/admin/posts").bodyAsText())
        assertEquals(1, posts.path("posts").size())
        assertEquals("Hello town", posts.path("posts").path(0).path("message").asText())
        assertEquals("New", posts.path("posts").path(0).path("authorName").asText())
        assertEquals(3, posts.path("posts").path(0).path("views").asInt())
        assertEquals(2, posts.path("posts").path(0).path("replyClicks").asInt())
        assertEquals(1, posts.path("posts").path(0).path("shareClicks").asInt())
        assertTrue(posts.path("nextCursor").isNull)

        assertEquals(HttpStatusCode.Forbidden, member.delete("/api/admin/posts/${post.id}").status)
        val removed = admin.delete("/api/admin/posts/${post.id}")
        assertEquals(HttpStatusCode.OK, removed.status)
        assertNull(services.repo.findPost(post.id))
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/posts/${post.id}").status)
        assertEquals(0, mapper.readTree(admin.get("/api/admin/posts").bodyAsText()).path("posts").size())
    }

    @Test
    fun adminListsLatestCommentsAndCanDeleteThem() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)
        assertTrue(mapper.readTree(admin.get("/api/me").bodyAsText()).path("admin").asBoolean())

        val owner = services.repo.createUser("0901000001", "hash", "Old", 100)
        val commenter = services.repo.createUser("0901000002", "hash", "New", 200)
        val avatar = services.repo.insertAvatar(owner.id, "smiling", 10)
        services.repo.updateAvatar(avatar.id, AvatarStatus.READY, "avatars/ready.png", null)
        val post = services.repo.insertPost(
            PostRecord("", owner.id, avatar.id, "posts/x.jpg", "Hello town", "Thảo Điền", 50L),
        )
        val older = services.repo.insertComment(
            CommentRecord("", post.id, commenter.id, "first hello", null, 10),
        )
        val newer = services.repo.insertComment(
            CommentRecord("", post.id, commenter.id, "later hello", null, 20),
        )

        val member = createClient { install(HttpCookies) }
        member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }
        assertFalse(mapper.readTree(member.get("/api/me").bodyAsText()).path("admin").asBoolean())
        assertEquals(HttpStatusCode.Forbidden, member.get("/api/admin/comments").status)
        assertEquals(HttpStatusCode.NotFound, member.delete("/api/posts/${post.id}/comments/${newer.id}").status)

        val page = admin.get("/api/admin/comments?limit=1")
        assertEquals(HttpStatusCode.OK, page.status)
        val listed = mapper.readTree(page.bodyAsText())
        assertEquals(1, listed.path("comments").size())
        assertEquals("later hello", listed.path("comments").path(0).path("text").asText())
        assertEquals(newer.id, listed.path("comments").path(0).path("id").asText())
        assertEquals(post.id, listed.path("comments").path(0).path("postId").asText())
        assertEquals("Hello town", listed.path("comments").path(0).path("postText").asText())
        assertTrue(listed.path("nextCursor").asText().isNotBlank())

        val rest = mapper.readTree(admin.get("/api/admin/comments?limit=1&cursor=${listed.path("nextCursor").asText()}").bodyAsText())
        assertEquals("first hello", rest.path("comments").path(0).path("text").asText())
        assertEquals(older.id, rest.path("comments").path(0).path("id").asText())
        assertTrue(rest.path("nextCursor").isNull)

        assertEquals(HttpStatusCode.OK, admin.delete("/api/posts/${post.id}/comments/${newer.id}").status)
        assertEquals(HttpStatusCode.OK, admin.delete("/api/admin/comments/${older.id}").status)
        assertNull(services.repo.findComment(older.id))
        assertNull(services.repo.findComment(newer.id))
        assertEquals(0, mapper.readTree(admin.get("/api/admin/comments").bodyAsText()).path("comments").size())
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/comments/${older.id}").status)
    }

    @Test
    fun adminListsWantsAndDeletingWantRemovesAllJoinsAndPhoto() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val member = createClient { install(HttpCookies) }
        member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }
        val adminId = mapper.readTree(admin.get("/api/me").bodyAsText()).path("id").asText()
        val memberId = mapper.readTree(member.get("/api/me").bodyAsText()).path("id").asText()

        val firstWant = mapper.readTree(
            admin.post("/api/wants") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Go kayaking"}""")
            }.bodyAsText(),
        ).path("id").asText()
        val secondWant = mapper.readTree(
            member.post("/api/wants") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Bake croissants"}""")
            }.bodyAsText(),
        ).path("id").asText()
        member.post("/api/wants/$firstWant/join")
        val photoPath = services.uploads.writeWant(byteArrayOf(1, 2, 3))
        services.repo.updateWantPhoto(firstWant, photoPath, photoBlocked = false)

        val page1 = mapper.readTree(admin.get("/api/admin/wants?limit=1").bodyAsText())
        assertEquals(1, page1.path("wants").size())
        assertEquals(secondWant, page1.path("wants").path(0).path("id").asText())
        assertTrue(page1.path("nextCursor").asText().isNotBlank())

        val page2 = mapper.readTree(admin.get("/api/admin/wants?limit=1&cursor=${page1.path("nextCursor").asText()}").bodyAsText())
        assertEquals(1, page2.path("wants").size())
        assertEquals(firstWant, page2.path("wants").path(0).path("id").asText())
        assertEquals(2, page2.path("wants").path(0).path("memberCount").asInt())
        assertTrue(page2.path("nextCursor").isNull)

        assertEquals(HttpStatusCode.Forbidden, member.delete("/api/admin/wants/$firstWant").status)
        assertEquals(HttpStatusCode.OK, admin.delete("/api/admin/wants/$firstWant").status)
        assertNull(services.repo.findWant(firstWant))
        assertTrue(services.repo.wantMembers(firstWant).isEmpty())
        assertFalse(services.repo.isWantMember(firstWant, adminId))
        assertFalse(services.repo.isWantMember(firstWant, memberId))
        assertTrue(services.repo.wantsForUser(adminId).isEmpty())
        assertEquals(listOf(secondWant), services.repo.wantsForUser(memberId).map { it.id })
        assertNull(services.uploads.publicFile("wants", photoPath.removePrefix("wants/")))
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/wants/$firstWant").status)
    }

    @Test
    fun adminListsAndDeletesDoingNowWithAllMembers() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val member = createClient { install(HttpCookies) }
        member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }
        val adminId = mapper.readTree(admin.get("/api/me").bodyAsText()).path("id").asText()
        val memberId = mapper.readTree(member.get("/api/me").bodyAsText()).path("id").asText()

        val firstDoingNow = mapper.readTree(
            admin.post("/api/doing-nows") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Coffee walk"}""")
            }.bodyAsText(),
        ).path("id").asText()
        assertEquals(HttpStatusCode.OK, member.post("/api/doing-nows") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Coffee walk"}""")
        }.status)
        val secondDoingNow = mapper.readTree(
            member.post("/api/doing-nows") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Take a walk"}""")
            }.bodyAsText(),
        ).path("id").asText()

        val page1 = mapper.readTree(admin.get("/api/admin/doing-nows?limit=1").bodyAsText())
        assertEquals(secondDoingNow, page1.path("doingNows").path(0).path("id").asText())
        assertTrue(page1.path("nextCursor").asText().isNotBlank())
        val page2 = mapper.readTree(
            admin.get("/api/admin/doing-nows?limit=1&cursor=${page1.path("nextCursor").asText()}").bodyAsText(),
        )
        assertEquals(firstDoingNow, page2.path("doingNows").path(0).path("id").asText())
        assertEquals(2, page2.path("doingNows").path(0).path("memberCount").asInt())
        assertTrue(page2.path("nextCursor").isNull)

        assertEquals(HttpStatusCode.Forbidden, member.delete("/api/admin/doing-nows/$firstDoingNow").status)
        assertEquals(HttpStatusCode.OK, admin.delete("/api/admin/doing-nows/$firstDoingNow").status)
        assertNull(services.repo.findDoingNow(firstDoingNow))
        assertTrue(services.repo.doingNowSubscribers(firstDoingNow).isEmpty())
        assertFalse(services.repo.doingNowNotificationsEnabled(firstDoingNow, adminId))
        assertFalse(services.repo.doingNowNotificationsEnabled(firstDoingNow, memberId))
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/doing-nows/$firstDoingNow").status)
    }

    @Test
    fun adminListsRoomsAndCanDeleteAnotherUsersRoomAndPhoto() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val member = createClient { install(HttpCookies) }
        member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }

        val adminRoomId = mapper.readTree(
            admin.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Admin room","description":"First room"}""")
            }.bodyAsText(),
        ).path("id").asText()
        val memberRoomId = mapper.readTree(
            member.post("/api/rooms") {
                contentType(ContentType.Application.Json)
                setBody("""{"name":"Member room","description":"Second room"}""")
            }.bodyAsText(),
        ).path("id").asText()
        admin.post("/api/rooms/$memberRoomId/join")
        val photoPath = services.uploads.writeRoom(byteArrayOf(1, 2, 3))
        services.repo.updateRoomPhoto(memberRoomId, photoPath, photoBlocked = false)

        val page1 = mapper.readTree(admin.get("/api/admin/rooms?limit=1").bodyAsText())
        assertEquals(1, page1.path("rooms").size())
        assertEquals(memberRoomId, page1.path("rooms").path(0).path("id").asText())
        assertEquals("Member room", page1.path("rooms").path(0).path("name").asText())
        assertEquals(2, page1.path("rooms").path(0).path("memberCount").asInt())
        assertTrue(page1.path("nextCursor").asText().isNotBlank())

        val page2 = mapper.readTree(
            admin.get("/api/admin/rooms?limit=1&cursor=${page1.path("nextCursor").asText()}").bodyAsText(),
        )
        assertEquals(1, page2.path("rooms").size())
        assertEquals(adminRoomId, page2.path("rooms").path(0).path("id").asText())
        assertTrue(page2.path("nextCursor").isNull)

        assertEquals(HttpStatusCode.Forbidden, member.get("/api/admin/rooms").status)
        assertEquals(HttpStatusCode.Forbidden, member.delete("/api/admin/rooms/$memberRoomId").status)
        assertEquals(HttpStatusCode.OK, admin.delete("/api/admin/rooms/$memberRoomId").status)
        assertNull(services.repo.findRoom(memberRoomId))
        assertTrue(services.repo.roomMembers(memberRoomId).isEmpty())
        assertNull(services.uploads.publicFile("rooms", photoPath.removePrefix("rooms/")))
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/rooms/$memberRoomId").status)
    }

    @Test
    fun adminEditsThingTextAndTopic() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val member = createClient { install(HttpCookies) }
        member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }

        val coffee = mapper.readTree(
            member.post("/api/things") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Morning coffee","topicName":"Coffee"}""")
            }.bodyAsText(),
        )
        val thingId = coffee.path("id").asText()
        val coffeeTopicId = coffee.path("topicId").asText()
        val climbTopicId = mapper.readTree(
            member.post("/api/things") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Bouldering session","topicName":"Climbing"}""")
            }.bodyAsText(),
        ).path("topicId").asText()

        val photoPath = services.uploads.writePhoto(byteArrayOf(1, 2, 3))
        val seeded = services.repo.findThing(thingId)!!
        services.repo.updateThing(
            seeded.copy(
                photoPath = photoPath,
                translations = TranslationBlob(sourceHash = "old", status = "ready", locales = mapOf("en" to mapOf("text" to "Old"))),
            ),
        )

        suspend fun patch(client: io.ktor.client.HttpClient, body: String) =
            client.patch("/api/admin/things/$thingId") {
                contentType(ContentType.Application.Json)
                setBody(body)
            }

        assertEquals(HttpStatusCode.Unauthorized, patch(createClient { }, """{"text":"Hacked text"}""").status)
        assertEquals(HttpStatusCode.Forbidden, patch(member, """{"text":"Hacked text"}""").status)

        val noop = patch(admin, "{}")
        assertEquals(HttpStatusCode.OK, noop.status)
        val noopBody = mapper.readTree(noop.bodyAsText())
        assertEquals("Morning coffee", noopBody.path("text").asText())
        assertEquals(coffeeTopicId, noopBody.path("topicId").asText())
        assertTrue(noopBody.path("photoUrl").asText().startsWith("/media/"))
        assertTrue(noopBody.has("translations"))

        val shortText = patch(admin, """{"text":"ab"}""")
        assertEquals(HttpStatusCode.BadRequest, shortText.status)
        assertEquals("invalid_thing_text", mapper.readTree(shortText.bodyAsText()).path("error").asText())
        val badTopic = patch(admin, """{"topicId":"missing"}""")
        assertEquals(HttpStatusCode.BadRequest, badTopic.status)
        assertEquals("invalid_topic", mapper.readTree(badTopic.bodyAsText()).path("error").asText())

        val edited = patch(admin, """{"text":"Morning espresso"}""")
        assertEquals(HttpStatusCode.OK, edited.status)
        val editedBody = mapper.readTree(edited.bodyAsText())
        assertEquals("Morning espresso", editedBody.path("text").asText())
        assertEquals(coffeeTopicId, editedBody.path("topicId").asText())
        assertTrue(editedBody.path("photoUrl").isNull)
        assertFalse(editedBody.has("translations"))
        assertNull(services.uploads.publicFile("photos", photoPath.removePrefix("photos/")))

        val freshPhoto = services.uploads.writePhoto(byteArrayOf(4, 5, 6))
        services.repo.updateThing(services.repo.findThing(thingId)!!.copy(photoPath = freshPhoto))
        val sameText = patch(admin, """{"text":"Morning espresso"}""")
        assertEquals(HttpStatusCode.OK, sameText.status)
        assertTrue(mapper.readTree(sameText.bodyAsText()).path("photoUrl").asText().startsWith("/media/"))

        val moved = patch(admin, """{"topicId":"$climbTopicId"}""")
        assertEquals(HttpStatusCode.OK, moved.status)
        val movedBody = mapper.readTree(moved.bodyAsText())
        assertEquals(climbTopicId, movedBody.path("topicId").asText())
        assertEquals("Climbing", movedBody.path("topicName").asText())
        assertEquals("Morning espresso", movedBody.path("text").asText())
        assertTrue(movedBody.path("photoUrl").asText().startsWith("/media/"))
        val topicsAfterMove = mapper.readTree(admin.get("/api/topics").bodyAsText()).path("topics")
        val countsAfterMove = (0 until topicsAfterMove.size()).associate {
            topicsAfterMove.path(it).path("name").asText() to topicsAfterMove.path(it).path("thingCount").asInt()
        }
        assertEquals(0, countsAfterMove["Coffee"])
        assertEquals(2, countsAfterMove["Climbing"])

        val toOther = patch(admin, """{"topicId":""}""")
        assertEquals(HttpStatusCode.OK, toOther.status)
        val otherBody = mapper.readTree(toOther.bodyAsText())
        assertTrue(otherBody.path("topicId").isNull)
        assertTrue(otherBody.path("topicName").isNull)
        val topicsAfterOther = mapper.readTree(admin.get("/api/topics").bodyAsText()).path("topics")
        val otherRow = topicsAfterOther.path(topicsAfterOther.size() - 1)
        assertEquals("__other__", otherRow.path("id").asText())
        assertEquals(1, otherRow.path("thingCount").asInt())

        val explicitOther = patch(admin, """{"topicId":"__other__"}""")
        assertEquals(HttpStatusCode.OK, explicitOther.status)
        assertTrue(mapper.readTree(explicitOther.bodyAsText()).path("topicId").isNull)

        assertEquals(HttpStatusCode.NotFound, admin.patch("/api/admin/things/missing") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Whatever text"}""")
        }.status)
    }

    @Test
    fun adminListsAndDeletesTopicsMovingThingsToOther() = testApplication {
        val services = services()
        application { module(databaseHealth = DatabaseHealth { HealthStatus(true, "saigonquest", "3") }, services) }

        val admin = createClient { install(HttpCookies) }
        admin.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh","phone":"0901112233","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, admin.get("/api/admin/me").status)

        val member = createClient { install(HttpCookies) }
        member.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"An","phone":"0903334455","password":"secretpass"}""")
        }

        val coffee = mapper.readTree(
            member.post("/api/things") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"Morning coffee","topicName":"Coffee"}""")
            }.bodyAsText(),
        )
        val thingId = coffee.path("id").asText()
        val coffeeTopicId = coffee.path("topicId").asText()
        member.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Walk around town"}""")
        }

        assertEquals(HttpStatusCode.Unauthorized, createClient { }.get("/api/admin/topics").status)
        assertEquals(HttpStatusCode.Forbidden, member.get("/api/admin/topics").status)
        val listed = mapper.readTree(admin.get("/api/admin/topics").bodyAsText()).path("topics")
        assertEquals(1, listed.size())
        assertEquals(coffeeTopicId, listed.path(0).path("id").asText())
        assertEquals("Coffee", listed.path(0).path("name").asText())
        assertEquals(1, listed.path(0).path("thingCount").asInt())

        val otherDelete = admin.delete("/api/admin/topics/__other__")
        assertEquals(HttpStatusCode.BadRequest, otherDelete.status)
        assertEquals("invalid_topic", mapper.readTree(otherDelete.bodyAsText()).path("error").asText())
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/topics/missing").status)
        assertEquals(HttpStatusCode.Forbidden, member.delete("/api/admin/topics/$coffeeTopicId").status)

        val deleted = admin.delete("/api/admin/topics/$coffeeTopicId")
        assertEquals(HttpStatusCode.OK, deleted.status)
        assertTrue(mapper.readTree(deleted.bodyAsText()).path("ok").asBoolean())
        assertNull(services.repo.findTopic(coffeeTopicId))

        val orphan = mapper.readTree(member.get("/api/things/$thingId").bodyAsText())
        assertTrue(orphan.path("topicId").isNull)
        assertTrue(orphan.path("topicName").isNull)
        assertEquals(0, mapper.readTree(admin.get("/api/admin/topics").bodyAsText()).path("topics").size())
        val publicTopics = mapper.readTree(member.get("/api/topics").bodyAsText()).path("topics")
        val otherRow = publicTopics.path(publicTopics.size() - 1)
        assertEquals("__other__", otherRow.path("id").asText())
        assertEquals(2, otherRow.path("thingCount").asInt())
        assertEquals(HttpStatusCode.NotFound, admin.delete("/api/admin/topics/$coffeeTopicId").status)
    }

    private fun services(): TownServices {
        var now = 1_700_000_000_000L
        val clock = { now++ }
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-admin", "").apply {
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
