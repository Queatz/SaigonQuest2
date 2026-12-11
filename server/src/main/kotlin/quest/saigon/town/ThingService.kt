package quest.saigon.town

import org.slf4j.LoggerFactory
import quest.saigon.Limits
import quest.saigon.ai.UnsafeWantPromptException
import quest.saigon.ai.WantPhotoRenderer
import quest.saigon.http.Jsons
import quest.saigon.media.ImageOps
import quest.saigon.media.UploadStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class ThingService(
    private val repo: TownRepository,
    private val clock: () -> Long = System::currentTimeMillis,
    private val translations: TranslationService = TranslationService(),
    private val uploads: UploadStore,
    private val images: ImageOps = ImageOps(),
    private val renderer: WantPhotoRenderer? = null,
    private val configured: Boolean = false,
    private val hub: NotificationHub = NotificationHub(),
    private val pusher: NotificationPusher = NoNotificationPush,
    private val executor: Executor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "thing-photo").apply { isDaemon = true }
    },
    private val retryIntervalMs: Long = 60 * 60_000L,
) {
    private val log = LoggerFactory.getLogger(ThingService::class.java)
    private val inFlight = ConcurrentHashMap.newKeySet<String>()
    private val lastAttemptAt = ConcurrentHashMap<String, Long>()
    private val started = AtomicBoolean(false)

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
        }, "thing-photo-retry").apply { isDaemon = true }.start()
    }

    fun retryMissingPhotos() {
        if (!configured || renderer == null) return
        repo.thingsWithoutPhoto().forEach(::enqueuePhoto)
    }

    fun enqueuePhoto(thing: ThingRecord) {
        if (!configured || renderer == null || !thing.photoPath.isNullOrBlank() || !inFlight.add(thing.id)) return
        val now = clock()
        val attemptedAt = lastAttemptAt[thing.id]
        if (attemptedAt != null && now - attemptedAt < retryIntervalMs) {
            inFlight.remove(thing.id)
            return
        }
        lastAttemptAt[thing.id] = now
        try {
            executor.execute {
                try {
                    val latest = repo.findThing(thing.id) ?: return@execute
                    if (!latest.photoPath.isNullOrBlank()) return@execute
                    val jpeg = renderer.render(latest.text.take(200))
                    val path = uploads.writePhoto(jpeg)
                    if (repo.updateThingPhoto(latest.id, path) == null) uploads.delete(path)
                } catch (unsafe: UnsafeWantPromptException) {
                    log.warn("Thing {} photo blocked by safety check: {}", thing.id, unsafe.message)
                } catch (error: Exception) {
                    log.warn("Thing {} photo generation failed: {}", thing.id, error.message)
                } finally {
                    inFlight.remove(thing.id)
                }
            }
        } catch (error: Exception) {
            inFlight.remove(thing.id)
            log.warn("Thing {} photo scheduling failed: {}", thing.id, error.message)
        }
    }

    fun create(
        actor: UserRecord,
        text: String,
        topicId: String?,
        topicName: String?,
        photo: ByteArray? = null,
    ): ThingView {
        ensureAvailable(actor)
        val cleanText = cleanText(text)
        val topic = resolveTopic(actor, topicId, topicName)
        val stored = repo.insertThing(
            ThingRecord(
                id = "",
                createdBy = actor.id,
                text = cleanText,
                topicId = topic?.id,
                createdAt = clock(),
            ),
        )
        repo.addThingInterest(stored.id, actor.id, clock())
        if (photo != null) attachPhoto(stored.id, photo) else enqueuePhoto(stored)
        return view(ensureTranslations(repo.findThing(stored.id) ?: stored), actor.id, includePeople = true)
    }

    fun delete(actor: UserRecord, id: String) {
        ensureAvailable(actor)
        owned(actor, id)
        cascadeDelete(id)
    }

    fun adminDelete(id: String) {
        cascadeDelete(id)
    }

    fun adminEdit(actor: UserRecord, id: String, text: String?, topicId: String?): ThingView {
        val thing = repo.findThing(id) ?: throw TownException("not_found")
        var updated = thing
        var textChanged = false
        if (text != null) {
            val cleaned = cleanText(text)
            if (cleaned != thing.text) {
                updated = updated.copy(text = cleaned, translations = null)
                textChanged = true
            }
        }
        if (topicId != null) {
            val target = when {
                topicId.isBlank() || topicId == Limits.OTHER_TOPIC_ID -> null
                else -> repo.findTopic(topicId)?.id ?: throw TownException("invalid_topic")
            }
            if (target != thing.topicId) {
                thing.topicId?.let { repo.adjustTopicThingCount(it, -1) }
                target?.let { repo.adjustTopicThingCount(it, 1) }
                updated = updated.copy(topicId = target)
            }
        }
        if (textChanged) {
            updated.photoPath?.let { uploads.delete(it) }
            updated = updated.copy(photoPath = null)
        }
        val stored = repo.updateThing(updated) ?: throw TownException("not_found")
        if (textChanged) enqueuePhoto(stored)
        return view(ensureTranslations(stored), actor.id, includePeople = true)
    }

    fun adminTopics(limit: Int): List<TopicRecord> = repo.topics(limit.coerceIn(1, 50))

    fun adminDeleteTopic(id: String) {
        if (id == Limits.OTHER_TOPIC_ID) throw TownException("invalid_topic")
        repo.deleteTopic(id) ?: throw TownException("not_found")
    }

    private fun cascadeDelete(id: String) {
        val removed = repo.deleteThing(id, clock()) ?: throw TownException("not_found")
        inFlight.remove(id)
        lastAttemptAt.remove(id)
        removed.photoPath?.let { uploads.delete(it) }
    }

    fun get(id: String, viewerId: String?): ThingView {
        val thing = repo.findThing(id) ?: throw TownException("not_found")
        return view(ensureTranslations(thing), viewerId, includePeople = true)
    }

    fun list(
        viewerId: String?,
        topicIds: List<String>,
        popularFirst: Boolean,
        cursor: String?,
        limit: Int,
    ): Pair<List<ThingView>, String?> {
        val page = repo.thingsPage(cursor, limit.coerceIn(1, 50), topicIds, popularFirst)
        return page.items.map { view(ensureTranslations(it), viewerId, includePeople = false) } to page.nextCursor
    }

    fun mine(actor: UserRecord, cursor: String?, limit: Int): Pair<List<ThingView>, String?> {
        val page = repo.thingsByUser(actor.id, cursor, limit.coerceIn(1, 50))
        return page.items.map { view(ensureTranslations(it), actor.id, includePeople = false) } to page.nextCursor
    }

    fun interestedByUser(userId: String, viewerId: String?, cursor: String?, limit: Int): Pair<List<ThingView>, String?> {
        val page = repo.thingsInterestedByUser(userId, cursor, limit.coerceIn(1, 50))
        return page.items.map { view(ensureTranslations(it), viewerId, includePeople = false) } to page.nextCursor
    }

    fun interest(actor: UserRecord, id: String): ThingView {
        ensureAvailable(actor)
        val thing = repo.findThing(id) ?: throw TownException("not_found")
        val existingMembers = repo.thingInterestedIds(thing.id)
        if (repo.addThingInterest(thing.id, actor.id, clock())) {
            val topicName = thing.topicId?.let { repo.findTopic(it)?.name }.orEmpty()
            existingMembers.asSequence()
                .filter { it != actor.id }
                .distinct()
                .forEach { userId ->
                    val notification = repo.insertNotification(
                        NotificationRecord(
                            id = "",
                            userId = userId,
                            type = NotificationType.THING_INTEREST_JOINED,
                            postId = "",
                            thingId = thing.id,
                            commentId = "",
                            actorId = actor.id,
                            actorName = actor.name,
                            preview = thing.text.take(80),
                            createdAt = clock(),
                            contextName = thing.text.take(80),
                            topicName = topicName,
                        ),
                    )
                    hub.publish(userId, Jsons.write(CommentService.notificationPayload(notification)))
                    pusher.notify(userId, notification)
                }
        }
        return view(ensureTranslations(repo.findThing(thing.id) ?: thing), actor.id, includePeople = true)
    }

    fun uninterest(actor: UserRecord, id: String): ThingView {
        ensureAvailable(actor)
        val thing = repo.findThing(id) ?: throw TownException("not_found")
        repo.removeThingInterest(thing.id, actor.id)
        return view(ensureTranslations(repo.findThing(thing.id) ?: thing), actor.id, includePeople = true)
    }

    fun interested(id: String, cursor: String?, limit: Int): EventAttendeePage {
        if (repo.findThing(id) == null) throw TownException("not_found")
        return repo.thingInterested(id, cursor, limit.coerceIn(1, Limits.THING_SHEET_INTERESTED_LIMIT))
    }

    fun setPhoto(actor: UserRecord, id: String, photo: ByteArray): ThingView {
        ensureAvailable(actor)
        val thing = owned(actor, id)
        attachPhoto(thing.id, photo, previous = thing.photoPath)
        return view(ensureTranslations(repo.findThing(thing.id) ?: thing), actor.id, includePeople = true)
    }

    fun topics(limit: Int): List<TopicRecord> = repo.topics(limit.coerceIn(1, 50)).map(::ensureTopicTranslations) + TopicRecord(
        id = Limits.OTHER_TOPIC_ID,
        name = "Other",
        slug = "other",
        createdBy = "",
        thingCount = repo.topiclessThingCount(),
        createdAt = 0L,
    )

    private fun view(thing: ThingRecord, viewerId: String?, includePeople: Boolean): ThingView {
        if (thing.photoPath.isNullOrBlank()) enqueuePhoto(thing)
        val author = repo.findUser(thing.createdBy)
        val topic = thing.topicId?.let { repo.findTopic(it) }?.let(::ensureTopicTranslations)
        val cap = if (includePeople) Limits.THING_SHEET_INTERESTED_LIMIT else Limits.THING_CARD_INTERESTED_LIMIT
        return ThingView(
            thing = thing,
            authorName = author?.name.orEmpty(),
            authorPhotoPath = author?.profilePhotoPath,
            topicName = topic?.name,
            topicTranslations = topic?.translations,
            interested = viewerId != null && repo.isThingInterested(thing.id, viewerId),
            interestedPeople = repo.thingInterested(thing.id, null, cap).items,
        )
    }

    private fun ensureTranslations(thing: ThingRecord): ThingRecord {
        val blob = translations.ensure(
            id = "thing:${thing.id}",
            fields = mapOf("text" to thing.text),
            current = thing.translations,
            persist = { next ->
                val live = repo.findThing(thing.id) ?: return@ensure
                if (TranslationService.sourceHash(mapOf("text" to live.text)) != next.sourceHash) return@ensure
                if (live.translations?.let { it.sourceHash == next.sourceHash && it.status == TranslationService.STATUS_READY } == true) {
                    return@ensure
                }
                repo.updateThing(live.copy(translations = next))
            },
            maxLengths = mapOf("text" to Limits.THING_TEXT_MAX),
        )
        return if (blob == null || blob == thing.translations) thing else thing.copy(translations = blob)
    }

    private fun ensureTopicTranslations(topic: TopicRecord): TopicRecord {
        val blob = translations.ensure(
            id = "topic:${topic.id}",
            fields = mapOf("name" to topic.name),
            current = topic.translations,
            persist = { next ->
                val live = repo.findTopic(topic.id) ?: return@ensure
                if (TranslationService.sourceHash(mapOf("name" to live.name)) != next.sourceHash) return@ensure
                if (live.translations?.let { it.sourceHash == next.sourceHash && it.status == TranslationService.STATUS_READY } == true) {
                    return@ensure
                }
                repo.updateTopic(live.copy(translations = next))
            },
            maxLengths = mapOf("name" to Limits.TOPIC_NAME_MAX),
        )
        return if (blob == null || blob == topic.translations) topic else topic.copy(translations = blob)
    }

    private fun resolveTopic(actor: UserRecord, topicId: String?, topicName: String?): TopicRecord? {
        val id = topicId?.trim()?.takeIf { it.isNotBlank() }
        if (id != null) return (repo.findTopic(id) ?: throw TownException("invalid_topic")).let(::ensureTopicTranslations)
        val raw = topicName?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val name = raw.replace(Regex("\\s+"), " ")
        if (name.length > Limits.TOPIC_NAME_MAX || name.any(Char::isISOControl)) throw TownException("invalid_topic_name")
        val slug = CommunityNames.slug(name)
        repo.findTopicBySlug(slug)?.let { return ensureTopicTranslations(it) }
        val created = try {
            repo.insertTopic(TopicRecord(id = "", name = name, slug = slug, createdBy = actor.id, createdAt = clock()))
        } catch (error: TownException) {
            if (error.code != "topic_taken") throw error
            repo.findTopicBySlug(slug) ?: throw error
        }
        return ensureTopicTranslations(created)
    }

    private fun attachPhoto(thingId: String, photo: ByteArray, previous: String? = null) {
        val jpeg = try {
            images.prepareChatPhoto(photo)
        } catch (_: Exception) {
            throw TownException("invalid_photo")
        }
        val path = uploads.writePhoto(jpeg)
        repo.updateThingPhoto(thingId, path)
        previous?.let { uploads.delete(it) }
    }

    private fun cleanText(text: String): String {
        val cleaned = text.replace("\r\n", "\n").trim()
        if (cleaned.length < Limits.THING_MIN_CHARS || cleaned.length > Limits.THING_TEXT_MAX) {
            throw TownException("invalid_thing_text")
        }
        if (cleaned.any { it.isISOControl() && it != '\n' }) throw TownException("invalid_thing_text")
        return cleaned
    }

    private fun owned(actor: UserRecord, id: String): ThingRecord {
        val thing = repo.findThing(id) ?: throw TownException("not_found")
        if (thing.createdBy != actor.id) throw TownException("not_found")
        return thing
    }

    private fun ensureAvailable(actor: UserRecord) {
        if (actor.paused) throw TownException("account_paused")
    }
}
