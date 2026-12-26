package io.celox.notifvault.ui

import io.celox.notifvault.data.CapturedMessage
import org.junit.Assert.assertEquals
import org.junit.Test

class FlaggedFilterTest {

    private fun msg(id: String, text: String, deleted: Boolean, edited: Boolean, sender: String = "Alice") =
        CapturedMessage(
            id = id, packageName = "com.whatsapp", appLabel = "WhatsApp", conversationKey = "k",
            conversation = "Familie", sender = sender, isGroup = true, text = text,
            messageTime = 1L, capturedAt = 2L, deletionSuspected = deleted, editSuperseded = edited
        )

    private val all = listOf(
        msg("d", "Über den Dächern", deleted = true, edited = false),
        msg("e", "Treffen um 8", deleted = false, edited = true, sender = "Bob"),
        msg("both", "100% sicher", deleted = true, edited = true)
    )

    private fun ids(kind: FlaggedKind, query: String = "") = FlaggedFilter.apply(all, kind, query).map { it.id }

    @Test
    fun `kinds separate deleted from edited, a message can be both`() {
        assertEquals(listOf("d", "e", "both"), ids(FlaggedKind.ALL))
        assertEquals(listOf("d", "both"), ids(FlaggedKind.DELETED))
        assertEquals(listOf("e", "both"), ids(FlaggedKind.EDITED))
    }

    @Test
    fun `in a chat, all means deleted or edited but never an ordinary message`() {
        val chat = all + msg("plain", "Hallo", deleted = false, edited = false)
        assertEquals(listOf("d", "e", "both"), FlaggedFilter.flagged(chat, FlaggedKind.ALL).map { it.id })
        assertEquals(listOf("e", "both"), FlaggedFilter.flagged(chat, FlaggedKind.EDITED).map { it.id })
    }

    @Test
    fun `search covers text, sender and chat, ignoring case even for umlauts`() {
        assertEquals(listOf("d"), ids(FlaggedKind.ALL, "über"))
        assertEquals(listOf("e"), ids(FlaggedKind.ALL, " bob "))
        assertEquals(listOf("d", "e", "both"), ids(FlaggedKind.ALL, "familie"))
        assertEquals(listOf("both"), ids(FlaggedKind.ALL, "%"))
    }

    @Test
    fun `kind and search combine`() {
        assertEquals(emptyList<String>(), ids(FlaggedKind.DELETED, "treffen"))
        assertEquals(listOf("both"), ids(FlaggedKind.EDITED, "sicher"))
    }
}
