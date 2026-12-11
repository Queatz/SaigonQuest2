package quest.saigon.android.ui.home

import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.Limits
import quest.saigon.android.media.UiSounds
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.ui.components.SaigonBottomSheet
import quest.saigon.android.ui.components.SaigonOutlinedPillButton
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonSpinner
import quest.saigon.android.ui.components.SaigonTextButton
import quest.saigon.android.ui.components.SaigonTextField
import quest.saigon.android.ui.components.UserAvatar
import quest.saigon.shared.TownSharedClient
import quest.saigon.shared.model.EventPersonDto
import quest.saigon.shared.model.ThingDto
import quest.saigon.shared.store.ThingStore

@Composable
fun InterestedUsersSheet(
    shared: TownSharedClient,
    thing: ThingDto,
    language: Language,
    onDismiss: () -> Unit,
    onLeft: () -> Unit,
    onOpenPlans: () -> Unit,
    onOpenProfile: (String) -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val me = shared.session.state.value.me
    val maxOthers = Limits.PROPOSAL_PARTICIPANTS_MAX - 1
    var people by remember { mutableStateOf<List<EventPersonDto>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var leaving by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    var noteStep by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var showPlansAction by remember { mutableStateOf(false) }

    LaunchedEffect(thing.id) {
        loading = true
        val res = shared.things.interested(thing.id)
        people = res?.people.orEmpty().filter { it.id != me?.id }
        loading = false
    }

    val selectedPeople = people.filter { it.id in selected }
    val planLabel = if (selected.isEmpty()) {
        Copy.text(
            language,
            "planWithEveryone",
            mapOf("count" to (minOf(maxOthers, people.size) + 1).toString()),
        )
    } else {
        val names = when (selectedPeople.size) {
            1 -> selectedPeople[0].name
            2 -> Copy.text(
                language,
                "andJoin",
                mapOf("a" to selectedPeople[0].name, "b" to selectedPeople[1].name),
            )
            else -> selectedPeople.joinToString(", ") { it.name }
        }
        Copy.text(language, "planWithNames", mapOf("names" to names))
    }

    SaigonBottomSheet(
        title = Copy.text(language, "interestedUsers"),
        onDismiss = onDismiss,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 28.dp),
        ) {
            if (thing.text.isNotBlank()) {
                Text(
                    text = ThingStore.localizedText(thing, language),
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                )
                Spacer(modifier = Modifier.height(4.dp))
            }
            Text(
                text = ThingStore.localizedTopicName(thing, language).ifBlank { Copy.text(language, "other") },
                color = tokens.muted,
                fontSize = 13.sp,
            )
            Spacer(modifier = Modifier.height(12.dp))
            if (noteStep) {
                Text(
                    text = planLabel,
                    color = tokens.text,
                    fontWeight = FontWeight.Bold,
                    fontSize = 15.sp,
                )
                Spacer(modifier = Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy((-8).dp)) {
                    if (me != null) {
                        UserAvatar(
                            photoUrl = me.photoUrl,
                            name = me.name,
                            size = 36.dp,
                            borderColor = tokens.card,
                            borderWidth = 2.dp,
                            modifier = Modifier.clickable {
                                UiSounds.tap()
                                onOpenProfile(me.id)
                            },
                        )
                    }
                    (if (selected.isEmpty()) people.take(maxOthers) else selectedPeople).forEach { person ->
                        UserAvatar(
                            photoUrl = person.photoUrl,
                            name = person.name,
                            size = 36.dp,
                            borderColor = tokens.card,
                            borderWidth = 2.dp,
                            modifier = Modifier.clickable {
                                UiSounds.tap()
                                onOpenProfile(person.id)
                            },
                        )
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))
                SaigonTextField(
                    value = note,
                    onValueChange = { note = it },
                    placeholder = Copy.text(language, "proposalNotePlaceholder"),
                    singleLine = false,
                    minLines = 2,
                    containerColor = tokens.card,
                    autoFocus = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                errorMessage?.let { msg ->
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(text = msg, color = tokens.danger, fontSize = 13.sp)
                }
                if (showPlansAction) {
                    Spacer(modifier = Modifier.height(8.dp))
                    SaigonOutlinedPillButton(
                        text = Copy.text(language, "activePlans"),
                        onClick = {
                            UiSounds.tap()
                            onOpenPlans()
                        },
                    )
                }
                Spacer(modifier = Modifier.height(14.dp))
                SaigonPrimaryButton(
                    text = Copy.text(language, "sendProposal"),
                    onClick = {
                        UiSounds.tap()
                        scope.launch {
                            sending = true
                            errorMessage = null
                            showPlansAction = false
                            val userIds = if (selected.isEmpty()) {
                                people.take(maxOthers).map { it.id }
                            } else {
                                selected.toList()
                            }
                            val created = shared.proposals.createProposal(thing.id, note.trim(), userIds)
                            sending = false
                            if (created != null) {
                                UiSounds.success()
                                Toast.makeText(context, Copy.text(language, "proposalSent"), Toast.LENGTH_SHORT).show()
                                onDismiss()
                            } else {
                                val code = shared.proposals.state.value.errorCode
                                showPlansAction = code == "too_many_proposals"
                                errorMessage = if (code == "too_many_proposals") {
                                    Copy.text(language, "tooManyProposals")
                                } else {
                                    shared.proposals.state.value.error ?: Copy.text(language, "errorGeneric")
                                }
                            }
                        }
                    },
                    loading = sending,
                    enabled = !sending,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(modifier = Modifier.height(6.dp))
                SaigonTextButton(
                    text = Copy.text(language, "back"),
                    onClick = { noteStep = false; errorMessage = null; showPlansAction = false },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LazyColumn(
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                    modifier = Modifier.heightIn(max = 380.dp),
                ) {
                    if (thing.interested && me != null) {
                        item(key = "you") {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 4.dp, vertical = 8.dp),
                            ) {
                                UserAvatar(
                                    photoUrl = me.photoUrl,
                                    name = me.name,
                                    size = 44.dp,
                                    modifier = Modifier.clickable {
                                        UiSounds.tap()
                                        onOpenProfile(me.id)
                                    },
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = Copy.text(language, "youLabel"),
                                        color = tokens.text,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                    )
                                    val youSecondary = listOfNotNull(
                                        me.location.takeIf { it.isNotBlank() },
                                        me.intro.takeIf { it.isNotBlank() },
                                    ).joinToString(" · ")
                                    if (youSecondary.isNotBlank()) {
                                        Text(
                                            text = youSecondary,
                                            color = tokens.muted,
                                            fontSize = 12.sp,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                SaigonOutlinedPillButton(
                                    text = Copy.text(language, "countMeOut"),
                                    onClick = {
                                        UiSounds.tap()
                                        scope.launch {
                                            leaving = true
                                            shared.things.toggleInterest(thing.id, currentlyInterested = true)
                                            leaving = false
                                            onLeft()
                                        }
                                    },
                                    enabled = !leaving,
                                )
                            }
                        }
                    }
                    if (loading) {
                        item(key = "loading") {
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 18.dp),
                            ) {
                                SaigonSpinner()
                            }
                        }
                    } else {
                        items(people, key = { it.id }) { person ->
                            val isSelected = person.id in selected
                            InterestedPersonRow(
                                photoUrl = person.photoUrl,
                                name = person.name,
                                location = person.location,
                                intro = person.intro,
                                selectable = true,
                                selected = isSelected,
                                onFaceClick = {
                                    UiSounds.tap()
                                    onOpenProfile(person.id)
                                },
                                onClick = {
                                    UiSounds.toggle()
                                    selected = if (isSelected) {
                                        selected - person.id
                                    } else if (selected.size >= maxOthers) {
                                        Toast.makeText(context, Copy.text(language, "maxPeopleToast"), Toast.LENGTH_SHORT).show()
                                        selected
                                    } else {
                                        selected + person.id
                                    }
                                },
                            )
                        }
                        if (people.isEmpty() && !thing.interested) {
                            item(key = "empty") {
                                Text(
                                    text = Copy.text(language, "noOneInterested"),
                                    color = tokens.muted,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(vertical = 12.dp),
                                )
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(14.dp))
                SaigonPrimaryButton(
                    text = planLabel,
                    onClick = {
                        UiSounds.tap()
                        noteStep = true
                    },
                    enabled = people.isNotEmpty() && !sending,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

@Composable
private fun InterestedPersonRow(
    photoUrl: String?,
    name: String,
    location: String?,
    intro: String? = null,
    enabled: Boolean = true,
    selectable: Boolean = false,
    selected: Boolean = false,
    onFaceClick: (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val tokens = LocalSaigonTokens.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        UserAvatar(
            photoUrl = photoUrl,
            name = name,
            size = 44.dp,
            modifier = if (onFaceClick != null) Modifier.clickable(onClick = onFaceClick) else Modifier,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                color = tokens.text,
                fontWeight = FontWeight.Bold,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val secondary = listOfNotNull(
                location?.takeIf { it.isNotBlank() },
                intro?.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (secondary.isNotBlank()) {
                Text(
                    text = secondary,
                    color = tokens.muted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selectable) {
            val checkScale = remember { Animatable(1f) }
            LaunchedEffect(selected) {
                if (selected) {
                    checkScale.snapTo(0.6f)
                    checkScale.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = 500f))
                }
            }
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(24.dp)
                    .graphicsLayer {
                        scaleX = checkScale.value
                        scaleY = checkScale.value
                    }
                    .clip(CircleShape)
                    .then(
                        if (selected) Modifier.background(tokens.accent)
                        else Modifier.border(2.dp, tokens.line, CircleShape),
                    ),
            ) {
                if (selected) {
                    Icon(
                        imageVector = Icons.Filled.Check,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}
