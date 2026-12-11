package quest.saigon

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.client.HttpClient
import io.ktor.client.plugins.cookies.HttpCookies
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.testing.testApplication
import quest.saigon.auth.RateLimiter
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.TownServices
import quest.saigon.ai.MusicRender
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlansAndPrefsBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun prefsRoundTripSurvivesPartialPatchAndCapsList() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550501")

        val patched = linh.patch("/api/me") {
            contentType(ContentType.Application.Json)
            setBody("""{"selectedTopics":["t1","t2"],"dismissedPlans":["p1"]}""")
        }
        assertEquals(HttpStatusCode.OK, patched.status)
        val me = mapper.readTree(linh.get("/api/me").bodyAsText())
        assertEquals(listOf("t1", "t2"), stringList(me, "selectedTopics"))
        assertEquals(listOf("p1"), stringList(me, "dismissedPlans"))

        val renamed = linh.patch("/api/me") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"Linh Nguyen"}""")
        }
        assertEquals(HttpStatusCode.OK, renamed.status)
        val afterName = mapper.readTree(linh.get("/api/me").bodyAsText())
        assertEquals("Linh Nguyen", afterName.path("name").asText())
        assertEquals(listOf("t1", "t2"), stringList(afterName, "selectedTopics"))
        assertEquals(listOf("p1"), stringList(afterName, "dismissedPlans"))

        linh.patch("/api/me") {
            contentType(ContentType.Application.Json)
            setBody("""{"selectedTopics":[]}""")
        }
        val cleared = mapper.readTree(linh.get("/api/me").bodyAsText())
        assertEquals(0, cleared.path("selectedTopics").size())
        assertEquals(listOf("p1"), stringList(cleared, "dismissedPlans"))

        val many = (1..60).joinToString(",") { "\"t$it\"" }
        linh.patch("/api/me") {
            contentType(ContentType.Application.Json)
            setBody("""{"selectedTopics":["", "  ", "dup", "dup", $many]}""")
        }
        val capped = mapper.readTree(linh.get("/api/me").bodyAsText()).path("selectedTopics")
        assertEquals(Limits.USER_PREFS_MAX, capped.size())
        assertEquals("dup", capped.path(0).asText())
    }

    @Test
    fun plansRequireMembershipRespectDismissAndVanishOnLeave() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550511")
        register(minh, "Minh", "0905550512")
        register(an, "An", "0905550513")
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()

        val thingId = createThing(linh, "Coffee run", "Coffee")
        minh.post("/api/things/$thingId/interest")
        an.post("/api/things/$thingId/interest")

        val directId = mapper.readTree(propose(linh, thingId, "", listOf(minhId)).bodyAsText()).path("id").asText()
        val directChatId = mapper.readTree(minh.post("/api/proposals/$directId/accept").bodyAsText()).path("chatId").asText()

        now += 1_000
        val groupId = mapper.readTree(propose(linh, thingId, "", listOf(minhId, anId)).bodyAsText()).path("id").asText()
        val groupChatId = mapper.readTree(minh.post("/api/proposals/$groupId/accept").bodyAsText()).path("chatId").asText()
        an.post("/api/proposals/$groupId/accept")

        assertEquals(setOf(directId, groupId), planIds(linh).toSet())
        assertEquals(setOf(directId, groupId), planIds(minh).toSet())
        assertEquals(listOf(groupId), planIds(an))

        val linhDirect = planNode(linh, directId)
        assertEquals("Coffee", linhDirect.path("topicName").asText())
        assertTrue(linhDirect.path("lastMessageText").asText().isNotBlank())
        assertTrue(linhDirect.path("lastMessageSenderName").asText().isNotBlank())
        assertEquals(1, linhDirect.path("unreadCount").asInt())

        minh.patch("/api/me") {
            contentType(ContentType.Application.Json)
            setBody("""{"dismissedPlans":["$directId"]}""")
        }
        assertEquals(listOf(groupId), planIds(minh))
        assertEquals(HttpStatusCode.OK, minh.get("/api/chats/$directChatId").status)
        assertEquals(listOf(directId), stringList(mapper.readTree(minh.get("/api/me").bodyAsText()), "dismissedPlans"))

        an.post("/api/chats/$groupChatId/leave")
        assertEquals(emptyList(), planIds(an))
        assertEquals(setOf(directId, groupId), planIds(linh).toSet())
        assertEquals(listOf(groupId), planIds(minh))

        minh.post("/api/chats/$directChatId/leave")
        assertEquals(listOf(groupId), planIds(linh))
    }

    private fun stringList(node: JsonNode, key: String): List<String> {
        val arr = node.path(key)
        return (0 until arr.size()).map { arr.path(it).asText() }
    }

    private suspend fun planIds(client: HttpClient): List<String> {
        val arr = mapper.readTree(client.get("/api/me/proposals?box=plans").bodyAsText()).path("proposals")
        return (0 until arr.size()).map { arr.path(it).path("id").asText() }
    }

    private suspend fun planNode(client: HttpClient, proposalId: String): JsonNode {
        val arr = mapper.readTree(client.get("/api/me/proposals?box=plans").bodyAsText()).path("proposals")
        return (0 until arr.size()).map { arr.path(it) }.first { it.path("id").asText() == proposalId }
    }

    private suspend fun createThing(client: HttpClient, text: String, topicName: String? = null): String {
        val response = client.post("/api/things") {
            contentType(ContentType.Application.Json)
            val topicJson = topicName?.let { ""","topicName":"$it"""" }.orEmpty()
            setBody("""{"text":"$text"$topicJson}""")
        }
        assertEquals(HttpStatusCode.Created, response.status)
        return mapper.readTree(response.bodyAsText()).path("id").asText()
    }

    private suspend fun propose(client: HttpClient, thingId: String, note: String, userIds: List<String>) =
        client.post("/api/things/$thingId/proposals") {
            contentType(ContentType.Application.Json)
            val ids = userIds.joinToString(",") { "\"$it\"" }
            setBody("""{"note":"$note","userIds":[$ids]}""")
        }

    private suspend fun register(client: HttpClient, name: String, phone: String) {
        val response = client.post("/api/auth/register") {
            contentType(ContentType.Application.Json)
            setBody("""{"name":"$name","phone":"$phone","password":"secretpass"}""")
        }
        assertEquals(HttpStatusCode.OK, response.status)
    }

    private fun services(clock: () -> Long): TownServices {
        val repo = InMemoryTownRepository()
        val uploads = UploadStore(File.createTempFile("sq-plans-prefs", "").apply {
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
