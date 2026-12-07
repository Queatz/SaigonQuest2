package quest.saigon.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import quest.saigon.CalmGradients
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.shared.model.ActivityDto
import quest.saigon.shared.model.CommunityPostPhotoDto
import quest.saigon.shared.model.EventPersonDto
import quest.saigon.shared.model.ProductDto
import quest.saigon.shared.store.ActivityStore

data class DiscoverCardDetail(
    val text: String,
    val emphasis: Boolean = false,
    val expanded: Boolean = false,
)

@Composable
fun DiscoverActivityCard(
    activity: ActivityDto,
    language: Language,
    showLocation: Boolean = true,
    isMutating: Boolean = false,
    onClick: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DiscoverItemCard(
        photoUrl = activity.photoUrls.firstOrNull() ?: activity.locationPhotoUrl,
        fallback = activity.emoji,
        title = "${activity.emoji.ifBlank { "✨" }} ${ActivityStore.localizedName(activity, language)}",
        gradientKey = activity.id,
        details = listOfNotNull(
            activity.locationName.takeIf { showLocation && it.isNotBlank() }
                ?.let { DiscoverCardDetail(it, emphasis = true) },
            activity.host?.name?.takeIf { it.isNotBlank() }
                ?.let { DiscoverCardDetail("${Copy.text(language, "host")}: $it") },
            activityScheduleSummary(activity.schedule, language)?.let { DiscoverCardDetail(it) },
            ActivityStore.localizedDescription(activity, language).takeIf { it.isNotBlank() }
                ?.let { DiscoverCardDetail(it) },
        ),
        people = activity.interestedPeople.ifEmpty { listOfNotNull(activity.host) },
        actionLabel = Copy.text(
            language,
            "interestedCount",
            mapOf("count" to activity.interestedCount.toString()),
        ),
        onAction = onAction,
        actionEnabled = !isMutating,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
fun DiscoverProductCard(
    product: ProductDto,
    language: Language,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DiscoverItemCard(
        photoUrl = product.photoUrls.firstOrNull(),
        fallback = "🛍️",
        title = product.name,
        gradientKey = product.id,
        details = listOfNotNull(
            DiscoverCardDetail(formatVnd(product.price), emphasis = true),
            product.description.takeIf { it.isNotBlank() }?.let { DiscoverCardDetail(it) },
        ),
        people = listOfNotNull(
            product.sellerName?.takeIf { it.isNotBlank() }?.let { name ->
                EventPersonDto(name = name, photoUrl = product.sellerPhotoUrl)
            },
        ),
        actionLabel = Copy.text(language, "viewProduct"),
        onAction = onClick,
        onClick = onClick,
        modifier = modifier,
    )
}

@Composable
fun DiscoverItemCard(
    photoUrl: String?,
    fallback: String,
    title: String,
    gradientKey: String = title,
    details: List<DiscoverCardDetail>,
    people: List<EventPersonDto> = emptyList(),
    titlePerson: EventPersonDto? = null,
    photoPreviews: List<CommunityPostPhotoDto> = emptyList(),
    onPhotoClick: ((String) -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionEnabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = LocalSaigonTokens.current
    val gradient = CalmGradients.forKey(gradientKey)
    SaigonCard(
        onClick = onClick,
        borderWidth = 1.dp,
        cornerRadius = 18.dp,
        contentPadding = PaddingValues(0.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(122.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                    .background(Brush.linearGradient(listOf(Color(gradient.startArgb), Color(gradient.endArgb)))),
            ) {
                if (!photoUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = photoUrl,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Text(fallback, color = Color(0xFF24484C), fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(5.dp),
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 11.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    titlePerson?.let { person ->
                        UserAvatar(
                            photoUrl = person.photoUrl,
                            name = person.name,
                            size = 30.dp,
                        )
                    }
                    Text(
                        title,
                        color = tokens.text,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                details.filter { it.text.isNotBlank() }.forEach { detail ->
                    Text(
                        detail.text,
                        color = tokens.muted,
                        fontSize = 12.sp,
                        fontWeight = if (detail.emphasis) FontWeight.Bold else FontWeight.Normal,
                        maxLines = if (detail.expanded) Int.MAX_VALUE else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (photoPreviews.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(top = 3.dp),
                    ) {
                        photoPreviews.forEach { photo ->
                            AsyncImage(
                                model = photo.photoUrl,
                                contentDescription = title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(RoundedCornerShape(9.dp))
                                    .clickable { onPhotoClick?.invoke(photo.id) },
                            )
                        }
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy((-5).dp)) {
                        people.take(5).forEach { person ->
                            UserAvatar(
                                photoUrl = person.photoUrl,
                                name = person.name,
                                size = 28.dp,
                                borderColor = tokens.surface,
                                borderWidth = 2.dp,
                            )
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (!actionLabel.isNullOrBlank() && onAction != null) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Brush.linearGradient(listOf(Color(0xFF31BBA9), Color(0xFF178997))))
                                .clickable(enabled = actionEnabled, onClick = onAction)
                                .padding(horizontal = 13.dp, vertical = 8.dp),
                        ) {
                            Text(actionLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}