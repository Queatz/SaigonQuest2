package quest.saigon

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import io.ktor.client.HttpClient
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
import quest.saigon.auth.RateLimiter
import quest.saigon.media.UploadStore
import quest.saigon.town.AvatarService
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.MusicService
import quest.saigon.town.NotificationRecord
import quest.saigon.town.NotificationType
import quest.saigon.town.TownServices
import quest.saigon.ai.MusicRender
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProposalBehaviorTest {
    private val mapper = ObjectMapper()

    @Test
    fun proposalsRespectParticipantPendingAndExpiryLimits() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val names = listOf("Linh", "Minh", "An", "Hoa", "Tuan", "Lan", "Khoa", "Mai")
        val clients = names.mapIndexed { index, name ->
            createClient { install(HttpCookies) }.also { register(it, name, "09055504%02d".format(index + 1)) }
        }
        val ids = clients.map { mapper.readTree(it.get("/api/me").bodyAsText()).path("id").asText() }
        val linh = clients[0]

        val thingId = createThing(linh, "Board games tonight")
        val notInterested = propose(linh, thingId, "", listOf(ids[1]))
        assertEquals(HttpStatusCode.BadRequest, notInterested.status)
        assertEquals("no_proposal_people", mapper.readTree(notInterested.bodyAsText()).path("error").asText())

        clients.drop(1).forEach { it.post("/api/things/$thingId/interest") }

        val tooMany = propose(linh, thingId, "", ids.subList(1, 7))
        assertEquals(HttpStatusCode.BadRequest, tooMany.status)
        assertEquals("proposal_full", mapper.readTree(tooMany.bodyAsText()).path("error").asText())

        val longNote = propose(linh, thingId, "x".repeat(281), listOf(ids[1]))
        assertEquals(HttpStatusCode.BadRequest, longNote.status)
        assertEquals("invalid_proposal_note", mapper.readTree(longNote.bodyAsText()).path("error").asText())

        val created = propose(linh, thingId, "Let's go", ids.subList(1, 6))
        assertEquals(HttpStatusCode.Created, created.status)
        val proposal = mapper.readTree(created.bodyAsText())
        val proposalId = proposal.path("id").asText()
        assertEquals("Board games tonight", proposal.path("thingText").asText())
        assertEquals("Linh", proposal.path("senderName").asText())
        assertEquals("Let's go", proposal.path("note").asText())
        assertEquals(now + 7 * 24 * 60 * 60 * 1000L, proposal.path("expiresAt").asLong())
        assertEquals(5, proposal.path("people").size())
        assertTrue((0 until 5).all { proposal.path("people").path(it).path("status").asText() == "pending" })

        val incoming = mapper.readTree(clients[1].get("/api/me/proposals").bodyAsText()).path("proposals")
        assertEquals(1, incoming.size())
        assertEquals(proposalId, incoming.path(0).path("id").asText())

        val received = notification(clients[1], "proposal_received", proposalId)
        assertEquals("pending", received.path("proposalStatus").asText())
        assertEquals(6, received.path("peopleNames").size())
        assertEquals("Linh", received.path("peopleNames").path(0).asText())
        assertEquals("Board games tonight", received.path("contextName").asText())

        assertEquals(HttpStatusCode.Created, propose(linh, thingId, "", listOf(ids[6])).status)
        assertEquals(HttpStatusCode.Created, propose(linh, thingId, "", listOf(ids[7])).status)
        val capped = propose(linh, thingId, "", listOf(ids[1]))
        assertEquals(HttpStatusCode.BadRequest, capped.status)
        assertEquals("too_many_proposals", mapper.readTree(capped.bodyAsText()).path("error").asText())

        now += 7 * 24 * 60 * 60 * 1000L + 1
        val expired = clients[1].post("/api/proposals/$proposalId/accept")
        assertEquals(HttpStatusCode.BadRequest, expired.status)
        assertEquals("proposal_expired", mapper.readTree(expired.bodyAsText()).path("error").asText())
        assertEquals(0, mapper.readTree(clients[1].get("/api/me/proposals").bodyAsText()).path("proposals").size())
        assertEquals(HttpStatusCode.Created, propose(linh, thingId, "", listOf(ids[1])).status)
    }

    @Test
    fun acceptanceOpensDirectOrGroupChatAndLaterAcceptorsJoin() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550411")
        register(minh, "Minh", "0905550412")
        register(an, "An", "0905550413")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()

        val coffeeId = createThing(linh, "Coffee run")
        minh.post("/api/things/$coffeeId/interest")
        val directProposal = mapper.readTree(propose(linh, coffeeId, "", listOf(minhId)).bodyAsText())
        val directProposalId = directProposal.path("id").asText()
        val accepted = minh.post("/api/proposals/$directProposalId/accept")
        assertEquals(HttpStatusCode.OK, accepted.status)
        val chatId = mapper.readTree(accepted.bodyAsText()).path("chatId").asText()
        assertTrue(chatId.isNotBlank())
        val chat = mapper.readTree(minh.get("/api/chats/$chatId").bodyAsText())
        assertEquals("direct", chat.path("type").asText())
        val messages = mapper.readTree(minh.get("/api/chats/$chatId/messages").bodyAsText()).path("messages")
        val attachment = (0 until messages.size())
            .map { messages.path(it).path("attachment") }
            .first { it.path("type").asText() == "thing" }
        assertEquals(coffeeId, attachment.path("thingId").asText())
        assertEquals("Coffee run", attachment.path("thingText").asText())

        val senderNotice = notification(linh, "proposal_accepted", directProposalId)
        assertEquals(chatId, senderNotice.path("chatId").asText())
        val recipientNotice = notification(minh, "proposal_received", directProposalId)
        assertEquals("accepted", recipientNotice.path("proposalStatus").asText())
        assertEquals(chatId, recipientNotice.path("chatId").asText())

        val again = minh.post("/api/proposals/$directProposalId/accept")
        assertEquals(HttpStatusCode.OK, again.status)
        assertEquals(chatId, mapper.readTree(again.bodyAsText()).path("chatId").asText())
        val declineAfterAccept = minh.post("/api/proposals/$directProposalId/decline")
        assertEquals(HttpStatusCode.BadRequest, declineAfterAccept.status)
        assertEquals("proposal_not_pending", mapper.readTree(declineAfterAccept.bodyAsText()).path("error").asText())

        now += 1_000
        val climbId = createThing(linh, "Climbing session")
        minh.post("/api/things/$climbId/interest")
        an.post("/api/things/$climbId/interest")
        val groupProposal = mapper.readTree(propose(linh, climbId, "", listOf(minhId, anId)).bodyAsText())
        val groupProposalId = groupProposal.path("id").asText()
        val firstAccept = minh.post("/api/proposals/$groupProposalId/accept")
        assertEquals(HttpStatusCode.OK, firstAccept.status)
        val groupChatId = mapper.readTree(firstAccept.bodyAsText()).path("chatId").asText()
        val groupChat = mapper.readTree(minh.get("/api/chats/$groupChatId").bodyAsText())
        assertEquals("group", groupChat.path("type").asText())
        assertEquals(2, groupChat.path("memberCount").asInt())

        val laterAccept = an.post("/api/proposals/$groupProposalId/accept")
        assertEquals(HttpStatusCode.OK, laterAccept.status)
        assertEquals(groupChatId, mapper.readTree(laterAccept.bodyAsText()).path("chatId").asText())
        assertEquals(3, mapper.readTree(an.get("/api/chats/$groupChatId").bodyAsText()).path("memberCount").asInt())

        val plans = mapper.readTree(linh.get("/api/me/proposals?box=plans").bodyAsText()).path("proposals")
        assertEquals(setOf(directProposalId, groupProposalId), (0 until plans.size()).map { plans.path(it).path("id").asText() }.toSet())
        val outgoing = mapper.readTree(linh.get("/api/me/proposals?box=outgoing").bodyAsText()).path("proposals")
        assertEquals(2, outgoing.size())
        assertEquals(0, mapper.readTree(linh.get("/api/me/proposals").bodyAsText()).path("proposals").size())
        assertEquals(linhId, mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText())
    }

    @Test
    fun declineAndCancelUpdateNotificationStates() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550421")
        register(minh, "Minh", "0905550422")
        register(an, "An", "0905550423")
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()

        val thingId = createThing(linh, "Street food tour")
        minh.post("/api/things/$thingId/interest")
        an.post("/api/things/$thingId/interest")
        val proposalId = mapper.readTree(propose(linh, thingId, "", listOf(minhId, anId)).bodyAsText()).path("id").asText()

        val declined = minh.post("/api/proposals/$proposalId/decline")
        assertEquals(HttpStatusCode.OK, declined.status)
        val people = mapper.readTree(declined.bodyAsText()).path("people")
        assertEquals("declined", (0 until people.size()).map { people.path(it) }.first { it.path("id").asText() == minhId }.path("status").asText())
        assertEquals("pending", (0 until people.size()).map { people.path(it) }.first { it.path("id").asText() == anId }.path("status").asText())
        assertEquals("declined", notification(minh, "proposal_received", proposalId).path("proposalStatus").asText())
        assertTrue(hasNotification(linh, "proposal_declined", proposalId))
        assertEquals(HttpStatusCode.OK, minh.post("/api/proposals/$proposalId/decline").status)

        val cancelled = linh.post("/api/proposals/$proposalId/cancel")
        assertEquals(HttpStatusCode.OK, cancelled.status)
        assertTrue(mapper.readTree(cancelled.bodyAsText()).path("cancelled").asBoolean())
        assertEquals("cancelled", notification(an, "proposal_received", proposalId).path("proposalStatus").asText())
        assertTrue(hasNotification(an, "proposal_cancelled", proposalId))
        val acceptCancelled = an.post("/api/proposals/$proposalId/accept")
        assertEquals(HttpStatusCode.BadRequest, acceptCancelled.status)
        assertEquals("proposal_cancelled", mapper.readTree(acceptCancelled.bodyAsText()).path("error").asText())

        now += 1_000
        val secondId = mapper.readTree(propose(linh, thingId, "", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals(HttpStatusCode.NotFound, minh.post("/api/proposals/$secondId/cancel").status)
        assertEquals(HttpStatusCode.OK, minh.post("/api/proposals/$secondId/accept").status)
        val cancelWithChat = linh.post("/api/proposals/$secondId/cancel")
        assertEquals(HttpStatusCode.BadRequest, cancelWithChat.status)
        assertEquals("proposal_not_pending", mapper.readTree(cancelWithChat.bodyAsText()).path("error").asText())
    }

    @Test
    fun adminDeleteKeepsStartedPlansAndProposalNoteIsSentOnce() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        val an = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550431")
        register(minh, "Minh", "0905550432")
        register(an, "An", "0905550433")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()
        val anId = mapper.readTree(an.get("/api/me").bodyAsText()).path("id").asText()

        val created = linh.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Coffee run","topicName":"Coffee"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val thing = mapper.readTree(created.bodyAsText())
        val thingId = thing.path("id").asText()
        assertEquals("Coffee", thing.path("topicName").asText())

        minh.post("/api/things/$thingId/interest")
        an.post("/api/things/$thingId/interest")
        val proposalId = mapper.readTree(propose(linh, thingId, "Meet at 8am", listOf(minhId, anId)).bodyAsText()).path("id").asText()

        val received = notification(minh, "proposal_received", proposalId)
        assertEquals("Coffee", received.path("topicName").asText())
        val invited = received.path("people")
        assertEquals(3, invited.size())
        assertEquals(linhId, invited.path(0).path("userId").asText())
        assertEquals("Linh", invited.path(0).path("name").asText())
        assertEquals("", invited.path(0).path("photoUrl").asText())
        assertEquals(setOf(linhId, minhId, anId), (0 until 3).map { invited.path(it).path("userId").asText() }.toSet())

        val groupChatId = mapper.readTree(minh.post("/api/proposals/$proposalId/accept").bodyAsText()).path("chatId").asText()
        assertEquals(1, noteMessages(minh, groupChatId, "Meet at 8am"))
        val messages = mapper.readTree(minh.get("/api/chats/$groupChatId/messages").bodyAsText()).path("messages")
        val attachment = (0 until messages.size())
            .map { messages.path(it).path("attachment") }
            .first { it.path("type").asText() == "thing" }
        assertEquals(thingId, attachment.path("thingId").asText())
        assertEquals("Coffee run", attachment.path("thingText").asText())

        assertEquals(groupChatId, mapper.readTree(an.post("/api/proposals/$proposalId/accept").bodyAsText()).path("chatId").asText())
        assertEquals(1, noteMessages(an, groupChatId, "Meet at 8am"))

        val pendingId = mapper.readTree(propose(linh, thingId, "", listOf(minhId)).bodyAsText()).path("id").asText()

        val forbidden = minh.get("/api/admin/things")
        assertEquals(HttpStatusCode.Forbidden, forbidden.status)
        assertEquals("forbidden", mapper.readTree(forbidden.bodyAsText()).path("error").asText())
        assertTrue(mapper.readTree(linh.get("/api/admin/me").bodyAsText()).path("admin").asBoolean())
        val listed = mapper.readTree(linh.get("/api/admin/things").bodyAsText()).path("things")
        assertTrue((0 until listed.size()).any { listed.path(it).path("id").asText() == thingId })
        assertEquals(HttpStatusCode.OK, linh.delete("/api/admin/things/$thingId").status)
        assertEquals(HttpStatusCode.NotFound, linh.get("/api/things/$thingId").status)

        val plans = mapper.readTree(minh.get("/api/me/proposals?box=plans").bodyAsText()).path("proposals")
        val kept = (0 until plans.size()).map { plans.path(it) }.first { it.path("id").asText() == proposalId }
        assertEquals("Coffee run", kept.path("thingText").asText())
        assertEquals(groupChatId, kept.path("chatId").asText())

        val outgoing = mapper.readTree(linh.get("/api/me/proposals?box=outgoing").bodyAsText()).path("proposals")
        val dropped = (0 until outgoing.size()).map { outgoing.path(it) }.first { it.path("id").asText() == pendingId }
        assertTrue(dropped.path("cancelled").asBoolean())
        assertEquals("Coffee run", dropped.path("thingText").asText())
        val acceptCancelled = minh.post("/api/proposals/$pendingId/accept")
        assertEquals(HttpStatusCode.BadRequest, acceptCancelled.status)
        assertEquals("proposal_cancelled", mapper.readTree(acceptCancelled.bodyAsText()).path("error").asText())
    }

    @Test
    fun proposalLifecycleNotificationsCarryThingContext() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550441")
        register(minh, "Minh", "0905550442")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()

        val created = linh.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"Pho night","topicName":"Food"}""")
        }
        assertEquals(HttpStatusCode.Created, created.status)
        val thingId = mapper.readTree(created.bodyAsText()).path("id").asText()
        minh.post("/api/things/$thingId/interest")

        val acceptedId = mapper.readTree(propose(linh, thingId, "7pm?", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals(thingId, notification(minh, "proposal_received", acceptedId).path("thingId").asText())
        assertEquals(HttpStatusCode.OK, minh.post("/api/proposals/$acceptedId/accept").status)
        val accepted = notification(linh, "proposal_accepted", acceptedId)
        assertEquals(thingId, accepted.path("thingId").asText())
        assertEquals("Food", accepted.path("topicName").asText())
        assertEquals("Pho night", accepted.path("contextName").asText())
        assertEquals(2, accepted.path("people").size())
        assertEquals(minhId, accepted.path("people").path(0).path("userId").asText())
        assertEquals(linhId, accepted.path("people").path(1).path("userId").asText())

        val declinedId = mapper.readTree(propose(linh, thingId, "later?", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals(HttpStatusCode.OK, minh.post("/api/proposals/$declinedId/decline").status)
        val declined = notification(linh, "proposal_declined", declinedId)
        assertEquals(thingId, declined.path("thingId").asText())
        assertEquals("Food", declined.path("topicName").asText())
        assertEquals("Pho night", declined.path("contextName").asText())
        assertEquals(minhId, declined.path("people").path(0).path("userId").asText())
        assertEquals(linhId, declined.path("people").path(1).path("userId").asText())

        val cancelledId = mapper.readTree(propose(linh, thingId, "rain check", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals(HttpStatusCode.OK, linh.post("/api/proposals/$cancelledId/cancel").status)
        val cancelled = notification(minh, "proposal_cancelled", cancelledId)
        assertEquals(thingId, cancelled.path("thingId").asText())
        assertEquals("Food", cancelled.path("topicName").asText())
        assertEquals("Pho night", cancelled.path("contextName").asText())
        assertEquals(linhId, cancelled.path("people").path(0).path("userId").asText())
        assertEquals(minhId, cancelled.path("people").path(1).path("userId").asText())

        assertEquals(HttpStatusCode.OK, linh.delete("/api/things/$thingId").status)
        val afterDelete = notification(linh, "proposal_declined", declinedId)
        assertEquals("Pho night", afterDelete.path("contextName").asText())
        assertEquals(thingId, afterDelete.path("thingId").asText())
    }

    @Test
    fun staleProposalNotificationsReconcileOnRead() = testApplication {
        var now = 1_700_000_000_000L
        val services = services({ now })
        application { module(databaseHealth = { HealthStatus(true, "saigonquest", "3") }, services) }
        val linh = createClient { install(HttpCookies) }
        val minh = createClient { install(HttpCookies) }
        register(linh, "Linh", "0905550421")
        register(minh, "Minh", "0905550422")
        val linhId = mapper.readTree(linh.get("/api/me").bodyAsText()).path("id").asText()
        val minhId = mapper.readTree(minh.get("/api/me").bodyAsText()).path("id").asText()

        val thingId = createThing(linh, "Coffee run")
        minh.post("/api/things/$thingId/interest")
        val p1 = mapper.readTree(propose(linh, thingId, "first", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals("pending", notification(minh, "proposal_received", p1).path("proposalStatus").asText())

        now += 7 * 24 * 60 * 60 * 1000L + 1
        val expiredRow = notification(minh, "proposal_received", p1)
        assertEquals("cancelled", expiredRow.path("proposalStatus").asText())
        val readResponse = minh.post("/api/notifications/${expiredRow.path("id").asText()}/read")
        assertEquals(HttpStatusCode.OK, readResponse.status)
        assertEquals("cancelled", mapper.readTree(readResponse.bodyAsText()).path("proposalStatus").asText())
        val expiredAccept = minh.post("/api/proposals/$p1/accept")
        assertEquals(HttpStatusCode.BadRequest, expiredAccept.status)
        assertEquals("proposal_expired", mapper.readTree(expiredAccept.bodyAsText()).path("error").asText())

        val p2 = mapper.readTree(propose(linh, thingId, "second", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals(HttpStatusCode.OK, linh.delete("/api/things/$thingId").status)
        assertEquals("cancelled", notification(minh, "proposal_received", p2).path("proposalStatus").asText())

        val thing2Id = createThing(linh, "Board games")
        minh.post("/api/things/$thing2Id/interest")
        val p3 = mapper.readTree(propose(linh, thing2Id, "third", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals(HttpStatusCode.OK, minh.post("/api/proposals/$p3/accept").status)
        val legacy = services.repo.insertNotification(
            NotificationRecord(
                id = "",
                userId = minhId,
                type = NotificationType.PROPOSAL_RECEIVED,
                postId = p3,
                thingId = thing2Id,
                commentId = "",
                actorId = linhId,
                actorName = "Linh",
                preview = "third",
                createdAt = now,
                proposalStatus = "",
            ),
        )
        val all = notifications(minh)
        val legacyRow = (0 until all.size()).map { all.path(it) }.first { it.path("id").asText() == legacy.id }
        assertEquals("accepted", legacyRow.path("proposalStatus").asText())

        val p4 = mapper.readTree(propose(linh, thing2Id, "fourth", listOf(minhId)).bodyAsText()).path("id").asText()
        assertEquals("pending", notification(minh, "proposal_received", p4).path("proposalStatus").asText())
    }

    private suspend fun noteMessages(client: HttpClient, chatId: String, note: String): Int {
        val messages = mapper.readTree(client.get("/api/chats/$chatId/messages").bodyAsText()).path("messages")
        return (0 until messages.size()).count { messages.path(it).path("text").asText() == note }
    }

    private suspend fun createThing(client: HttpClient, text: String): String {
        val response = client.post("/api/things") {
            contentType(ContentType.Application.Json)
            setBody("""{"text":"$text"}""")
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

    private suspend fun notifications(client: HttpClient): JsonNode =
        mapper.readTree(client.get("/api/notifications").bodyAsText()).path("notifications")

    private suspend fun notification(client: HttpClient, type: String, proposalId: String): JsonNode {
        val all = notifications(client)
        return (0 until all.size()).map { all.path(it) }
            .first { it.path("type").asText() == type && it.path("postId").asText() == proposalId }
    }

    private suspend fun hasNotification(client: HttpClient, type: String, proposalId: String): Boolean {
        val all = notifications(client)
        return (0 until all.size()).any { all.path(it).path("type").asText() == type && all.path(it).path("postId").asText() == proposalId }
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
        val uploads = UploadStore(File.createTempFile("sq-proposals", "").apply {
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
