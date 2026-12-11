package quest.saigon

import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.request.forms.MultiPartFormDataContent
import io.ktor.client.request.forms.formData
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import quest.saigon.auth.RateLimiter
import quest.saigon.media.ImageOps
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.TownServices
import quest.saigon.ai.MusicRender
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class ThingBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun thingsCanBeCreatedInterestedAndDeleted() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550301")
        register(minh, "Minh", "0905550302")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()

        val tooShort = linh.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"ab"}""")
        }
        assertEquals(HttpStatusCode.BadRequest, tooShort.status)
        assertEquals("invalid_thing_text", mapper.readTree(tooShort.bodyAsText()).path("error").asText())

        val created = linh.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Coffee at The Workshop?","topicName":"Cà phê"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val thing = mapper.readTree(created.bodyAsText())
        val thingId = thing.path("id").asText()
        val topicId = thing.path("topicId").asText()
        assertEquals("Coffee at The Workshop?", thing.path("text").asText())
        assertEquals("Cà phê", thing.path("topicName").asText())
        assertEquals("Linh", thing.path("authorName").asText())
        assertEquals(linhId, thing.path("createdBy").asText())
        assertTrue(thing.path("interested").asBoolean())
        assertEquals(1, thing.path("interestedCount").asInt())
        assertEquals(1, thing.path("interestedPeople").size())
        assertFalse(thing.has("translations"))

        now += 1_000
        val deduped = linh.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Another coffee run","topicName":"Ca Phe"}""")
        }
        assertEquals(HttpStatusCode.Created, deduped.status)
        assertEquals(topicId, mapper.readTree(deduped.bodyAsText()).path("topicId").asText())
        val topics = mapper.readTree(linh.get("/api/topics").bodyAsText()).path("topics")
        assertEquals(2, topics.size())
        assertEquals("ca-phe", topics.path(0).path("slug").asText())
        assertEquals(2, topics.path(0).path("thingCount").asInt())
        assertEquals("__other__", topics.path(1).path("id").asText())
        assertEquals(0, topics.path(1).path("thingCount").asInt())

        val joined = minh.post("/api/things/$thingId/interest")
        assertEquals(HttpStatusCode.OK, joined.status)
        val joinedBody = mapper.readTree(joined.bodyAsText())
        assertTrue(joinedBody.path("interested").asBoolean())
        assertEquals(2, joinedBody.path("interestedCount").asInt())

        val people = mapper.readTree(linh.get("/api/things/$thingId/interested").bodyAsText()).path("people")
        assertEquals(2, people.size())
        assertEquals(setOf("Linh", "Minh"), (0 until people.size()).map { people.path(it).path("name").asText() }.toSet())

        val left = minh.delete("/api/things/$thingId/interest")
        assertEquals(HttpStatusCode.OK, left.status)
        val leftBody = mapper.readTree(left.bodyAsText())
        assertFalse(leftBody.path("interested").asBoolean())
        assertEquals(1, leftBody.path("interestedCount").asInt())

        val forbidden = minh.delete("/api/things/$thingId")
        assertEquals(HttpStatusCode.NotFound, forbidden.status)

        val deleted = linh.delete("/api/things/$thingId")
        assertEquals(HttpStatusCode.OK, deleted.status)
        assertEquals(HttpStatusCode.NotFound, linh.get("/api/things/$thingId").status)
        val afterDelete = mapper.readTree(linh.get("/api/topics").bodyAsText()).path("topics")
        assertEquals(1, afterDelete.path(0).path("thingCount").asInt())
    }

    @Test
    fun interestJoinNotifiesExistingInterestedUsersOnly() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550309")
        register(minh, "Minh", "0905550310")
        register(an, "An", "0905550311")
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()

        val created = linh.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Coffee at The Workshop?","topicName":"Cà phê"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val thingId = mapper.readTree(created.bodyAsText()).path("id").asText()
        assertEquals(0, mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").size())

        assertEquals(HttpStatusCode.OK, minh.post("/api/things/$thingId/interest").status)
        val notifications = mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(1, notifications.size())
        assertEquals("thing_interest_joined", notifications.path(0).path("type").asText())
        assertEquals(minhId, notifications.path(0).path("actorId").asText())
        assertEquals("Minh", notifications.path(0).path("actorName").asText())
        assertEquals(thingId, notifications.path(0).path("thingId").asText())
        assertEquals("", notifications.path(0).path("postId").asText())
        assertEquals("Coffee at The Workshop?", notifications.path(0).path("preview").asText())
        assertEquals("Coffee at The Workshop?", notifications.path(0).path("contextName").asText())
        assertEquals("Cà phê", notifications.path(0).path("topicName").asText())
        assertEquals(0, mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications").size())

        minh.post("/api/things/$thingId/interest")
        assertEquals(1, mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").size())

        an.post("/api/things/$thingId/interest")
        assertEquals(2, mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").size())
        val minhNotifications = mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications")
        assertEquals(1, minhNotifications.size())
        assertEquals(anId, minhNotifications.path(0).path("actorId").asText())
        assertEquals(0, mapper.readTree(an.get("/api/notifications").bodyAsText()).path("notifications").size())

        an.delete("/api/things/$thingId/interest")
        assertEquals(2, mapper.readTree(linh.get("/api/notifications").bodyAsText()).path("notifications").size())
        assertEquals(1, mapper.readTree(minh.get("/api/notifications").bodyAsText()).path("notifications").size())
    }

    @Test
    fun popularOrderingTopicFilterAndPagination() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550303")
        register(minh, "Minh", "0905550304")
        register(an, "An", "0905550305")

        suspend fun create(text: String, topicName: String? = null): String {
            now += 1_000
            val topicJson = topicName?.let { ""","topicName":"$it"""" }.orEmpty()
            val response = linh.post("/api/things") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"$text"$topicJson}""")
            }
            assertEquals(HttpStatusCode.Created, response.status)
            return mapper.readTree(response.bodyAsText()).path("id").asText()
        }

        val coffeeId = create("Morning coffee", "Coffee")
        val climbId = create("Bouldering session", "Climbing")
        val plainId = create("Walk around town")
        val coffeeTopicId = mapper.readTree(linh.get("/api/things/$coffeeId").bodyAsText()).path("topicId").asText()

        minh.post("/api/things/$climbId/interest")
        an.post("/api/things/$climbId/interest")

        val popular = mapper.readTree(linh.get("/api/things").bodyAsText()).path("things")
        assertEquals(listOf(climbId, plainId, coffeeId), (0 until popular.size()).map { popular.path(it).path("id").asText() })
        assertEquals(3, popular.path(0).path("interestedCount").asInt())

        val newest = mapper.readTree(linh.get("/api/things?popular=false").bodyAsText()).path("things")
        assertEquals(listOf(plainId, climbId, coffeeId), (0 until newest.size()).map { newest.path(it).path("id").asText() })

        val filtered = mapper.readTree(linh.get("/api/things?topics=$coffeeTopicId").bodyAsText()).path("things")
        assertEquals(1, filtered.size())
        assertEquals(coffeeId, filtered.path(0).path("id").asText())

        val signedOut = createClient { }.get("/api/things")
        assertEquals(HttpStatusCode.OK, signedOut.status)
        assertFalse(mapper.readTree(signedOut.bodyAsText()).path("things").path(0).path("interested").asBoolean())

        val firstPage = mapper.readTree(minh.get("/api/things?limit=1").bodyAsText())
        assertEquals(climbId, firstPage.path("things").path(0).path("id").asText())
        assertTrue(firstPage.path("things").path(0).path("interested").asBoolean())
        val secondPage = mapper.readTree(
            minh.get("/api/things?limit=1&cursor=${firstPage.path("nextCursor").asText()}").bodyAsText(),
        )
        assertEquals(plainId, secondPage.path("things").path(0).path("id").asText())
        val thirdPage = mapper.readTree(
            minh.get("/api/things?limit=1&cursor=${secondPage.path("nextCursor").asText()}").bodyAsText(),
        )
        assertEquals(coffeeId, thirdPage.path("things").path(0).path("id").asText())
        assertTrue(thirdPage.path("nextCursor").isNull || thirdPage.path("nextCursor").asText().isBlank())
    }

    @Test
    fun mineInterestsAndPhotoUpload() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550306")
        register(minh, "Minh", "0905550307")

        suspend fun create(text: String): String {
            now += 1_000
            val response = linh.post("/api/things") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"$text"}""")
            }
            assertEquals(HttpStatusCode.Created, response.status)
            return mapper.readTree(response.bodyAsText()).path("id").asText()
        }

        val firstId = create("First plan idea")
        val secondId = create("Second plan idea")

        val mine = mapper.readTree(linh.get("/api/me/things").bodyAsText()).path("things")
        assertEquals(listOf(secondId, firstId), (0 until mine.size()).map { mine.path(it).path("id").asText() })
        val minePage = mapper.readTree(linh.get("/api/me/things?limit=1").bodyAsText())
        assertEquals(secondId, minePage.path("things").path(0).path("id").asText())
        val mineNext = mapper.readTree(
            linh.get("/api/me/things?limit=1&cursor=${minePage.path("nextCursor").asText()}").bodyAsText(),
        )
        assertEquals(firstId, mineNext.path("things").path(0).path("id").asText())

        minh.post("/api/things/$firstId/interest")
        val interests = mapper.readTree(minh.get("/api/me/interests").bodyAsText()).path("things")
        assertEquals(1, interests.size())
        assertEquals(firstId, interests.path(0).path("id").asText())
        assertTrue(interests.path(0).path("interested").asBoolean())

        val jpeg = ImageOps().writeJpeg(solid(12, 16, Color(40, 120, 80)), 0.85f)
        val uploaded = linh.post("/api/things/$firstId/photos") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "photo",
                            jpeg,
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/jpeg")
                                append(HttpHeaders.ContentDisposition, "filename=\"photo.jpg\"")
                            },
                        )
                    },
                ),
            )
        }
        assertEquals(HttpStatusCode.Created, uploaded.status)
        val photoUrl = mapper.readTree(uploaded.bodyAsText()).path("photoUrl").asText()
        assertTrue(photoUrl.startsWith("/media/"))
        assertEquals(photoUrl, mapper.readTree(linh.get("/api/things/$firstId").bodyAsText()).path("photoUrl").asText())

        val invalidPhoto = linh.post("/api/things/$firstId/photos") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "photo",
                            byteArrayOf(1, 2, 3),
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/jpeg")
                                append(HttpHeaders.ContentDisposition, "filename=\"photo.jpg\"")
                            },
                        )
                    },
                ),
            )
        }
        assertEquals(HttpStatusCode.BadRequest, invalidPhoto.status)
        assertEquals("invalid_photo", mapper.readTree(invalidPhoto.bodyAsText()).path("error").asText())

        val foreignPhoto = minh.post("/api/things/$firstId/photos") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "photo",
                            jpeg,
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/jpeg")
                                append(HttpHeaders.ContentDisposition, "filename=\"photo.jpg\"")
                            },
                        )
                    },
                ),
            )
        }
        assertEquals(HttpStatusCode.NotFound, foreignPhoto.status)

        val replaced = linh.post("/api/things/$firstId/photos") {
            setBody(
                MultiPartFormDataContent(
                    formData {
                        append(
                            "photo",
                            ImageOps().writeJpeg(solid(16, 12, Color(120, 40, 80)), 0.85f),
                            Headers.build {
                                append(HttpHeaders.ContentType, "image/jpeg")
                                append(HttpHeaders.ContentDisposition, "filename=\"photo.jpg\"")
                            },
                        )
                    },
                ),
            )
        }
        assertEquals(HttpStatusCode.Created, replaced.status)
        assertNotEquals(photoUrl, mapper.readTree(replaced.bodyAsText()).path("photoUrl").asText())
    }

    @Test
    fun otherTopicFilterIncludesTopiclessInterests() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550308")

        suspend fun create(text: String, topicName: String? = null): String {
            now += 1_000
            val topicJson = topicName?.let { ""","topicName":"$it"""" }.orEmpty()
            val response = linh.post("/api/things") {
                contentType(ContentType.Application.Json)
                setBody("""{"text":"$text"$topicJson}""")
            }
            assertEquals(HttpStatusCode.Created, response.status)
            return mapper.readTree(response.bodyAsText()).path("id").asText()
        }

        fun ids(json: com.fasterxml.jackson.databind.JsonNode): List<String> =
            (0 until json.size()).map { json.path(it).path("id").asText() }

        val plainId = create("Walk around town")
        val coffeeId = create("Morning coffee", "Coffee")
        val climbId = create("Bouldering session", "Climbing")
        val coffeeTopicId = mapper.readTree(linh.get("/api/things/$coffeeId").bodyAsText()).path("topicId").asText()

        val topics = mapper.readTree(linh.get("/api/topics").bodyAsText()).path("topics")
        val other = topics.path(topics.size() - 1)
        assertEquals("__other__", other.path("id").asText())
        assertEquals("Other", other.path("name").asText())
        assertEquals(1, other.path("thingCount").asInt())

        val onlyOther = mapper.readTree(linh.get("/api/things?topics=__other__").bodyAsText()).path("things")
        assertEquals(listOf(plainId), ids(onlyOther))

        val union = mapper.readTree(linh.get("/api/things?topics=__other__,$coffeeTopicId").bodyAsText()).path("things")
        assertEquals(setOf(plainId, coffeeId), ids(union).toSet())
        assertEquals(2, union.size())

        val all = mapper.readTree(linh.get("/api/things").bodyAsText()).path("things")
        assertEquals(setOf(plainId, coffeeId, climbId), ids(all).toSet())

        val recentOther = mapper.readTree(linh.get("/api/things?popular=false&topics=__other__").bodyAsText()).path("things")
        assertEquals(listOf(plainId), ids(recentOther))

        val secondPlain = create("Another topicless idea")
        val topicsAfter = mapper.readTree(linh.get("/api/topics").bodyAsText()).path("topics")
        assertEquals(2, topicsAfter.path(topicsAfter.size() - 1).path("thingCount").asInt())
        val onlyOtherAfter = mapper.readTree(linh.get("/api/things?topics=__other__").bodyAsText()).path("things")
        assertEquals(setOf(plainId, secondPlain), ids(onlyOtherAfter).toSet())
    }

    private fun solid(width: Int, height: Int, color: Color): BufferedImage {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        val graphics = image.createGraphics()
        graphics.color = color
        graphics.fillRect(0, 0, width, height)
        graphics.dispose()
        return image
    }

    private suspend fun register(client: io.ktor.client.HttpClient, name: String, phone: String) {
        val response = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","phone":"$phone","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
    }

    private fun services(clock: () -> Long): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-things", "").apply {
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
            config = AppConfig(uploadDir = uploads.root, qwenApiKey = null),
            clock = clock,
            contactLimiter = RateLimiter(1, 60_000, clock),
        )
    }
}
