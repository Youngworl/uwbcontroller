package com.example.uwbcontroller

import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.uwb.RangingParameters
import androidx.core.uwb.RangingResult
import androidx.core.uwb.UwbComplexChannel
import androidx.core.uwb.UwbDevice
import androidx.core.uwb.UwbManager
import androidx.core.uwb.UwbClientSessionScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

class UwbRangingManager(context: Context, private val callback: UwbRangingCallback) {

    interface UwbRangingCallback {
        fun onRangingUpdate(peerAddress: String, distanceMeters: Double?, azimuthDegrees: Double?)
        fun onRangingLost(peerAddress: String?)
        fun onRangingStarted()
        fun onRangingStopped()
    }

    private val TAG = "UwbRangingManager"
    private val uwbManager = UwbManager.createInstance(context)
    private var rangingJob: Job? = null
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var currentSessionScope: UwbClientSessionScope? = null

    // 1초 간격 데이터 출력 쓰로틀링
    private var lastUpdateTime: Long = 0L
    private val updateIntervalMs: Long = 1000L

    // 구글 픽셀 기기 여부 판별 플래그
    private val isPixelDevice: Boolean by lazy {
        Build.MANUFACTURER.lowercase(Locale.ROOT).contains("google")
    }

    /**
     * 로컬 기기의 실제 UWB 주소를 16진수 문자열 포맷(AA:BB:CC...)으로 반환합니다.
     *
     * [중요] controllerSessionScope()를 생성하고 currentSessionScope에 저장합니다.
     * startRanging()에서 이 스코프를 재사용해야만 Controlee가 올바른 주소로 연결할 수 있습니다.
     * 서로 다른 스코프를 사용하면 UWB 주소가 달라져 RangingResultFailure가 발생합니다.
     */
    suspend fun getLocalUwbAddress(): String? = withContext(Dispatchers.IO) {
        return@withContext try {
            Log.d(TAG, "🔍 UWB Controller 세션 스코프 획득 중 (주소 조회용)...")
            val sessionScope = currentSessionScope ?: uwbManager.controllerSessionScope()
            currentSessionScope = sessionScope // startRanging()에서 반드시 재사용
            val addressStr = sessionScope.localAddress.address
                .joinToString(":") { String.format("%02X", it) }
            Log.d(TAG, "✅ [성공] 로컬 UWB 주소: $addressStr (IsPixel: $isPixelDevice)")
            addressStr
        } catch (e: Exception) {
            Log.e(TAG, "❌ [실패] UWB 주소 조회 오류", e)
            null
        }
    }

    /**
     * UWB 거리 측정을 시작합니다.
     *
     * [주의] getLocalUwbAddress()를 먼저 호출하여 currentSessionScope를 초기화해야 합니다.
     * RangingResultFailure 발생 시 재시도는 UwbRangingManager 내부에서 하지 않습니다.
     * 재시도는 BLE 재협상을 포함해야 하므로 상위 레이어(Activity/ViewModel)에서 처리해야 합니다.
     */
    fun startRanging(remoteAddress: String, sessionId: Int, isController: Boolean) {
        Log.d(TAG, "▶ startRanging() - 주소: $remoteAddress, SessionID: $sessionId, Controller: $isController")

        rangingJob?.cancel()
        // currentSessionScope는 null로 초기화하지 않음.
        // getLocalUwbAddress()에서 저장한 스코프를 재사용해 주소 일관성 보장.

        rangingJob = scope.launch {
            try {
                Log.d(TAG, "🔄 세션 스코프 확인 중...")
                val sessionScope = currentSessionScope ?: if (isController) {
                    uwbManager.controllerSessionScope()
                } else {
                    uwbManager.controleeSessionScope()
                }
                currentSessionScope = sessionScope

                // 1. 지원 채널 및 프리앰블 동적 선택
                val capabilities = sessionScope.rangingCapabilities
                val targetChannel = if (capabilities.supportedChannels.contains(9)) 9 else 5
                val targetPreamble = if (targetChannel == 9) 11 else 9
                Log.d(TAG, "⚙️ 채널: $targetChannel, 프리앰블: $targetPreamble")

                // 2. 상대방 주소 변환
                val addressBytes = remoteAddress.split(":")
                    .map { it.toInt(16).toByte() }
                    .toByteArray()
                val peerDevice = UwbDevice.createForAddress(addressBytes)

                // 3. Static STS 키 (androidx.core.uwb 라이브러리는 정확히 8바이트를 요구)
                val baseStsKey = byteArrayOf(0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08)

                val params = RangingParameters(
                    uwbConfigType = RangingParameters.CONFIG_UNICAST_DS_TWR,
                    sessionId = sessionId,
                    subSessionId = 0,
                    sessionKeyInfo = baseStsKey,
                    subSessionKeyInfo = null,
                    complexChannel = UwbComplexChannel(targetChannel, targetPreamble),
                    peerDevices = listOf(peerDevice),
                    updateRateType = RangingParameters.RANGING_UPDATE_RATE_FREQUENT
                )

                Log.d(TAG, "🚀 prepareSession() 시작 | 모델: ${Build.MODEL} | 세션ID: $sessionId")
                callback.onRangingStarted()

                // 4. 세션 결과 수신
                sessionScope.prepareSession(params).collectLatest { event ->
                    when (event) {
                        is RangingResult.RangingResultInitialized -> {
                            Log.d(TAG, "📱 [동기화 완료] UWB 하드웨어 링크 수립. 데이터 수신 대기 중...")
                        }

                        is RangingResult.RangingResultPosition -> {
                            val now = System.currentTimeMillis()
                            if (now - lastUpdateTime >= updateIntervalMs) {
                                lastUpdateTime = now
                                val distance = event.position.distance?.value?.toDouble()
                                val azimuth = event.position.azimuth?.value?.toDouble()
                                Log.d(TAG, "✨ [1초 데이터] 상대방: $remoteAddress | 거리: ${distance?.let { "%.2f".format(it) }}m | 각도: ${azimuth?.let { "%.1f".format(it) }}°")
                                callback.onRangingUpdate(remoteAddress, distance, azimuth)
                            }
                        }

                        is RangingResult.RangingResultFailure -> {
                            // [중요] 인라인 재시도 불가 이유:
                            // 1. 재시도 시 새 스코프 생성 → 주소 변경 → Controlee가 잘못된 주소로 연결 시도
                            // 2. 현재 코루틴 내에서 rangingJob.cancel() 호출 시 자기 자신을 취소하는 루프 발생
                            // → 재시도가 필요하면 Activity/ViewModel에서 BLE 재협상 후 startRanging() 재호출
                            Log.e(TAG, "❌ [하드웨어 세션 실패] 물리 계층 링크 에러. BLE 재연결 후 재시도 필요.")
                            callback.onRangingLost(remoteAddress)
                            stopRanging()
                        }

                        is RangingResult.RangingResultPeerDisconnected -> {
                            Log.e(TAG, "❌ [피어 끊김] $remoteAddress 와의 UWB 링크 해제.")
                            callback.onRangingLost(remoteAddress)
                            stopRanging()
                        }

                        else -> {
                            Log.w(TAG, "⚠️ 알 수 없는 UWB 이벤트: $event")
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) {
                    Log.d(TAG, "✅ 코루틴 정상 취소 (세션 종료).")
                    return@launch
                }
                Log.e(TAG, "💥 UWB 하드웨어 예외 발생", e)
                currentSessionScope = null
                callback.onRangingStopped()
            }
        }
    }

    fun stopRanging() {
        Log.d(TAG, "■ stopRanging() - 세션 종료.")
        rangingJob?.cancel()
        rangingJob = null
        currentSessionScope = null
        lastUpdateTime = 0L
        callback.onRangingStopped()
    }

    fun destroy() {
        Log.d(TAG, "☠️ destroy() - 코루틴 스코프 전체 해제.")
        scope.cancel()
    }
}
