package net.jarvis.agent.tools.system

import net.jarvis.agent.core.Args
import net.jarvis.agent.core.ArgsSchema
import net.jarvis.agent.core.Tool
import net.jarvis.agent.core.ToolCategory
import net.jarvis.agent.core.ToolResult
import net.jarvis.agent.core.ToolSpec
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Последняя известная точка телефона: координаты, время и точность. */
data class ParkingSpot(
    val latitude: Double,
    val longitude: Double,
    val timeMillis: Long,
    val accuracyMeters: Float?,
)

/** Ответ памяти о парковке: точка, координат нет или честный сбой. */
sealed class ParkingResult {
    data class Spot(val spot: ParkingSpot) : ParkingResult()
    object Unknown : ParkingResult()
    data class Failed(val reason: String) : ParkingResult()
}

/** Последняя известная локация: на устройстве — LocationManager, в тестах — двойник. */
interface ParkingMemory {
    suspend fun last(): ParkingResult
}

/**
 * «Где я припарковался»: последняя известная точка телефона, уровень 0.
 * Своих заметок о парковке агент не ведёт и координат не выдумывает.
 */
class ParkingWhereTool(private val memory: ParkingMemory) : Tool {

    private var answered: Boolean = false

    override val spec = ToolSpec(
        id = "parking.where",
        title = "где я припарковался",
        category = ToolCategory.NAVIGATION,
        args = ArgsSchema.EMPTY,
        level = { _, _ -> 0 },
        offline = true,
        allowedWhenLocked = false,
        inverse = null,
    )

    override fun describe(args: Args): String = "где я припарковался"

    override suspend fun execute(args: Args, utteranceId: String): ToolResult {
        answered = false
        return when (val result = memory.last()) {
            is ParkingResult.Spot -> {
                answered = true
                val spot = result.spot
                val data = LinkedHashMap<String, String>()
                data["latitude"] = spot.latitude.toString()
                data["longitude"] = spot.longitude.toString()
                data["time"] = spot.timeMillis.toString()
                val accuracy = spot.accuracyMeters
                val accuracyText = if (accuracy == null) "" else ", точность " + accuracy.roundToInt() + " м"
                if (accuracy != null) data["accuracy"] = accuracy.toString()
                ToolResult(
                    ok = true,
                    message = "Последняя известная точка: широта " + coord(spot.latitude) +
                        ", долгота " + coord(spot.longitude) + accuracyText +
                        ", время " + timeText(spot.timeMillis) + ".",
                    data = data,
                )
            }
            is ParkingResult.Unknown -> ToolResult(
                ok = false,
                message = "Не знаю, где ты припарковался: телефон не сохранил последних координат.",
                failure = "unknown",
            )
            is ParkingResult.Failed -> ToolResult(
                ok = false,
                message = "Не получилось узнать, где ты припарковался: " + result.reason + ".",
                failure = "failed",
            )
        }
    }

    /** Точка прочитана; если координат нет или порт не ответил — false. */
    override suspend fun verify(args: Args): Boolean = answered

    private fun coord(value: Double): String =
        String.format(Locale.forLanguageTag("ru"), "%.5f", value)

    private fun timeText(millis: Long): String = try {
        DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru"))
            .format(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))
    } catch (e: Exception) {
        millis.toString()
    }
}
