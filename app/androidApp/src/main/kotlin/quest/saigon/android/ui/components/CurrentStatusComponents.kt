package quest.saigon.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.layout.onSizeChanged
import quest.saigon.Copy
import quest.saigon.CurrentStatusDuration
import quest.saigon.Language
import quest.saigon.Limits
import quest.saigon.balancedTwoLineText
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.shared.model.CurrentStatusDto
import quest.saigon.shared.store.CurrentStatusStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun CurrentStatusRow(
    statuses: List<CurrentStatusDto>,
    language: Language,
    onAdd: () -> Unit,
    onStatusClick: (CurrentStatusDto) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    var pauseUntil by remember { mutableLongStateOf(0L) }
    var viewportWidth by remember { mutableLongStateOf(0L) }
    val statusIds = statuses.map { it.id }
    var hasOverflow by remember(statusIds, viewportWidth) { mutableStateOf(false) }
    val baseCount = statuses.size + 1

    LaunchedEffect(statusIds) {
        listState.scrollToItem(0)
    }

    LaunchedEffect(listState, statusIds, viewportWidth, hasOverflow) {
        while (true) {
            delay(100L)
            if (System.currentTimeMillis() < pauseUntil || viewportWidth <= 0L) continue
            if (!hasOverflow) {
                if (listState.layoutInfo.visibleItemsInfo.isNotEmpty() && listState.canScrollForward) hasOverflow = true
                continue
            }
            if (listState.canScrollForward) listState.scrollBy(viewportWidth.toFloat() / 600f)
        }
    }

    LazyRow(
        state = listState,
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier
            .fillMaxWidth()
            .onSizeChanged { viewportWidth = it.width.toLong() }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        if (awaitPointerEvent().type == PointerEventType.Press) {
                            pauseUntil = System.currentTimeMillis() + 5_000L
                        }
                    }
                }
            },
    ) {
        items(baseCount, key = { index -> if (index == 0) "current-status-add" else statuses[index - 1].id }) { index ->
            if (index == 0) {
                CurrentStatusAddPill(language, onAdd)
            } else {
                val status = statuses[index - 1]
                CurrentStatusPill(status, language, onClick = { onStatusClick(status) })
            }
        }
    }
}

@Composable
private fun CurrentStatusAddPill(language: Language, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.White.copy(alpha = 0.14f),
        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.82f)),
        modifier = Modifier
            .height(42.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 5.dp, end = 13.dp),
        ) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(32.dp),
            ) {
                Text("+", color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Normal)
            }
            Text(
                Copy.text(language, "currentStatusAdd"),
                color = Color.White,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CurrentStatusPill(status: CurrentStatusDto, language: Language, onClick: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = Color.White,
        modifier = Modifier
            .heightIn(min = 42.dp)
            .widthIn(max = 360.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(start = 5.dp, end = 13.dp),
        ) {
            UserAvatar(
                photoUrl = status.photoUrl,
                name = status.userName,
                size = 32.dp,
                borderWidth = 0.dp,
            )
            Text(
                text = balancedTwoLineText(CurrentStatusStore.chipLabel(status, language)),
                color = Color(0xFF24211F),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}

@Composable
fun CurrentStatusCreateDialog(
    language: Language,
    onDismiss: () -> Unit,
    onCreate: suspend (String, String) -> Boolean,
) {
    val tokens = LocalSaigonTokens.current
    var text by remember { mutableStateOf("") }
    var duration by remember { mutableStateOf(CurrentStatusDuration.LONG_TERM) }
    var menuExpanded by remember { mutableStateOf(false) }
    var submitting by remember { mutableStateOf(false) }
    var invalid by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val durationOptions = listOf(
        CurrentStatusDuration.TODAY to "currentStatusToday",
        CurrentStatusDuration.WEEK to "currentStatusWeek",
        CurrentStatusDuration.MONTH to "currentStatusMonth",
        CurrentStatusDuration.YEAR to "currentStatusYear",
        CurrentStatusDuration.LONG_TERM to "currentStatusLongTerm",
    )

    SaigonDialog(onDismiss = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(Copy.text(language, "currentStatusTitle"), color = tokens.text, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
            SaigonTextField(
                value = text,
                onValueChange = { text = it.take(Limits.STATUS_TEXT_MAX); invalid = false },
                placeholder = Copy.text(language, "currentStatusPlaceholder"),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text(Copy.text(language, "currentStatusDuration"), color = tokens.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            Box {
                SaigonOutlinedPillButton(
                    text = Copy.text(language, durationOptions.first { it.first == duration }.second),
                    onClick = { menuExpanded = true },
                    modifier = Modifier.fillMaxWidth(),
                )
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    durationOptions.forEach { (key, label) ->
                        DropdownMenuItem(
                            text = { Text(Copy.text(language, label)) },
                            onClick = { duration = key; menuExpanded = false },
                        )
                    }
                }
            }
            if (invalid) Text(Copy.text(language, "invalidStatus"), color = tokens.danger, fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SaigonTextButton(
                    text = Copy.text(language, "cancel"),
                    onClick = onDismiss,
                    enabled = !submitting,
                    modifier = Modifier.weight(1f),
                )
                SaigonPrimaryButton(
                    text = Copy.text(language, "save"),
                    enabled = text.isNotBlank() && !submitting,
                    loading = submitting,
                    onClick = {
                        val trimmed = text.trim()
                        if (trimmed.isEmpty()) {
                            invalid = true
                        } else {
                            scope.launch {
                                submitting = true
                                if (onCreate(trimmed, duration)) onDismiss() else invalid = true
                                submitting = false
                            }
                        }
                    },
                    modifier = Modifier.weight(1.3f),
                )
            }
        }
    }
}

@Composable
fun CurrentStatusDeleteDialog(
    statusText: String,
    language: Language,
    loading: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    SaigonConfirmDialog(
        title = Copy.text(language, "currentStatusDeleteAsk"),
        hint = statusText,
        confirmLabel = Copy.text(language, "delete"),
        cancelLabel = Copy.text(language, "cancel"),
        loading = loading,
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
