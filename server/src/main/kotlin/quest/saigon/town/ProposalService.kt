package quest.saigon.town

import quest.saigon.Limits
import quest.saigon.http.Jsons

class ProposalService(
    private val repo: TownRepository,
    private val chats: ChatService,
    private val clock: () -> Long = System::currentTimeMillis,
    private val hub: NotificationHub = NotificationHub(),
    private val pusher: NotificationPusher = NoNotificationPush,
) {
    fun propose(actor: UserRecord, thingId: String, note: String, userIds: List<String>): ProposalView {
        ensureAvailable(actor)
        val thing = repo.findThing(thingId) ?: throw TownException("not_found")
        val cleanNote = cleanNote(note)
        val requested = userIds.map { it.trim() }.filter { it.isNotBlank() }.distinct().filter { it != actor.id }
        if (requested.size + 1 > Limits.PROPOSAL_PARTICIPANTS_MAX) throw TownException("proposal_full")
        val interested = repo.thingInterestedIds(thing.id).toSet()
        val recipients = requested.filter { it in interested }
        if (recipients.isEmpty()) throw TownException("no_proposal_people")
        val now = clock()
        if (repo.pendingProposalCount(actor.id, now) >= Limits.PROPOSAL_PENDING_MAX) {
            throw TownException("too_many_proposals")
        }
        val peopleNames = listOf(actor.name) + recipients.mapNotNull { repo.findUser(it)?.name }
        val topicName = thing.topicId?.let { repo.findTopic(it)?.name }.orEmpty()
        val notificationPeople = buildList {
            add(NotificationPerson(actor.id, actor.name, photoUrlFor(actor)))
            recipients.forEach { id ->
                repo.findUser(id)?.let { add(NotificationPerson(it.id, it.name, photoUrlFor(it))) }
            }
        }
        val proposal = repo.insertProposal(
            ProposalRecord(
                id = "",
                thingId = thing.id,
                senderId = actor.id,
                note = cleanNote,
                createdAt = now,
                expiresAt = now + Limits.PROPOSAL_TTL_MILLIS,
                recipients = recipients.map { ProposalRecipient(it) },
                thingText = thing.text,
            ),
        )
        recipients.forEach { userId ->
            push(
                NotificationRecord(
                    id = "",
                    userId = userId,
                    type = NotificationType.PROPOSAL_RECEIVED,
                    postId = proposal.id,
                    thingId = thing.id,
                    commentId = "",
                    actorId = actor.id,
                    actorName = actor.name,
                    preview = cleanNote.take(80),
                    createdAt = now,
                    contextName = thing.text.take(80),
                    proposalStatus = ProposalStatus.PENDING,
                    peopleNames = peopleNames,
                    topicName = topicName,
                    people = notificationPeople,
                ),
            )
        }
        return view(proposal)
    }

    fun accept(actor: UserRecord, id: String): ProposalView {
        ensureAvailable(actor)
        val proposal = live(id)
        val recipient = proposal.recipients.firstOrNull { it.userId == actor.id } ?: throw TownException("not_found")
        if (recipient.status == ProposalStatus.ACCEPTED) return view(proposal)
        if (recipient.status != ProposalStatus.PENDING) throw TownException("proposal_not_pending")
        val thing = repo.findThing(proposal.thingId) ?: throw TownException("not_found")
        val now = clock()
        val attachment = ChatAttachment(type = "thing", thingId = thing.id, thingText = thing.text)
        val sender = repo.findUser(proposal.senderId) ?: throw TownException("not_found")
        val chatId = when {
            proposal.chatId.isNotBlank() -> {
                chats.addMember(sender, proposal.chatId, actor.id)
                proposal.chatId
            }
            proposal.recipients.size + 1 == 2 -> {
                chats.createDirect(actor, proposal.senderId, proposal.note, attachment).id
            }
            else -> {
                val name = thing.text.replace('\n', ' ').take(Limits.CHAT_NAME_MAX)
                val group = chats.createGroup(actor, name)
                chats.addMember(actor, group.id, proposal.senderId)
                chats.send(actor, group.id, proposal.note, emptyList(), attachment)
                group.id
            }
        }
        val next = proposal.copy(
            chatId = chatId,
            recipients = proposal.recipients.map {
                if (it.userId == actor.id) it.copy(status = ProposalStatus.ACCEPTED, respondedAt = now) else it
            },
        )
        repo.updateProposal(next)
        repo.updateNotificationProposalState(proposal.id, ProposalStatus.ACCEPTED, userId = actor.id, chatId = chatId)
        push(
            NotificationRecord(
                id = "",
                userId = proposal.senderId,
                type = NotificationType.PROPOSAL_ACCEPTED,
                postId = proposal.id,
                thingId = thing.id,
                commentId = "",
                actorId = actor.id,
                actorName = actor.name,
                preview = proposal.note.take(80),
                createdAt = now,
                chatId = chatId,
                contextName = thing.text.take(80),
                topicName = thing.topicId?.let { repo.findTopic(it)?.name }.orEmpty(),
                people = listOf(
                    NotificationPerson(actor.id, actor.name, photoUrlFor(actor)),
                    NotificationPerson(sender.id, sender.name, photoUrlFor(sender)),
                ),
            ),
        )
        return view(next)
    }

    fun decline(actor: UserRecord, id: String): ProposalView {
        ensureAvailable(actor)
        val proposal = live(id)
        val recipient = proposal.recipients.firstOrNull { it.userId == actor.id } ?: throw TownException("not_found")
        if (recipient.status == ProposalStatus.DECLINED) return view(proposal)
        if (recipient.status != ProposalStatus.PENDING) throw TownException("proposal_not_pending")
        val now = clock()
        val next = proposal.copy(
            recipients = proposal.recipients.map {
                if (it.userId == actor.id) it.copy(status = ProposalStatus.DECLINED, respondedAt = now) else it
            },
        )
        repo.updateProposal(next)
        repo.updateNotificationProposalState(proposal.id, ProposalStatus.DECLINED, userId = actor.id)
        val thing = repo.findThing(proposal.thingId)
        val sender = repo.findUser(proposal.senderId)
        push(
            NotificationRecord(
                id = "",
                userId = proposal.senderId,
                type = NotificationType.PROPOSAL_DECLINED,
                postId = proposal.id,
                thingId = proposal.thingId,
                commentId = "",
                actorId = actor.id,
                actorName = actor.name,
                preview = proposal.note.take(80),
                createdAt = now,
                contextName = proposal.thingText.ifBlank { thing?.text.orEmpty() }.take(80),
                topicName = thing?.topicId?.let { repo.findTopic(it)?.name }.orEmpty(),
                people = listOfNotNull(
                    NotificationPerson(actor.id, actor.name, photoUrlFor(actor)),
                    sender?.let { NotificationPerson(it.id, it.name, photoUrlFor(it)) },
                ),
            ),
        )
        return view(next)
    }

    fun cancel(actor: UserRecord, id: String): ProposalView {
        ensureAvailable(actor)
        val proposal = repo.findProposal(id) ?: throw TownException("not_found")
        if (proposal.senderId != actor.id) throw TownException("not_found")
        if (proposal.cancelledAt != null) return view(proposal)
        if (proposal.chatId.isNotBlank()) throw TownException("proposal_not_pending")
        val now = clock()
        val next = proposal.copy(cancelledAt = now)
        repo.updateProposal(next)
        repo.updateNotificationProposalState(proposal.id, "cancelled")
        val thing = repo.findThing(proposal.thingId)
        val contextName = proposal.thingText.ifBlank { thing?.text.orEmpty() }.take(80)
        val topicName = thing?.topicId?.let { repo.findTopic(it)?.name }.orEmpty()
        val people = buildList {
            add(NotificationPerson(actor.id, actor.name, photoUrlFor(actor)))
            proposal.recipients.forEach { r ->
                repo.findUser(r.userId)?.let { add(NotificationPerson(it.id, it.name, photoUrlFor(it))) }
            }
        }
        proposal.recipients.filter { it.status == ProposalStatus.PENDING }.forEach { recipient ->
            push(
                NotificationRecord(
                    id = "",
                    userId = recipient.userId,
                    type = NotificationType.PROPOSAL_CANCELLED,
                    postId = proposal.id,
                    thingId = proposal.thingId,
                    commentId = "",
                    actorId = actor.id,
                    actorName = actor.name,
                    preview = proposal.note.take(80),
                    createdAt = now,
                    contextName = contextName,
                    topicName = topicName,
                    people = people,
                ),
            )
        }
        return view(next)
    }

    fun incoming(actor: UserRecord, limit: Int): List<ProposalView> =
        repo.proposalsIncoming(actor.id, clock(), limit.coerceIn(1, 50)).map(::view)

    fun outgoing(actor: UserRecord, limit: Int): List<ProposalView> =
        repo.proposalsOutgoing(actor.id, limit.coerceIn(1, 50)).map(::view)

    fun plans(actor: UserRecord, limit: Int): List<ProposalView> =
        repo.proposalPlans(actor.id, limit.coerceIn(1, 50), actor.dismissedPlans.toSet())
            .mapNotNull { proposal -> view(proposal, actor.id).takeIf { it.chatSummary != null } }

    private fun live(id: String): ProposalRecord {
        val proposal = repo.findProposal(id) ?: throw TownException("not_found")
        if (proposal.cancelledAt != null) throw TownException("proposal_cancelled")
        if (proposal.expiresAt <= clock()) throw TownException("proposal_expired")
        return proposal
    }

    private fun view(proposal: ProposalRecord, viewerId: String? = null): ProposalView {
        val sender = repo.findUser(proposal.senderId)
        val thing = repo.findThing(proposal.thingId)
        val topic = thing?.topicId?.let { repo.findTopic(it) }
        val chatSummary = if (viewerId != null && proposal.chatId.isNotBlank()) {
            repo.chatSummary(proposal.chatId, viewerId)
        } else {
            null
        }
        return ProposalView(
            proposal = proposal,
            thingText = proposal.thingText.ifBlank { thing?.text.orEmpty() },
            senderName = sender?.name.orEmpty(),
            senderPhotoPath = sender?.profilePhotoPath,
            people = proposal.recipients.mapNotNull { recipient ->
                repo.findUser(recipient.userId)?.let { user ->
                    ProposalPerson(
                        userId = user.id,
                        name = user.name,
                        photoPath = user.profilePhotoPath,
                        location = user.location,
                        status = recipient.status,
                    )
                }
            },
            chatSummary = chatSummary,
            topicName = topic?.name.orEmpty(),
            thingTranslations = thing?.translations?.takeIf { proposal.thingText.isBlank() || proposal.thingText == thing.text },
            topicTranslations = topic?.translations,
        )
    }

    private fun push(notification: NotificationRecord) {
        val stored = repo.insertNotification(notification)
        hub.publish(stored.userId, Jsons.write(CommentService.notificationPayload(stored)))
        pusher.notify(stored.userId, stored)
    }

    private fun photoUrlFor(user: UserRecord): String =
        if (user.profilePhotoPath != null) "/api/users/${user.id}/photo" else ""

    private fun cleanNote(note: String): String {
        val cleaned = note.replace("\r\n", "\n").trim()
        if (cleaned.length > Limits.PROPOSAL_NOTE_MAX) throw TownException("invalid_proposal_note")
        if (cleaned.any { it.isISOControl() && it != '\n' }) throw TownException("invalid_proposal_note")
        return cleaned
    }

    private fun ensureAvailable(actor: UserRecord) {
        if (actor.paused) throw TownException("account_paused")
    }
}
