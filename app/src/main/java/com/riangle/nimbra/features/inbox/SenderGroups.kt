package com.riangle.nimbra.features.inbox

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.riangle.nimbra.R
import com.riangle.nimbra.core.Authenticity
import com.riangle.nimbra.core.Mailbox
import com.riangle.nimbra.core.ThreadRow
import com.riangle.nimbra.design.GlassIconButton
import com.riangle.nimbra.design.Icon
import com.riangle.nimbra.design.LocalAccountStripes
import com.riangle.nimbra.design.NavTitle
import com.riangle.nimbra.design.NimbraIcon
import com.riangle.nimbra.design.NimbraTextStyle
import com.riangle.nimbra.design.NimbraTheme
import com.riangle.nimbra.design.SenderAvatar
import com.riangle.nimbra.features.labels.LabelsSheet
import com.riangle.nimbra.features.mailboxes.RowMenuItem
import com.riangle.nimbra.features.mailboxes.ThreadRowMenu
import com.riangle.nimbra.features.mailboxes.rowMenuItems
import com.riangle.nimbra.features.selection.SelectionHeaderRow
import com.riangle.nimbra.features.selection.SelectsThreads
import com.riangle.nimbra.features.selection.rowSelecting
import com.riangle.nimbra.features.thread.FullAccessDialog
import com.riangle.nimbra.model.AppState
import com.riangle.nimbra.model.GroupAsk
import com.riangle.nimbra.model.LabelRequest
import com.riangle.nimbra.model.ListEntry
import com.riangle.nimbra.model.ListingKey
import com.riangle.nimbra.model.MailDate
import com.riangle.nimbra.model.SenderGroupRef
import com.riangle.nimbra.model.ThreadGroup
import com.riangle.nimbra.model.actsAs
import com.riangle.nimbra.model.allowGroupDelete
import com.riangle.nimbra.model.askGroup
import com.riangle.nimbra.model.beginSelecting
import com.riangle.nimbra.model.canMoveGroup
import com.riangle.nimbra.model.closeSenderGroup
import com.riangle.nimbra.model.confirmGroup
import com.riangle.nimbra.model.dismissGroupAsk
import com.riangle.nimbra.model.dismissGroupNeedsAccess
import com.riangle.nimbra.model.groupPerson
import com.riangle.nimbra.model.hasOlderMail
import com.riangle.nimbra.model.isInboxLike
import com.riangle.nimbra.model.isSelecting
import com.riangle.nimbra.model.keys
import com.riangle.nimbra.model.labelColor
import com.riangle.nimbra.model.labelNames
import com.riangle.nimbra.model.loadOlderMail
import com.riangle.nimbra.model.markGroupRead
import com.riangle.nimbra.model.members
import com.riangle.nimbra.model.openSenderGroup
import com.riangle.nimbra.model.sharedFolder
import com.riangle.nimbra.model.wakeOlderMail
import kotlinx.coroutines.flow.distinctUntilChanged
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

/** A group row's menu: the list's row menu, for all the conversations it holds. */
private fun groupMenuItems(
    state: AppState,
    ref: SenderGroupRef,
    threads: List<ThreadRow>,
    markRead: () -> Unit,
    move: () -> Unit,
    ask: (GroupAsk.Kind) -> Unit,
): List<RowMenuItem> = buildList {
    val mailbox = state.actsAs(ref.key)
    if (threads.any { it.unread }) add(RowMenuItem(R.string.mark_as_read, 0, run = markRead))
    if (canMoveGroup(ref, threads)) add(RowMenuItem(R.string.row_move_to, 0, run = move))
    if (mailbox.isInboxLike) add(RowMenuItem(R.string.row_mark_done, 0) { ask(GroupAsk.Kind.Done) })
    if (ref.key.mailbox == Mailbox.Trash) {
        add(RowMenuItem(R.string.delete_forever, 1, destructive = true) { ask(GroupAsk.Kind.DeleteForever) })
    } else {
        add(RowMenuItem(R.string.move_to_trash, 1, destructive = true) { ask(GroupAsk.Kind.Trash) })
    }
}

@Composable
private fun GroupAskDialog(ask: GroupAsk, confirm: () -> Unit, dismiss: () -> Unit) {
    val colors = NimbraTheme.colors
    val count = ask.ids.size
    val title = when (ask.kind) {
        GroupAsk.Kind.Done -> pluralStringResource(R.plurals.group_done_title, count, count)
        GroupAsk.Kind.Trash -> pluralStringResource(R.plurals.group_trash_title, count, count)
        GroupAsk.Kind.DeleteForever -> pluralStringResource(R.plurals.group_delete_title, count, count)
    }
    val lines = listOfNotNull(
        if (ask.kind != GroupAsk.Kind.DeleteForever && ask.starred > 0) {
            pluralStringResource(R.plurals.group_starred, ask.starred, ask.starred)
        } else null,
        if (ask.more) stringResource(R.string.group_older_stay) else null,
    )
    val action = when (ask.kind) {
        GroupAsk.Kind.Done -> R.string.row_mark_done
        GroupAsk.Kind.Trash -> R.string.move_to_trash
        GroupAsk.Kind.DeleteForever -> R.string.delete_forever
    }
    AlertDialog(
        onDismissRequest = dismiss,
        containerColor = colors.surfaceRaised,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
        title = { Text(title, style = NimbraTextStyle.Headline.style) },
        text = if (lines.isEmpty()) null else ({ Text(lines.joinToString(" "), style = NimbraTextStyle.Subhead.style) }),
        confirmButton = {
            TextButton(onClick = confirm) {
                Text(stringResource(action), color = if (ask.kind == GroupAsk.Kind.Done) colors.accent else colors.accentRose)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel), color = colors.textPrimary) } },
    )
}

/**
 * A group's row: the Thread Row with the avatar and name of whom its conversations are with,
 * how many there are, and the subjects of the newest two. It opens the group, and does nothing
 * to the mail.
 */
@Composable
private fun SenderGroupRow(
    state: AppState,
    ref: SenderGroupRef,
    threads: List<ThreadRow>,
    onClick: (() -> Unit)?,
    items: List<RowMenuItem>,
) {
    val colors = NimbraTheme.colors
    val newest = threads[0]
    val more = state.hasOlderMail(ref)
    val person = groupPerson(ref.sender, threads)
    val unread = threads.any { it.unread }
    val unreadText = stringResource(R.string.unread)
    val opens = stringResource(R.string.group_opens_list)
    val count = "${threads.size}" + if (more) "+" else ""
    val spoken = if (more) stringResource(R.string.group_or_more, threads.size) else count
    val account = threads.map { it.accountId ?: ref.key.accountId }.toSet().singleOrNull()
    val stripe = if (ref.key.isEveryAccount) LocalAccountStripes.current[account] else null
    val inset = LocalListInset.current
    var menuOpen by remember { mutableStateOf(false) }
    val actions = rowActions(items, emptyList())
    Box(
        Modifier
            .fillMaxWidth()
            .then(
                if (stripe == null) Modifier
                else Modifier.drawWithContent {
                    drawContent()
                    drawRect(stripe, size = Size(3.dp.toPx(), size.height))
                },
            )
            .background(colors.bgList)
            .padding(horizontal = inset)
            .then(
                if (onClick == null) Modifier
                else Modifier.combinedClickable(
                    onClickLabel = opens,
                    onClick = onClick,
                    onLongClick = if (items.isEmpty()) null else ({ menuOpen = true }),
                ),
            )
            .semantics(mergeDescendants = true) {
                if (unread) stateDescription = unreadText
                if (actions.isNotEmpty()) customActions = actions
            },
    ) {
        if (unread) Box(Modifier.offset(x = 7.dp, y = 29.dp).size(7.dp).background(colors.accent, CircleShape))
        Row(Modifier.padding(horizontal = 20.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            val vouched = newest.senderAddress.equals(ref.sender, ignoreCase = true)
            SenderAvatar(person.name, person.address, authenticity = if (vouched) newest.authenticity else Authenticity.UNKNOWN)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(person.name, style = NimbraTextStyle.Sender.style, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        Text(count, style = NimbraTextStyle.Caption.style, color = colors.textTertiary, modifier = Modifier.clearAndSetSemantics { contentDescription = spoken })
                        Icon(NimbraIcon.Next, size = 14.dp, tint = colors.textTertiary)
                    }
                    Text(MailDate.short(newest.timestampMs, stringResource(R.string.yesterday)), style = NimbraTextStyle.Footnote.style, color = colors.textTertiary)
                }
                val none = stringResource(R.string.no_subject)
                Text(newest.subject.ifEmpty { none }, style = NimbraTextStyle.SubheadMedium.style, color = colors.textPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(threads[1].subject.ifEmpty { none }, style = NimbraTextStyle.Subhead.style, color = colors.textTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (items.isNotEmpty()) ThreadRowMenu(menuOpen, { menuOpen = false }, items)
    }
}

/**
 * An open group: the conversations with one person or service, under their name, each row as
 * in the list it came from. Their older mail loads as the end is reached; it goes back to the
 * list once none is left and nothing more can come.
 */
@Composable
fun SenderGroupScreen(
    state: AppState,
    ref: SenderGroupRef,
    bottomInset: Dp,
    onOpen: (ThreadRow) -> Unit,
    swipes: ThreadSwipes,
) {
    val colors = NimbraTheme.colors
    val model = swipes.model
    val key = ref.key
    val previous = remember(ref) { mutableStateOf(emptyList<ThreadRow>()) }
    val listed = state.members(ref.sender, key, previous.value)
    val more = state.hasOlderMail(ref)
    val search = state.groupSearches[ref]
    // Offline, or every account resting: nothing more is coming by itself.
    val stalled = search != null && !search.isLoading && search.next == null
    var hasListed by remember(ref) { mutableStateOf(false) }
    SideEffect {
        previous.value = listed
        if (listed.isNotEmpty()) hasListed = true
    }
    LaunchedEffect(listed.isEmpty(), more, stalled, hasListed) {
        if (hasListed && listed.isEmpty() && (!more || stalled)) model.closeSenderGroup(key)
    }
    BackHandler { model.closeSenderGroup(key) }
    val selecting = swipes.selecting
    SelectsThreads(state, key, selecting)
    val list = rememberLazyListState()
    // A scroll with the end showing asks again what rested.
    LaunchedEffect(ref) {
        snapshotFlow { list.isScrollInProgress && list.layoutInfo.visibleItemsInfo.any { it.key == END } }
            .distinctUntilChanged()
            .collect { if (it) model.wakeOlderMail(ref) }
    }
    val name = groupPerson(ref.sender, listed).name
    val title = "$name  ${listed.size}" + if (more) "+" else ""
    val spoken = if (more) stringResource(R.string.group_named_or_more, name, listed.size) else "$name, ${listed.size}"
    Column(Modifier.fillMaxSize().background(colors.bgList).statusBarsPadding()) {
        if (state.isSelecting(key)) {
            SelectionHeaderRow(state, selecting, Modifier.padding(top = 6.dp))
        } else {
            ChromeRow(
                modifier = Modifier.padding(top = 6.dp),
                leading = { GlassIconButton(NimbraIcon.Back, stringResource(R.string.back), { model.closeSenderGroup(key) }) },
                title = {
                    NavTitle(title, Modifier.clearAndSetSemantics {
                        heading()
                        contentDescription = spoken
                    })
                },
                trailing = {},
            )
        }
        LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(top = 8.dp, bottom = bottomInset)) {
            val shared = state.sharedFolder(key.accountId, key.mailbox)
            val mailbox = state.actsAs(key)
            threadSections(
                groups = listOf(ThreadGroup(ThreadGroup.Title.Earlier, listed)),
                headers = false,
                onOpen = onOpen,
                labels = { row -> state.labelNames(row, key.accountId) },
                labelColors = state::labelColor,
                swipes = swipes,
                mailbox = mailbox,
                canSnooze = shared == null,
                menu = { row, thread ->
                    rowMenuItems(state, row, thread, mailbox, swipes.menu) { model.beginSelecting(key, thread, ref.sender) }
                },
                accountOf = { row -> row.accountId ?: key.accountId },
                selecting = state.rowSelecting(key, selecting),
                listsEveryAccount = key.isEveryAccount,
            )
            if (more) {
                item(key = END) {
                    LaunchedEffect(Unit) { model.wakeOlderMail(ref) }
                    LaunchedEffect(search?.step ?: 0) { model.loadOlderMail(ref) }
                    Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
                        when {
                            search?.isOffline == true ->
                                Text(stringResource(R.string.error_title_offline), style = NimbraTextStyle.Footnote.style, color = colors.textTertiary)
                            search == null || search.next != null -> CircularProgressIndicator(color = colors.accent)
                            // Resting: the row stays, for a scroll to wake it.
                            else -> Box(Modifier.height(20.dp))
                        }
                    }
                }
            }
        }
    }
}

private const val END = "older-mail"
