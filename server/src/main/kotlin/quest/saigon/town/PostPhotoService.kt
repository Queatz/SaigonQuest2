package quest.saigon.town

import org.slf4j.LoggerFactory
import quest.saigon.ai.UnsafeWantPromptException
import quest.saigon.ai.WantPhotoRenderer
import quest.saigon.media.UploadStore
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class PostPhotoService(
    private val repo: TownRepository,
    private val uploads: UploadStore,
    private val renderer: WantPhotoRenderer? = null,
    private val configured: Boolean = false,
    private val executor: Executor = Executors.newFixedThreadPool(2) { runnable ->
        Thread(runnable, "post-photo").apply { isDaemon = true }
    },
    private val retryIntervalMs: Long = 60 * 60_000L,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val log = LoggerFactory.getLogger(PostPhotoService::class.java)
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
        }, "post-photo-retry").apply { isDaemon = true }.start()
    }

    fun retryMissingPhotos() {
        if (!configured || renderer == null) return
        repo.postsWithoutPhoto().forEach(::enqueuePhoto)
    }

    fun enqueuePhoto(post: PostRecord) {
        if (!configured || renderer == null || post.photoPath.isNotBlank() || !inFlight.add(post.id)) return
        val now = clock()
        val attemptedAt = lastAttemptAt[post.id]
        if (attemptedAt != null && now - attemptedAt < retryIntervalMs) {
            inFlight.remove(post.id)
            return
        }
        lastAttemptAt[post.id] = now
        try {
            executor.execute {
                try {
                    val latest = repo.findPost(post.id) ?: return@execute
                    if (latest.photoPath.isNotBlank()) return@execute
                    val jpeg = renderer.render(latest.message.take(200))
                    val path = uploads.writePost(jpeg)
                    if (!repo.updatePostPhoto(latest.id, path)) uploads.delete(path)
                } catch (unsafe: UnsafeWantPromptException) {
                    log.warn("Post {} photo blocked by safety check: {}", post.id, unsafe.message)
                } catch (error: Exception) {
                    log.warn("Post {} photo generation failed: {}", post.id, error.message)
                } finally {
                    inFlight.remove(post.id)
                }
            }
        } catch (error: Exception) {
            inFlight.remove(post.id)
            log.warn("Post {} photo scheduling failed: {}", post.id, error.message)
        }
    }
}