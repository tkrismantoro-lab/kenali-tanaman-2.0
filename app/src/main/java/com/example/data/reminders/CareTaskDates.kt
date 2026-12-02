package com.example.data.reminders

import com.example.model.CareTask

/** Hari pelaksanaan tugas ini (lihat [TaskDates.resolve]). */
fun CareTask.dueDay(today: Long = TaskDates.today()): Long =
    TaskDates.resolve(scheduledDate, createdAt?.toDate()?.time?.let { TaskDates.epochDayOfMillis(it) }, today)

/** Label jadwal untuk ditampilkan, mis. "Hari ini" atau "Sen, 8 Des". */
fun CareTask.dueLabel(today: Long = TaskDates.today()): String = TaskDates.label(dueDay(today), today)
