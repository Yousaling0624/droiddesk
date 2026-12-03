package com.droiddesk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskListParserTest {

    private val sample = """
        RootTask id=6 bounds=[0,0][2560,1600] displayId=0 userId=0
         configuration={1.0 310mcc260mnc [2560,1600] winMode=5}
          taskId=42: com.example/.MainActivity bounds=[100,100][900,700] userId=0 visible=true topActivity=com.example/.MainActivity
          taskId=43: com.anlandnext/com.anlandnext.awl.AwlWindowActivity bounds=[10,20][300,400] userId=0 visible=false topActivity=com.anlandnext/com.anlandnext.awl.AwlWindowActivity
          taskId=44: com.example.plain bounds=[0,0][100,100] userId=0 visible=true
    """.trimIndent()

    @Test
    fun parsesFreeformAndLinuxTasks() {
        val tasks = TaskListParser.parse(sample)
        assertEquals(3, tasks.size)

        val first = tasks[0]
        assertEquals(42, first.taskId)
        assertEquals("com.example/.MainActivity", first.taskName)
        assertEquals(100, first.left)
        assertEquals(700, first.bottom)
        assertTrue(first.visible)
        assertEquals("com.example/.MainActivity", first.topActivity)

        val linux = tasks[1]
        assertEquals(43, linux.taskId)
        assertFalse(linux.visible)
        assertTrue(linux.topActivity!!.contains("AwlWindowActivity"))
    }

    @Test
    fun missingTopActivityFallsBackToNull() {
        val last = TaskListParser.parse(sample).last()
        assertEquals(44, last.taskId)
        assertNull(last.topActivity)
    }

    @Test
    fun ignoresUnrelatedLines() {
        val tasks = TaskListParser.parse(
            "noise\n  taskId=not-a-number: x bounds=[0,0][1,1] userId=0 visible=true\n"
        )
        assertTrue(tasks.isEmpty())
    }
}
