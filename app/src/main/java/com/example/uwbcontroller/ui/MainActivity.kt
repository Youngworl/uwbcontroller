package com.example.uwbcontroller.ui

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import com.example.uwbcontroller.R
import com.example.uwbcontroller.UwbControllerViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

class MainActivity : AppCompatActivity() {

    private val vm: UwbControllerViewModel by viewModels()
    private lateinit var btnStartStop: Button
    private lateinit var tvLog: TextView
    private lateinit var tvDistance: TextView
    private lateinit var tvAzimuth: TextView

    // 이전 측정값 추적 — 값이 바뀐 경우에만 카드 UI를 갱신합니다.
    private var lastDistance: Double? = null
    private var lastAzimuth: Double? = null

    // 값 변화 감지 임계값 (이 이하 변화는 무시)
    private val distanceThreshold = 0.01   // 1cm
    private val azimuthThreshold  = 0.5    // 0.5도

    private val permissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { map ->
            if (map.all { it.value }) {
                appendLog("모든 권한 허용됨. BLE 프로세스 시작...")
                vm.startBleProcess()
            } else {
                appendLog("권한이 거부되었습니다. 설정에서 권한을 허용해주세요.")
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        btnStartStop = findViewById(R.id.btnStartUwb)
        tvLog        = findViewById(R.id.tvLog)
        tvDistance   = findViewById(R.id.tvDistance)
        tvAzimuth    = findViewById(R.id.tvAzimuth)

        vm.uiState.observe(this) { state -> render(state) }

        btnStartStop.setOnClickListener {
            requestPermissionIfNeed()
        }
    }

    private fun requestPermissionIfNeed() {
        val list = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(Manifest.permission.UWB_RANGING)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.BLUETOOTH_ADVERTISE)
        }
        permissionsLauncher.launch(list.toTypedArray())
    }

    /**
     * 거리/각도 카드를 업데이트합니다.
     * 이전 값과의 차이가 임계값을 초과할 때만 TextView를 갱신합니다.
     */
    private fun updateMeasurementCard(distance: Double?, azimuth: Double?) {
        var changed = false

        val distChanged = when {
            distance == null && lastDistance != null -> true
            distance != null && lastDistance == null -> true
            distance != null && lastDistance != null ->
                abs(distance - lastDistance!!) >= distanceThreshold
            else -> false
        }
        if (distChanged) {
            lastDistance = distance
            tvDistance.text = distance?.let { "%.2f".format(it) } ?: "--.-"
            changed = true
        }

        val azChanged = when {
            azimuth == null && lastAzimuth != null -> true
            azimuth != null && lastAzimuth == null -> true
            azimuth != null && lastAzimuth != null ->
                abs(azimuth - lastAzimuth!!) >= azimuthThreshold
            else -> false
        }
        if (azChanged) {
            lastAzimuth = azimuth
            tvAzimuth.text = azimuth?.let { "%.1f".format(it) } ?: "---"
            changed = true
        }

        // 변화가 있을 때만 로그에도 기록
        if (changed) {
            appendLog("[측정값 변경] 거리: ${tvDistance.text}m | 각도: ${tvAzimuth.text}°")
        }
    }

    /** 세션 종료 시 카드를 초기 상태로 리셋 */
    private fun resetMeasurementCard() {
        lastDistance = null
        lastAzimuth  = null
        tvDistance.text = "--.-"
        tvAzimuth.text  = "---"
    }

    fun appendLog(text: String) {
        val time = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
        tvLog.append("[$time] $text\n")
        tvLog.post {
            val scroll = tvLog.parent as? ScrollView
            scroll?.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun render(state: UiState) {
        when (state) {
            is UiState.Idle             -> appendLog("[Idle]")
            is UiState.Scanning         -> appendLog("[Scanning]")
            is UiState.DeviceFound      -> appendLog("[DeviceFound] ${state.device.name ?: "Unknown"}")
            is UiState.AttemptingClient -> appendLog("[AttemptingClient] ${state.device.name ?: "Unknown"}")
            is UiState.ServerListening  -> appendLog("[ServerListening]")
            is UiState.L2capConnected   -> appendLog("[L2capConnected] ${state.device.name ?: "Unknown"}")
            is UiState.WaitingForBond   -> appendLog("[WaitingForBond] ${state.device.name ?: "Unknown"}")
            is UiState.Bonded           -> appendLog("[Bonded] ${state.device.name ?: "Unknown"}")
            is UiState.SentLocalUwb     -> appendLog("[SentLocalUwb] ${state.address}")
            is UiState.RemoteUwbReady   -> appendLog("[RemoteUwbReady] ${state.address}")
            is UiState.RangingStarted   -> appendLog("[RangingStarted]")
            is UiState.RangingResult    -> {
                // 값 변화 감지 후 카드만 업데이트 (로그는 updateMeasurementCard 내에서만 기록)
                updateMeasurementCard(state.distanceM, state.azimuthDeg)
            }
            is UiState.RangingLost      -> {
                appendLog("[Lost] ${state.peerAddress ?: "Unknown"}")
                resetMeasurementCard()
            }
            is UiState.RangingStopped   -> {
                appendLog("[UWB 측정종료]")
                resetMeasurementCard()
            }
            is UiState.Error            -> appendLog("[Error] ${state.message}")
            else -> {}
        }
    }
}
