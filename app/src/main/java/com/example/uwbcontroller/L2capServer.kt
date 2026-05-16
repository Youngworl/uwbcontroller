package com.example.uwbcontroller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothServerSocket
import android.content.Context
import android.util.Log
import java.io.IOException
import kotlin.concurrent.thread

class L2capServer(
    private val context: Context,
    private val callback: L2capServerCallback
) {
    companion object {
        private const val TAG = "L2capServer"
        private const val UWB_PSM = 0x1001
    }

    private val bluetoothAdapter: BluetoothAdapter? = context.getSystemService(BluetoothManager::class.java)?.adapter
    private var serverSocket: BluetoothServerSocket? = null
    private var isListening = false

    @SuppressLint("MissingPermission")
    fun startListening() {
        if (isListening) return
        isListening = true

        thread {
            try {
                // Using listenUsingL2capChannel() for L2CAP
                serverSocket = bluetoothAdapter?.listenUsingL2capChannel()
                val psm = serverSocket?.psm ?: -1
                Log.d(TAG, "L2capServer listening on PSM: $psm")

                while (isListening) {
                    val socket = serverSocket?.accept()
                    if (socket != null) {
                        Log.d(TAG, "L2capServer accepted connection from ${socket.remoteDevice.address}")
                        callback.onClientConnected(
                            socket,
                            socket.inputStream,
                            socket.outputStream,
                            socket.remoteDevice
                        )
                    }
                }
            } catch (e: IOException) {
                if (isListening) {
                    Log.e(TAG, "L2capServer error", e)
                    callback.onServerError(e.message ?: "Unknown error")
                }
            } finally {
                stop()
            }
        }
    }

    fun stop() {
        isListening = false
        try {
            serverSocket?.close()
        } catch (e: IOException) {
            Log.e(TAG, "Error closing server socket", e)
        }
        serverSocket = null
    }
}
