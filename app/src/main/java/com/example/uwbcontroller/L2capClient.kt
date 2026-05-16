package com.example.uwbcontroller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import java.io.IOException
import kotlin.concurrent.thread

class L2capClient(
    private val context: Context,
    private val callback: L2capClientCallback
) {
    companion object {
        private const val TAG = "L2capClient"
        // Ensure this matches the server's PSM
        private const val UWB_PSM = 0x1001 
    }

    @SuppressLint("MissingPermission")
    fun connect(device: BluetoothDevice, psm: Int) {
        thread {
            try {
                Log.d(TAG, "Attempting to connect to L2CAP PSM $psm on device ${device.address}")
                val socket = device.createL2capChannel(psm)
                socket.connect()
                
                Log.d(TAG, "L2CAP connection successful")
                callback.onConnected(
                    socket,
                    socket.inputStream,
                    socket.outputStream,
                    device
                )
            } catch (e: IOException) {
                Log.e(TAG, "L2CAP connection failed", e)
                callback.onConnectFailed(e.message ?: "Unknown error")
            }
        }
    }
}
