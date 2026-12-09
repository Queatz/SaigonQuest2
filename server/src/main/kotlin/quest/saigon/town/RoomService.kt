package quest.saigon.town

import org.slf4j.LoggerFactory
import quest.saigon.Limits
import quest.saigon.ai.UnsafeWantPromptException
import quest.saigon.ai.WantPhotoRenderer
import quest.saigon.http.Jsons
import quest.saigon.media.UploadStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

internal fun roomMembershipKey(roomId: String, userId: String) = "${roomId}_$userId"

object RoomNames {
    fun clean(raw: String): String? {
        val name = raw.trim().replace(Regex("\\s+"), " ")
        if (name.length !in 1..Limits.ROOM_NAME_MAX || name.any { it.isISOControl() }) return null
        return name
    }

    fun cleanDescription(raw: String): String? {
        val description = raw.trim()
        if (description.length > Limits.ROOM_DESCRIPTION_MAX) return null
        if (description.any { it.isISOControl() && it !in listOf('\n', '\r', '\t') }) return null
        return description
    }
}

object RoomActions {
    fun clean(raw: String): String? {
        val text = raw.trim().replace(Regex("\\s+"), " ")
        if (text.length !in 1..Limits.ROOM_ACTION_TEXT_MAX || text.any { it.isISOControl() }) return null
        return text
    }
}

class RoomService(
    private val repo: TownRepository,
    private val chats: ChatService,
    private val uploads: UploadStore? = null,
    private val renderer: WantPhotoRenderer? = null,
    private val configured: Boolean = false,
    private val executor: Executor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "room-photo").apply { isDaemon = true }
    },
    private val retryIntervalMs: Long = 2 * 60_000L,
    private val translations: TranslationService = TranslationService(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val hub: NotificationHub = NotificationHub(),
    private val pusher: NotificationPusher = NoNotificationPush,
) {
    private val log = LoggerFactory.getLogger(RoomService::class.java)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val lastPhotoAttemptAt = ConcurrentHashMap<String, Long>()
    private val photoVersions = ConcurrentHashMap<String, Long>()
    private val started = AtomicBoolean(false)

    fun create(
        actor: UserRecord,
        rawName: String,
        rawDescription: String,
        locationName: String = "",
        placeId: String? = null,
        locationId: String? = null,
    ): RoomView {
        val name = RoomNames.clean(rawName) ?: throw TownException("invalid_room")
        val description = RoomNames.cleanDescription(rawDescription) ?: throw TownException("invalid_room")
        val created = repo.insertRoom(
            RoomRecord(
                id = "",
                name = name,
                description = description,
                createdBy = actor.id,
                createdAt = clock(),
                locationName = locationName.trim(),
                placeId = placeId?.takeIf { it.isNotBlank() },
                locationId = locationId?.takeIf { it.isNotBlank() },
            ),
        )
        repo.joinRoom(created.id, actor.id, clock())
        val saved = repo.findRoom(created.id) ?: created
        enqueuePhoto(saved)
        return view(saved, actor.id, Limits.ROOM_SCREEN_MEMBER_LIMIT)
    }

    fun get(roomId: String, viewerId: String?): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        return view(room, viewerId, Limits.ROOM_SCREEN_MEMBER_LIMIT)
    }

    fun mine(userId: String): List<RoomView> = repo.roomsCreatedBy(userId).map { view(it, userId, Limits.ROOM_CARD_MEMBER_LIMIT) }

    fun shared(viewerId: String, otherUserId: String): List<RoomView> =
        repo.roomsForMember(otherUserId)
            .filter { repo.isRoomMember(it.id, viewerId) }
            .take(10)
            .map { view(it, viewerId, Limits.ROOM_CARD_MEMBER_LIMIT) }

    fun delete(actor: UserRecord, roomId: String) {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (room.createdBy != actor.id) throw TownException("forbidden")
        delete(room.id)
    }

    fun edit(actor: UserRecord, roomId: String, rawName: String, rawDescription: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (room.createdBy != actor.id) throw TownException("forbidden")
        val name = RoomNames.clean(rawName) ?: throw TownException("invalid_room")
        val description = RoomNames.cleanDescription(rawDescription) ?: throw TownException("invalid_room")
        val updated = repo.updateRoom(
            room.copy(
                name = name,
                description = description,
                photoPath = null,
                photoBlocked = false,
                translations = null,
            ),
        ) ?: throw TownException("not_found")
        room.photoPath?.let { uploads?.delete(it) }
        val previousVersion = photoVersions[roomId] ?: 0L
        photoVersions[roomId] = previousVersion + 1L
        lastPhotoAttemptAt.remove(photoFlightKey(roomId, previousVersion))
        enqueuePhoto(updated)
        return view(updated, actor.id, Limits.ROOM_SCREEN_MEMBER_LIMIT)
    }

    fun delete(roomId: String) {
        val deleted = repo.deleteRoom(roomId) ?: throw TownException("not_found")
        deleted.photoPath?.let { uploads?.delete(it) }
    }

    fun list(
        viewerId: String?,
        cursor: String?,
        limit: Int = Limits.ROOM_PAGE_SIZE,
        locationName: String? = null,
        placeId: String? = null,
        locationId: String? = null,
    ): Pair<List<RoomView>, String?> {
        val pageLimit = limit.coerceIn(1, Limits.ROOM_PAGE_SIZE)
        val page = if (!locationName.isNullOrBlank() || !placeId.isNullOrBlank() || !locationId.isNullOrBlank()) {
            repo.roomsForLocation(locationName.orEmpty(), placeId, locationId, cursor, pageLimit)
        } else {
            repo.roomsPage(cursor, pageLimit)
        }
        return page.items.map { view(it, viewerId, Limits.ROOM_CARD_MEMBER_LIMIT) } to page.nextCursor
    }

    fun join(actor: UserRecord, roomId: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        val existingMembers = repo.roomMembers(room.id)
        if (repo.joinRoom(room.id, actor.id, clock())) {
            existingMembers.filter { it != actor.id }.forEach { userId ->
                notifyMember(userId, actor, room)
            }
            FriendNotifications.notifyFollowers(
                repo, hub, pusher, clock, actor,
                NotificationType.FRIEND_ROOM_JOINED,
                room.id,
                room.name,
                contextName = room.name,
                excludedUserIds = existingMembers.toSet(),
            )
        }
        return get(room.id, actor.id)
    }

    fun say(actor: UserRecord, roomId: String, rawText: String) {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (!repo.isRoomMember(room.id, actor.id)) throw TownException("forbidden")
        val text = rawText.replace("\r\n", "\n").trim()
        if (text.isEmpty() || text.length > Limits.ROOM_MESSAGE_MAX || text.any { it.isISOControl() && it !in listOf('\n', '\t') }) {
            throw TownException("invalid_room_message")
        }
        FriendNotifications.notifyUsers(
            repo = repo,
            hub = hub,
            pusher = pusher,
            clock = clock,
            recipients = repo.roomMembers(room.id),
            actor = actor,
            type = NotificationType.ROOM_MESSAGE,
            postId = room.id,
            preview = "${actor.name}: $text",
            contextName = room.name,
        )
    }

    fun leave(actor: UserRecord, roomId: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        repo.leaveRoom(room.id, actor.id)
        return get(room.id, actor.id)
    }

    fun changeMemberName(actor: UserRecord, roomId: String, rawName: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (!repo.isRoomMember(room.id, actor.id)) throw TownException("forbidden")
        val name = rawName.trim().replace(Regex("\\s+"), " ").takeIf { it.isNotBlank() }
        if (name != null && name.length > Limits.ROOM_MEMBER_NAME_MAX) throw TownException("invalid_room_member_name")
        if (!repo.updateRoomMemberName(room.id, actor.id, name)) throw TownException("forbidden")
        return get(room.id, actor.id)
    }

    fun startChat(actor: UserRecord, roomId: String, userIds: List<String>, actionIds: List<String> = emptyList()): ChatSummary {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        val allowed = repo.roomMembers(room.id).toSet()
        val selected = userIds
            .map(String::trim)
            .filter { it.isNotBlank() && it != actor.id && it in allowed }
            .distinct()
        if (selected.isEmpty()) throw TownException("no_chat_members")
        val selectedActionTexts = repo.roomActions(room.id)
            .filter { it.id in actionIds }
            .joinToString("\n") { "• ${it.text}" }
            .let { ChatService.cleanMessage(it) ?: throw TownException("invalid_chat_message") }
        val attachment = ChatAttachment(type = "room", roomId = room.id, roomName = room.name)
        return if (selected.size == 1) {
            chats.createDirect(actor, selected.first(), selectedActionTexts, attachment)
        } else {
            val groupName = ChatService.cleanName(room.name.take(Limits.CHAT_NAME_MAX))
                ?: room.name.take(Limits.CHAT_NAME_MAX)
            val group = chats.createGroup(actor, groupName)
            selected.forEach { memberId -> chats.addMember(actor, group.id, memberId) }
            chats.send(actor, group.id, selectedActionTexts, emptyList(), attachment)
            chats.get(actor, group.id)
        }
    }

    fun addAction(actor: UserRecord, roomId: String, rawText: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (room.createdBy != actor.id) throw TownException("forbidden")
        val text = RoomActions.clean(rawText) ?: throw TownException("invalid_room_action")
        if (repo.roomActions(roomId).size >= Limits.ROOM_ACTION_LIMIT) throw TownException("room_actions_full")
        val action = repo.insertRoomAction(RoomActionRecord(id = "", roomId = roomId, text = text, createdAt = clock()))
        repo.roomMembers(room.id).filter { it != actor.id }.forEach { userId ->
            notifyMember(
                userId = userId,
                actor = actor,
                room = room,
                type = NotificationType.ROOM_ACTION,
                actorName = room.name,
                preview = action.text,
            )
        }
        return get(roomId, actor.id)
    }

    fun editAction(actor: UserRecord, roomId: String, actionId: String, rawText: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (room.createdBy != actor.id) throw TownException("forbidden")
        val action = repo.findRoomAction(actionId)?.takeIf { it.roomId == roomId } ?: throw TownException("not_found")
        val text = RoomActions.clean(rawText) ?: throw TownException("invalid_room_action")
        repo.updateRoomAction(action.copy(text = text, translations = null)) ?: throw TownException("not_found")
        return get(roomId, actor.id)
    }

    fun deleteAction(actor: UserRecord, roomId: String, actionId: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (room.createdBy != actor.id) throw TownException("forbidden")
        val action = repo.findRoomAction(actionId)?.takeIf { it.roomId == roomId } ?: throw TownException("not_found")
        repo.deleteRoomAction(action.id) ?: throw TownException("not_found")
        return get(roomId, actor.id)
    }

    fun retryMissingPhotos() {
        if (!configured || renderer == null || uploads == null) return
        repo.roomsWithoutPhoto().forEach(::enqueuePhoto)
    }

    fun start() {
        if (!started.compareAndSet(false, true)) return
        Thread({
            while (true) {
                try {
                    retryMissingPhotos()
                } catch (_: Exception) {
                }
                try {
                    Thread.sleep(retryIntervalMs)
                } catch (_: InterruptedException) {
                    return@Thread
                }
            }
        }, "room-photo-retry").apply { isDaemon = true }.start()
    }

    fun enqueuePhoto(room: RoomRecord) {
        if (!configured || renderer == null || uploads == null) return
        val version = photoVersions[room.id] ?: 0L
        val flightKey = photoFlightKey(room.id, version)
        if (!room.photoPath.isNullOrBlank() || room.photoBlocked || !inFlight.add(flightKey)) return
        val now = clock()
        val previousAttemptAt = lastPhotoAttemptAt[flightKey]
        if (previousAttemptAt != null && now - previousAttemptAt < retryIntervalMs) {
            inFlight.remove(flightKey)
            return
        }
        lastPhotoAttemptAt[flightKey] = now
        try {
            executor.execute {
                try {
                    val latest = repo.findRoom(room.id) ?: return@execute
                    if ((photoVersions[room.id] ?: 0L) != version) return@execute
                    if (!latest.photoPath.isNullOrBlank() || latest.photoBlocked) return@execute
                    val jpeg = renderer.render(latest.name)
                    val path = uploads.writeRoom(jpeg)
                    val current = repo.findRoom(latest.id)
                    if ((photoVersions[room.id] ?: 0L) != version || current == null || !current.photoPath.isNullOrBlank()) {
                        uploads.delete(path)
                    } else if (repo.updateRoomPhoto(latest.id, path, photoBlocked = false) == null) {
                        uploads.delete(path)
                    }
                } catch (unsafe: UnsafeWantPromptException) {
                    log.warn("Room {} photo blocked by safety check: {}", room.id, unsafe.message)
                    if ((photoVersions[room.id] ?: 0L) == version) {
                        repo.updateRoomPhoto(room.id, null, photoBlocked = true)
                    }
                } catch (error: Exception) {
                    log.warn("Room {} photo generation failed: {}", room.id, avatarFailureReason(error))
                } finally {
                    inFlight.remove(flightKey)
                }
            }
        } catch (error: Exception) {
            inFlight.remove(flightKey)
            log.warn("Room {} photo scheduling failed: {}", room.id, error.message)
        }
    }

    private fun view(room: RoomRecord, viewerId: String?, memberLimit: Int): RoomView {
        enqueuePhoto(room)
        val translated = ensureTranslations(room)
        val joinedUserId = viewerId?.takeIf { repo.isRoomMember(room.id, it) }
        val joined = joinedUserId != null
        val members = repo.roomPeople(room.id, memberLimit)
        val visibleMembers = if (
            joinedUserId != null && memberLimit >= Limits.ROOM_SCREEN_MEMBER_LIMIT && members.none { it.id == joinedUserId }
        ) {
            val user = repo.findUser(joinedUserId)
            if (user == null) {
                members
            } else {
                members.take((memberLimit - 1).coerceAtLeast(0)) + RoomMemberView(
                    id = user.id,
                    name = user.name,
                    profilePhotoPath = user.profilePhotoPath,
                    location = user.location,
                    intro = user.intro,
                    joinedAt = room.createdAt,
                )
            }
        } else {
            members
        }
        return RoomView(
            room = translated,
            joined = joined,
            members = visibleMembers,
            actions = repo.roomActions(room.id).map(::ensureActionTranslations),
        )
    }

    private fun ensureTranslations(room: RoomRecord): RoomRecord {
        val fields = translationFields(room)
        val blob = translations.ensure(
            id = "room:${room.id}",
            fields = fields,
            current = room.translations,
            persist = { next ->
                val live = repo.findRoom(room.id) ?: return@ensure
                if (TranslationService.sourceHash(translationFields(live)) != next.sourceHash) return@ensure
                if (live.translations?.let {
                        it.sourceHash == next.sourceHash && it.status == TranslationService.STATUS_READY
                    } == true
                ) {
                    return@ensure
                }
                repo.updateRoom(live.copy(translations = next))
            },
            maxLengths = mapOf(
                "name" to Limits.ROOM_NAME_MAX,
                "description" to Limits.ROOM_DESCRIPTION_MAX,
            ),
        )
        return if (blob == null || blob == room.translations) room else room.copy(translations = blob)
    }

    private fun ensureActionTranslations(action: RoomActionRecord): RoomActionRecord {
        val fields = mapOf("text" to action.text)
        val blob = translations.ensure(
            id = "room-action:${action.id}",
            fields = fields,
            current = action.translations,
            persist = { next ->
                val live = repo.findRoomAction(action.id) ?: return@ensure
                if (TranslationService.sourceHash(mapOf("text" to live.text)) != next.sourceHash) return@ensure
                if (live.translations?.let {
                        it.sourceHash == next.sourceHash && it.status == TranslationService.STATUS_READY
                    } == true
                ) {
                    return@ensure
                }
                repo.updateRoomAction(live.copy(translations = next))
            },
            maxLengths = mapOf("text" to Limits.ROOM_ACTION_TEXT_MAX),
        )
        return if (blob == null || blob == action.translations) action else action.copy(translations = blob)
    }

    private fun notifyMember(
        userId: String,
        actor: UserRecord,
        room: RoomRecord,
        type: String = NotificationType.ROOM_JOINED,
        actorName: String = actor.name,
        preview: String = room.name,
    ) {
        val notification = repo.insertNotification(
            NotificationRecord(
                id = "",
                userId = userId,
                type = type,
                postId = room.id,
                commentId = "",
                actorId = actor.id,
                actorName = actorName,
                preview = preview,
                createdAt = clock(),
            ),
        )
        hub.publish(userId, Jsons.write(CommentService.notificationPayload(notification)))
        pusher.notify(userId, notification)
    }

    private fun translationFields(room: RoomRecord): Map<String, String> =
        mapOf("name" to room.name, "description" to room.description)

    private fun photoFlightKey(roomId: String, version: Long) = "$roomId:$version"
}