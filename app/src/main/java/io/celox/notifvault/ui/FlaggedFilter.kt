package io.celox.notifvault.ui

import io.celox.notifvault.data.CapturedMessage
import io.celox.notifvault.util.findMatches

/** Which of the uncovered messages the "Uncovered" screen shows. */
enum class FlaggedKind { ALL, DELETED, EDITED }

object FlaggedFilter {
    /** ALL means "deleted or edited", never an ordinary message. */
    fun matches(m: CapturedMessage, kind: FlaggedKind): Boolean = when (kind) {
        FlaggedKind.ALL -> m.deletionSuspected || m.editSuperseded
        FlaggedKind.DELETED -> m.deletionSuspected
        FlaggedKind.EDITED -> m.editSuperseded
    }

    fun flagged(messages: List<CapturedMessage>, kind: FlaggedKind): List<CapturedMessage> =
        messages.filter { matches(it, kind) }

    /** An edited message that was deleted afterwards belongs to both kinds. */
    fun apply(messages: List<CapturedMessage>, kind: FlaggedKind, query: String): List<CapturedMessage> =
        messages.filter { m ->
            matches(m, kind) && (query.isBlank() ||
                listOf(m.text, m.sender, m.conversation).any { findMatches(it, query).isNotEmpty() })
        }
}
