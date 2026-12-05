// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki

import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QuizStoreTest {
    private lateinit var dir: File
    private lateinit var store: QuizStore

    @Before
    fun setUp() {
        dir = File.createTempFile("quizstore", "").also { it.delete() }
        store = QuizStore(dir)
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    @Test
    fun `saved quiz survives a new store and keeps its text`() {
        val id = store.save("Biology", "Q: x\nA: 1\nB: 2\nAnswer: A\n", 1)
        val again = QuizStore(dir)
        assertEquals(listOf("Biology"), again.list().map { it.name })
        assertEquals("Q: x\nA: 1\nB: 2\nAnswer: A\n", again.loadText(id))
    }

    @Test
    fun `progress is saved and resumes at the next question`() {
        val id = store.save("Q", "t", 4)
        store.recordAnswer(id, 0, true)
        store.recordAnswer(id, 1, false)
        val m = QuizStore(dir).meta(id)!!
        assertEquals(2, m.answered)
        assertTrue(m.inProgress)
        assertEquals(1, m.score)
        assertEquals(listOf(1), m.wrongIndexes)
    }

    @Test
    fun `answering a question again replaces its result and ignores gaps`() {
        val id = store.save("Q", "t", 3)
        store.recordAnswer(id, 0, false)
        store.recordAnswer(id, 0, true)
        store.recordAnswer(id, 2, true)
        assertEquals("1", store.meta(id)!!.results)
    }

    @Test
    fun `answering the last question adds one history entry and reset starts over`() {
        val id = store.save("Q", "t", 2)
        store.recordAnswer(id, 0, true, now = 4000)
        assertTrue(store.meta(id)!!.history.isEmpty())
        store.recordAnswer(id, 1, false, now = 5000)
        val m = store.meta(id)!!
        assertEquals(listOf(QuizStore.Run(5000, 1, 2)), m.history)
        assertFalse(m.inProgress)
        store.reset(id)
        val r = store.meta(id)!!
        assertEquals(0, r.answered)
        assertEquals(1, r.history.size)
    }

    @Test
    fun `names are made unique and rename works`() {
        val a = store.save("Quiz", "t", 1)
        val b = store.save("Quiz", "t", 1)
        assertEquals("Quiz", store.meta(a)!!.name)
        assertEquals("Quiz (2)", store.meta(b)!!.name)
        store.rename(b, "Chemistry\nweek 3")
        assertEquals("Chemistry week 3", store.meta(b)!!.name)
        store.rename(b, "Quiz")
        assertEquals("Quiz (2)", store.meta(b)!!.name)
        store.rename(b, "   ")
        assertEquals("Quiz (2)", store.meta(b)!!.name)
    }

    @Test
    fun `delete removes the quiz`() {
        val id = store.save("Q", "t", 1)
        store.delete(id)
        assertTrue(store.list().isEmpty())
        assertNull(store.loadText(id))
        assertNull(store.meta(id))
    }

    @Test
    fun `arabic names and a missing folder are fine`() {
        assertTrue(store.list().isEmpty())
        val id = store.save("اختبار الأحياء", "t", 1)
        assertEquals("اختبار الأحياء", QuizStore(dir).meta(id)!!.name)
    }

    @Test
    fun `an id that is not a quiz id cannot reach the file system`() {
        val id = store.save("Q", "t", 1)
        // Ids come from the quiz list, but one arriving from anywhere else must not become a path.
        assertNull(store.meta("../../databases/collection"))
        assertNull(store.loadText("../../databases/collection"))
        assertNull(store.meta("q1/../../x"))
        store.recordAnswer("../evil", 0, true)
        store.setFlags("../evil", setOf(0))
        store.reset("../evil")
        store.rename("../evil", "x")
        store.delete("../evil")
        assertNull(store.meta(".."))
        // The real quiz is untouched.
        assertEquals("Q", store.meta(id)!!.name)
    }
}
