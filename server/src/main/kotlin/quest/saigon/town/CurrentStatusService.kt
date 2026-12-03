package quest.saigon.town

import quest.saigon.CurrentStatusDuration
import quest.saigon.Limits
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

class CurrentStatusService(
    private val repo: TownRepository,
    private val chats: ChatService,
    private val clock: () -> Long = System::currentTimeMillis,
    private val translations: TranslationService = TranslationService(),
    private val hub: NotificationHub = NotificationHub(),
    private val pusher: NotificationPusher = NoNotificationPush,
) {
    fun list(): List<CurrentStatusView> = repo.currentStatuses(clock(), FEED_LIMIT).map(::ensureTranslations)

    fun mine(actor: UserRecord): List<CurrentStatusView> = repo.currentStatusesForUser(actor.id, clock()).map(::ensureTranslations)

    fun create(actor: UserRecord, rawText: String, rawDuration: String?): CurrentStatusView {
        ensureAvailable(actor)
        val text = cleanText(rawText) ?: throw TownException("invalid_status")
        val duration = rawDuration?.takeIf { it.isNotBlank() } ?: CurrentStatusDuration.LONG_TERM
        if (duration !in CurrentStatusDuration.ALL) throw TownException("invalid_status_duration")
        val now = clock()
        val record = repo.insertCurrentStatus(
            CurrentStatusRecord(
                id = "",
                userId = actor.id,
                text = text,
                createdAt = now,
                expiresAt = expiryAt(now, duration),
            ),
        )
        FriendNotifications.notifyFollowers(
            repo = repo, hub = hub, pusher = pusher, clock = clock, actor = actor,
            type = NotificationType.FRIEND_STATUS_SHARED,
            postId = record.id,
            preview = text.take(80),
            contextName = text.take(80),
        )
        return ensureTranslations(record.view(actor))
    }

    fun delete(actor: UserRecord, statusId: String) {
        val status = repo.findCurrentStatus(statusId) ?: throw TownException("not_found")
        if (status.userId != actor.id) throw TownException("not_found")
        if (repo.deleteCurrentStatus(statusId) == null) throw TownException("not_found")
    }

    fun message(actor: UserRecord, statusId: String, rawText: String): ChatSummary {
        ensureAvailable(actor)
        val status = repo.findCurrentStatus(statusId) ?: throw TownException("not_found")
        if (status.userId == actor.id || status.expiresAt?.let { it <= clock() } == true) {
            throw TownException("not_found")
        }
        val text = ChatService.cleanMessage(rawText) ?: throw TownException("invalid_chat_message")
        if (repo.findDirectChat(actor.id, status.userId) == null && text.isBlank()) {
            throw TownException("invalid_chat_message")
        }
        return chats.createDirect(
            actor,
            status.userId,
            text,
            ChatAttachment(type = "status", statusId = status.id, statusText = status.text),
        )
    }

    private fun ensureAvailable(actor: UserRecord) {
        if (actor.paused) throw TownException("account_paused")
    }

    private fun cleanText(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.length > Limits.STATUS_TEXT_MAX) return null
        if (text.any(Char::isISOControl)) return null
        return text
    }

    private fun expiryAt(now: Long, duration: String): Long? {
        if (duration == CurrentStatusDuration.LONG_TERM) return null
        val today = Instant.ofEpochMilli(now).atZone(SaigonDays.ZONE).toLocalDate()
        val expiresOn = when (duration) {
            CurrentStatusDuration.TODAY -> today.plusDays(1)
            CurrentStatusDuration.WEEK -> today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
            CurrentStatusDuration.MONTH -> today.withDayOfMonth(1).plusMonths(1)
            CurrentStatusDuration.YEAR -> LocalDate.of(today.year + 1, 1, 1)
            else -> throw TownException("invalid_status_duration")
        }
        return expiresOn.atStartOfDay(SaigonDays.ZONE).toInstant().toEpochMilli()
    }

    private fun CurrentStatusRecord.view(user: UserRecord) = CurrentStatusView(
        id = id,
        userId = user.id,
        userName = user.name,
        profilePhotoPath = user.profilePhotoPath,
        text = text,
        createdAt = createdAt,
        expiresAt = expiresAt,
        translations = translations,
    )

    private fun ensureTranslations(status: CurrentStatusView): CurrentStatusView {
        val fields = mapOf("text" to status.text)
        val blob = translations.ensure(
            id = "status:${status.id}",
            fields = fields,
            current = status.translations,
            persist = { next ->
                val live = repo.findCurrentStatus(status.id) ?: return@ensure
                if (TranslationService.sourceHash(mapOf("text" to live.text)) != next.sourceHash) return@ensure
                if (live.translations?.let {
                        it.sourceHash == next.sourceHash && it.status == TranslationService.STATUS_READY
                    } == true
                ) {
                    return@ensure
                }
                repo.updateCurrentStatus(live.copy(translations = next))
            },
            maxLengths = mapOf("text" to Limits.STATUS_TEXT_MAX),
        )
        return if (blob == null || blob == status.translations) status else status.copy(translations = blob)
    }

    companion object {
        const val FEED_LIMIT = 200
    }
}