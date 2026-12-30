package com.riangle.nimbra.features.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.riangle.nimbra.core.ThreadRow
import com.riangle.nimbra.features.labels.LabelsSheet
import com.riangle.nimbra.features.thread.FullAccessDialog
import com.riangle.nimbra.model.AppState
import com.riangle.nimbra.model.LabelRequest
import com.riangle.nimbra.model.ListEntry
import com.riangle.nimbra.model.ListingKey
import com.riangle.nimbra.model.SenderGroupRef
import com.riangle.nimbra.model.allowGroupDelete
import com.riangle.nimbra.model.askGroup
import com.riangle.nimbra.model.confirmGroup
import com.riangle.nimbra.model.dismissGroupAsk
import com.riangle.nimbra.model.dismissGroupNeedsAccess
import com.riangle.nimbra.model.isSelecting
import com.riangle.nimbra.model.keys
import com.riangle.nimbra.model.markGroupRead
import com.riangle.nimbra.model.openSenderGroup
import kotlinx.coroutines.launch

// Group mail by sender: a group's row in a list, with its menu and what that asks, and the
// open group's screen, which takes the list's place. (iOS: SenderGroupRow, SenderGroupLink,
// SenderGroupMenu, SenderGroupAlerts and SenderGroupView.)

/**
 * The group rows of the list [key], by the conversation each stands at, for `threadSections`;
 * with what their menus ask. A group neither swipes nor, while selecting, does anything.
 */
@Composable
fun senderGroupRows(
    state: AppState,
    key: ListingKey,
    entries: List<ListEntry>,
    swipes: ThreadSwipes?,
): (ThreadRow) -> (@Composable () -> Unit)? {
    val model = swipes?.model
    var moving by remember { mutableStateOf<LabelRequest?>(null) }
    if (model != null) {
        val scope = rememberCoroutineScope()
        state.groupAsk?.takeIf { it.ref.key == key }?.let { ask ->
            GroupAskDialog(ask, confirm = { scope.launch { model.confirmGroup(ask) } }, dismiss = model::dismissGroupAsk)
        }
        state.groupNeedsAccess?.takeIf { it.ref.key == key }?.let { ask ->
            FullAccessDialog(grant = { model.allowGroupDelete(ask) }, dismiss = model::dismissGroupNeedsAccess)
        }
        moving?.let { request -> LabelsSheet(model = model, state = state, request = request, onDismiss = { moving = null }) }
    }
    val groups = entries.filterIsInstance<ListEntry.Group>().associateBy { it.thread.accountId to it.thread.id }
    val selecting = state.isSelecting(key)
    return rows@{ row ->
        val group = groups[row.accountId to row.id] ?: return@rows null
        if (model == null) return@rows null
        @Composable {
            val scope = rememberCoroutineScope()
            val ref = SenderGroupRef(key, group.sender)
            SenderGroupRow(
                state = state,
                ref = ref,
                threads = group.threads,
                onClick = if (selecting) null else ({ model.openSenderGroup(ref) }),
                items = if (selecting) emptyList() else groupMenuItems(
                    state,
                    ref,
                    group.threads,
                    markRead = { scope.launch { model.markGroupRead(ref, group.threads) } },
                    move = { moving = LabelRequest(group.threads.keys(key), LabelRequest.Mode.Move) },
                    ask = { kind -> model.askGroup(kind, ref, group.threads) },
                ),
            )
        }
    }
}
