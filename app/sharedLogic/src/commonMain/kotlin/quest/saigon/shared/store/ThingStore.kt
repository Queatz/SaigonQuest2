package quest.saigon.shared.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import quest.saigon.Language
import quest.saigon.Limits
import quest.saigon.shared.model.*
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient

data class ThingUiState(
    val things: List<ThingDto> = emptyList(),
    val nextCursor: String? = null,
    val topics: List<TopicDto> = emptyList(),
    val selectedTopicIds: Set<String> = emptySet(),
    val popular: Boolean = true,
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val isMutating: Boolean = false,
    val error: String? = null,
)

class ThingStore(
    private val api: TownApiClient,
    private val scope: CoroutineScope,
    private val meProvider: () -> MeDto? = { null },
    private val saveTopics: suspend (List<String>) -> Boolean = { true },
) {
    private val _state = MutableStateFlow(ThingUiState())
    val state: StateFlow<ThingUiState> = _state.asStateFlow()
    private var thingsRequestGeneration = 0
    private var prefsJob: Job? = null
    private var prefsSeeded = false

    fun loadTopics() {
        scope.launch {
            when (val res = api.getTopics()) {
                is ApiResult.Success -> {
                    val topics = res.value.topics
                    _state.update { it.copy(topics = topics) }
                    if (!prefsSeeded) {
                        prefsSeeded = true
                        val validIds = topics.mapTo(HashSet()) { it.id }
                        val saved = meProvider()?.selectedTopics?.filter { it in validIds }?.toSet().orEmpty()
                        if (saved.isNotEmpty() && saved != _state.value.selectedTopicIds) {
                            _state.update { it.copy(selectedTopicIds = saved) }
                            loadThings()
                        }
                    }
                }
                is ApiResult.Failure -> Unit
            }
        }
    }

    private fun schedulePrefsWrite() {
        prefsJob?.cancel()
        val topics = _state.value.selectedTopicIds.toList()
        prefsJob = scope.launch {
            delay(600)
            saveTopics(topics)
        }
    }

    fun loadThings() {
        val generation = ++thingsRequestGeneration
        val filters = _state.value
        scope.launch {
            _state.update { it.copy(isLoading = true, isLoadingMore = false, error = null) }
            when (val res = api.getThings(filters.selectedTopicIds.toList(), filters.popular, cursor = null)) {
                is ApiResult.Success -> {
                    if (generation != thingsRequestGeneration) return@launch
                    _state.update {
                        it.copy(
                            things = res.value.things,
                            nextCursor = res.value.nextCursor,
                            isLoading = false,
                        )
                    }
                }
                is ApiResult.Failure -> {
                    if (generation != thingsRequestGeneration) return@launch
                    _state.update { it.copy(isLoading = false, error = res.message) }
                }
            }
        }
    }

    fun loadMore() {
        val current = _state.value
        val cursor = current.nextCursor ?: return
        if (current.isLoading || current.isLoadingMore) return
        val generation = thingsRequestGeneration
        scope.launch {
            _state.update { it.copy(isLoadingMore = true, error = null) }
            when (val res = api.getThings(current.selectedTopicIds.toList(), current.popular, cursor = cursor)) {
                is ApiResult.Success -> {
                    if (generation != thingsRequestGeneration) return@launch
                    _state.update { prev ->
                        val seen = prev.things.mapTo(HashSet()) { it.id }
                        prev.copy(
                            things = prev.things + res.value.things.filter { seen.add(it.id) },
                            nextCursor = res.value.nextCursor,
                            isLoadingMore = false,
                        )
                    }
                }
                is ApiResult.Failure -> {
                    if (generation != thingsRequestGeneration) return@launch
                    _state.update { it.copy(isLoadingMore = false, error = res.message) }
                }
            }
        }
    }

    fun setPopular(popular: Boolean) {
        if (_state.value.popular == popular) return
        _state.update { it.copy(popular = popular) }
        loadThings()
    }

    fun toggleTopic(topicId: String) {
        _state.update { prev ->
            prev.copy(
                selectedTopicIds = if (topicId in prev.selectedTopicIds) {
                    prev.selectedTopicIds - topicId
                } else {
                    prev.selectedTopicIds + topicId
                },
            )
        }
        schedulePrefsWrite()
        loadThings()
    }

    suspend fun createThing(request: CreateThingRequest): ThingDto? {
        _state.update { it.copy(isMutating = true, error = null) }
        return when (val res = api.createThing(request)) {
            is ApiResult.Success -> {
                val created = res.value
                _state.update { prev ->
                    prev.copy(
                        things = listOf(created) + prev.things.filterNot { it.id == created.id },
                        isMutating = false,
                    )
                }
                loadTopics()
                created
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message) }
                null
            }
        }
    }

    suspend fun toggleInterest(id: String, currentlyInterested: Boolean): ThingDto? {
        val prevThing = _state.value.things.firstOrNull { it.id == id }
        val me = meProvider()
        if (prevThing != null) {
            _state.update { prev ->
                prev.copy(
                    things = prev.things.map {
                        if (it.id == id) {
                            it.copy(
                                interested = !currentlyInterested,
                                interestedCount = (it.interestedCount + if (currentlyInterested) -1 else 1).coerceAtLeast(0),
                                interestedPeople = if (currentlyInterested) {
                                    it.interestedPeople.filterNot { person -> person.id == me?.id }
                                } else {
                                    val self = me?.let { m ->
                                        EventPersonDto(
                                            id = m.id,
                                            name = m.name,
                                            photoUrl = m.photoUrl,
                                            location = m.location,
                                            intro = m.intro,
                                        )
                                    }
                                    if (self == null) {
                                        it.interestedPeople
                                    } else {
                                        (listOf(self) + it.interestedPeople.filterNot { person -> person.id == self.id })
                                            .take(Limits.THING_CARD_INTERESTED_LIMIT)
                                    }
                                },
                            )
                        } else {
                            it
                        }
                    },
                )
            }
        }
        val res = if (currentlyInterested) api.leaveThing(id) else api.joinThing(id)
        return when (res) {
            is ApiResult.Success -> {
                val updated = res.value
                _state.update { prev ->
                    prev.copy(things = prev.things.map { if (it.id == updated.id) updated else it })
                }
                updated
            }
            is ApiResult.Failure -> {
                if (prevThing != null) {
                    _state.update { prev ->
                        prev.copy(
                            things = prev.things.map { if (it.id == id) prevThing else it },
                            error = res.message,
                        )
                    }
                } else {
                    _state.update { it.copy(error = res.message) }
                }
                null
            }
        }
    }

    suspend fun deleteThing(id: String): Boolean {
        _state.update { it.copy(isMutating = true, error = null) }
        return when (val res = api.deleteThing(id)) {
            is ApiResult.Success -> {
                _state.update { prev ->
                    prev.copy(things = prev.things.filterNot { it.id == id }, isMutating = false)
                }
                loadTopics()
                true
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message) }
                false
            }
        }
    }

    suspend fun uploadPhoto(id: String, photo: ByteArray): ThingDto? {
        _state.update { it.copy(isMutating = true, error = null) }
        return when (val res = api.uploadThingPhoto(id, photo)) {
            is ApiResult.Success -> {
                val updated = res.value
                _state.update { prev ->
                    prev.copy(
                        things = prev.things.map { if (it.id == updated.id) updated else it },
                        isMutating = false,
                    )
                }
                updated
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message) }
                null
            }
        }
    }

    suspend fun interested(id: String, cursor: String? = null): ThingInterestedResponse? {
        return when (val res = api.getThingInterested(id, cursor)) {
            is ApiResult.Success -> res.value
            is ApiResult.Failure -> {
                _state.update { it.copy(error = res.message) }
                null
            }
        }
    }

    suspend fun get(id: String): ThingDto? {
        return when (val res = api.getThing(id)) {
            is ApiResult.Success -> res.value
            is ApiResult.Failure -> {
                _state.update { it.copy(error = res.message) }
                null
            }
        }
    }

    suspend fun myInterests(cursor: String? = null): ThingsPageDto? {
        return when (val res = api.getMyInterests(cursor)) {
            is ApiResult.Success -> res.value
            is ApiResult.Failure -> {
                _state.update { it.copy(error = res.message) }
                null
            }
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        fun localizedText(thing: ThingDto, language: Language): String {
            val map = if (language == Language.VI) thing.translations?.vi else thing.translations?.en
            return map?.get("text")?.takeIf { it.isNotBlank() } ?: thing.text
        }

        fun localizedTopicName(thing: ThingDto, language: Language): String {
            val map = if (language == Language.VI) thing.translations?.vi else thing.translations?.en
            return map?.get("topicName")?.takeIf { it.isNotBlank() } ?: thing.topicName.orEmpty()
        }

        fun localizedTopicName(topic: TopicDto, language: Language): String {
            val map = if (language == Language.VI) topic.translations?.vi else topic.translations?.en
            return map?.get("name")?.takeIf { it.isNotBlank() } ?: topic.name
        }

        fun localizedProposalText(proposal: ProposalDto, language: Language): String {
            val map = if (language == Language.VI) proposal.translations?.vi else proposal.translations?.en
            return map?.get("text")?.takeIf { it.isNotBlank() } ?: proposal.thingText
        }

        fun localizedProposalTopicName(proposal: ProposalDto, language: Language): String {
            val map = if (language == Language.VI) proposal.translations?.vi else proposal.translations?.en
            return map?.get("topicName")?.takeIf { it.isNotBlank() } ?: proposal.topicName
        }
    }
}
