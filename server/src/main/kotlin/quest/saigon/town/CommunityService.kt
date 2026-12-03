package quest.saigon.town

import quest.saigon.ai.CommunityEmojiSuggester
import quest.saigon.ai.CommunityPrompts
import quest.saigon.ai.CommunitySuggester
import quest.saigon.auth.RateLimiter

data class OpenedCommunity(val community: CommunityRecord, val created: Boolean)

class CommunityService(
    private val repo: TownRepository,
    private val clock: () -> Long,
    private val suggester: CommunitySuggester = CommunitySuggester { message, existing ->
        CommunityPrompts.fallback(message, existing)
    },
    private val emojiSuggester: CommunityEmojiSuggester = CommunityEmojiSuggester { name, existing ->
        CommunityPrompts.fallbackEmoji(name, existing)
    },
    private val suggestLimiter: RateLimiter = RateLimiter(20, 60_000, clock),
    private val hub: NotificationHub = NotificationHub(),
    private val pusher: NotificationPusher = NoNotificationPush,
) {
    fun join(user: UserRecord, communityId: String): CommunityRecord {
        val community = repo.findCommunity(communityId) ?: throw TownException("not_found")
        if (repo.joinCommunity(community.id, user.id, clock())) notifyFriends(user, community)
        return repo.findCommunity(community.id) ?: community
    }

    fun open(user: UserRecord, rawName: String, rawEmoji: String): OpenedCommunity {
        val name = CommunityNames.clean(rawName) ?: throw TownException("invalid_community")
        val emoji = CommunityNames.cleanEmoji(rawEmoji)
        val slug = CommunityNames.slug(name)
        val existing = repo.findCommunityBySlug(slug)
        if (existing != null) {
            if (repo.joinCommunity(existing.id, user.id, clock())) notifyFriends(user, existing)
            return OpenedCommunity(repo.findCommunity(existing.id) ?: existing, created = false)
        }
        val created = try {
            repo.insertCommunity(
                CommunityRecord(
                    id = "",
                    name = name,
                    emoji = emoji,
                    slug = slug,
                    createdBy = user.id,
                    createdAt = clock(),
                ),
            )
        } catch (error: TownException) {
            if (error.code != "community_taken") throw error
            val raced = repo.findCommunityBySlug(slug) ?: throw error
            if (repo.joinCommunity(raced.id, user.id, clock())) notifyFriends(user, raced)
            return OpenedCommunity(repo.findCommunity(raced.id) ?: raced, created = false)
        }
        if (repo.joinCommunity(created.id, user.id, clock())) notifyFriends(user, created)
        return OpenedCommunity(repo.findCommunity(created.id) ?: created, created = true)
    }

    private fun notifyFriends(user: UserRecord, community: CommunityRecord) {
        FriendNotifications.notifyFollowers(
            repo = repo, hub = hub, pusher = pusher, clock = clock, actor = user,
            type = NotificationType.FRIEND_COMMUNITY_JOINED,
            postId = community.id,
            preview = community.name,
            contextName = community.name,
        )
    }

    fun suggest(userId: String, text: String): quest.saigon.ai.CommunitySuggestion {
        if (!suggestLimiter.allow(userId)) throw TownException("rate_limited")
        val existing = repo.searchCommunities("", null, 40).map { it.community }
        return suggester.suggest(text, existing)
    }

    fun suggestEmoji(userId: String, name: String): String {
        if (!suggestLimiter.allow(userId)) throw TownException("rate_limited")
        val existing = repo.searchCommunities("", null, 40).map { it.community }
        return emojiSuggester.suggest(name, existing)
    }
}
