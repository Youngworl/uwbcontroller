package com.example.uwbcontroller

import android.app.Application
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.IntentFilter
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.example.uwbcontroller.ui.UiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.thread

private const val TAG = "UwbControllerViewModel"

private data class PendingConnection(
    val socket: BluetoothSocket,
    val input: InputStream,
    val output: OutputStream,
    val remoteDevice: BluetoothDevice,
    val isController: Boolean
)

// --- 인터페이스 정의 ---
interface BleScanCallback {
    fun onDeviceFoundWithPsm(device: BluetoothDevice, psm: Int)
    fun onScanFailed(errorCode: Int)
}

interface L2capClientCallback {
    fun onConnected(socket: BluetoothSocket, input: InputStream, output: OutputStream, remoteDevice: BluetoothDevice)
    fun onConnectFailed(reason: String)
}

interface L2capServerCallback {
    fun onClientConnected(socket: BluetoothSocket, input: InputStream, output: OutputStream, remoteDevice: BluetoothDevice)
    fun onServerError(reason: String)
}

class UwbControllerViewModel(app: Application) :
    AndroidViewModel(app),
    BleScanCallback,
    L2capClientCallback,
    L2capServerCallback,
    UwbRangingManager.UwbRangingCallback,
    BondStateReceiver.BondListener {

    private val _uiState = MutableLiveData<UiState>(UiState.Idle)
    val uiState: LiveData<UiState> = _uiState

    private val context: Context = app.applicationContext
    private var scanner: BleScanner? = null
    private var l2capClient: L2capClient? = null
    private var l2capServer: L2capServer? = null
    private var pendingConn: PendingConnection? = null

    private val bondReceiver = BondStateReceiver(this)
    private val uwbMgr = UwbRangingManager(context, this)

    init {
        val filter = IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        context.registerReceiver(bondReceiver, filter)
    }

    override fun onCleared() {
        super.onCleared()
        context.unregisterReceiver(bondReceiver)
        closeConnections()
    }

    private fun closeConnections() {
        pendingConn?.socket?.close()
        pendingConn = null
        l2capServer?.stop()
    }

    // --- BLE 스캔 로직 ---
    fun startBleProcess() {
        if (_uiState.value is UiState.Scanning) return
        scanner = BleScanner(context, this).also { it.startScan() }
        _uiState.value = UiState.Scanning
    }

    fun stopBleProcess() {
        scanner?.stopScan()
        _uiState.value = UiState.Idle
    }

    override fun onDeviceFoundWithPsm(device: BluetoothDevice, psm: Int) {
        // 이미 연결 시도 중이거나 본딩 대기 중이면 무시 (중복 방지)
        if (_uiState.value is UiState.AttemptingClient || _uiState.value is UiState.WaitingForBond) return

        Log.d(TAG, "기기 발견: ${device.address}, PSM: $psm")
        _uiState.postValue(UiState.DeviceFound(device))
        attemptClient(device, psm)
    }

    override fun onScanFailed(errorCode: Int) {
        Log.e(TAG, "스캔 실패: $errorCode. 서버 모드로 전환합니다.")
        _uiState.postValue(UiState.Error("BLE 스캔 실패: $errorCode"))
        startServer()
    }

    // --- L2CAP 클라이언트 로직 ---
    private fun attemptClient(device: BluetoothDevice, psm: Int) {
        l2capClient = L2capClient(context, this).also { it.connect(device, psm) }
        _uiState.postValue(UiState.AttemptingClient(device))
    }

    override fun onConnected(socket: BluetoothSocket, input: InputStream, output: OutputStream, remoteDevice: BluetoothDevice) {
        if (remoteDevice.bondState != BluetoothDevice.BOND_BONDED) {
            Log.d(TAG, "본딩 필요 -> createBond 호출")
            remoteDevice.createBond()
            pendingConn = PendingConnection(socket, input, output, remoteDevice, isController = true)
            _uiState.postValue(UiState.WaitingForBond(remoteDevice))
            return
        }
        // 이미 본딩되어 있으면 바로 데이터 교환
        _uiState.postValue(UiState.Bonded(remoteDevice))
        startDataExchange(input, output, isController = true)
    }

    override fun onConnectFailed(reason: String) {
        Log.e(TAG, "L2CAP 연결 실패: $reason")
        _uiState.postValue(UiState.Error("연결 실패: $reason"))
        startServer()
    }

    // --- L2CAP 서버 로직 ---
    private fun startServer() {
        if (_uiState.value is UiState.ServerListening) return
        l2capServer = L2capServer(getApplication(), this).also { it.startListening() }
        _uiState.postValue(UiState.ServerListening)
    }

    override fun onClientConnected(socket: BluetoothSocket, input: InputStream, output: OutputStream, remoteDevice: BluetoothDevice) {
        Log.d(TAG, "클라이언트가 접속함: ${remoteDevice.address}")
        // 서버 측 본딩 로직 (필요 시 클라이언트와 동일하게 구현)
        startDataExchange(input, output, isController = false)
    }

    override fun onServerError(reason: String) {
        _uiState.postValue(UiState.Error("서버 오류: $reason"))
    }

    // --- 본딩 상태 수신 ---
    override fun onBonded(remoteDevice: BluetoothDevice) {
        val conn = pendingConn ?: return
        if (conn.remoteDevice.address != remoteDevice.address) return

        Log.d(TAG, "본딩 완료: ${remoteDevice.address}")
        _uiState.postValue(UiState.Bonded(remoteDevice))
        startDataExchange(conn.input, conn.output, conn.isController)
        pendingConn = null
    }

    override fun onBondFailed(device: BluetoothDevice, reason: Int) {
        Log.e(TAG, "본딩 실패: $reason")
        pendingConn?.socket?.close()
        pendingConn = null
        _uiState.postValue(UiState.Error("본딩 실패 (에러코드: $reason)"))
    }

    // --- 데이터 교환 및 UWB 제어 ---
    // [버그 수정] 기존 두 개의 병렬 코루틴 → 단일 순차 코루틴으로 변경.
    // 기존 구조에서는 Controller가 Controlee의 주소를 수신하자마자 startRanging()을 호출했지만,
    // 그 시점에 Controlee는 아직 startRanging()을 호출하지 않은 상태였습니다.
    // UWB DS-TWR 프로토콜은 Controlee(응답자)가 먼저 준비되어야 합니다.
    // 새 핸드셰이크 순서:
    //   1. Controller: 주소 전송
    //   2. Controlee: 주소 수신 → startRanging() 호출 → 자신의 주소 전송
    //   3. Controller: 주소 수신 → startRanging() 호출 (Controlee는 이미 준비됨)
    private fun startDataExchange(input: InputStream, output: OutputStream, isController: Boolean) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Step 1: 내 UWB 주소를 먼저 전송
                val localAddr = uwbMgr.getLocalUwbAddress() ?: run {
                    Log.e(TAG, "로컬 UWB 주소 획득 실패. 데이터 교환 중단.")
                    return@launch
                }
                output.write(Const.makeUwbMsg(localAddr).toByteArray(Charsets.UTF_8))
                output.flush()
                _uiState.postValue(UiState.SentLocalUwb(localAddr))
                Log.d(TAG, "내 UWB 주소 전송 완료: $localAddr")

                // Step 2: 상대방 UWB 주소 수신 대기
                // (Controlee는 startRanging() 호출 후 자신의 주소를 전송하므로,
                //  이 read()가 반환되는 시점에 Controlee는 이미 준비 완료 상태)
                val buf = ByteArray(256)
                val len = input.read(buf)
                if (len <= 0) {
                    Log.e(TAG, "상대방 UWB 주소 수신 실패.")
                    return@launch
                }
                val remoteAddr = Const.parseUwbMsg(
                    String(buf, 0, len, Charsets.UTF_8).trim()
                ) ?: run {
                    Log.e(TAG, "상대방 UWB 주소 파싱 실패.")
                    return@launch
                }

                Log.d(TAG, "상대방 UWB 주소 수신 완료: $remoteAddr → startRanging() 호출")
                _uiState.postValue(UiState.RemoteUwbReady(remoteAddr))

                // Step 3: Controlee가 이미 준비된 상태이므로 안전하게 startRanging() 호출
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    uwbMgr.startRanging(remoteAddr, Const.UWB_SESSION_ID, isController)
                }
            } catch (e: Exception) {
                Log.e(TAG, "데이터 교환 오류: ${e.message}")
            }
        }
    }

    // --- UwbRangingManager 콜백 ---
    override fun onRangingUpdate(peerAddress: String, distanceMeters: Double?, azimuthDegrees: Double?) {
        _uiState.postValue(UiState.RangingResult(peerAddress, distanceMeters, azimuthDegrees))
    }
    override fun onRangingLost(peerAddress: String?) { _uiState.postValue(UiState.RangingLost(peerAddress)) }
    override fun onRangingStarted() { _uiState.postValue(UiState.RangingStarted) }
    override fun onRangingStopped() { _uiState.postValue(UiState.RangingStopped) }
}
