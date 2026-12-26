package io.celox.notifvault.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JumpNavTest {

    private val marks = listOf(5, 20, 22, 60)

    @Test
    fun `opening at the bottom, up leads to the newest deleted message`() {
        assertEquals(60, JumpNav.older(marks, null, 80, 95))
        assertNull(JumpNav.newer(marks, null, 80, 95))
    }

    @Test
    fun `a deleted message already on screen is the first stop`() {
        assertEquals(60, JumpNav.older(marks, null, 50, 65))
    }

    @Test
    fun `repeated jumps visit every mark, even two on the same screen`() {
        val up = generateSequence(60) { JumpNav.older(marks, it, it - 5, it + 5) }.toList()
        assertEquals(listOf(60, 22, 20, 5), up)
        val down = generateSequence(5) { JumpNav.newer(marks, it, it - 5, it + 5) }.toList()
        assertEquals(listOf(5, 20, 22, 60), down)
    }

    @Test
    fun `after scrolling away by hand the screen counts, not the old cursor`() {
        assertEquals(22, JumpNav.older(marks, 5, 30, 40))
        assertEquals(60, JumpNav.newer(marks, 5, 30, 40))
        assertNull(JumpNav.position(marks, 5, 30, 40))
    }

    @Test
    fun `position counts from the oldest`() {
        assertEquals(1, JumpNav.position(marks, 5, 0, 10))
        assertEquals(3, JumpNav.position(marks, 22, 15, 25))
        // A jump can also land on an edited message, which is not part of the count.
        assertNull(JumpNav.position(marks, 21, 15, 25))
    }

    @Test
    fun `no marks, no targets`() {
        assertNull(JumpNav.older(emptyList(), null, 0, 10))
        assertNull(JumpNav.newer(emptyList(), 3, 0, 10))
    }
}
