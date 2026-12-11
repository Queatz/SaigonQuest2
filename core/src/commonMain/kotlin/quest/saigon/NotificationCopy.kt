package quest.saigon

object NotificationCopy {
    fun title(
        language: Language,
        type: String,
        actorName: String,
        preview: String,
        contextName: String = "",
    ): String {
        if (type == "room_message" && contextName.isNotBlank()) return contextName
        return Copy.text(
            language,
            titleKey(type),
            mapOf(
                "name" to actorName,
                "event" to contextName.ifBlank { preview },
                "poll" to preview,
                "want" to preview,
                "doing" to Copy.withoutLeadingCopula(preview),
                "room" to contextName.ifBlank { actorName },
                "action" to preview,
                "interest" to contextName.ifBlank { preview },
            ),
        )
    }

    fun body(preview: String): String = preview

    fun effectiveType(type: String, proposalStatus: String): String =
        if (type == "proposal_received") {
            when (proposalStatus) {
                "accepted" -> "proposal_accepted"
                "declined" -> "proposal_declined"
                "cancelled" -> "proposal_cancelled"
                else -> type
            }
        } else {
            type
        }

    fun actionLabel(language: Language, type: String, actorName: String): String =
        Copy.text(language, actionKey(type), mapOf("name" to actorName))

    fun secondaryActionLabel(language: Language, type: String, actorName: String = ""): String? = when (type) {
        "room_message" -> Copy.text(language, "notificationActionOpenRoom")
        "doing_now" -> Copy.text(language, "notificationActionChatWith", mapOf("name" to actorName))
        "proposal_received" -> Copy.text(language, "notificationActionDecline")
        else -> null
    }

    fun secondaryPath(type: String, postId: String): String? =
        if (type == "room_message") "/rooms/$postId" else null

    fun path(postId: String): String = "/p/$postId"

    fun path(type: String, postId: String, chatId: String = "", actorId: String = ""): String = when (type) {
        "doing_now" -> "/messages"
        "product_order" -> "/profile/orders"
        "want_joined" -> actorId.takeIf { it.isNotBlank() }?.let { "/u/$it" } ?: "/profile"
        "room_joined", "room_action", "room_message", "friend_room_joined" -> "/rooms/$postId"
        "activity_update", "friend_activity_interested", "friend_activity_update" -> "/activity/$postId"
        "want_update", "friend_want_joined", "friend_want_update" -> "/want/$postId"
        "friend_community_joined" -> "/c/$postId"
        "friend_lesson_added" -> "/product/$postId"
        "friend_location_added" -> "/l/$postId"
        "friend_status_shared" -> actorId.takeIf { it.isNotBlank() }?.let { "/u/$it" } ?: "/profile"
        "chat_removed", "chat_deleted" -> "/messages"
        "chat_message", "chat_added" -> if (chatId.isBlank()) "/messages" else "/messages/$chatId"
        "proposal_received", "proposal_declined", "proposal_cancelled", "thing_interest_joined" -> "/"
        "proposal_accepted" -> if (chatId.isBlank()) "/messages" else "/messages/$chatId"
        else -> path(postId)
    }

    private fun actionKey(type: String): String = when (type) {
        "product_order" -> "notificationActionViewOrder"
        "event_joined", "event_left", "event_friend_joined", "event_starting_soon", "event_starting_now", "friend_plan_joined" -> "notificationActionViewPlan"
        "room_message" -> "notificationActionReplyTo"
        "room_joined", "room_action", "friend_room_joined" -> "notificationActionOpenRoom"
        "activity_update", "friend_activity_interested", "friend_activity_update" -> "notificationActionViewActivity"
        "want_joined", "want_update", "friend_want_joined", "friend_want_update" -> "notificationActionViewWant"
        "friend_community_joined" -> "notificationActionViewCommunity"
        "friend_lesson_added" -> "notificationActionViewLesson"
        "friend_location_added" -> "notificationActionViewLocation"
        "friend_poll_voted", "poll_voted" -> "notificationActionViewPoll"
        "friend_question_answered", "question_answered" -> "notificationActionViewQuestion"
        "friend_status_shared" -> "notificationActionViewStatus"
        "friend_check_in" -> "notificationActionViewCheckIn"
        "chat_message", "chat_added" -> "notificationActionOpenChat"
        "chat_removed", "chat_deleted" -> "notificationActionOpenMessages"
        "doing_now" -> "notificationActionOpenDoingNow"
        "proposal_received" -> "notificationActionAccept"
        "proposal_accepted" -> "notificationActionOpenChat"
        "proposal_declined", "proposal_cancelled", "thing_interest_joined" -> "notificationActionViewInterest"
        else -> "notificationActionViewPost"
    }

    fun titleKey(type: String): String = when (type) {
        "doing_now" -> "notificationDoingNow"
        "want_joined" -> "notificationWantJoined"
        "comment_reply" -> "notificationCommentReply"
        "thread_comment" -> "notificationThreadComment"
        "event_joined" -> "notificationEventJoined"
        "event_left" -> "notificationEventLeft"
        "event_friend_joined" -> "notificationEventFriendJoined"
        "event_starting_soon" -> "notificationEventStartingSoon"
        "event_starting_now" -> "notificationEventStartingNow"
        "room_joined" -> "notificationRoomJoined"
        "room_action" -> "notificationRoomAction"
        "poll_voted" -> "notificationPollVoted"
        "question_answered" -> "notificationQuestionAnswered"
        "product_order" -> "notificationProductOrder"
        "chat_message" -> "notificationChatMessage"
        "chat_added" -> "notificationChatAdded"
        "chat_removed" -> "notificationChatRemoved"
        "chat_deleted" -> "notificationChatDeleted"
        "activity_update" -> "notificationActivityUpdate"
        "want_update" -> "notificationWantUpdate"
        "room_message" -> "notificationRoomMessage"
        "friend_room_joined" -> "notificationFriendRoomJoined"
        "friend_post_shared" -> "notificationFriendPostShared"
        "friend_activity_interested" -> "notificationFriendActivityInterested"
        "friend_lesson_added" -> "notificationFriendLessonAdded"
        "friend_community_joined" -> "notificationFriendCommunityJoined"
        "friend_update" -> "notificationFriendUpdate"
        "friend_activity_update", "friend_want_update" -> "notificationFriendUpdate"
        "friend_location_added" -> "notificationFriendLocationAdded"
        "friend_want_joined" -> "notificationFriendWantJoined"
        "friend_plan_joined" -> "notificationFriendPlanJoined"
        "friend_status_shared" -> "notificationFriendStatusShared"
        "friend_check_in" -> "notificationFriendCheckIn"
        "friend_post_comment" -> "notificationFriendPostComment"
        "friend_poll_voted" -> "notificationFriendPollVoted"
        "friend_question_answered" -> "notificationFriendQuestionAnswered"
        "thing_interest_joined" -> "notificationThingInterestJoined"
        "proposal_received" -> "notificationProposalReceived"
        "proposal_accepted" -> "notificationProposalAccepted"
        "proposal_declined" -> "notificationProposalDeclined"
        "proposal_cancelled" -> "notificationProposalCancelled"
        else -> "notificationPostComment"
    }
}
