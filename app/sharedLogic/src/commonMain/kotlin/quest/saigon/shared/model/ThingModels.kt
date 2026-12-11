package quest.saigon.shared.model

import kotlinx.serialization.Serializable

@Serializable
data class ThingDto(
    val id: String,
    val createdBy: String = "",
    val authorName: String = "",
    val authorPhotoUrl: String? = null,
    val text: String = "",
    val topicId: String? = null,
    val topicName: String? = null,
    val photoUrl: String? = null,
    val interestedCount: Long = 0L,
    val interested: Boolean = false,
    val interestedPeople: List<EventPersonDto> = emptyList(),
    val createdAt: Long = 0L,
    val translations: ActivityTranslationsDto? = null,
)

@Serializable
data class ThingsPageDto(
    val things: List<ThingDto> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class CreateThingRequest(
    val text: String,
    val topicId: String? = null,
    val topicName: String? = null,
)

@Serializable
data class TopicDto(
    val id: String,
    val name: String = "",
    val slug: String = "",
    val thingCount: Long = 0L,
    val createdAt: Long = 0L,
    val translations: ActivityTranslationsDto? = null,
)

@Serializable
data class TopicsResponse(
    val topics: List<TopicDto> = emptyList(),
)

@Serializable
data class ThingInterestedResponse(
    val people: List<EventPersonDto> = emptyList(),
    val nextCursor: String? = null,
)

@Serializable
data class ProposalPersonDto(
    val id: String = "",
    val name: String = "",
    val photoUrl: String? = null,
    val location: String = "",
    val status: String = "pending",
)

@Serializable
data class ProposalDto(
    val id: String,
    val thingId: String = "",
    val thingText: String = "",
    val senderId: String = "",
    val senderName: String = "",
    val senderPhotoUrl: String? = null,
    val note: String = "",
    val createdAt: Long = 0L,
    val expiresAt: Long = 0L,
    val chatId: String = "",
    val cancelled: Boolean = false,
    val people: List<ProposalPersonDto> = emptyList(),
    val topicName: String = "",
    val lastMessageText: String = "",
    val lastMessageSenderName: String = "",
    val unreadCount: Long = 0L,
    val translations: ActivityTranslationsDto? = null,
)

@Serializable
data class ProposalsResponse(
    val proposals: List<ProposalDto> = emptyList(),
)

@Serializable
data class CreateProposalRequest(
    val note: String = "",
    val userIds: List<String>,
)
