package quest.saigon.android.ui.home

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.ceil
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.android.media.UiSounds
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.ui.components.SaigonBottomSheet
import quest.saigon.android.ui.components.SaigonCard
import quest.saigon.android.ui.components.SaigonOutlinedPillButton
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.UserAvatar
import quest.saigon.android.ui.components.saigonSoftShadow
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.ProposalDto
import quest.saigon.shared.store.ThingStore
import quest.saigon.shared.platform.currentTimeMillis

@Composable
fun PeekSheet(
    shared: TownSharedClient,
    language: Language,
    onDismiss: () -> Unit,
    onOpenChat: (String) -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by shared.proposals.state.collectAsState()

    LaunchedEffect(Unit) {
        shared.proposals.refresh()
    }

    val activePlans = state.plans.filter { it.chatId.isNotBlank() && !it.cancelled }
    val pendingOutgoing = state.outgoing.filter { !it.cancelled && it.chatId.isBlank() }

    SaigonBottomSheet(
        title = Copy.text(language, "activePlans"),
        onDismiss = onDismiss,
        skipPartiallyExpanded = false,
    ) {
        LazyColumn(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 460.dp)
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            if (state.incoming.isNotEmpty()) {
                item(key = "incoming-header") {
                    Text(
                        text = Copy.text(language, "incomingProposals"),
                        color = tokens.text,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                    )
                }
                items(state.incoming, key = { it.id }) { proposal ->
                    IncomingProposalCard(
                        proposal = proposal,
                        language = language,
                        busy = state.isMutating,
                        onOpenProfile = onOpenProfile,
                        onAccept = {
                            UiSounds.tap()
                            scope.launch {
                                val updated = shared.proposals.accept(proposal.id)
                                val code = shared.proposals.state.value.errorCode
                                if (updated != null && updated.chatId.isNotBlank()) {
                                    onDismiss()
                                    onOpenChat(updated.chatId)
                                } else if (code == "proposal_expired" || code == "proposal_cancelled") {
                                    Toast.makeText(context, Copy.text(language, "proposalExpired"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onDecline = {
                            UiSounds.tap()
                            scope.launch {
                                shared.proposals.decline(proposal.id)
                                val code = shared.proposals.state.value.errorCode
                                if (code == "proposal_expired" || code == "proposal_cancelled") {
                                    Toast.makeText(context, Copy.text(language, "proposalExpired"), Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                    )
                }
            }
            if (activePlans.isNotEmpty()) {
                item(key = "plans-header") {
                    Text(
                        text = Copy.text(language, "activePlans"),
                        color = tokens.text,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(activePlans, key = { it.id }) { plan ->
                    PlanRow(
                        plan = plan,
                        language = language,
                        onClick = {
                            UiSounds.tap()
                            onDismiss()
                            onOpenChat(plan.chatId)
                        },
                        onDismissPlan = {
                            UiSounds.tap()
                            scope.launch { shared.proposals.dismissPlan(plan.id) }
                        },
                    )
                }
            }
            if (pendingOutgoing.isNotEmpty()) {
                item(key = "outgoing-header") {
                    Text(
                        text = Copy.text(language, "yourPendingProposals"),
                        color = tokens.text,
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                items(pendingOutgoing, key = { it.id }) { proposal ->
                    OutgoingProposalCard(
                        proposal = proposal,
                        language = language,
                        busy = state.isMutating,
                        onCancel = {
                            UiSounds.tap()
                            scope.launch { shared.proposals.cancel(proposal.id) }
                        },
                    )
                }
            }
            if (state.incoming.isEmpty() && activePlans.isEmpty() && pendingOutgoing.isEmpty()) {
                item(key = "empty") {
                    Text(
                        text = Copy.text(language, "noNotifications"),
                        color = tokens.muted,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(vertical = 16.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun IncomingProposalCard(
    proposal: ProposalDto,
    language: Language,
    busy: Boolean,
    onOpenProfile: (String) -> Unit,
    onAccept: () -> Unit,
    onDecline: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val daysLeft = ceil((proposal.expiresAt - currentTimeMillis()).toDouble() / 86_400_000.0).toInt().coerceAtLeast(1)
    val expiryKey = if (daysLeft == 1) "expiresInDays.one" else "expiresInDays"
    SaigonCard(modifier = Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            UserAvatar(photoUrl = proposal.senderPhotoUrl, name = proposal.senderName, size = 36.dp)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = Copy.text(language, "notificationProposalReceived", mapOf("name" to proposal.senderName)),
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
                Text(
                    text = Copy.text(language, expiryKey, mapOf("count" to daysLeft.toString())),
                    color = tokens.muted,
                    fontSize = 12.sp,
                )
            }
        }
        if (proposal.thingText.isNotBlank()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = ThingStore.localizedProposalText(proposal, language), color = tokens.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = ThingStore.localizedProposalTopicName(proposal, language).ifBlank { Copy.text(language, "other") },
            color = tokens.muted,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
        if (proposal.note.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = proposal.note, color = tokens.muted, fontSize = 13.sp)
        }
        if (proposal.people.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    proposal.people.take(6).forEach { person ->
                        UserAvatar(
                            photoUrl = person.photoUrl,
                            name = person.name,
                            size = 28.dp,
                            borderColor = tokens.card,
                            borderWidth = 2.dp,
                            modifier = Modifier.clickable {
                                UiSounds.tap()
                                onOpenProfile(person.id)
                            },
                        )
                    }
                }
                Text(
                    text = Copy.text(
                        language,
                        if (proposal.people.size == 1) "wantMembersCount.one" else "wantMembersCount",
                        mapOf("count" to proposal.people.size.toString()),
                    ),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = tokens.muted,
                )
            }
        }
        Spacer(modifier = Modifier.height(10.dp))
        SaigonPrimaryButton(
            text = Copy.text(language, "accept"),
            onClick = onAccept,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(modifier = Modifier.height(6.dp))
        SaigonOutlinedPillButton(
            text = Copy.text(language, "decline"),
            onClick = onDecline,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun PlanRow(
    plan: ProposalDto,
    language: Language,
    onClick: () -> Unit,
    onDismissPlan: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .saigonSoftShadow(RoundedCornerShape(16.dp), 3.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(tokens.card)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        UserAvatar(photoUrl = plan.senderPhotoUrl, name = plan.senderName, size = 40.dp)
        Column(modifier = Modifier.weight(1f)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = ThingStore.localizedProposalText(plan, language).ifBlank { plan.senderName },
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (plan.unreadCount > 0L) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(Color(0xFFE5484D)),
                    )
                }
            }
            val preview = if (plan.lastMessageText.isNotBlank()) {
                if (plan.lastMessageSenderName.isNotBlank()) "${plan.lastMessageSenderName}: ${plan.lastMessageText}" else plan.lastMessageText
            } else {
                plan.people.joinToString(", ") { it.name }
            }
            if (preview.isNotBlank()) {
                Text(
                    text = preview,
                    color = tokens.muted,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        IconButton(onClick = onDismissPlan, modifier = Modifier.size(32.dp)) {
            Icon(
                imageVector = Icons.Filled.Close,
                contentDescription = Copy.text(language, "dismissPlan"),
                tint = tokens.muted,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun OutgoingProposalCard(
    proposal: ProposalDto,
    language: Language,
    busy: Boolean,
    onCancel: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    SaigonCard(modifier = Modifier.fillMaxWidth()) {
        if (proposal.thingText.isNotBlank()) {
            Text(text = ThingStore.localizedProposalText(proposal, language), color = tokens.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        if (proposal.note.isNotBlank()) {
            Spacer(modifier = Modifier.height(4.dp))
            Text(text = proposal.note, color = tokens.muted, fontSize = 13.sp)
        }
        if (proposal.people.isNotEmpty()) {
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = proposal.people.joinToString(", ") { it.name },
                color = tokens.muted,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        SaigonOutlinedPillButton(
            text = Copy.text(language, "cancelProposal"),
            onClick = onCancel,
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
