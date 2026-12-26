package io.celox.notifvault.ui

/**
 * Where "previous/next deleted message" leads in a chat. Framework-free: works on list indices only.
 *
 * [marks] are the ascending list indices of the deleted messages, [cursor] the index the last jump
 * landed on (or null). The cursor only counts while it is on screen — once the user has scrolled
 * away by hand, the next jump starts from what they are looking at, not from where they once were.
 */
object JumpNav {

    /** Target towards older messages (up). Without a cursor, marks already on screen count too. */
    fun older(marks: List<Int>, cursor: Int?, firstVisible: Int, lastVisible: Int): Int? {
        val from = activeCursor(cursor, firstVisible, lastVisible)
        return marks.lastOrNull { if (from != null) it < from else it <= lastVisible }
    }

    /** Target towards newer messages (down). Without a cursor, only marks below the screen. */
    fun newer(marks: List<Int>, cursor: Int?, firstVisible: Int, lastVisible: Int): Int? {
        val from = activeCursor(cursor, firstVisible, lastVisible) ?: lastVisible
        return marks.firstOrNull { it > from }
    }

    /** 1-based position of the cursor among the marks (oldest = 1), null when it is off screen. */
    fun position(marks: List<Int>, cursor: Int?, firstVisible: Int, lastVisible: Int): Int? =
        activeCursor(cursor, firstVisible, lastVisible)
            ?.let { marks.indexOf(it) }?.takeIf { it >= 0 }?.plus(1)

    private fun activeCursor(cursor: Int?, firstVisible: Int, lastVisible: Int): Int? =
        cursor?.takeIf { it in firstVisible..lastVisible }
}
