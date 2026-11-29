package quest.saigon.shared.model

import kotlinx.serialization.Serializable

@Serializable
data class UpdateDto(
    val id: String,
    val targetType: String = "",
    val targetKey: String = "",
    val userId: String = "",
    val authorName: String = "",
    val authorPhotoUrl: String? = null,
    val text: String = "",
    val createdAt: Long = 0L,
)

@Serializable
data class UpdatesResponse(
    val updates: List<UpdateDto> = emptyList(),
)

@Serializable
data class CreateUpdateRequest(
    val text: String,
)