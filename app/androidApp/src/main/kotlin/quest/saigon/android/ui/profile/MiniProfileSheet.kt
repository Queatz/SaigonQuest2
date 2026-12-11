package quest.saigon.android.ui.profile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Text
import kotlinx.coroutines.launch
import quest.saigon.AppRoute
import quest.saigon.Copy
import quest.saigon.Language
import quest.saigon.android.media.UiSounds
import quest.saigon.android.theme.LocalSaigonTokens
import quest.saigon.android.ui.components.SaigonBottomSheet
import quest.saigon.android.ui.components.SaigonOutlinedPillButton
import quest.saigon.android.ui.components.SaigonPrimaryButton
import quest.saigon.android.ui.components.SaigonSpinner
import quest.saigon.android.ui.components.SaigonTextButton
import quest.saigon.android.ui.components.UserAvatar
import quest.saigon.android.ui.components.rememberDirectMessageOpener
import quest.saigon.shared.TownSharedClient

@Composable
fun MiniProfileSheet(
    userId: String,
    shared: TownSharedClient,
    language: Language,
    onNavigate: (AppRoute) -> Unit,
    onRequireAuth: () -> Unit,
    onDismiss: () -> Unit,
) {
    val tokens = LocalSaigonTokens.current
    val scope = rememberCoroutineScope()
    val profileState by shared.profile.state.collectAsState()
    val sessionState by shared.session.state.collectAsState()
    val openDirectMessage = rememberDirectMessageOpener(shared, onNavigate, onRequireAuth)

    LaunchedEffect(userId, sessionState.me?.id) {
        shared.profile.loadUserProfile(userId)
    }

    val user = profileState.viewedUser?.takeIf { it.id == userId }

    SaigonBottomSheet(
        title = user?.name ?: Copy.text(language, "profile"),
        onDismiss = onDismiss,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
        ) {
            if (profileState.isLoading && user == null) {
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                ) {
                    SaigonSpinner()
                }
            } else if (user != null) {
                UserAvatar(photoUrl = user.photoUrl, name = user.name, size = 88.dp)
                Spacer(modifier = Modifier.height(12.dp))
                Text(
                    text = user.name,
                    color = tokens.text,
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 20.sp,
                )
                if (user.location.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(text = user.location, color = tokens.muted, fontSize = 13.sp)
                }
                if (user.intro.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = user.intro,
                        color = tokens.text,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                    )
                }
                Spacer(modifier = Modifier.height(16.dp))
                SaigonPrimaryButton(
                    text = Copy.text(language, "messageAction"),
                    onClick = {
                        UiSounds.tap()
                        openDirectMessage(user.id, user.name)
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                if (sessionState.me?.id != user.id) {
                    Spacer(modifier = Modifier.height(6.dp))
                    SaigonOutlinedPillButton(
                        text = Copy.text(language, if (user.isFriend) "removeFriend" else "addFriend"),
                        enabled = !profileState.isFriendActionLoading,
                        onClick = {
                            UiSounds.tap()
                            if (sessionState.me == null) {
                                onRequireAuth()
                            } else {
                                scope.launch { shared.profile.setFriend(user.id, !user.isFriend) }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (user.addedYou) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = Copy.text(
                                language,
                                if (user.isFriend) "bothAddedEachOtherAsFriends" else "addedYouAsFriend",
                                mapOf("name" to user.name),
                            ),
                            color = tokens.muted,
                            fontSize = 12.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
                Spacer(modifier = Modifier.height(6.dp))
                SaigonTextButton(
                    text = Copy.text(language, "viewFullProfile"),
                    onClick = {
                        UiSounds.tap()
                        onDismiss()
                        onNavigate(AppRoute.User(user.id))
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}
