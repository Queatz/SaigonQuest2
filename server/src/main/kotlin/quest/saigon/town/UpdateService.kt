package quest.saigon.town

import quest.saigon.Limits
import quest.saigon.http.Jsons

class UpdateService(
    private val repo: TownRepository,
    private val hub: NotificationHub,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pusher: NotificationPusher = NoNotificationPush,
) {
    fun list(targetType: String, targetKey: String): UpdatePage {
        ensureTargetExists(targetType, targetKey)
        return repo.updatesFor(targetType, targetKey, Limits.UPDATE_PAGE_SIZE)
    }

    fun add(actor: UserRecord, targetType: String, targetKey: String, rawText: String): UpdateItem {
        ensureTargetExists(targetType, targetKey)
        val text = cleanUpdate(rawText) ?: throw TownException("invalid_update")
        val stored = repo.insertUpdate(
            UpdateRecord(
                id = "",
                targetType = targetType,
                targetKey = targetKey,
                userId = actor.id,
                text = text,
                createdAt = clock(),
            ),
        )
        val item = UpdateItem(
            id = stored.id,
            targetType = stored.targetType,
            targetKey = stored.targetKey,
            userId = actor.id,
            authorName = actor.name,
            authorPhotoPath = actor.profilePhotoPath,
            text = stored.text,
            createdAt = stored.createdAt,
        )
        notifyRelatedUsers(actor, item)
        return item
    }

    fun addLocation(
        actor: UserRecord,
        locationName: String,
        placeId: String?,
        locationId: String?,
        text: String,
    ): UpdateItem {
        val name = locationName.trim().takeIf { it.isNotEmpty() && it.length <= Limits.LOCATION_MAX }
            ?: throw TownException("invalid_location")
        val targetKey = locationIdentityKey(name, placeId, locationId)
        return add(actor, UpdateTargetType.LOCATION, targetKey, text)
    }

    private fun ensureTargetExists(targetType: String, targetKey: String) {
        if (targetKey.isBlank()) throw TownException("not_found")
        when (targetType) {
            UpdateTargetType.ACTIVITY -> if (repo.findActivity(targetKey) == null) throw TownException("not_found")
            UpdateTargetType.WANT -> if (repo.findWant(targetKey) == null) throw TownException("not_found")
            UpdateTargetType.LOCATION -> Unit
            else -> throw TownException("not_found")
        }
    }

    private fun notifyRelatedUsers(actor: UserRecord, item: UpdateItem) {
        val type = when (item.targetType) {
            UpdateTargetType.ACTIVITY -> NotificationType.ACTIVITY_UPDATE
            UpdateTargetType.WANT -> NotificationType.WANT_UPDATE
            else -> return
        }
        val recipients = when (item.targetType) {
            UpdateTargetType.ACTIVITY -> repo.activityInterestedIds(item.targetKey)
            UpdateTargetType.WANT -> repo.wantMembers(item.targetKey)
            else -> emptyList()
        }
        val notified = recipients.filter { it != actor.id }.toSet()
        notified.forEach { userId ->
            val notification = repo.insertNotification(
                NotificationRecord(
                    id = "",
                    userId = userId,
                    type = type,
                    postId = item.targetKey,
                    commentId = "",
                    actorId = actor.id,
                    actorName = actor.name,
                    preview = item.text.take(Limits.MESSAGE_PREVIEW),
                    createdAt = item.createdAt,
                ),
            )
            hub.publish(userId, Jsons.write(CommentService.notificationPayload(notification)))
            pusher.notify(userId, notification)
        }
        val contextName = when (item.targetType) {
            UpdateTargetType.ACTIVITY -> repo.findActivity(item.targetKey)?.name.orEmpty()
            UpdateTargetType.WANT -> repo.findWant(item.targetKey)?.name.orEmpty()
            else -> ""
        }
        FriendNotifications.notifyFollowers(
            repo = repo, hub = hub, pusher = pusher, clock = clock, actor = actor,
            type = when (item.targetType) {
                UpdateTargetType.ACTIVITY -> NotificationType.FRIEND_ACTIVITY_UPDATE
                UpdateTargetType.WANT -> NotificationType.FRIEND_WANT_UPDATE
                else -> NotificationType.FRIEND_UPDATE
            },
            postId = item.targetKey,
            preview = item.text.take(Limits.MESSAGE_PREVIEW),
            contextName = contextName,
            excludedUserIds = notified,
        )
    }

    companion object {
        fun cleanUpdate(raw: String): String? {
            val text = raw.replace("\r\n", "\n").trim()
            if (text.length !in 1..Limits.UPDATE_MAX) return null
            if (text.any { it.isISOControl() && it != '\n' }) return null
            return text
        }
    }
}