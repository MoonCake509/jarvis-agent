package net.jarvis.agent.di

import net.jarvis.agent.core.ToolRegistry
import net.jarvis.agent.tools.system.AppTimeTool
import net.jarvis.agent.tools.system.AppUsageReader
import net.jarvis.agent.tools.system.CameraPort
import net.jarvis.agent.tools.system.CameraRecordTool
import net.jarvis.agent.tools.system.GeofenceStore
import net.jarvis.agent.tools.system.KillBackgroundTool
import net.jarvis.agent.tools.system.LearningDictionaryTool
import net.jarvis.agent.tools.system.LearningTrainTool
import net.jarvis.agent.tools.system.MediaController
import net.jarvis.agent.tools.system.MediaIdentifyTool
import net.jarvis.agent.tools.system.MediaPlaySearchTool
import net.jarvis.agent.tools.system.MediaPlaylistAddTool
import net.jarvis.agent.tools.system.MusicLibrary
import net.jarvis.agent.tools.system.Navigator
import net.jarvis.agent.tools.system.NearbyPlacesTool
import net.jarvis.agent.tools.system.PhotosSearchContentTool
import net.jarvis.agent.tools.system.PlacesService
import net.jarvis.agent.tools.system.RebootTool
import net.jarvis.agent.tools.system.RoutePlaceTool
import net.jarvis.agent.tools.system.SystemPowerPort
import net.jarvis.agent.tools.system.TrafficShowTool

/**
 * Порты зачистки каталога: питание системы, статистика приложений и музыкальная
 * медиатека — новые; медиа, камера, навигация, места и сохранённые места —
 * уже существующие порты модуля.
 */
data class CleanupPorts(
    val power: SystemPowerPort,
    val usage: AppUsageReader,
    val library: MusicLibrary,
    val media: MediaController,
    val camera: CameraPort,
    val navigator: Navigator,
    val places: PlacesService,
    val geofences: GeofenceStore,
)

/**
 * Инструменты финальной зачистки каталога (ADR-070): 12 строк получают
 * механизм, 6 — инструмент с честным отказом. Реестр прошлых блоков не
 * меняется: новые команды добавляются отдельной функцией.
 */
fun registerCleanup(registry: ToolRegistry, cleanup: CleanupPorts) {
    registry.register(RebootTool(cleanup.power))
    registry.register(KillBackgroundTool(cleanup.power))
    registry.register(AppTimeTool(cleanup.usage))
    registry.register(MediaPlaySearchTool(cleanup.library, cleanup.media))
    registry.register(CameraRecordTool(cleanup.camera))
    registry.register(RoutePlaceTool(cleanup.geofences, cleanup.navigator))
    registry.register(NearbyPlacesTool(cleanup.places))
    registry.register(MediaIdentifyTool())
    registry.register(MediaPlaylistAddTool())
    registry.register(TrafficShowTool())
    registry.register(PhotosSearchContentTool())
    registry.register(LearningTrainTool())
    registry.register(LearningDictionaryTool())
}
