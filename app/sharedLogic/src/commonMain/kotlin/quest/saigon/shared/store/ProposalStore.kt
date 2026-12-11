package quest.saigon.shared.store

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import quest.saigon.shared.model.MeDto
import quest.saigon.shared.model.ProposalDto
import quest.saigon.shared.network.ApiResult
import quest.saigon.shared.network.TownApiClient

data class ProposalUiState(
    val incoming: List<ProposalDto> = emptyList(),
    val outgoing: List<ProposalDto> = emptyList(),
    val plans: List<ProposalDto> = emptyList(),
    val isLoading: Boolean = false,
    val isMutating: Boolean = false,
    val error: String? = null,
    val errorCode: String? = null,
)

class ProposalStore(
    private val api: TownApiClient,
    private val scope: CoroutineScope,
    private val notifications: NotificationStore,
    private val meProvider: () -> MeDto? = { null },
    private val saveDismissed: suspend (List<String>) -> Boolean = { true },
) {
    private val _state = MutableStateFlow(ProposalUiState())
    val state: StateFlow<ProposalUiState> = _state.asStateFlow()
    private var lastHandledNotificationId: String? = null

    init {
        scope.launch {
            notifications.state.collect { notificationState ->
                val latest = notificationState.latestNotification ?: return@collect
                if (!latest.type.startsWith("proposal_")) return@collect
                if (latest.id == lastHandledNotificationId) return@collect
                lastHandledNotificationId = latest.id
                refresh()
            }
        }
    }

    fun refresh() {
        scope.launch {
            _state.update { it.copy(isLoading = true, error = null) }
            val incoming = api.getMyProposals(box = null)
            val outgoing = api.getMyProposals(box = "outgoing")
            val plans = api.getMyProposals(box = "plans")
            val failure = listOf(incoming, outgoing, plans).filterIsInstance<ApiResult.Failure>().firstOrNull()
            _state.update { prev ->
                prev.copy(
                    incoming = (incoming as? ApiResult.Success)?.value?.proposals ?: prev.incoming,
                    outgoing = (outgoing as? ApiResult.Success)?.value?.proposals ?: prev.outgoing,
                    plans = (plans as? ApiResult.Success)?.value?.proposals ?: prev.plans,
                    isLoading = false,
                    error = failure?.message,
                )
            }
        }
    }

    suspend fun createProposal(thingId: String, note: String, userIds: List<String>): ProposalDto? {
        _state.update { it.copy(isMutating = true, error = null, errorCode = null) }
        return when (val res = api.createProposal(thingId, note, userIds)) {
            is ApiResult.Success -> {
                val created = res.value
                _state.update { prev ->
                    prev.copy(
                        outgoing = listOf(created) + prev.outgoing.filterNot { it.id == created.id },
                        isMutating = false,
                    )
                }
                created
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message, errorCode = res.code) }
                null
            }
        }
    }

    suspend fun accept(id: String): ProposalDto? {
        _state.update { it.copy(isMutating = true, error = null, errorCode = null) }
        return when (val res = api.acceptProposal(id)) {
            is ApiResult.Success -> {
                val updated = res.value
                notifications.updateProposalStatus(id, "accepted", updated.chatId)
                _state.update { prev ->
                    prev.copy(
                        incoming = prev.incoming.filterNot { it.id == id },
                        plans = listOf(updated) + prev.plans.filterNot { it.id == id },
                        isMutating = false,
                    )
                }
                updated
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message, errorCode = res.code) }
                if (res.code == "proposal_expired" || res.code == "proposal_cancelled" || res.code == "proposal_not_pending") refresh()
                null
            }
        }
    }

    suspend fun decline(id: String): ProposalDto? {
        _state.update { it.copy(isMutating = true, error = null, errorCode = null) }
        return when (val res = api.declineProposal(id)) {
            is ApiResult.Success -> {
                val updated = res.value
                notifications.updateProposalStatus(id, "declined")
                _state.update { prev ->
                    prev.copy(incoming = prev.incoming.filterNot { it.id == id }, isMutating = false)
                }
                updated
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message, errorCode = res.code) }
                if (res.code == "proposal_expired" || res.code == "proposal_cancelled" || res.code == "proposal_not_pending") refresh()
                null
            }
        }
    }

    suspend fun cancel(id: String): ProposalDto? {
        _state.update { it.copy(isMutating = true, error = null, errorCode = null) }
        return when (val res = api.cancelProposal(id)) {
            is ApiResult.Success -> {
                val updated = res.value
                notifications.updateProposalStatus(id, "cancelled")
                _state.update { prev ->
                    prev.copy(
                        outgoing = prev.outgoing.map { if (it.id == id) updated else it },
                        isMutating = false,
                    )
                }
                updated
            }
            is ApiResult.Failure -> {
                _state.update { it.copy(isMutating = false, error = res.message, errorCode = res.code) }
                null
            }
        }
    }

    suspend fun dismissPlan(proposalId: String): Boolean {
        val removed = _state.value.plans.firstOrNull { it.id == proposalId } ?: return false
        val nextDismissed = (meProvider()?.dismissedPlans.orEmpty() + proposalId).distinct()
        _state.update { prev -> prev.copy(plans = prev.plans.filterNot { it.id == proposalId }) }
        return if (saveDismissed(nextDismissed)) {
            true
        } else {
            _state.update { prev ->
                prev.copy(plans = (prev.plans + removed).sortedByDescending { it.createdAt })
            }
            false
        }
    }

    fun clearError() {
        _state.update { it.copy(error = null, errorCode = null) }
    }
}
