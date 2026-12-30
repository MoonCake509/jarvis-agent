package net.jarvis.agent.tools.a11y

/** Что вернул снимок экрана. */
sealed class CaptureResult {
    /** Кадр получен и сохранён в файл. */
    data class Frame(val path: String, val width: Int, val height: Int, val bytes: Long) : CaptureResult()

    /** Кадр пустой: на экране защищённое окно (FLAG_SECURE) или ничего не отображается. */
    object Blank : CaptureResult()

    /** Служба доступности не подключена. */
    object ServiceUnavailable : CaptureResult()

    data class Failed(val reason: String) : CaptureResult()
}

interface ScreenCapture {
    suspend fun capture(): CaptureResult

    /** Последний сохранённый кадр: проверка результата идёт по файлу, а не по факту вызова. */
    fun lastFrame(): CaptureResult.Frame?
}

/**
 * Пустой кадр: все пробы одного цвета. Так выглядит снимок защищённого окна,
 * поэтому агент говорит об этом и не выдумывает содержимое.
 */
object FrameInspector {

    fun isUniform(width: Int, height: Int, pixel: (Int, Int) -> Int): Boolean {
        if (width <= 0 || height <= 0) return true
        val stepsX = minOf(width, 32)
        val stepsY = minOf(height, 32)
        val first = pixel(0, 0)
        for (row in 0 until stepsY) {
            val y = (row.toLong() * (height - 1) / maxOf(1, stepsY - 1)).toInt()
            for (column in 0 until stepsX) {
                val x = (column.toLong() * (width - 1) / maxOf(1, stepsX - 1)).toInt()
                if (pixel(x, y) != first) return false
            }
        }
        return true
    }
}
