package com.droiddesk

/**
 * Pure parser for `am stack list` output. Kept free of Android classes so it
 * can be unit-tested on the JVM.
 */
data class ParsedTaskLine(
    val taskId: Int,
    val taskName: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val visible: Boolean,
    val topActivity: String?,
)

object TaskListParser {

    private val TASK_LINE = Regex(
        """^\s*taskId=(\d+):\s+(\S+)\s+bounds=\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]\s+userId=\d+\s+visible=(\w+)(?:\s+topActivity=(\S+))?\s*$"""
    )

    fun parse(output: String): List<ParsedTaskLine> {
        val out = ArrayList<ParsedTaskLine>()
        for (raw in output.lineSequence()) {
            val line = raw.trimEnd('\r')
            val m = TASK_LINE.find(line) ?: continue
            val id = m.groupValues[1].toIntOrNull() ?: continue
            out += ParsedTaskLine(
                taskId = id,
                taskName = m.groupValues[2],
                left = m.groupValues[3].toIntOrNull() ?: continue,
                top = m.groupValues[4].toIntOrNull() ?: continue,
                right = m.groupValues[5].toIntOrNull() ?: continue,
                bottom = m.groupValues[6].toIntOrNull() ?: continue,
                visible = m.groupValues[7].equals("true", ignoreCase = true),
                topActivity = m.groupValues[8].ifEmpty { null },
            )
        }
        return out
    }
}
