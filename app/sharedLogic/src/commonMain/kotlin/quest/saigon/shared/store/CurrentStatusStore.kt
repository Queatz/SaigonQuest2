package quest.saigon.shared.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.shared.model.ChatDto
import quest.saigon.shared.model.CurrentStatusDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient

data class CurrentStatusUiState(
    val statuses: List<CurrentStatusDto> = emptyList(),
    val myStatuses: List<CurrentStatusDto> = emptyList(),
    val isLoading: Boolean = false,
    val isMutating: Boolean = false,
    val error: String? = null,
)

class CurrentStatusStore(
    private val api: TownApiClient,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(CurrentStatusUiState())
    val state: StateFlow<CurrentStatusUiState> = _state.asStateFlow()

    fun loadFeed() {
        scope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            when (val result = api.getCurrentStatuses()) {
                is ApiResult.Success -> _state.update { it.copy(statuses = result.value.statuses, isLoading = false) }
                is ApiResult.Failure -> _state.update { it.copy(isLoading = false, error = result.message) }
            }
        }
    }

    fun loadMine() {
        scope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            when (val result = api.getMyCurrentStatuses()) {
                is ApiResult.Success -> _state.update { it.copy(myStatuses = result.value.statuses, isLoading = false) }
                is ApiResult.Failure -> _state.update { it.copy(isLoading = false, error = result.message) }
            }
        }
    }

    suspend fun create(text: String, duration: String?): CurrentStatusDto? {
        _state.update { it.copy(isMutating = true, error = null) }
        return when (val result = api.createCurrentStatus(text, duration)) {
            is ApiResult.Success -> {
                _state.update { current ->
                    current.copy(
                        statuses = listOf(result.value) + current.statuses.filterNot { it.id == result.value.id },
                        myStatuses = listOf(result.value) + current.myStatuses.filterNot { it.id == result.value.id },
                        isMutating = false,
                    )
                }
                result.value
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = result.message) }
                null
            }
        }
    }

    suspend fun delete(statusId: String): Boolean {
        _state.update { it.copy(isMutating = true, error = null) }
        return when (val result = api.deleteCurrentStatus(statusId)) {
            is ApiResult.Success -> {
                _state.update { current ->
                    current.copy(
                        statuses = current.statuses.filterNot { it.id == statusId },
                        myStatuses = current.myStatuses.filterNot { it.id == statusId },
                        isMutating = false,
                    )
                }
                true
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = result.message) }
                false
            }
        }
    }

    suspend fun message(statusId: String, text: String): ChatDto? = when (val result = api.messageCurrentStatus(statusId, text)) {
        is ApiResult.Success -> result.value
        is ApiResult.Failure -> {
            _state.update { it.copy(error = result.message) }
            null
        }
    }

    companion object {
        fun localizedText(status: CurrentStatusDto, language: Language): String {
            val map = if (language == Language.VI) status.translations?.vi else status.translations?.en
            return map?.get("text")?.takeIf { it.isNotBlank() } ?: status.text
        }

        fun chipLabel(status: CurrentStatusDto, language: Language): String = Copy.text(
            language,
            "currentStatusChip",
            mapOf("name" to status.userName, "status" to Copy.withoutLeadingCopula(localizedText(status, language))),
        )
    }
}