package com.example.uwbcontroller

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.le.*
import android.bluetooth.BluetoothManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.ParcelUuid
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.uuid.Uuid

class BleScanner(
    private val context: Context,
    private val callback: BleScanCallback
) {
    private val bluetoothAdapter = context.getSystemService(BluetoothManager::class.java)?.adapter
    private val scanner = bluetoothAdapter?.bluetoothLeScanner
    private val handler = Handler(Looper.getMainLooper())
    private var isScanning = false // 스캔 상태 관리
    private var isFound = false // PSM 발견 여부

    companion object {
        private const val TAG = "BleScanner"
        private const val UWB_SERVICE_UUID = "7b83c104-6907-4567-89ab-123456789abc"
        private const val SCAN_PERIOD: Long = 10000
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val scanRecord = result.scanRecord ?: return
            val deviceAddress = result.device.address
            val deviceName = result.device.name ?: "Unknown"

            val serviceUuids = scanRecord.serviceUuids?.map { it.toString() } ?: listOf("None")

            Log.d(TAG, "검색된 기기: $deviceName ($deviceAddress) | RSSI: ${result.rssi} | UUIDs: $serviceUuids")

            var foundPsm = -1
            // Service Data에서 PSM 추출
            scanRecord.serviceData.forEach { (uuid, data) ->
                Log.d(TAG, "체크 중인 UUID: ${uuid.toString()}")
                //if (true) {
                if (uuid.toString().equals(UWB_SERVICE_UUID, ignoreCase = true)) {
                    if (data.size >= 2) {
                    //if(true){
                        Log.d(TAG, "검색된 기기 data: $data")
                        foundPsm = ByteBuffer.wrap(data)
                            .order(ByteOrder.LITTLE_ENDIAN)
                            .short.toInt() and 0xFFFF
                    }
                }
            }

            if (foundPsm != -1 && !isFound) {
                isFound = true
                Log.d(TAG, "성공! PSM 찾음: $foundPsm (기기: ${result.device.address})")

                // [수정 포인트 1] 찾으면 즉시 스캔 중단
                stopScan()

                // [수정 포인트 2] UI 업데이트를 위해 메인 스레드에서 콜백 실행
                handler.post {
                    callback.onDeviceFoundWithPsm(result.device, foundPsm)
                }
            }
        }

        override fun onScanFailed(errorCode: Int) {
            Log.e(TAG, "스캔 실패 에러 코드: $errorCode")
            handler.post { callback.onScanFailed(errorCode) }
        }
    }

    @SuppressLint("MissingPermission")
    fun startScan() {
        if (scanner == null || isScanning) return

        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()

        isScanning = true
        isFound = false
        Log.d(TAG, "BLE 스캔 시작...")

        // 필터를 넣고 싶다면 filters 변수를 사용하세요. 현재는 null로 전체 스캔
        scanner.startScan(null, settings, scanCallback)

        // 일정 시간 후 자동 정지 예약
        handler.postDelayed({
            if (isScanning) {
                Log.d(TAG, "시간 초과로 스캔 자동 종료")
                stopScan()
            }
        }, SCAN_PERIOD)
    }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        if (!isScanning) return

        Log.d(TAG, "BLE 스캔 중지")
        isScanning = false
        scanner?.stopScan(scanCallback)
        handler.removeCallbacksAndMessages(null) // 예약된 stopScan 작업 취소
    }
}
