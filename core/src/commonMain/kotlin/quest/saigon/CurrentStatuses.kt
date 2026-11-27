package quest.saigon

object CurrentStatusDuration {
    const val TODAY = "today"
    const val WEEK = "week"
    const val MONTH = "month"
    const val YEAR = "year"
    const val LONG_TERM = "long_term"

    val ALL = listOf(TODAY, WEEK, MONTH, YEAR, LONG_TERM)
}

fun balancedTwoLineText(text: String): String {
    val words = text.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
    if (words.size < 2) return words.joinToString(" ")

    var splitAt = 1
    var bestDifference = Int.MAX_VALUE
    for (index in 1 until words.size) {
        val firstLineLength = words.take(index).sumOf(String::length) + index - 1
        val secondLineLength = words.drop(index).sumOf(String::length) + words.size - index - 1
        val difference = kotlin.math.abs(firstLineLength - secondLineLength)
        if (difference < bestDifference) {
            splitAt = index
            bestDifference = difference
        }
    }

    return words.take(splitAt).joinToString(" ") + "\n" + words.drop(splitAt).joinToString(" ")
}