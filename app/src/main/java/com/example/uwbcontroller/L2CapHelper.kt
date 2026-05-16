package com.example.uwbcontroller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.util.Log
import com.example.uwbcontroller.ui.MainActivity
import java.io.IOException

class L2CapHelper(
    private val ctx: Context,
    private val onChannelReady: (socket: BluetoothSocket) -> Unit
) {
    companion object {
        // 사용자 정의 L2CAP PSM 값 (보통 0x1001 이상 권장)
        const val UWB_PSM = 0x1001
    }

    @SuppressLint("MissingPermission")
    fun openChannel(device: BluetoothDevice) {
        // 별도 스레드에서 연결 시도 (네트워크와 마찬가지로 메인 스레드 사용 불가)
        Thread {
            try {
                (ctx as? MainActivity)?.appendLog("[L2CAP] 채널 오픈 시도 (PSM: $UWB_PSM)")

                // 1. L2CAP 소켓 생성 (Android 10 이상 지원)
                val socket: BluetoothSocket = device.createL2capChannel(UWB_PSM)

                // 2. 소켓 연결 (블로킹 함수)
                socket.connect()

                Log.i("L2CapHelper", "L2CAP 연결 성공: MTU=${socket.maxReceivePacketSize}")

                // 3. 메인 스레드로 결과 전달
                (ctx as? MainActivity)?.runOnUiThread {
                    (ctx as? MainActivity)?.appendLog("[L2CAP] 연결 성공 (MTU: ${socket.maxReceivePacketSize})")
                    onChannelReady(socket)
                }

            } catch (e: IOException) {
                Log.e("L2CapHelper", "L2CAP 연결 실패: ${e.message}")
                (ctx as? MainActivity)?.runOnUiThread {
                    (ctx as? MainActivity)?.appendLog("[L2CAP] 연결 실패: ${e.localizedMessage}")
                }
            }
        }.start()
    }
}