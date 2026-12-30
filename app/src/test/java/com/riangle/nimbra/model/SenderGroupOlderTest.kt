package com.riangle.nimbra.model

import com.riangle.nimbra.core.Label
import com.riangle.nimbra.core.Mailbox
import com.riangle.nimbra.core.MessageBin
import com.riangle.nimbra.core.SharedPlace
import com.riangle.nimbra.core.SharedRole
import com.riangle.nimbra.core.ThreadPage
import com.riangle.nimbra.core.ThreadRow
import com.riangle.nimbra.model.FakeEngine.Companion.gmail
import com.riangle.nimbra.model.FakeEngine.Companion.model
import com.riangle.nimbra.model.FakeEngine.Companion.row
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A sender's older conversations, which only the open group's search has: every action takes
 * them for mail of the group's mailbox, and gives them back to the group.
 */
class SenderGroupOlderTest {
    private val inbox = ListingKey("g1", Mailbox.Inbox)
    private val shop = "news@shop.example.com"
    private val travel = MailLabel(id = "L1", name = "Travel", index = 0, color = null)
    private val o1 = ThreadKey("g1", "o1")

    private fun from(id: String, at: Long, sender: String = shop) = row(id, seconds = at).copy(senderAddress = sender)

    /**
     * The shop's group open in [mailbox]: "s2" and "s1" of its list, "o1" and "o2" older ones,
     * and "a" from a friend beside it.
     */
    private suspend fun TestScope.opened(mailbox: Mailbox = Mailbox.Inbox, shared: List<SharedFolder> = emptyList()): Pair<AppModel, FakeEngine> {
        val base = FakeEngine(listOf(gmail))
        val rows = listOf(from("s2", 40), from("a", 30, "ben@example.com"), from("s1", 20))
        val key = ListingKey("g1", mailbox)
        base.cached[key] = rows
        base.pages[key] = ThreadPage(rows, "2")
        base.senderPages["g1 first"] = ThreadPage(listOf(from("o1", 10), from("o2", 5)), null)
        base.prefs = base.prefs.copy(groupBySender = true, doneAfterAnswer = true)
        engine = AreaEngine(base)
        val model = model(engine, this).also { it.start() }
        if (shared.isNotEmpty()) model._state.value = model.state.value.copy(sharedFolders = mapOf("g1" to shared))
        model.show(key)
        val ref = SenderGroupRef(key, shop)
        model.openSenderGroup(ref)
        model.loadOlderMail(ref)
        assertEquals(listOf("s2", "s1", "o1", "o2"), members(model, mailbox))
        return model to base
    }

    private lateinit var engine: AreaEngine

    private fun members(model: AppModel, mailbox: Mailbox = Mailbox.Inbox) = ids(model.state.value.members(shop, ListingKey("g1", mailbox)))

    private fun ids(threads: List<ThreadRow>) = threads.map { it.id }

    private fun calls(engine: FakeEngine, name: String) = engine.calls.filter { it.startsWith("$name ") }

    // Where it is

    @Test
    fun anOlderOneMovedLeavesTheInbox() = runTest {
        val (model, engine) = opened()
        assertEquals(Mailbox.Inbox, model.state.value.source(o1))
        model.move(o1, travel)
        assertEquals(listOf("moveToLabel o1 L1 inbox"), calls(engine, "moveToLabel"))
        assertEquals(listOf("s2", "s1", "o2"), members(model))
        // The server may still list it for a while.
        model.loadOlderMail(SenderGroupRef(inbox, shop))
        assertEquals(listOf("s2", "s1", "o2"), members(model))
    }

    @Test
    fun aMoveOfManyLedByAnOlderOneLeavesTheInbox() = runTest {
        val (model, engine) = opened()
        // As the Move to sheet asks for a selection: from where its first one is.
        val action = BulkAction.Move(travel, leavesInbox = model.state.value.source(o1).isInboxLike)
        model.runBulk(action, listOf(o1, ThreadKey("g1", "s2")))
        assertEquals(listOf("applyMany o1,s2 DONE"), calls(engine, "applyMany"))
        assertEquals(listOf("s1", "o2"), members(model))
    }

    @Test
    fun blockingFromAnOlderOneLeavesTheInbox() = runTest {
        val (model, engine) = opened()
        model.blockSender(o1)
        assertEquals(listOf("block $shop o1 inbox"), calls(engine, "block"))
    }

    @Test
    fun anOlderOneInTrashOrSpamIsThere() = runTest {
        for ((mailbox, bin) in listOf(Mailbox.Trash to MessageBin.TRASH, Mailbox.Spam to MessageBin.SPAM)) {
            val (model, engine) = opened(mailbox)
            assertEquals(mailbox, model.state.value.source(o1))
            assertEquals(mailbox, model.state.value.outsideInbox(o1))
            assertEquals(bin, model.state.value.bin(o1))
            assertFalse(model.state.value.canReportSpam(o1))
            model.moveToInbox(o1)
            assertEquals(listOf("moveToInbox o1 ${mailbox.routeId}"), calls(engine, "moveToInbox"))
            assertEquals(listOf("s2", "s1", "o2"), members(model, mailbox))
        }
    }

    @Test
    fun aReplyToAnOlderOneMarksItDone() = runTest {
        val (model, engine) = opened()
        val composer = Composer(Composer.Kind.Reply, "g1", FakeFunctions())
        composer.answers = o1
        model.doneAfterAnswer(composer)
        assertEquals(listOf("apply o1 DONE"), calls(engine, "apply"))
        assertEquals(listOf("s2", "s1", "o2"), members(model))
    }

    @Test
    fun anOlderOneOfASharedMailboxIsThere() = runTest {
        val shared = SharedFolder.of(
            listOf(
                Label("s-inbox", "Inbox", shared = SharedPlace("g", "Support", SharedRole.INBOX)),
                Label("s-trash", "Bin", shared = SharedPlace("g", "Support", SharedRole.TRASH)),
            ),
        )
        val (model, engine) = opened(Mailbox.Label("s-inbox"), shared)
        assertEquals("g", model.state.value.sharedGroup(o1))
        assertTrue(model.state.value.isListedInInbox(o1))
        model.move(o1, travel)
        assertEquals(listOf("moveToLabel o1 L1 inbox"), calls(engine, "moveToLabel"))
        assertEquals(listOf("s2", "s1", "o2"), members(model, Mailbox.Label("s-inbox")))

        val (trash, trashEngine) = opened(Mailbox.Label("s-trash"), shared)
        assertEquals(Mailbox.Trash, trash.state.value.outsideInbox(o1))
        assertNull(trash.state.value.bin(o1))
        trash.moveToInbox(o1)
        assertEquals(listOf("moveToInbox o1 trash"), calls(trashEngine, "moveToInbox"))
        assertEquals(listOf("s2", "s1", "o2"), members(trash, Mailbox.Label("s-trash")))
    }
}
