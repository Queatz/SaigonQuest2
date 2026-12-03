package quest.saigon.shared.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import quest.saigon.Language
import quest.saigon.shared.model.RoomActionDto
import quest.saigon.shared.model.RoomDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient

data class RoomsUiState(
    val rooms: List<RoomDto> = emptyList(),
    val locationRooms: List<RoomDto> = emptyList(),
    val locationRoomsKey: String? = null,
    val myRooms: List<RoomDto> = emptyList(),
    val nextCursor: String? = null,
    val isLoading: Boolean = false,
    val isLoadingMine: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isLoadingLocationRooms: Boolean = false,
    val isCreating: Boolean = false,
    val sendingRoomMessageId: String? = null,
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
    private var latestLocationRequest = 0L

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

    fun loadLocation(locationName: String, placeId: String? = null, locationId: String? = null) {
        val key = locationId?.takeIf { it.isNotBlank() }
            ?: placeId?.takeIf { it.isNotBlank() }
            ?: locationName.trim().lowercase()
        val requestId = ++latestLocationRequest
        _state.update {
            it.copy(
                locationRooms = emptyList(),
                locationRoomsKey = key,
                isLoadingLocationRooms = true,
                error = null,
            )
        }
        scope.launch {
            when (val result = api.getRooms(locationName = locationName, placeId = placeId, locationId = locationId)) {
                is ApiResult.Success -> _state.update { prev ->
                    if (requestId != latestLocationRequest) return@update prev
                    prev.copy(locationRooms = result.value.rooms, isLoadingLocationRooms = false, error = null)
                }
                is ApiResult.Failure -> _state.update { prev ->
                    if (requestId != latestLocationRequest) prev
                    else prev.copy(isLoadingLocationRooms = false, error = result.message)
                }
            }
        }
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

    suspend fun createRoom(
        name: String,
        description: String,
        locationName: String = "",
        placeId: String? = null,
        locationId: String? = null,
    ): RoomDto? {
        _state.update { it.copy(isCreating = true, error = null) }
        return when (val result = api.createRoom(name, description, locationName, placeId, locationId)) {
            is ApiResult.Success -> {
                _state.update { prev ->
                    val matchingLocation = !locationName.isBlank() || !placeId.isNullOrBlank() || !locationId.isNullOrBlank()
                    prev.copy(
                        rooms = mergeRooms(result.value, prev.rooms),
                        locationRooms = if (matchingLocation && prev.locationRoomsKey == locationKey(locationName, placeId, locationId)) {
                            mergeRooms(result.value, prev.locationRooms)
                        } else {
                            prev.locationRooms
                        },
                        myRooms = if (result.value.createdBy.isNotBlank()) mergeRooms(result.value, prev.myRooms) else prev.myRooms,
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

    suspend fun updateMyMemberName(roomId: String, name: String): Boolean {
        _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds + roomId, error = null) }
        return when (val result = api.updateMyRoomMemberName(roomId, name)) {
            is ApiResult.Success -> {
                updateRoom(result.value)
                _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds - roomId) }
                true
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds - roomId, error = result.message) }
                false
            }
        }
    }

    suspend fun startChat(roomId: String, userIds: List<String>, actionIds: List<String> = emptyList()) =
        api.startRoomChat(roomId, userIds, actionIds)

    suspend fun say(roomId: String, text: String): Boolean {
        _state.update { it.copy(sendingRoomMessageId = roomId, error = null) }
        return when (val result = api.sayInRoom(roomId, text)) {
            is ApiResult.Success -> {
                _state.update { it.copy(sendingRoomMessageId = null) }
                true
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(sendingRoomMessageId = null, error = result.message) }
                false
            }
        }
    }

    suspend fun addMyRoomAction(roomId: String, text: String): RoomDto? =
        mutateRoom(roomId) { api.createRoomAction(roomId, text) }

    suspend fun editMyRoomAction(roomId: String, actionId: String, text: String): RoomDto? =
        mutateRoom(roomId) { api.updateRoomAction(roomId, actionId, text) }

    suspend fun deleteMyRoomAction(roomId: String, actionId: String): RoomDto? =
        mutateRoom(roomId) { api.deleteRoomAction(roomId, actionId) }

    suspend fun editMyRoom(roomId: String, name: String, description: String): RoomDto? {
        _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds + roomId, error = null) }
        return when (val result = api.updateRoom(roomId, name, description)) {
            is ApiResult.Success -> {
                updateRoom(result.value)
                _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds - roomId) }
                result.value
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds - roomId, error = result.message) }
                null
            }
        }
    }

    fun updateRoom(room: RoomDto) {
        _state.update { prev ->
            prev.copy(
                rooms = replaceRoom(room, prev.rooms),
                locationRooms = replaceRoom(room, prev.locationRooms),
                myRooms = replaceRoom(room, prev.myRooms),
            )
        }
    }

    private suspend fun mutateRoom(roomId: String, request: suspend () -> ApiResult<RoomDto>): RoomDto? {
        _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds + roomId, error = null) }
        return when (val result = request()) {
            is ApiResult.Success -> {
                updateRoom(result.value)
                _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds - roomId) }
                result.value
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(mutatingRoomIds = it.mutatingRoomIds - roomId, error = result.message) }
                null
            }
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        fun localizedName(room: RoomDto, language: Language): String =
            localized(room, language, "name", room.name)

        fun localizedDescription(room: RoomDto, language: Language): String =
            localized(room, language, "description", room.description)

        fun localizedText(action: RoomActionDto, language: Language): String {
            val map = if (language == Language.VI) action.translations?.vi else action.translations?.en
            return map?.get("text")?.takeIf { it.isNotBlank() } ?: action.text
        }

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

        private fun locationKey(locationName: String, placeId: String?, locationId: String?): String =
            locationId?.takeIf { it.isNotBlank() }
                ?: placeId?.takeIf { it.isNotBlank() }
                ?: locationName.trim().lowercase()

        private fun replaceRoom(room: RoomDto, rooms: List<RoomDto>): List<RoomDto> {
            val index = rooms.indexOfFirst { it.id == room.id }
            if (index < 0) return rooms
            return rooms.toMutableList().apply { set(index, room) }
        }
    }
}