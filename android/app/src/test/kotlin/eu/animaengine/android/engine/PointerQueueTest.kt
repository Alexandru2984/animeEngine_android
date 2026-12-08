package eu.animaengine.android.engine

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PointerQueueTest {
    private fun down(x: Float = 0f) = PointerEvent(MotionEvent.ACTION_DOWN, x, 0f)
    private fun move(x: Float) = PointerEvent(MotionEvent.ACTION_MOVE, x, 0f)
    private fun up(x: Float = 0f) = PointerEvent(MotionEvent.ACTION_UP, x, 0f)

    @Test
    fun onlyTheFirstEventWakesTheConsumer() {
        val queue = PointerQueue(4)
        assertTrue(queue.offer(down()))
        assertFalse(queue.offer(up()))
        queue.poll()
        queue.poll()
        assertTrue(queue.offer(down()))
    }

    @Test
    fun aMoveReplacesTheMoveWaitingBehindIt() {
        val queue = PointerQueue(4)
        queue.offer(down())
        queue.offer(move(1f))
        queue.offer(move(2f))
        queue.offer(move(3f))
        assertEquals(2, queue.size())
        assertEquals(down(), queue.poll())
        assertEquals(move(3f), queue.poll())
        assertNull(queue.poll())
    }

    @Test
    fun aFullQueueDropsMovesButNeverDownOrUp() {
        val queue = PointerQueue(3)
        queue.offer(down(1f))
        queue.offer(move(1f))
        queue.offer(up(1f))
        // Full: a new move is dropped.
        assertFalse(queue.offer(move(2f)))
        assertEquals(3, queue.size())
        // A finger going down displaces the oldest move.
        queue.offer(down(2f))
        assertEquals(listOf(down(1f), up(1f), down(2f)), generateSequence { queue.poll() }.toList())
    }

    @Test
    fun withNoMoveLeftTheOldestEventGoes() {
        val queue = PointerQueue(2)
        queue.offer(down(1f))
        queue.offer(up(1f))
        queue.offer(down(2f))
        assertEquals(listOf(up(1f), down(2f)), generateSequence { queue.poll() }.toList())
    }
}
