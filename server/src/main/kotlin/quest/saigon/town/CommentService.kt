package quest.saigon.town

import quest.saigon.Limits
import quest.saigon.http.Jsons

class CommentService(
    private val repo: TownRepository,
    private val hub: NotificationHub,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pusher: NotificationPusher = NoNotificationPush,
) {
    fun add(actor: UserRecord, postId: String, text: String, replyToId: String?): CommentItem {
        val post = repo.findPost(postId) ?: throw TownException("not_found")
        val cleaned = cleanComment(text) ?: throw TownException("invalid_comment")
        val parent = replyToId?.takeIf { it.isNotBlank() }?.let { id ->
            val found = repo.findComment(id) ?: throw TownException("not_found")
            if (found.postId != postId) throw TownException("not_found")
            found
        }
        val stored = repo.insertComment(
            CommentRecord(
                id = "",
                postId = post.id,
                userId = actor.id,
                text = cleaned,
                replyToId = parent?.id,
                createdAt = clock(),
            ),
        )
        val item = repo.commentItem(stored.id) ?: throw TownException("not_found")
        notifyAbout(post, actor, item, parent)
        return item
    }

    fun remove(actor: UserRecord, commentId: String) {
        val comment = repo.findComment(commentId) ?: throw TownException("not_found")
        remove(actor, comment.postId, commentId)
    }

    fun remove(actor: UserRecord, postId: String, commentId: String) {
        val post = repo.findPost(postId) ?: throw TownException("not_found")
        val comment = repo.findComment(commentId) ?: throw TownException("not_found")
        if (comment.postId != post.id) throw TownException("not_found")
        val admin = repo.findAdmin(actor.id) != null
        if (actor.id != comment.userId && actor.id != post.userId && !admin) throw TownException("not_found")
        repo.deleteComment(comment.id)
    }

    private fun notifyAbout(post: PostRecord, actor: UserRecord, item: CommentItem, parent: CommentRecord?) {
        val notified = mutableSetOf<String>()
        if (parent != null && parent.userId != actor.id) {
            push(parent.userId, NotificationType.COMMENT_REPLY, actor, item)
            notified += parent.userId
        }
        if (post.userId != actor.id && post.userId !in notified) {
            push(post.userId, NotificationType.POST_COMMENT, actor, item)
            notified += post.userId
        }
        repo.armedWatchers(post.id).forEach { userId ->
            if (userId != actor.id) {
                if (userId !in notified) {
                    push(userId, NotificationType.THREAD_COMMENT, actor, item)
                    notified += userId
                }
                repo.disarmCommentWatch(post.id, userId)
            }
        }
        repo.armCommentWatch(post.id, actor.id)
        FriendNotifications.notifyFollowers(
            repo = repo,
            hub = hub,
            pusher = pusher,
            clock = clock,
            actor = actor,
            type = NotificationType.FRIEND_POST_COMMENT,
            postId = post.id,
            preview = item.text.take(80),
            contextName = post.message.take(80),
            excludedUserIds = notified,
            onlyIfNotCommented = true,
        )
    }

    private fun push(userId: String, type: String, actor: UserRecord, item: CommentItem) {
        val notification = repo.insertNotification(
            NotificationRecord(
                id = "",
                userId = userId,
                type = type,
                postId = item.postId,
                commentId = item.id,
                actorId = actor.id,
                actorName = actor.name,
                preview = item.text.take(80),
                createdAt = item.createdAt,
            ),
        )
        hub.publish(userId, Jsons.write(notificationPayload(notification)))
        pusher.notify(userId, notification)
    }

    companion object {
        fun cleanComment(raw: String): String? {
            val text = raw.replace("\r\n", "\n").trim()
            if (text.length !in 1..Limits.COMMENT_MAX) return null
            if (text.any { it.isISOControl() && it != '\n' }) return null
            return text
        }

        fun notificationPayload(item: NotificationRecord) = mapOf(
            "id" to item.id,
            "type" to item.type,
            "postId" to item.postId,
            "thingId" to item.thingId,
            "commentId" to item.commentId,
            "chatId" to item.chatId,
            "actorId" to item.actorId,
            "actorName" to item.actorName,
            "preview" to item.preview,
            "contextName" to item.contextName,
            "proposalStatus" to item.proposalStatus,
            "peopleNames" to item.peopleNames,
            "topicName" to item.topicName,
            "people" to item.people.map { mapOf("userId" to it.userId, "name" to it.name, "photoUrl" to it.photoUrl) },
            "createdAt" to item.createdAt,
            "read" to (item.readAt != null),
        )

        // Pending/blank status is derived at read time: lazy expiry and the thing-delete cascade never rewrite notifications.
        fun notificationPayload(item: NotificationRecord, repo: TownRepository, now: Long) =
            notificationPayload(item.copy(proposalStatus = effectiveProposalStatus(item, repo, now)))

        private fun effectiveProposalStatus(item: NotificationRecord, repo: TownRepository, now: Long): String {
            if (item.type != NotificationType.PROPOSAL_RECEIVED) return item.proposalStatus
            if (item.proposalStatus.isNotBlank() && item.proposalStatus != ProposalStatus.PENDING) return item.proposalStatus
            val proposal = repo.findProposal(item.postId) ?: return "cancelled"
            if (proposal.cancelledAt != null) return "cancelled"
            val recipient = proposal.recipients.firstOrNull { it.userId == item.userId }
            if (recipient != null && recipient.status != ProposalStatus.PENDING) return recipient.status
            if (proposal.expiresAt <= now) return "cancelled"
            return ProposalStatus.PENDING
        }
    }
}
