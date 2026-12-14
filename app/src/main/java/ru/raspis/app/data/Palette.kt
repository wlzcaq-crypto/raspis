package ru.raspis.app.data

/** Палитра цветов предметов: (светлая тема, тёмная тема) в ARGB. */
object Palette {
    val colors: List<Pair<Long, Long>> = listOf(
        0xFF3B82F6 to 0xFF8AB4F8, // синий
        0xFF16A34A to 0xFF6EE7A0, // зелёный
        0xFFEA580C to 0xFFFDBA74, // оранжевый
        0xFF9333EA to 0xFFD8B4FE, // фиолетовый
        0xFFDC2626 to 0xFFFCA5A5, // красный
        0xFF0D9488 to 0xFF5EEAD4, // бирюзовый
        0xFFDB2777 to 0xFFF9A8D4, // розовый
        0xFFCA8A04 to 0xFFFDE047, // янтарный
        0xFF4F46E5 to 0xFFA5B4FC, // индиго
        0xFF0891B2 to 0xFF67E8F9, // голубой
        0xFF65A30D to 0xFFBEF264, // лайм
        0xFF92400E to 0xFFD6A77A, // коричневый
    )

    fun indexFor(data: AppData, subject: String): Int {
        val key = subject.trim()
        data.subjectColors[key]?.let { return it.mod(colors.size) }
        val pos = data.schedule.subjects().indexOf(key)
        return if (pos >= 0) pos % colors.size else (key.hashCode().mod(colors.size))
    }

    fun light(data: AppData, subject: String): Long = colors[indexFor(data, subject)].first
    fun dark(data: AppData, subject: String): Long = colors[indexFor(data, subject)].second
}
