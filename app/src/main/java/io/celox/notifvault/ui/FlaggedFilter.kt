package io.celox.notifvault.ui

import io.celox.notifvault.data.CapturedMessage
import io.celox.notifvault.util.findMatches

/** Which of the uncovered messages the "Uncovered" screen shows. */
enum class FlaggedKind { ALL, DELETED, EDITED }

object FlaggedFilter {
    /** An edited message that was deleted afterwards belongs to both kinds. */
    fun apply(messages: List<CapturedMessage>, kind: FlaggedKind, query: String): List<CapturedMessage> =
        messages.filter { m ->
            when (kind) {
                FlaggedKind.ALL -> true
                FlaggedKind.DELETED -> m.deletionSuspected
                FlaggedKind.EDITED -> m.editSuperseded
            } && (query.isBlank() ||
                listOf(m.text, m.sender, m.conversation).any { findMatches(it, query).isNotEmpty() })
        }
}
