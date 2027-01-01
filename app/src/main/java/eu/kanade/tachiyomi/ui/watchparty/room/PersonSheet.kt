package eu.kanade.tachiyomi.ui.watchparty.room

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import eu.kanade.tachiyomi.data.watchparty.WatchPartyManager
import eu.kanade.tachiyomi.data.watchparty.WatchPartyState
import eu.kanade.tachiyomi.ui.watchparty.components.TwoPartSheet
import eu.kanade.tachiyomi.ui.watchparty.components.UserNameSheet
import eu.kanade.tachiyomi.util.system.toast
import kotlinx.coroutines.launch
import tachiyomi.i18n.tail.TLMR
import tachiyomi.presentation.core.i18n.stringResource

/**
 * All that is known of someone of the room, and what can be done with them.
 *
 * @param positionMillis where they are in the video, null when it isn't known.
 */
@Composable
internal fun PersonSheet(
    person: Person,
    state: WatchPartyState.InRoom,
    positionMillis: Long?,
    manager: WatchPartyManager,
    onExpel: () -> Unit,
    onDismiss: () -> Unit,
) {
    var isRenaming by rememberSaveable { mutableStateOf(false) }
    if (isRenaming) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        val photoError = stringResource(TLMR.strings.watch_party_photo_failed)
        UserNameSheet(
            name = person.participant.name,
            avatar = state.selfAvatar,
            onDismiss = onDismiss,
            onSave = {
                onDismiss()
                manager.changeUserName(it)
            },
            onChangeAvatar = { uri ->
                scope.launch {
                    if (!manager.changeAvatarFromUri(uri)) context.toast(photoError)
                }
            },
            onRemoveAvatar = { manager.changeAvatar(null) },
        )
        return
    }
    TwoPartSheet(
        onDismissRequest = onDismiss,
        first = { PersonHeader(person, state) },
        second = {
            PersonDetails(person.participant, state, positionMillis)
            PersonActions(
                participant = person.participant,
                state = state,
                onRename = { isRenaming = true },
                onAskFriend = {
                    onDismiss()
                    manager.askToBeFriends(person.participant.id)
                },
                onRemoveFriend = {
                    onDismiss()
                    manager.removeFriend(person.participant.id)
                },
                onMute = { manager.asHost { mute(person.participant.id, !person.participant.isMuted) } },
                onExpel = onExpel,
            )
        },
    )
}
