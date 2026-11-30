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
    private val started = AtomicBoolean(false)

    fun create(actor: UserRecord, rawName: String, rawDescription: String): RoomView {
        val name = RoomNames.clean(rawName) ?: throw TownException("invalid_room")
        val description = RoomNames.cleanDescription(rawDescription) ?: throw TownException("invalid_room")
        val created = repo.insertRoom(
            RoomRecord(
                id = "",
                name = name,
                description = description,
                createdBy = actor.id,
                createdAt = clock(),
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

    fun delete(actor: UserRecord, roomId: String) {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        if (room.createdBy != actor.id) throw TownException("forbidden")
        delete(room.id)
    }

    fun delete(roomId: String) {
        val deleted = repo.deleteRoom(roomId) ?: throw TownException("not_found")
        deleted.photoPath?.let { uploads?.delete(it) }
    }

    fun list(viewerId: String?, cursor: String?, limit: Int = Limits.ROOM_PAGE_SIZE): Pair<List<RoomView>, String?> {
        val page = repo.roomsPage(cursor, limit.coerceIn(1, Limits.ROOM_PAGE_SIZE))
        return page.items.map { view(it, viewerId, Limits.ROOM_CARD_MEMBER_LIMIT) } to page.nextCursor
    }

    fun join(actor: UserRecord, roomId: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        val existingMembers = repo.roomMembers(room.id)
        if (repo.joinRoom(room.id, actor.id, clock())) {
            existingMembers.filter { it != actor.id }.forEach { userId ->
                notifyMember(userId, actor, room)
            }
        }
        return get(room.id, actor.id)
    }

    fun leave(actor: UserRecord, roomId: String): RoomView {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        repo.leaveRoom(room.id, actor.id)
        return get(room.id, actor.id)
    }

    fun startChat(actor: UserRecord, roomId: String, userIds: List<String>): ChatSummary {
        val room = repo.findRoom(roomId) ?: throw TownException("not_found")
        val allowed = repo.roomMembers(room.id).toSet()
        val selected = userIds
            .map(String::trim)
            .filter { it.isNotBlank() && it != actor.id && it in allowed }
            .distinct()
        if (selected.isEmpty()) throw TownException("no_chat_members")
        val attachment = ChatAttachment(type = "room", roomId = room.id, roomName = room.name)
        return if (selected.size == 1) {
            chats.createDirect(actor, selected.first(), "", attachment)
        } else {
            val groupName = ChatService.cleanName(room.name.take(Limits.CHAT_NAME_MAX))
                ?: room.name.take(Limits.CHAT_NAME_MAX)
            val group = chats.createGroup(actor, groupName)
            selected.forEach { memberId -> chats.addMember(actor, group.id, memberId) }
            chats.send(actor, group.id, "", emptyList(), attachment)
            chats.get(actor, group.id)
        }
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
        if (!room.photoPath.isNullOrBlank() || room.photoBlocked || !inFlight.add(room.id)) return
        val now = clock()
        val previousAttemptAt = lastPhotoAttemptAt[room.id]
        if (previousAttemptAt != null && now - previousAttemptAt < retryIntervalMs) {
            inFlight.remove(room.id)
            return
        }
        lastPhotoAttemptAt[room.id] = now
        try {
            executor.execute {
                try {
                    val latest = repo.findRoom(room.id) ?: return@execute
                    if (!latest.photoPath.isNullOrBlank() || latest.photoBlocked) return@execute
                    val jpeg = renderer.render(latest.name)
                    val path = uploads.writeRoom(jpeg)
                    if (repo.updateRoomPhoto(latest.id, path, photoBlocked = false) == null) uploads.delete(path)
                } catch (unsafe: UnsafeWantPromptException) {
                    log.warn("Room {} photo blocked by safety check: {}", room.id, unsafe.message)
                    repo.updateRoomPhoto(room.id, null, photoBlocked = true)
                } catch (error: Exception) {
                    log.warn("Room {} photo generation failed: {}", room.id, avatarFailureReason(error))
                } finally {
                    inFlight.remove(room.id)
                }
            }
        } catch (error: Exception) {
            inFlight.remove(room.id)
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

    private fun notifyMember(userId: String, actor: UserRecord, room: RoomRecord) {
        val notification = repo.insertNotification(
            NotificationRecord(
                id = "",
                userId = userId,
                type = NotificationType.ROOM_JOINED,
                postId = room.id,
                commentId = "",
                actorId = actor.id,
                actorName = actor.name,
                preview = room.name,
                createdAt = clock(),
            ),
        )
        hub.publish(userId, Jsons.write(CommentService.notificationPayload(notification)))
        pusher.notify(userId, notification)
    }

    private fun translationFields(room: RoomRecord): Map<String, String> =
        mapOf("name" to room.name, "description" to room.description)
}