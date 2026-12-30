package net.jarvis.agent.tools.system

/**
 * Порты системных инструментов блока 2. Android здесь нет: на телефоне порты
 * реализуют адаптеры модуля, в тестах — двойники.
 */

/** Переключатели системы, которые агент меняет через Shizuku. */
enum class SystemToggle(
    val id: String,
    val label: String,
    val accusative: String,
    val feminine: Boolean,
) {
    BLUETOOTH("bluetooth", "Bluetooth", "Bluetooth", false),
    AIRPLANE("airplane", "Режим полёта", "режим полёта", false),
    HOTSPOT("hotspot", "Точка доступа", "точку доступа", true),
    NFC("nfc", "NFC", "NFC", false),
    LOCATION("location", "Геолокация", "геолокацию", true),
    BATTERY_SAVER("battery_saver", "Энергосбережение", "энергосбережение", false),
    DARK_THEME("dark_theme", "Тёмная тема", "тёмную тему", true),
}

interface SystemTogglePort {
    /** null — состояние прочитать не удалось. */
    fun isEnabled(toggle: SystemToggle): Boolean?

    fun setEnabled(toggle: SystemToggle, on: Boolean): SystemResult
}

interface DndController {
    /** null — нет доступа к настройке «не беспокоить». */
    fun isEnabled(): Boolean?

    /** minutes > 0 — агент сам выключит режим через столько минут. */
    fun setEnabled(on: Boolean, minutes: Long): SystemResult
}

data class MemoryStatus(
    val freeRamBytes: Long,
    val totalRamBytes: Long,
    val freeStorageBytes: Long,
    val totalStorageBytes: Long,
)

interface DeviceInfoReader {
    fun memory(): MemoryStatus?
    fun androidVersion(): String
}

/** Что получилось, когда агент открыл экран настроек или приложение. */
sealed class LaunchResult {
    object Opened : LaunchResult()
    data class Manual(val reason: String) : LaunchResult()
    data class Failed(val reason: String) : LaunchResult()
}

object SettingsScreens {
    const val MAIN = "main"
    const val DISPLAY = "display"
    const val WIFI = "wifi"
    const val BLUETOOTH = "bluetooth"
    const val SOUND = "sound"
    const val APPS = "apps"
    const val ACCESSIBILITY = "accessibility"
    const val NOTIFICATIONS = "notifications"
    const val LISTENER = "listener"
    const val BATTERY = "battery"
    const val LOCATION = "location"
    const val HOTSPOT = "hotspot"

    val all: List<String> = listOf(
        MAIN, DISPLAY, WIFI, BLUETOOTH, SOUND, APPS, ACCESSIBILITY,
        NOTIFICATIONS, LISTENER, BATTERY, LOCATION, HOTSPOT,
    )

    fun known(screen: String): Boolean = all.contains(screen)

    fun title(screen: String): String = when (screen) {
        DISPLAY -> "экран"
        WIFI -> "Wi-Fi"
        BLUETOOTH -> "Bluetooth"
        SOUND -> "звук"
        APPS -> "приложения"
        ACCESSIBILITY -> "специальные возможности"
        NOTIFICATIONS -> "уведомления"
        LISTENER -> "доступ к уведомлениям"
        BATTERY -> "батарея"
        LOCATION -> "геолокация"
        HOTSPOT -> "точка доступа"
        else -> "основные"
    }
}

interface SettingsLauncher {
    fun open(screen: String): LaunchResult
}

object AppTargets {
    const val CAMERA = "camera"
    const val CALCULATOR = "calculator"
}

interface AppLauncher {
    /** target — «camera», «calculator» или название приложения. */
    fun open(target: String): LaunchResult
}

sealed class ContactEditResult {
    data class Done(val name: String) : ContactEditResult()
    object NoPermission : ContactEditResult()
    data class NotFound(val name: String) : ContactEditResult()
    data class Ambiguous(val names: List<String>) : ContactEditResult()
    data class Failed(val reason: String) : ContactEditResult()
}

interface ContactEditor {
    suspend fun add(name: String, number: String): ContactEditResult
    suspend fun delete(nameKey: String): ContactEditResult
}

/** Входящее сообщение из уведомления. */
data class NotificationItem(
    val key: String,
    val app: String,
    val sender: String,
    val text: String,
    val postedAtMillis: Long,
)

interface NotificationCenter {
    /** Служба чтения уведомлений включена и подключена. */
    fun available(): Boolean

    fun messages(limit: Int, sinceMillis: Long): List<NotificationItem>
}

sealed class MediaResult {
    object Applied : MediaResult()
    object NothingPlaying : MediaResult()
    data class Failed(val reason: String) : MediaResult()
}

interface MediaController {
    fun play(): MediaResult
    fun pause(): MediaResult
    fun next(): MediaResult
    fun previous(): MediaResult

    /** «Что сейчас играет»: трек и исполнитель или null. */
    fun nowPlaying(): String?

    /** Включить выбранный трек по content-uri из медиатеки. */
    fun playTrack(uri: String): MediaResult = MediaResult.Failed("выбор трека не поддерживается")
}

sealed class CameraResult {
    data class Shot(val path: String, val bytes: Long) : CameraResult()
    data class NeedsPermission(val permission: String) : CameraResult()
    data class Failed(val reason: String) : CameraResult()
}

sealed class VideoResult {
    data class Recorded(val path: String, val bytes: Long) : VideoResult()
    data class NeedsPermission(val permission: String) : VideoResult()
    object CameraBusy : VideoResult()
    object NoCamera : VideoResult()
    data class Failed(val reason: String) : VideoResult()
}

interface CameraPort {
    suspend fun shoot(selfie: Boolean): CameraResult

    /** Записать видео длительностью seconds секунд в приватную папку приложения. */
    suspend fun record(seconds: Int): VideoResult = VideoResult.Failed("запись видео не поддерживается")
}

data class PhotoItem(val name: String, val takenAtMillis: Long)

interface PhotoGallery {
    fun available(): Boolean
    fun recent(limit: Int): List<PhotoItem>
}

data class LocationFix(val latitude: Double, val longitude: Double, val accuracyMeters: Float)

sealed class LocationResult {
    data class Fix(val fix: LocationFix) : LocationResult()
    object NoPermission : LocationResult()
    object Unavailable : LocationResult()
    data class Failed(val reason: String) : LocationResult()
}

interface LocationProvider {
    suspend fun current(): LocationResult
}

interface Navigator {
    fun routeHome(): LaunchResult

    /** Маршрут до точки: mode — "car" или "transit". */
    fun route(latitude: Double, longitude: Double, mode: String): LaunchResult =
        LaunchResult.Failed("маршрут по координатам не поддерживается")
}

data class WeatherDay(
    val temperatureMaxC: Double,
    val temperatureMinC: Double,
    val precipitationMm: Double,
    val windKmh: Double,
    val code: Int,
)

sealed class WeatherResult {
    data class Forecast(val city: String, val day: WeatherDay) : WeatherResult()
    object NoLocation : WeatherResult()
    data class UnknownCity(val city: String) : WeatherResult()
    object Offline : WeatherResult()
    data class Failed(val reason: String) : WeatherResult()
}

interface WeatherService {
    suspend fun forecast(city: String?, dayOffset: Int): WeatherResult
}

data class CityTime(val city: String, val zoneId: String)

interface WorldClock {
    fun lookup(city: String): CityTime?
}

data class CalendarEvent(val id: Long, val title: String, val startMillis: Long, val endMillis: Long)

sealed class CalendarResult {
    data class Events(val events: List<CalendarEvent>) : CalendarResult()
    data class Created(val event: CalendarEvent) : CalendarResult()
    data class Updated(val event: CalendarEvent) : CalendarResult()
    data class Deleted(val title: String, val startMillis: Long) : CalendarResult()
    object NoPermission : CalendarResult()
    object NotFound : CalendarResult()
    data class Ambiguous(val titles: List<String>) : CalendarResult()
    data class Failed(val reason: String) : CalendarResult()
}

interface CalendarProvider {
    suspend fun events(fromMillis: Long, toMillis: Long): CalendarResult
    suspend fun create(title: String, startMillis: Long, endMillis: Long): CalendarResult
    suspend fun move(selector: String, startMillis: Long, endMillis: Long): CalendarResult
    suspend fun cancel(selector: String): CalendarResult
}

data class PermissionState(val title: String, val granted: Boolean)

interface PermissionInspector {
    fun runtime(): List<PermissionState>
}

/** Отправка SMS: внешнее действие, поэтому только через порт. */
sealed class SmsResult {
    object Sent : SmsResult()
    data class NeedsPermission(val permission: String) : SmsResult()
    data class Failed(val reason: String) : SmsResult()
}

data class SentSms(val number: String, val text: String)

interface SmsSender {
    suspend fun send(number: String, text: String): SmsResult

    /** Последнее сообщение, которое система приняла к отправке. */
    fun lastSent(): SentSms?
}

/** Точка на карте: банкомат и расстояние до него по прямой. */
data class PlaceItem(val name: String, val distanceMeters: Int, val latitude: Double, val longitude: Double)

sealed class PlacesResult {
    data class Found(val places: List<PlaceItem>) : PlacesResult()
    object NoLocation : PlacesResult()
    object NoPermission : PlacesResult()
    object Offline : PlacesResult()
    object NothingFound : PlacesResult()
    data class Failed(val reason: String) : PlacesResult()
}

interface PlacesService {
    suspend fun nearestAtms(limit: Int): PlacesResult

    /** Ближайшие места вида kind: "cafe", "fuel" или "charging". */
    suspend fun nearest(kind: String, limit: Int): PlacesResult =
        PlacesResult.Failed("поиск мест этого вида не поддерживается")
}

/** Подключённое устройство: Bluetooth или USB. */
data class ConnectedDevice(val name: String, val kind: String)

sealed class DevicesResult {
    data class Devices(val devices: List<ConnectedDevice>) : DevicesResult()
    data class NeedsPermission(val permission: String) : DevicesResult()
    data class Failed(val reason: String) : DevicesResult()
}

interface ConnectedDevicesReader {
    fun read(): DevicesResult
}
