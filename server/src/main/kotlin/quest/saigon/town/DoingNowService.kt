package quest.saigon.town

import quest.saigon.Limits
import quest.saigon.ai.DoingNowEmojiSuggester
import quest.saigon.ai.DoingNowPrompts
import quest.saigon.http.Jsons
import java.text.Normalizer
import java.util.concurrent.ConcurrentHashMap

class DoingNowService(
    private val repo: TownRepository,
    private val hub: NotificationHub,
    private val clock: () -> Long = System::currentTimeMillis,
    private val pusher: NotificationPusher = NoNotificationPush,
    private val chats: ChatService,
    private val emojiSuggester: DoingNowEmojiSuggester = DoingNowEmojiSuggester { DoingNowPrompts.FALLBACK_EMOJI },
) {
    private val shareLocks = ConcurrentHashMap<String, Any>()

    fun share(actor: UserRecord, rawName: String): DoingNowShareResult {
        ensureAvailable(actor)
        val name = cleanName(rawName) ?: throw TownException("invalid_doing_now")
        val slug = slug(name)
        val existing = repo.findDoingNowBySlug(slug)
        val (doingNow, created) = if (existing != null) {
            existing to false
        } else {
            val emoji = try {
                CommunityNames.cleanEmoji(emojiSuggester.suggest(name))
            } catch (_: Exception) {
                DoingNowPrompts.FALLBACK_EMOJI
            }
            try {
                repo.insertDoingNow(
                    DoingNowRecord(
                        id = "",
                        name = name,
                        slug = slug,
                        emoji = emoji,
                        createdAt = clock(),
                    ),
                ) to true
            } catch (error: TownException) {
                if (error.code != "doing_now_taken") throw error
                (repo.findDoingNowBySlug(slug) ?: throw error) to false
            }
        }

        repo.setDoingNowNotifications(doingNow.id, actor.id, enabled = true, joinedAt = clock())
        val current = repo.findDoingNow(doingNow.id) ?: throw TownException("not_found")
        val share = repo.insertDoingNowShare(
            DoingNowShareRecord(
                id = "",
                doingNowId = current.id,
                userId = actor.id,
                createdAt = clock(),
            ),
        )
        repo.doingNowSubscribers(current.id).filter { it != actor.id }.forEach { userId ->
            notifyMember(userId, actor, current, share.id)
        }
        return current.toShareResult(share.id, created)
    }

    fun list(viewerId: String?, cursor: String?, limit: Int, popularFirst: Boolean = true): DoingNowListPage {
        val page = repo.doingNowsPage(cursor, limit.coerceIn(1, Limits.DOING_NOW_PAGE_SIZE), popularFirst)
        return DoingNowListPage(
            doingNows = page.items.map { doingNow ->
                doingNow.toListItem(viewerId?.let { repo.doingNowNotificationsEnabled(doingNow.id, it) } ?: false)
            },
            nextCursor = page.nextCursor,
        )
    }

    fun toggleNotifications(actor: UserRecord, doingNowId: String, enabled: Boolean): DoingNowListItem {
        ensureAvailable(actor)
        val doingNow = repo.findDoingNow(doingNowId) ?: throw TownException("not_found")
        repo.setDoingNowNotifications(doingNow.id, actor.id, enabled, clock())
        val updated = repo.findDoingNow(doingNow.id) ?: throw TownException("not_found")
        return updated.toListItem(repo.doingNowNotificationsEnabled(updated.id, actor.id))
    }

    fun openGroupChat(actor: UserRecord, shareId: String): ChatSummary = synchronized(shareLocks.computeIfAbsent(shareId) { Any() }) {
        ensureAvailable(actor)
        val share = repo.findDoingNowShare(shareId) ?: throw TownException("not_found")
        val doingNow = repo.findDoingNow(share.doingNowId) ?: throw TownException("not_found")
        val existingChatId = repo.findDoingNowShare(shareId)?.chatId
        val chatId = existingChatId?.takeIf { repo.findChat(it) != null } ?: run {
            val name = ChatService.cleanName(doingNow.name.take(Limits.CHAT_NAME_MAX))
                ?: doingNow.name.take(Limits.CHAT_NAME_MAX)
            val createdChat = chats.createGroup(actor, name)
            val savedShare = repo.updateDoingNowShareChat(shareId, createdChat.id) ?: throw TownException("not_found")
            savedShare.chatId ?: createdChat.id
        }
        chats.joinDoingNowGroup(actor, chatId, share.userId)
    }

    fun delete(doingNowId: String) {
        repo.deleteDoingNow(doingNowId) ?: throw TownException("not_found")
    }

    private fun notifyMember(userId: String, actor: UserRecord, doingNow: DoingNowRecord, shareId: String) {
        val notification = repo.insertNotification(
            NotificationRecord(
                id = "",
                userId = userId,
                type = NotificationType.DOING_NOW,
                postId = shareId,
                commentId = "",
                actorId = actor.id,
                actorName = actor.name,
                preview = doingNow.name,
                createdAt = clock(),
            ),
        )
        hub.publish(userId, Jsons.write(CommentService.notificationPayload(notification)))
        pusher.notify(userId, notification)
    }

    private fun ensureAvailable(actor: UserRecord) {
        if (actor.paused) throw TownException("account_paused")
    }

    private fun cleanName(raw: String): String? {
        val name = raw.trim().replace(Regex("\\s+"), " ")
        if (name.length !in 1..Limits.DOING_NOW_NAME_MAX || name.any(Char::isISOControl)) return null
        return name
    }

    private fun slug(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .lowercase()

    private fun DoingNowRecord.toListItem(notificationsEnabled: Boolean) = DoingNowListItem(
        id = id,
        name = name,
        emoji = emoji,
        memberCount = memberCount,
        totalJoins = totalJoins,
        notificationsEnabled = notificationsEnabled,
    )

    private fun DoingNowRecord.toShareResult(shareId: String, created: Boolean) = DoingNowShareResult(
        id = id,
        name = name,
        emoji = emoji,
        memberCount = memberCount,
        totalJoins = totalJoins,
        shareId = shareId,
        created = created,
    )
}