package quest.saigon.shared.model

import kotlinx.serialization.Serializable

@Serializable
data class CurrentStatusDto(
    val id: String,
    val userId: String = "",
    val userName: String = "",
    val photoUrl: String? = null,
    val text: String = "",
    val createdAt: Long = 0L,
    val expiresAt: Long? = null,
    val translations: CurrentStatusTranslationsDto? = null,
)

@Serializable
data class CurrentStatusTranslationsDto(
    val status: String = "",
    val en: Map<String, String> = emptyMap(),
    val vi: Map<String, String> = emptyMap(),
)

@Serializable
data class CurrentStatusesResponse(
    val statuses: List<CurrentStatusDto> = emptyList(),
)

@Serializable
data class CreateCurrentStatusRequest(
    val text: String,
    val duration: String? = null,
)

@Serializable
data class MessageCurrentStatusRequest(
    val text: String = "",
)