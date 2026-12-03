package quest.saigon

import quest.saigon.ai.WantPhotoRenderer
import quest.saigon.media.UploadStore
import quest.saigon.town.InMemoryTownRepository
import quest.saigon.town.PostPhotoService
import quest.saigon.town.PostRecord
import java.nio.file.Files
import java.util.concurrent.Executor
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class PostPhotoServiceTest {
    @Test
    fun missingPhotoIsGeneratedAndPersisted() {
        val root = Files.createTempDirectory("sq-post-photo").toFile()
        try {
            val repo = InMemoryTownRepository()
            val post = repo.insertPost(
                PostRecord(
                    id = "",
                    userId = "author",
                    photoPath = "",
                    message = "Coffee by the river",
                    location = "District 1",
                    createdAt = 1,
                ),
            )
            val jpeg = byteArrayOf(1, 2, 3, 4)
            val uploads = UploadStore(root)
            val service = PostPhotoService(
                repo = repo,
                uploads = uploads,
                renderer = WantPhotoRenderer { prompt ->
                    assertEquals("Coffee by the river", prompt)
                    jpeg
                },
                configured = true,
                executor = Executor { it.run() },
                clock = { 1L },
            )

            service.enqueuePhoto(post)

            val generated = repo.findPost(post.id) ?: error("post disappeared")
            assertFalse(generated.photoPath.isBlank())
            assertContentEquals(jpeg, uploads.read(generated.photoPath))
        } finally {
            root.deleteRecursively()
        }
    }
}