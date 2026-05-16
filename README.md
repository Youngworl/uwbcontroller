# UWB Controller / Controlee — Android 실내 측위 프로젝트

> **두 Android 기기 간 UWB(Ultra-Wideband)를 이용해 실시간 거리·각도를 측정하는 데모 앱입니다.**
> BLE L2CAP으로 UWB 세션 파라미터를 교환한 후, IEEE 802.15.4z DS-TWR 방식으로 측정을 수행합니다.

---

## 프로젝트 구조

```
AndroidStudioProjects/
├── UWBController00/   ← Controller (개시자, Pixel 10 Pro)
└── UWBControlee/      ← Controlee  (응답자, Galaxy S26 Ultra)
```

| 항목 | Controller | Controlee |
|---|---|---|
| 역할 | DS-TWR 개시자 (Initiator) | DS-TWR 응답자 (Responder) |
| BLE 역할 | Client (Scanner) | Server (Advertiser) |
| 전송 채널 | 채널 9 (권장) / 채널 5 (대체) | 동일 |
| 프리앰블 | 11 (ch9) / 9 (ch5) | 동일 |
| Session ID | `1234` | `1234` |
| STS Key | `01 02 03 04 05 06 07 08` (8 bytes) | 동일 |

---

## 동작 흐름

```
[Controlee]                            [Controller]
   │                                        │
   ├─ L2CAP 서버 소켓 생성 (PSM 동적 할당) ──┤
   ├─ BLE 광고 시작 (PSM 포함) ─────────────┤
   │                                        ├─ BLE 스캔 → PSM 발견
   │                                        ├─ L2CAP 연결
   │◄──────── Controller UWB 주소 수신 ──────┤ (Controller 먼저 전송)
   ├─ startRanging() 호출 (Controlee 준비)  │
   ├──────── Controlee UWB 주소 전송 ───────►│
   │                                        ├─ startRanging() 호출
   │◄══════════ UWB DS-TWR 측정 시작 ════════╡
   │       거리(m) / 각도(°) 1초 간격 수신   │
```

> **핵심**: Controlee가 `startRanging()`을 먼저 호출한 뒤 자신의 주소를 전송합니다.
> Controller는 Controlee 주소를 수신한 시점에 `startRanging()`을 호출하므로,
> Controlee는 항상 Controller보다 먼저 준비 완료 상태가 됩니다.

---

## 주요 파일

### UWBController00
| 파일 | 역할 |
|---|---|
| `UwbRangingManager.kt` | UWB 세션 생명주기, 1초 쓰로틀링, 거리/각도 콜백 |
| `UwbControllerViewModel.kt` | BLE 스캔·연결, UWB 주소 교환, UiState 관리 |
| `BleScanner.kt` | BLE 광고 스캔 및 PSM 파싱 |
| `L2capClient.kt` / `L2capServer.kt` | L2CAP 소켓 연결 |
| `ui/MainActivity.kt` | UI 렌더링, 실시간 측정 카드 업데이트 |
| `res/layout/activity_main.xml` | 거리·각도 카드 + 로그 뷰 |

### UWBControlee
| 파일 | 역할 |
|---|---|
| `UwbRangingManager.kt` | UWB 세션 생명주기, 1초 쓰로틀링, 거리/각도 콜백 |
| `UwbControleeViewModel.kt` | BLE 서버·광고, UWB 주소 교환, UiState 관리 |
| `MainActivity.kt` | UI 렌더링 |

---

## 설계 핵심 원칙

### 1. UWB 주소 일관성 보장
`getLocalUwbAddress()`에서 `controllerSessionScope()`를 생성하고 저장합니다.
`startRanging()`은 저장된 스코프를 재사용하며, **절대 새 스코프를 생성하지 않습니다.**
새 스코프 생성 시 UWB 주소가 변경되어 상대방이 잘못된 주소로 연결을 시도하기 때문입니다.

```kotlin
// getLocalUwbAddress() — 스코프 생성 및 보존
val sessionScope = currentSessionScope ?: uwbManager.controllerSessionScope()
currentSessionScope = sessionScope  // startRanging()에서 재사용

// startRanging() — 보존된 스코프 재사용
val sessionScope = currentSessionScope ?: uwbManager.controllerSessionScope()
```

### 2. 1초 간격 데이터 출력
하드웨어는 `RANGING_UPDATE_RATE_FREQUENT`로 동작하되, `System.currentTimeMillis()` 비교로 1000ms가 경과한 경우에만 콜백과 로그를 호출합니다.

```kotlin
val now = System.currentTimeMillis()
if (now - lastUpdateTime >= 1000L) {
    lastUpdateTime = now
    callback.onRangingUpdate(remoteAddress, distance, azimuth)
}
```

### 3. 변화 감지 기반 UI 업데이트
Controller UI 카드는 이전 값과의 차이가 임계값을 초과할 때만 갱신합니다.

| 항목 | 임계값 |
|---|---|
| 거리 | ≥ 0.01 m (1 cm) |
| 각도 | ≥ 0.5° |

### 4. Static STS 키 규격
`androidx.core.uwb` 라이브러리는 `CONFIG_UNICAST_DS_TWR` + Static STS 모드에서
`sessionKeyInfo`를 **정확히 8바이트**로 검증합니다 (`RangingParameters.kt:81`).
양측이 동일한 8바이트 키를 사용해야 합니다.

---

## 빌드 및 실행

### 요구사항
- Android Studio Hedgehog 이상
- Kotlin 1.9+
- `androidx.core.uwb` 라이브러리
- **UWB 지원 기기** (예: Pixel 6+, Samsung Galaxy S22+ 등)
- Android 12 (API 31) 이상

### 필요 권한
```xml
<uses-permission android:name="android.permission.UWB_RANGING" />
<uses-permission android:name="android.permission.BLUETOOTH_SCAN" />
<uses-permission android:name="android.permission.BLUETOOTH_CONNECT" />
<uses-permission android:name="android.permission.BLUETOOTH_ADVERTISE" />
<uses-permission android:name="android.permission.ACCESS_FINE_LOCATION" />
```

### 실행 순서
1. **Controlee 앱** (`UWBControlee`)을 Galaxy 기기에 먼저 설치 및 실행
2. Controlee에서 **"서버 시작"** 버튼 클릭 → BLE 광고 시작
3. **Controller 앱** (`UWBController00`)을 Pixel 기기에 설치 및 실행
4. Controller에서 **"UWB 탐색 시작"** 버튼 클릭
5. BLE 연결 → UWB 주소 교환 → 거리·각도 측정 시작

---

## 알려진 이슈 및 해결 방법

| 증상 | 원인 | 해결 |
|---|---|---|
| `RangingResultFailure` 즉시 발생 | Controlee가 준비되기 전 Controller가 측정 시작 | 핸드셰이크 순서 수정 (Controlee 먼저 `startRanging`) |
| `IllegalArgumentException: Session key should be 8 bytes` | sessionKeyInfo 길이 오류 | 8바이트 유지 (라이브러리 규격) |
| `IllegalStateException: Ranging has already started` | 동일 스코프에 `prepareSession()` 중복 호출 | `isSessionPrepared` 플래그로 중복 방지 |
| 세션 연결 후 10초 내 끊김 | Controller/Controlee 간 UWB 주소 불일치 | `getLocalUwbAddress()`와 `startRanging()`에서 동일 스코프 재사용 |
| 앱 백그라운드 전환 시 세션 끊김 | Android가 백그라운드 UWB 세션 일시 중단 | WakeLock 또는 ForegroundService 사용 권장 |

---

## 의존성

```kotlin
// app/build.gradle.kts (Controller & Controlee 공통)
dependencies {
    implementation("androidx.core.uwb:uwb:1.0.0-alpha08")
    implementation("androidx.core.uwb:uwb-rxjava3:1.0.0-alpha08")
}
```

---

## 라이선스

```
MIT License
Copyright (c) 2026
```
