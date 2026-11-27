package com.kscs.timebill.persistence.entities

import com.kscs.timebill.model.*

open class DayEmbeddable {
    open var dayInMonth: Int = 0
    open var totalMinutes: Int = 0
    open lateinit var remark: String
    open lateinit var task: TaskEntity

    init {
        remark = ""
    }

    fun baseline():DayBaseline = DayBaseline().apply {
        dayInMonth = this@DayEmbeddable.dayInMonth
        totalMinutes = this@DayEmbeddable.totalMinutes
        remark = this@DayEmbeddable.remark
        taskId = this@DayEmbeddable.task.id
        taskKey = this@DayEmbeddable.task.key
        taskDescription = this@DayEmbeddable.task.description
        taskUnit = this@DayEmbeddable.task.unit
        taskRate = this@DayEmbeddable.task.rate
    }

    fun snapshot(): Day = Day(dayInMonth, totalMinutes, remark, task.snapshot())
}
