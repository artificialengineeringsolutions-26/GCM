package com.aes.gcm.ottai

import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothStatusCodes
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * From Android 13 the two Bluetooth writes in [OttaiBleReader] return a BluetoothStatusCodes value.
 * They used to be compared with BluetoothGatt.GATT_SUCCESS. This pins that both names are the same
 * number in the SDK the app is built with, so naming the right one did not change what the reader does.
 */
class OttaiBleStatusTests {
    @Test
    fun writeSuccess_isTheSameNumberUnderBothNames() {
        assertEquals(0, BluetoothGatt.GATT_SUCCESS)
        assertEquals(BluetoothGatt.GATT_SUCCESS, BluetoothStatusCodes.SUCCESS)
    }
}
