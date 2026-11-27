package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.Day
import com.kscs.timebill.model.Task
import java.io.DataOutput
import java.math.BigDecimal
import java.util.UUID
import kotlin.uuid.toKotlinUuid

/** Immutable copies of task values survive catalog edits and deletion. */
open class DayBaseline {
    open var dayInMonth: Int = 0
    open var totalMinutes: Int = 0
    open lateinit var remark: String
    open lateinit var taskId: UUID
    open lateinit var taskKey: String
    open lateinit var taskDescription: String
    open lateinit var taskUnit: String
    open lateinit var taskRate: BigDecimal

    fun hashFields(output: DataOutput) {
        output.writeInt(dayInMonth)
        output.writeInt(totalMinutes)
        output.writeUTF(remark)
        output.writeUTF(taskKey)
    }

    fun asDay() : Day = Day(
        dayInMonth, totalMinutes, remark, Task(taskId.toKotlinUuid(), taskKey, taskDescription, taskUnit, taskRate.toDouble()),
    )
}
