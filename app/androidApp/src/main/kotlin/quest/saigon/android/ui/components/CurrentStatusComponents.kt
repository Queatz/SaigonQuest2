package quest.saigon.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.draw.innerShadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.shadow.Shadow as DrawShadow
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpOffset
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

private val FeedChromeBrush = Brush.verticalGradient(
    colors = listOf(Color.White.copy(alpha = 0.95f), Color.White.copy(alpha = 0.75f)),
)

internal fun Modifier.embossedChrome(shape: Shape, background: Brush = FeedChromeBrush): Modifier =
    dropShadow(
        shape = shape,
        shadow = DrawShadow(
            radius = 4.dp,
            spread = 0.dp,
            color = Color.Black.copy(alpha = 0.25f),
            offset = DpOffset(0.dp, 2.dp),
        ),
    )
        .background(background, shape)
        .innerShadow(
            shape = shape,
            shadow = DrawShadow(
                radius = 4.dp,
                spread = 0.dp,
                color = Color.Black.copy(alpha = 0.25f),
                offset = DpOffset(0.dp, (-2).dp),
            ),
        )
        .innerShadow(
            shape = shape,
            shadow = DrawShadow(
                radius = 1.dp,
                spread = 1.dp,
                color = Color.White.copy(alpha = 0.92f),
                offset = DpOffset(0.dp, (-1).dp),
            ),
        )
        .clip(shape)

internal fun Modifier.pillBtnChrome(shape: Shape): Modifier =
    embossedChrome(shape, SolidColor(Color.White.copy(alpha = 0.4f)))
        .border(2.dp, Color.White, shape)

@Composable
fun CurrentStatusRow(
    statuses: List<CurrentStatusDto>,
    language: Language,
    onAdd: () -> Unit,
    onStatusClick: (CurrentStatusDto) -> Unit,
    modifier: Modifier = Modifier,
    leadingContent: (@Composable () -> Unit)? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    var pauseUntil by remember { mutableLongStateOf(0L) }
    var viewportWidth by remember { mutableLongStateOf(0L) }
    val statusIds = statuses.map { it.id }
    var hasOverflow by remember(statusIds, viewportWidth) { mutableStateOf(false) }
    val leadingCount = if (leadingContent != null) 1 else 0
    val baseCount = statuses.size + 1 + leadingCount + if (trailingContent != null) 1 else 0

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
        verticalAlignment = Alignment.CenterVertically,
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
        items(
            baseCount,
            key = { index ->
                when {
                    leadingContent != null && index == 0 -> "current-status-leading"
                    index == leadingCount -> "current-status-add"
                    index < leadingCount + statuses.size + 1 -> statuses[index - leadingCount - 1].id
                    else -> "current-status-trailing"
                }
            },
        ) { index ->
            if (leadingContent != null && index == 0) {
                leadingContent.invoke()
            } else if (index == leadingCount) {
                CurrentStatusAddPill(language, onAdd)
            } else if (index < leadingCount + statuses.size + 1) {
                val status = statuses[index - leadingCount - 1]
                CurrentStatusPill(status, language, onClick = { onStatusClick(status) })
            } else {
                trailingContent?.invoke()
            }
        }
    }
}

@Composable
private fun CurrentStatusAddPill(language: Language, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 42.dp)
            .pillBtnChrome(shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(
            text = Copy.text(language, "currentStatusAdd"),
            style = TextStyle(
                color = Color.White,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold,
                shadow = Shadow(
                    color = Color.Black.copy(alpha = 0.85f),
                    offset = Offset(0f, 1f),
                    blurRadius = 8f,
                ),
            ),
            maxLines = 1,
            textAlign = TextAlign.Start,
        )
    }
}

@Composable
private fun CurrentStatusPill(status: CurrentStatusDto, language: Language, onClick: () -> Unit) {
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = Modifier
            .heightIn(min = 42.dp)
            .widthIn(max = 360.dp)
            .embossedChrome(shape)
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
            val label = balancedTwoLineText(CurrentStatusStore.chipLabel(status, language))
            val nameStart = label.indexOf(status.userName).takeIf { status.userName.isNotBlank() && it >= 0 }
            Text(
                text = buildAnnotatedString {
                    if (nameStart == null) {
                        append(label)
                    } else {
                        append(label.substring(0, nameStart))
                        pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                        append(status.userName)
                        pop()
                        append(label.substring(nameStart + status.userName.length))
                    }
                },
                color = Color(0xFF24211F),
                fontSize = 13.sp,
                fontWeight = FontWeight.Normal,
                textAlign = TextAlign.Start,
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
                autoFocus = true,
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
