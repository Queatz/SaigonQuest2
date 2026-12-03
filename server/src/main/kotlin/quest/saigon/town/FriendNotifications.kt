package quest.saigon.town

import quest.saigon.http.Jsons

class FriendsService(private val repo: TownRepository) {
    fun add(actor: UserRecord, targetId: String) {
        if (actor.id == targetId) throw TownException("cannot_friend_self")
        if (repo.findUser(targetId) == null) throw TownException("not_found")
        repo.addFriend(actor.id, targetId)
    }

    fun remove(actor: UserRecord, targetId: String) {
        if (actor.id == targetId) throw TownException("not_found")
        if (repo.findUser(targetId) == null) throw TownException("not_found")
        repo.removeFriend(actor.id, targetId)
    }
}

object FriendNotifications {
    fun notifyFollowers(
        repo: TownRepository,
        hub: NotificationHub,
        pusher: NotificationPusher,
        clock: () -> Long,
        actor: UserRecord,
        type: String,
        postId: String,
        preview: String,
        contextName: String = "",
        excludedUserIds: Set<String> = emptySet(),
        onlyIfNotCommented: Boolean = false,
    ) = notifyUsers(
        repo = repo,
        hub = hub,
        pusher = pusher,
        clock = clock,
        recipients = repo.followersOf(actor.id),
        actor = actor,
        type = type,
        postId = postId,
        preview = preview,
        contextName = contextName,
        excludedUserIds = excludedUserIds,
        onlyIfNotCommented = onlyIfNotCommented,
    )

    fun notifyUsers(
        repo: TownRepository,
        hub: NotificationHub,
        pusher: NotificationPusher,
        clock: () -> Long,
        recipients: Iterable<String>,
        actor: UserRecord,
        type: String,
        postId: String,
        preview: String,
        contextName: String = "",
        excludedUserIds: Set<String> = emptySet(),
        onlyIfNotCommented: Boolean = false,
    ) {
        recipients.asSequence()
            .filter { it != actor.id && it !in excludedUserIds }
            .distinct()
            .filterNot { onlyIfNotCommented && repo.hasCommented(postId, it) }
            .forEach { userId ->
                val notification = repo.insertNotification(
                    NotificationRecord(
                        id = "",
                        userId = userId,
                        type = type,
                        postId = postId,
                        commentId = "",
                        actorId = actor.id,
                        actorName = actor.name,
                        preview = preview,
                        createdAt = clock(),
                        contextName = contextName,
                    ),
                )
                hub.publish(userId, Jsons.write(CommentService.notificationPayload(notification)))
                pusher.notify(userId, notification)
            }
    }
}