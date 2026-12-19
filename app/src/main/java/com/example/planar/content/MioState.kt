package com.example.planar.content

private val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")

data class MioFile(
    val id: String,
    val name: String,
    val unit: String,
    val values: List<Int>
) {
    init {
        // The desktop reader accepts seven rows of one to six decimal digits.
        require(values.size == weekdays.size && values.all { it in 0..999_999 })
    }

    val title = name.substringBeforeLast('.')
    val total = values.sum()
    val peak = values.max()
    val peakLabel = values.indices.filter { values[it] == peak }.joinToString("、") { weekdays[it] }
}

enum class Phase { PREVIEW, READY, SAVED }

data class MioState(
    val files: List<MioFile>,
    val selected: String,
    val phase: Phase = Phase.PREVIEW,
    val chartLeft: Boolean = false,
    val savedName: String = "",
    val revision: Long = 0
) {
    val file = requireNotNull(files.singleOrNull { it.id == selected }) {
        "The selection must refer to exactly one file."
    }

    // These transitions are only for offline preview. Only the desktop can confirm SAVED.
    fun select(id: String): MioState {
        if (id == selected || files.none { it.id == id }) return this
        return MioState(files, selected = id, revision = revision + 1)
    }

    fun make(): MioState =
        if (phase == Phase.PREVIEW) copy(phase = Phase.READY, revision = revision + 1) else this

    fun swap(): MioState =
        if (phase == Phase.PREVIEW) this else copy(chartLeft = !chartLeft, revision = revision + 1)

    fun back(): MioState = if (phase == Phase.READY)
        MioState(files, selected, revision = revision + 1) else this

    fun reset(): MioState {
        val initial = files.firstOrNull { it.id == "studio" } ?: files.first()
        return MioState(files, selected = initial.id, revision = revision + 1)
    }

    companion object {
        fun demo() = MioState(
            files = listOf(
                MioFile("studio", "工作室到访量.csv", "人次", listOf(32, 46, 39, 64, 51, 86, 72)),
                MioFile("cafe", "咖啡馆销量.csv", "杯", listOf(58, 42, 73, 60, 87, 76, 65))
            ),
            selected = "studio"
        )
    }
}
