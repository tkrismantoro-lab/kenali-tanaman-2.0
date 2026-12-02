package com.example.data.reminders

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/**
 * Tanggal tugas perawatan. Tugas baru menyimpan tanggal pasti "yyyy-MM-dd"; tugas lama masih berisi
 * teks seperti "Hari ini", "Besok" atau "3 hari lagi" yang dihitung dari tanggal tugas dibuat.
 * Semua tanggal dinyatakan sebagai "epoch day" (jumlah hari sejak 1970-01-01) agar mudah dibandingkan.
 */
object TaskDates {
    private val ISO = Regex("""(\d{4})-(\d{2})-(\d{2})""")
    private val IN_DAYS = Regex("""(\d{1,3})\s*hari\s*lagi""")
    private val IN_WEEKS = Regex("""(\d{1,2})\s*minggu\s*lagi""")
    private const val DAY_MS = 86_400_000L

    private val DAY_NAMES = arrayOf("Min", "Sen", "Sel", "Rab", "Kam", "Jum", "Sab")
    private val MONTH_NAMES = arrayOf("Jan", "Feb", "Mar", "Apr", "Mei", "Jun", "Jul", "Agu", "Sep", "Okt", "Nov", "Des")

    fun epochDay(year: Int, month: Int, day: Int): Long {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.clear()
        c.set(year, month - 1, day)
        return Math.floorDiv(c.timeInMillis, DAY_MS)
    }

    /** Hari (zona waktu HP) dari sebuah waktu dalam milidetik. */
    fun epochDayOfMillis(millis: Long, zone: TimeZone = TimeZone.getDefault()): Long {
        val c = Calendar.getInstance(zone)
        c.timeInMillis = millis
        return epochDay(c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH))
    }

    fun today(): Long = epochDayOfMillis(System.currentTimeMillis())

    fun iso(epochDay: Long): String {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.timeInMillis = epochDay * DAY_MS
        return String.format(
            Locale.US, "%04d-%02d-%02d",
            c.get(Calendar.YEAR), c.get(Calendar.MONTH) + 1, c.get(Calendar.DAY_OF_MONTH),
        )
    }

    /**
     * Hari pelaksanaan tugas. [createdDay] = hari tugas dibuat (untuk teks relatif lama);
     * bila tidak diketahui dipakai [today].
     */
    fun resolve(scheduledDate: String, createdDay: Long?, today: Long): Long {
        val text = scheduledDate.trim().lowercase(Locale.ROOT)
        ISO.find(text)?.let { m ->
            val (y, mo, d) = m.destructured
            return epochDay(y.toInt(), mo.toInt(), d.toInt())
        }
        val base = createdDay ?: today
        IN_DAYS.find(text)?.let { return base + it.groupValues[1].toLong() }
        IN_WEEKS.find(text)?.let { return base + 7 * it.groupValues[1].toLong() }
        return when {
            text.contains("lusa") -> base + 2
            text.contains("besok") -> base + 1
            text.contains("minggu depan") -> base + 7
            else -> base // "Hari ini" dan teks lain yang tidak dikenal
        }
    }

    /** Label ramah: "Hari ini", "Besok", "Terlewat 2 hari", "Sen, 8 Des". */
    fun label(day: Long, today: Long): String {
        val diff = day - today
        return when {
            diff == 0L -> "Hari ini"
            diff == 1L -> "Besok"
            diff == 2L -> "Lusa"
            diff == -1L -> "Kemarin (terlewat)"
            diff < -1L -> "Terlewat ${-diff} hari"
            else -> shortDate(day)
        }
    }

    fun shortDate(day: Long): String {
        val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        c.timeInMillis = day * DAY_MS
        return "${DAY_NAMES[c.get(Calendar.DAY_OF_WEEK) - 1]}, ${c.get(Calendar.DAY_OF_MONTH)} ${MONTH_NAMES[c.get(Calendar.MONTH)]}"
    }
}
