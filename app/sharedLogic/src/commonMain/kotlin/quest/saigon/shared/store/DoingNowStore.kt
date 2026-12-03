package quest.saigon.shared.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import quest.saigon.shared.model.ChatDto
import quest.saigon.shared.model.DoingNowDto
import quest.saigon.shared.model.DoingNowShareDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient

data class DoingNowUiState(
    val doingNows: List<DoingNowDto> = emptyList(),
    val nextCursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isSharing: Boolean = false,
    val mutatingDoingNowIds: Set<String> = emptySet(),
    val error: String? = null,
)

class DoingNowStore(
    private val api: TownApiClient,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(DoingNowUiState())
    val state: StateFlow<DoingNowUiState> = _state.asStateFlow()

    fun loadFirst() {
        if (_state.value.isLoading) return
        scope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            when (val result = api.getDoingNows()) {
                is ApiResult.Success -> _state.update {
                    it.copy(
                        doingNows = result.value.doingNows,
                        nextCursor = result.value.nextCursor,
                        isLoading = false,
                        error = null,
                    )
                }
                is ApiResult.Failure -> _state.update { it.copy(isLoading = false, error = result.message) }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val cursor = current.nextCursor ?: return
        if (current.isLoading || current.isLoadingMore) return
        scope.launch {
            _state.update { it.copy(isLoadingMore = true, error = null) }
            when (val result = api.getDoingNows(cursor = cursor)) {
                is ApiResult.Success -> _state.update { prev ->
                    val seen = prev.doingNows.mapTo(HashSet()) { it.id }
                    prev.copy(
                        doingNows = prev.doingNows + result.value.doingNows.filter { seen.add(it.id) },
                        nextCursor = result.value.nextCursor,
                        isLoadingMore = false,
                        error = null,
                    )
                }
                is ApiResult.Failure -> _state.update { it.copy(isLoadingMore = false, error = result.message) }
            }
        }
    }

    suspend fun share(rawName: String): DoingNowShareDto? {
        val name = cleanName(rawName)
        if (name == null) {
            _state.update { it.copy(error = "invalid_doing_now") }
            return null
        }
        _state.update { it.copy(isSharing = true, error = null) }
        return when (val result = api.shareDoingNow(name)) {
            is ApiResult.Success -> {
                val share = result.value
                val item = DoingNowDto(
                    id = share.id,
                    name = share.name,
                    emoji = share.emoji,
                    memberCount = share.memberCount,
                    totalJoins = share.totalJoins,
                    notificationsEnabled = true,
                )
                _state.update { prev ->
                    prev.copy(
                        doingNows = mergeDoingNow(item, prev.doingNows),
                        isSharing = false,
                        error = null,
                    )
                }
                share
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isSharing = false, error = result.message) }
                null
            }
        }
    }

    suspend fun toggleNotifications(id: String, enabled: Boolean): DoingNowDto? {
        _state.update { prev -> prev.copy(mutatingDoingNowIds = prev.mutatingDoingNowIds + id, error = null) }
        return when (val result = api.setDoingNowNotifications(id, enabled)) {
            is ApiResult.Success -> {
                _state.update { prev ->
                    prev.copy(
                        doingNows = mergeDoingNow(result.value, prev.doingNows),
                        mutatingDoingNowIds = prev.mutatingDoingNowIds - id,
                        error = null,
                    )
                }
                result.value
            }
            is ApiResult.Failure -> {
                _state.update { prev ->
                    prev.copy(mutatingDoingNowIds = prev.mutatingDoingNowIds - id, error = result.message)
                }
                null
            }
        }
    }

    suspend fun openGroupChat(shareId: String): ChatDto? = when (val result = api.openDoingNowChat(shareId)) {
        is ApiResult.Success -> result.value
        is ApiResult.Failure -> {
            _state.update { it.copy(error = result.message) }
            null
        }
    }

    private fun cleanName(raw: String): String? {
        val cleaned = raw.trim().split(Regex("\\s+")).filter(String::isNotEmpty).joinToString(" ")
        return cleaned.takeIf { it.isNotEmpty() && it.length <= 120 && it.none { char -> char.isISOControl() } }
    }

    private fun mergeDoingNow(item: DoingNowDto, items: List<DoingNowDto>): List<DoingNowDto> {
        val existing = items.any { it.id == item.id }
        return if (existing) items.map { if (it.id == item.id) item else it } else listOf(item) + items
    }
}