package quest.saigon.shared.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import quest.saigon.Language
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient

data class RoomsUiState(
    val rooms: List<RoomDto> = emptyList(),
    val myRooms: List<RoomDto> = emptyList(),
    val nextCursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMine: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isCreating: Boolean = false,
    val deletingRoomIds: Set<String> = emptySet(),
    val mutatingRoomIds: Set<String> = emptySet(),
    val loadGeneration: Long = 0L,
    val error: String? = null,
)

class RoomsStore(
    private val api: TownApiClient,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(RoomsUiState())
    val state: StateFlow<RoomsUiState> = _state.asStateFlow()
    private var latestLoadRequest = 0L

    fun loadFirst(openedRoomId: String? = null) {
        val currentState = _state.value
        val openedId = openedRoomId?.takeIf { it.isNotBlank() }
        if (openedId != null && !currentState.isLoading && !currentState.isLoadingMore &&
            currentState.rooms.any { it.id == openedId }
        ) return

        val requestId = ++latestLoadRequest
        _state.update { prev ->
            val opened = openedRoomId?.let { id -> prev.rooms.firstOrNull { it.id == id } }
            prev.copy(
                rooms = if (opened == null) prev.rooms else mergeRooms(opened, prev.rooms),
                isLoading = true,
                error = null,
            )
        }
        scope.launch {
            when (val result = api.getRooms()) {
                is ApiResult.Success -> {
                    val pageRooms = result.value.rooms
                    val opened = openedRoomId?.let { id ->
                        when (val detail = api.getRoom(id)) {
                            is ApiResult.Success -> detail.value
                            is ApiResult.Failure -> pageRooms.firstOrNull { it.id == id }
                        }
                    }
                    _state.update { prev ->
                        if (requestId != latestLoadRequest) return@update prev
                        prev.copy(
                            rooms = mergeRooms(opened, pageRooms),
                            nextCursor = result.value.nextCursor,
                            isLoading = false,
                            isLoadingMore = false,
                            loadGeneration = prev.loadGeneration + 1L,
                            error = null,
                        )
                    }
                }
                is ApiResult.Failure -> _state.update { prev ->
                    if (requestId != latestLoadRequest) prev else prev.copy(isLoading = false, error = result.message)
                }
            }
        }
    }

    fun loadMore() {
        val cursor = _state.value.nextCursor ?: return
        if (_state.value.isLoading || _state.value.isLoadingMore) return
        scope.launch {
            _state.update { it.copy(isLoadingMore = true, error = null) }
            when (val result = api.getRooms(cursor = cursor)) {
                is ApiResult.Success -> _state.update { prev ->
                    prev.copy(
                        rooms = mergeRooms(null, prev.rooms + result.value.rooms),
                        nextCursor = result.value.nextCursor,
                        isLoadingMore = false,
                        error = null,
                    )
                }
                is ApiResult.Failure -> _state.update { it.copy(isLoadingMore = false, error = result.message) }
            }
        }
    }

    fun loadMoreIfNeeded(index: Int) {
        if (index >= _state.value.rooms.size - 2) loadMore()
    }

    fun loadMine() {
        scope.launch {
            _state.update { it.copy(isLoadingMine = true, error = null) }
            when (val result = api.getMyRooms()) {
                is ApiResult.Success -> _state.update {
                    it.copy(myRooms = result.value.rooms, isLoadingMine = false, error = null)
                }
                is ApiResult.Failure -> _state.update { it.copy(isLoadingMine = false, error = result.message) }
            }
        }
    }

    suspend fun deleteMyRoom(roomId: String): Boolean {
        _state.update { it.copy(deletingRoomIds = it.deletingRoomIds + roomId, error = null) }
        return when (val result = api.deleteRoom(roomId)) {
            is ApiResult.Success -> {
                _state.update { prev ->
                    prev.copy(
                        rooms = prev.rooms.filterNot { it.id == roomId },
                        myRooms = prev.myRooms.filterNot { it.id == roomId },
                        deletingRoomIds = prev.deletingRoomIds - roomId,
                    )
                }
                true
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(deletingRoomIds = it.deletingRoomIds - roomId, error = result.message) }
                false
            }
        }
    }

    suspend fun createRoom(name: String, description: String): RoomDto? {
        _state.update { it.copy(isCreating = true, error = null) }
        return when (val result = api.createRoom(name, description)) {
            is ApiResult.Success -> {
                _state.update { prev ->
                    prev.copy(
                        rooms = mergeRooms(result.value, prev.rooms),
                        isCreating = false,
                        error = null,
                    )
                }
                result.value
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isCreating = false, error = result.message) }
                null
            }
        }
    }

    suspend fun getRoom(roomId: String): RoomDto? = when (val result = api.getRoom(roomId)) {
        is ApiResult.Success -> {
            updateRoom(result.value)
            result.value
        }
        is ApiResult.Failure -> {
            _state.update { it.copy(error = result.message) }
            null
        }
    }

    suspend fun toggleMembership(roomId: String, currentlyJoined: Boolean): RoomDto? {
        _state.update { prev -> prev.copy(mutatingRoomIds = prev.mutatingRoomIds + roomId, error = null) }
        val result = if (currentlyJoined) api.leaveRoom(roomId) else api.joinRoom(roomId)
        return when (result) {
            is ApiResult.Success -> {
                updateRoom(result.value)
                _state.update { prev -> prev.copy(mutatingRoomIds = prev.mutatingRoomIds - roomId) }
                result.value
            }
            is ApiResult.Failure -> {
                _state.update { prev ->
                    prev.copy(mutatingRoomIds = prev.mutatingRoomIds - roomId, error = result.message)
                }
                null
            }
        }
    }

    suspend fun startChat(roomId: String, userIds: List<String>) = api.startRoomChat(roomId, userIds)

    fun updateRoom(room: RoomDto) {
        _state.update { prev -> prev.copy(rooms = replaceRoom(room, prev.rooms)) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        fun localizedName(room: RoomDto, language: Language): String =
            localized(room, language, "name", room.name)

        fun localizedDescription(room: RoomDto, language: Language): String =
            localized(room, language, "description", room.description)

        private fun localized(room: RoomDto, language: Language, field: String, fallback: String): String {
            val map = if (language == Language.VI) room.translations?.vi else room.translations?.en
            return map?.get(field)?.takeIf { it.isNotBlank() } ?: fallback
        }

        private fun mergeRooms(first: RoomDto?, rooms: List<RoomDto>): List<RoomDto> = buildList {
            val seen = mutableSetOf<String>()
            first?.let {
                add(it)
                seen += it.id
            }
            rooms.forEach { room ->
                if (seen.add(room.id)) add(room)
            }
        }

        private fun replaceRoom(room: RoomDto, rooms: List<RoomDto>): List<RoomDto> {
            val index = rooms.indexOfFirst { it.id == room.id }
            if (index < 0) return listOf(room) + rooms
            return rooms.toMutableList().apply { set(index, room) }
        }
    }
}