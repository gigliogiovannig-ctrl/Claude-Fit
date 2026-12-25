package it.giglio.claudefit.ble

import android.bluetooth.BluetoothGattCharacteristic
import java.util.UUID

object GattUuids {
    val DEVICE_INFO = short(0x180A)
    val MANUFACTURER = short(0x2A29)
    val SOFTWARE = short(0x2A28)
    val FIRMWARE = short(0x2A26)
    val BATTERY_SERVICE = short(0x180F)
    val BATTERY_LEVEL = short(0x2A19)
    val HEART_RATE_SERVICE = short(0x180D)
    val HEART_RATE = short(0x2A37)
    val MOYOUNG_SERVICE = short(0xFEEA)
    val ACTIVITY = short(0xFEE1)
    val COMMAND = short(0xFEE2)
    val RESPONSE = short(0xFEE3)
    val CCCD = short(0x2902)

    fun short(id: Int): UUID = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(id))
}

/** Numero a 16 bit se l'UUID è basato sulla base Bluetooth, altrimenti null. */
val UUID.short16: Int?
    get() {
        val id = (mostSignificantBits ushr 32).toInt()
        return id.takeIf { it in 0..0xFFFF && this == GattUuids.short(it) }
    }

val UUID.label: String get() = short16?.let { "0x%04X".format(it) } ?: toString()

fun BluetoothGattCharacteristic.has(property: Int) = properties and property != 0

fun BluetoothGattCharacteristic.propertyNames(): String = listOf(
    BluetoothGattCharacteristic.PROPERTY_READ to "READ",
    BluetoothGattCharacteristic.PROPERTY_WRITE to "WRITE",
    BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE to "WRITE NO RESPONSE",
    BluetoothGattCharacteristic.PROPERTY_NOTIFY to "NOTIFY",
    BluetoothGattCharacteristic.PROPERTY_INDICATE to "INDICATE",
).filter { has(it.first) }.joinToString(", ") { it.second }
