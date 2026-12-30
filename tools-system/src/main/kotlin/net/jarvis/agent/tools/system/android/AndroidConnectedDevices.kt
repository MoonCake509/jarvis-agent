package net.jarvis.agent.tools.system.android

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.usb.UsbManager
import android.os.Build
import net.jarvis.agent.tools.system.ConnectedDevice
import net.jarvis.agent.tools.system.ConnectedDevicesReader
import net.jarvis.agent.tools.system.DevicesResult

/**
 * Подключённые устройства: Bluetooth-гарнитуры и всё, что воткнуто в USB.
 * Состояние подключения и список сопряжённых устройств читаются с BLUETOOTH_CONNECT;
 * без него агент честно отказывает.
 */
class AndroidConnectedDevices(context: Context) : ConnectedDevicesReader {

    private val appContext = context.applicationContext

    override fun read(): DevicesResult {
        val devices = mutableListOf<ConnectedDevice>()
        val bluetooth = try {
            bluetoothDevices()
        } catch (e: SecurityException) {
            return DevicesResult.NeedsPermission(Manifest.permission.BLUETOOTH_CONNECT)
        } catch (e: Exception) {
            return DevicesResult.Failed(e.message ?: e.javaClass.simpleName)
        }
        devices += bluetooth
        devices += usbDevices()
        return DevicesResult.Devices(devices)
    }

    private fun bluetoothDevices(): List<ConnectedDevice> {
        val manager = appContext.getSystemService(BluetoothManager::class.java) ?: return emptyList()
        val adapter = manager.adapter ?: return emptyList()
        if (!adapter.isEnabled) return emptyList()
        if (!granted()) throw SecurityException(Manifest.permission.BLUETOOTH_CONNECT)
        // isConnected() у устройства остаётся скрытым API, поэтому состояние спрашиваем
        // у менеджера по профилям — этот метод публичен с Android 4.3.
        val connected = LinkedHashMap<String, BluetoothDevice>()
        adapter.bondedDevices
            .filter { device -> PROFILES.any { profile -> isConnected(manager, device, profile) } }
            .forEach { device -> connected[device.address] = device }
        // Несопряжённые BLE-устройства менеджер отдаёт напрямую.
        manager.getConnectedDevices(BluetoothProfile.GATT)
            .forEach { device -> if (!connected.containsKey(device.address)) connected[device.address] = device }
        return connected.values.map { device ->
            ConnectedDevice(device.name ?: "устройство Bluetooth", KIND_BLUETOOTH)
        }
    }

    private fun isConnected(manager: BluetoothManager, device: BluetoothDevice, profile: Int): Boolean =
        try {
            manager.getConnectionState(device, profile) == BluetoothAdapter.STATE_CONNECTED
        } catch (e: Exception) {
            false
        }

    private fun usbDevices(): List<ConnectedDevice> {
        val manager = appContext.getSystemService(UsbManager::class.java) ?: return emptyList()
        return manager.deviceList.values.map { device ->
            val name = device.productName ?: device.manufacturerName ?: "USB-устройство"
            ConnectedDevice(name, KIND_USB)
        }
    }

    private fun granted(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            appContext.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    private companion object {
        const val KIND_BLUETOOTH = "bluetooth"
        const val KIND_USB = "usb"
        val PROFILES = intArrayOf(
            BluetoothProfile.HEADSET,
            BluetoothProfile.A2DP,
            BluetoothProfile.GATT,
            BluetoothProfile.GATT_SERVER
        )
    }
}
