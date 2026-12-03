package quest.saigon.ai

import quest.saigon.town.CommunityNames

fun interface DoingNowEmojiSuggester {
    fun suggest(name: String): String
}

class DoingNowEmojiPipeline(
    private val qwen: QwenClient,
) : DoingNowEmojiSuggester {
    override fun suggest(name: String): String = DoingNowPrompts.parseEmoji(
        qwen.chat(
            DoingNowPrompts.SYSTEM,
            DoingNowPrompts.user(name),
            temperature = 0.2,
        ),
    )
}

object DoingNowPrompts {
    const val FALLBACK_EMOJI = "✨"

    const val SYSTEM = """
        Choose one emoji that best represents the activity name. Return only JSON with one string field named emoji.
        Do not include any other text.
    """

    fun user(name: String): String = "Activity name: $name"

    fun parseEmoji(raw: String?): String {
        val text = raw?.trim().orEmpty()
        val candidate = Regex("\"emoji\"\\s*:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)
            ?: text
        return candidate.takeIf(String::isNotBlank)?.let(CommunityNames::cleanEmoji) ?: FALLBACK_EMOJI
    }
}