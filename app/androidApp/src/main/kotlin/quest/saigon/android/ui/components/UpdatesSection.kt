package quest.saigon.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.Limits
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.theme.SaigonColors
import quest.saigon.shared.model.UpdateDto
import quest.saigon.shared.model.UpdatesResponse
import quest.saigon.shared.network.ApiResult

@Composable
fun UpdatesSection(
    targetKey: String,
    currentUserId: String?,
    language: Language,
    onRequireAuth: () -> Unit,
    loadUpdates: suspend () -> ApiResult<UpdatesResponse>,
    sendUpdate: suspend (String) -> ApiResult<UpdateDto>,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    var updates by remember(targetKey) { mutableStateOf(emptyList<UpdateDto>()) }
    var draft by remember(targetKey) { mutableStateOf("") }
    var loading by remember(targetKey) { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var error by remember(targetKey) { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()

    LaunchedEffect(targetKey) {
        loading = true
        error = null
        when (val result = loadUpdates()) {
            is ApiResult.Success -> updates = result.value.updates
            else -> error = Copy.text(language, "unavailable")
        }
        loading = false
    }
    LaunchedEffect(updates.size) {
        if (updates.isNotEmpty()) listState.scrollToItem(updates.lastIndex)
    }

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Text(
            text = Copy.text(language, "updates"),
            color = tokens.text,
            fontWeight = FontWeight.ExtraBold,
            fontSize = 17.sp,
        )
        Surface(
            color = tokens.bg,
            shape = RoundedCornerShape(14.dp),
            border = if (tokens.isDark) BorderStroke(1.dp, tokens.line) else null,
            modifier = Modifier.fillMaxWidth(),
        ) {
            LazyColumn(
                state = listState,
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            ) {
                if (loading) {
                    item { Text(Copy.text(language, "loading"), color = tokens.muted) }
                } else if (updates.isEmpty()) {
                    item {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.fillParentMaxSize(),
                        ) {
                            Text(error ?: Copy.text(language, "noUpdates"), color = tokens.muted)
                        }
                    }
                } else {
                    items(updates, key = { it.id }) { update ->
                        UpdateBubble(update, currentUserId == update.userId)
                    }
                }
            }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            SaigonTextField(
                value = draft,
                onValueChange = { if (it.length <= Limits.UPDATE_MAX) draft = it },
                placeholder = Copy.text(language, "updatePlaceholder"),
                containerColor = tokens.surface,
                borderWidth = 1.dp,
                cornerRadius = 16.dp,
                singleLine = true,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            SaigonPrimaryButton(
                text = Copy.text(language, "sendUpdate"),
                enabled = draft.isNotBlank() && !sending,
                loading = sending,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                onClick = {
                    if (currentUserId == null) {
                        onRequireAuth()
                    } else {
                        val text = draft.trim()
                        if (text.isNotEmpty()) {
                            scope.launch {
                                sending = true
                                error = null
                                when (val result = sendUpdate(text)) {
                                    is ApiResult.Success -> {
                                        updates = (updates + result.value).takeLast(Limits.UPDATE_PAGE_SIZE)
                                        draft = ""
                                    }
                                    else -> error = Copy.text(language, "unavailable")
                                }
                                sending = false
                            }
                        }
                    }
                },
            )
        }
        error?.takeIf { !loading && updates.isNotEmpty() }?.let { message ->
            Text(message, color = tokens.danger, fontSize = 12.sp)
        }
    }
}

@Composable
private fun UpdateBubble(update: UpdateDto, isMine: Boolean) {
    val tokens = LocalSaigonTokens.current
    val shape = if (isMine) {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 6.dp, bottomStart = 18.dp)
    } else {
        RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp, bottomEnd = 18.dp, bottomStart = 6.dp)
    }
    Column(
        horizontalAlignment = if (isMine) Alignment.End else Alignment.Start,
        modifier = Modifier.fillMaxWidth(),
    ) {
        if (!isMine && update.authorName.isNotBlank()) {
            Text(
                text = update.authorName,
                color = tokens.muted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 2.dp),
            )
        }
        Surface(
            color = if (isMine) SaigonColors.Card else tokens.surface,
            shape = shape,
            border = if (isMine || !tokens.isDark) null else BorderStroke(1.dp, tokens.line),
            modifier = Modifier
                .widthIn(max = 300.dp)
                .clip(shape),
        ) {
            Text(
                text = update.text,
                color = if (isMine) SaigonColors.Ink else tokens.text,
                fontSize = 14.sp,
                modifier = Modifier.padding(10.dp),
            )
        }
    }
}