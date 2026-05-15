# AutoSmart Clicker — Kế Hoạch Dự Án Chi Tiết

> **Mục tiêu**: APK Android thuần Kotlin — nhẹ, nhanh, không cần root  
> **Phiên bản target**: Android 7.0+ (API 24)  
> **Kích thước APK mục tiêu**: < 10 MB (không kèm OpenCV native)

---

## MỤC LỤC

1. [Tổng Quan Kiến Trúc](#1-tổng-quan-kiến-trúc)
2. [Tech Stack & Thư Viện Xử Lý Ảnh](#2-tech-stack--thư-viện-xử-lý-ảnh)
3. [Cấu Trúc Module & File](#3-cấu-trúc-module--file)
4. [Data Model (Room DB)](#4-data-model-room-db)
5. [Logic Flows Chi Tiết](#5-logic-flows-chi-tiết)
6. [Hệ Thống Xử Lý Ảnh (Image Engine)](#6-hệ-thống-xử-lý-ảnh-image-engine)
7. [Gesture Engine — 4 Parallel Tracks](#7-gesture-engine--4-parallel-tracks)
8. [Condition Engine](#8-condition-engine)
9. [Event Scheduler & Priority System](#9-event-scheduler--priority-system)
10. [UI Architecture (Jetpack Compose)](#10-ui-architecture-jetpack-compose)
11. [Permissions & Services](#11-permissions--services)
12. [Build Config & APK Size Optimization](#12-build-config--apk-size-optimization)
13. [Roadmap Phát Triển](#13-roadmap-phát-triển)
14. [Rủi Ro & Phương Án Xử Lý](#14-rủi-ro--phương-án-xử-lý)

---

## 1. Tổng Quan Kiến Trúc

```
┌─────────────────────────────────────────────────────────┐
│                    UI Layer (Compose)                    │
│   ProjectScreen · EventEditor · GestureBuilder          │
│   FloatingPanel · ConditionPicker · PriorityManager     │
└───────────────────────┬─────────────────────────────────┘
                        │ StateFlow / ViewModel
┌───────────────────────▼─────────────────────────────────┐
│              ViewModel + Repository Layer                │
│   ProjectVM · EventVM · ConditionVM · GestureVM         │
└───────────┬───────────────────────┬─────────────────────┘
            │                       │
┌───────────▼──────────┐  ┌────────▼────────────────────┐
│   Room Database       │  │   DataStore (Preferences)   │
│   Projects / Events   │  │   App settings / Profiles   │
│   Gestures / Conds    │  │                             │
└───────────────────────┘  └─────────────────────────────┘
                        │
┌───────────────────────▼─────────────────────────────────┐
│          AutoSmart Engine (Foreground Service)           │
│                                                         │
│  ┌─────────────┐  ┌──────────────┐  ┌───────────────┐  │
│  │  Condition  │  │   Gesture    │  │    Event      │  │
│  │   Engine    │  │   Engine     │  │  Scheduler    │  │
│  │             │  │  4 Tracks    │  │  PriorityQ    │  │
│  └──────┬──────┘  └──────┬───────┘  └───────┬───────┘  │
└─────────┼────────────────┼──────────────────┼───────────┘
          │                │                  │
┌─────────▼────┐  ┌────────▼────────┐  ┌─────▼──────────┐
│ MediaProject │  │ Accessibility   │  │ SensorManager  │
│ Screen Cap   │  │ Service Gesture │  │ Accel / Gyro   │
└──────────────┘  └─────────────────┘  └────────────────┘
```

**Nguyên tắc thiết kế**:
- Engine chạy như **Foreground Service** độc lập với UI
- UI và Engine giao tiếp qua **StateFlow + Repository**
- Mỗi Event là 1 **Coroutine** riêng biệt, có thể pause/cancel
- Không inject vào app/game — chỉ tương tác qua **AccessibilityService gestures**

---

## 2. Tech Stack & Thư Viện Xử Lý Ảnh

### 2.1 Core Stack

| Thành phần | Thư viện | Version | Lý do chọn |
|---|---|---|---|
| Language | **Kotlin** | 2.0+ | 100% Kotlin, Coroutines native |
| UI | **Jetpack Compose** | 1.7+ | FloatingWindow, drag-drop dễ build |
| Concurrency | **Kotlin Coroutines** | 1.8+ | 4 track song song với `launch` |
| DB | **Room** | 2.6+ | Projects/Events/Gestures |
| Preferences | **DataStore** | 1.1+ | Settings nhẹ, type-safe |
| DI | **Hilt** | 2.51+ | Inject Service, VM, Repo |
| Gesture inject | **AccessibilityService** | API 24+ | GestureDescription chính thức |
| Screen read | **MediaProjection + ImageReader** | API 21+ | Capture frame để so ảnh |
| Sensor | **SensorManager** | API 24+ | Accelerometer, Gyroscope |
| Serialization | **Kotlinx Serialization** | 1.7+ | Export JSON project |

### 2.2 Thư Viện Xử Lý Ảnh — So Sánh Chi Tiết

#### TỰA 1 — Thuần Kotlin/Android (KHUYẾN NGHỊ BẮT ĐẦU)

```
Bitmap.getPixels() → IntArray → so sánh pixel thủ công
```

**Ưu điểm**:
- Zero dependency thêm vào
- APK không tăng size
- Đủ tốt cho so sánh region nhỏ (vùng ROI 100×100px)

**Nhược điểm**:
- Chậm với ảnh lớn (>300×300px phải scan toàn màn hình)
- Không có template matching tìm vị trí

**Code mẫu — Region Pixel Diff**:
```kotlin
fun regionSimilarity(
    screen: Bitmap,
    template: Bitmap,
    regionX: Int, regionY: Int,
    threshold: Float = 0.95f
): Boolean {
    val tw = template.width
    val th = template.height
    val screenPixels = IntArray(tw * th)
    val templatePixels = IntArray(tw * th)
    
    // Chỉ đọc vùng ROI, không đọc cả màn hình
    screen.getPixels(screenPixels, 0, tw, regionX, regionY, tw, th)
    template.getPixels(templatePixels, 0, tw, 0, 0, tw, th)
    
    var matchCount = 0
    val total = tw * th
    for (i in 0 until total) {
        val diff = colorDiff(screenPixels[i], templatePixels[i])
        if (diff < 30) matchCount++ // tolerance 30/255
    }
    return matchCount.toFloat() / total >= threshold
}

private fun colorDiff(c1: Int, c2: Int): Int {
    val rDiff = ((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF)
    val gDiff = ((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF)
    val bDiff = (c1 and 0xFF) - (c2 and 0xFF)
    return (Math.abs(rDiff) + Math.abs(gDiff) + Math.abs(bDiff)) / 3
}
```

**Hiệu năng thực tế**:
- Vùng 100×100px: ~2ms (đủ dùng, 30+ FPS detection)
- Toàn màn hình 1080×2400: ~120ms (quá chậm → không làm thế này)
- **Kết luận**: Luôn crop vùng ROI trước khi compare

---

#### TỰA 2 — OpenCV Android (CHỌN KHI CẦN TÌM VỊ TRÍ)

```gradle
// build.gradle
implementation 'org.opencv:opencv-android:4.9.0'
```

**Ưu điểm**:
- `matchTemplate()` — tìm template ở bất kỳ vị trí nào trong screen
- Chuẩn xác cao, nhiều thuật toán: TM_CCOEFF_NORMED, TM_SQDIFF
- Hỗ trợ scale invariant với pyramid matching

**Nhược điểm**:
- Thêm ~20-30MB native `.so` vào APK  
  → Giải pháp: dùng ABI split `abiFilters "arm64-v8a"` → giảm xuống ~7MB/ABI
- Setup phức tạp hơn (NDK + CMake)

**Code mẫu — Template Matching**:
```kotlin
fun findTemplate(
    screen: Bitmap,
    template: Bitmap,
    threshold: Double = 0.85
): Point? {
    val screenMat = Mat()
    val templateMat = Mat()
    val resultMat = Mat()
    
    Utils.bitmapToMat(screen, screenMat)
    Utils.bitmapToMat(template, templateMat)
    
    // Chuyển sang grayscale để nhanh hơn 3x
    Imgproc.cvtColor(screenMat, screenMat, Imgproc.COLOR_RGBA2GRAY)
    Imgproc.cvtColor(templateMat, templateMat, Imgproc.COLOR_RGBA2GRAY)
    
    Imgproc.matchTemplate(screenMat, templateMat, resultMat, Imgproc.TM_CCOEFF_NORMED)
    
    val minMaxResult = Core.minMaxLoc(resultMat)
    
    // Giải phóng memory ngay
    screenMat.release(); templateMat.release(); resultMat.release()
    
    return if (minMaxResult.maxVal >= threshold) {
        Point(
            minMaxResult.maxLoc.x + template.width / 2.0,
            minMaxResult.maxLoc.y + template.height / 2.0
        )
    } else null
}
```

---

#### TỰA 3 — ML Kit Image Labeling (TÙY CHỌN NÂNG CAO)

```gradle
implementation 'com.google.mlkit:image-labeling:17.0.8'
// hoặc on-device không cần internet:
implementation 'com.google.mlkit:image-labeling-custom:17.0.2'
```

**Dùng khi**: Condition kiểu "phát hiện khi có nút X xuất hiện" mà không biết vị trí chính xác  
**Không dùng** cho template matching thông thường — quá heavy  
**APK size**: thêm ~5-7MB (model on-device)

---

#### KHUYẾN NGHỊ CUỐI: Chiến Lược 3 Tầng

```
Tầng 1: Thuần Kotlin pixel diff  → condition "so màu tại điểm XY cố định"
         → Nhanh nhất, zero dep, dùng cho 80% use case
         
Tầng 2: OpenCV matchTemplate     → condition "tìm icon/button ở bất kỳ đâu"
         → Khi user cần tìm vị trí không biết trước
         → Load lazy: chỉ init OpenCV nếu user dùng loại condition này
         
Tầng 3: ML Kit                   → condition "nhận diện object phức tạp"
         → Feature upgrade sau, không làm ở MVP
```

---

## 3. Cấu Trúc Module & File

```
autosmart-clicker/
├── app/                          # Module chính, chứa entry point
│   ├── src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── kotlin/com/autosmart/
│   │   │   ├── App.kt            # Application class, Hilt init
│   │   │   └── MainActivity.kt   # Entry point, permission flow
│
├── core/                         # Module core, không phụ thuộc Android
│   ├── data/
│   │   ├── model/
│   │   │   ├── Project.kt        # @Entity
│   │   │   ├── Event.kt          # @Entity
│   │   │   ├── GestureTrack.kt   # @Entity  
│   │   │   ├── Condition.kt      # @Entity
│   │   │   └── enums/
│   │   │       ├── GestureType.kt     # SWIPE, CLICK, LONG_PRESS, PINCH
│   │   │       ├── ClickMode.kt       # FIXED_POINT, RANDOM_REGION  ← MỚI
│   │   │       ├── ConditionType.kt   # IMAGE, TIMER, MOTION, COMBO
│   │   │       └── TriggerLogic.kt    # AND, OR, NOT
│   │   ├── db/
│   │   │   ├── AutoSmartDatabase.kt  # RoomDatabase
│   │   │   ├── ProjectDao.kt
│   │   │   ├── EventDao.kt
│   │   │   ├── GestureDao.kt
│   │   │   └── ConditionDao.kt
│   │   └── repository/
│   │       ├── ProjectRepository.kt
│   │       └── EventRepository.kt
│
├── engine/                       # Module engine, chạy như service
│   ├── AutoSmartService.kt       # Foreground Service chính
│   ├── scheduler/
│   │   ├── EventScheduler.kt     # Quản lý coroutine mỗi event
│   │   ├── PriorityQueue.kt      # Xử lý priority + stop logic
│   │   └── EventState.kt         # IDLE, RUNNING, PAUSED, STOPPED
│   ├── gesture/
│   │   ├── GestureEngine.kt      # Điều phối 4 tracks
│   │   ├── GestureTrackRunner.kt # Coroutine của 1 track
│   │   ├── GestureDispatcher.kt  # Build GestureDescription & inject
│   │   ├── PathInterpolator.kt   # Nội suy điểm trên đường swipe
│   │   └── ClickTargetResolver.kt # ← MỚI: resolve tọa độ click (fixed vs random region)
│   ├── condition/
│   │   ├── ConditionEngine.kt    # Đánh giá tất cả conditions
│   │   ├── ImageCondition.kt     # So ảnh qua pixel diff / OpenCV
│   │   ├── TimerCondition.kt     # Đếm giờ / lịch
│   │   ├── MotionCondition.kt    # Cảm biến chuyển động
│   │   └── ComboCondition.kt     # AND/OR/NOT kết hợp conditions
│   └── capture/
│       ├── ScreenCaptureManager.kt  # MediaProjection setup
│       └── FrameAnalyzer.kt         # Xử lý ImageReader frame
│
├── ui/                           # Module UI, Jetpack Compose
│   ├── screen/
│   │   ├── project/
│   │   │   ├── ProjectListScreen.kt
│   │   │   └── ProjectListVM.kt
│   │   ├── event/
│   │   │   ├── EventEditorScreen.kt
│   │   │   └── EventEditorVM.kt
│   │   ├── gesture/
│   │   │   ├── GestureBuilderScreen.kt      # Vẽ path swipe trực tiếp
│   │   │   ├── GestureBuilderVM.kt
│   │   │   ├── ClickTargetSetupScreen.kt    # ← MỚI: chọn Fixed Point hoặc Random Region
│   │   │   └── ClickRegionSelectorOverlay.kt # ← MỚI: overlay vẽ/kéo vùng random
│   │   └── condition/
│   │       ├── ConditionPickerScreen.kt
│   │       └── ConditionPickerVM.kt
│   └── floating/
│       ├── FloatingPanel.kt      # Overlay nhỏ hiển thị khi engine chạy
│       └── FloatingPanelService.kt
│
└── imageproc/                    # Module xử lý ảnh, tách biệt để swap dễ
    ├── ImageProcessor.kt         # Interface chung
    ├── PureKotlinProcessor.kt    # Implementation thuần Kotlin
    └── OpenCVProcessor.kt        # Implementation OpenCV (lazy load)
```

---

## 4. Data Model (Room DB)

### Project
```kotlin
@Entity(tableName = "projects")
data class Project(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val description: String = "",
    val isRunning: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
```

### Event
```kotlin
@Entity(
    tableName = "events",
    foreignKeys = [ForeignKey(
        entity = Project::class,
        parentColumns = ["id"],
        childColumns = ["projectId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class Event(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val name: String,
    val enabled: Boolean = true,
    val order: Int = 0,                    // Thứ tự thực hiện trong project
    val priority: Int = 5,                 // 1 (thấp) → 10 (cao nhất)
    val stopEventIds: String = "[]",       // JSON array of event IDs bị dừng
    val resumeAfterStop: Boolean = true,   // Có resume lại không sau khi xong
    val conditionLogic: String = "AND",    // AND | OR
    val repeatCount: Int = -1,             // -1 = vô hạn
    val repeatDelayMs: Long = 100,
    val createdAt: Long = System.currentTimeMillis()
)
```

### PointMode Enum ← ĐỔI TÊN & MỞ RỘNG
```kotlin
// Áp dụng cho MỌI điểm: click target, swipe start, swipe end
enum class PointMode {
    FIXED,   // Chế độ 1: điểm cố định (x, y) chính xác
    RANDOM   // Chế độ 2: random trong vùng hình chữ nhật user vẽ/nhập
}
```

### PointConfig — data class tái sử dụng cho mọi điểm
```kotlin
// Thay vì lặp lại fields, đóng gói 1 điểm (cố định hoặc random) thành 1 object
// Lưu dạng JSON trong Room vì Room không hỗ trợ nested object trực tiếp

@Serializable
data class PointConfig(
    val mode: PointMode = PointMode.FIXED,

    // Chế độ FIXED — tọa độ tuyệt đối (relative 0.0-1.0)
    val fixedX: Float = 0.5f,
    val fixedY: Float = 0.5f,

    // Chế độ RANDOM — 4 cạnh vùng (relative 0.0-1.0)
    val regionLeft:   Float = 0f,
    val regionTop:    Float = 0f,
    val regionRight:  Float = 1f,
    val regionBottom: Float = 1f,

    // Random seed: null = mỗi lần khác nhau, có giá trị = reproducible
    val randomSeed: Long? = null,

    // Phân phối random (chỉ dùng khi mode = RANDOM)
    val distribution: RandomDistribution = RandomDistribution.UNIFORM
) {
    val regionWidth  get() = regionRight - regionLeft
    val regionHeight get() = regionBottom - regionTop

    fun isValidRegion() = regionRight > regionLeft && regionBottom > regionTop
}

@Serializable
enum class RandomDistribution {
    UNIFORM,     // Hoàn toàn ngẫu nhiên đều trong vùng
    GAUSSIAN,    // Tập trung về trung tâm — giống ngón tay người thật
    EDGE_AVOID   // Tránh 5% sát mỗi cạnh
}
```

### GestureTrack ← REFACTOR TOÀN BỘ
```kotlin
@Entity(
    tableName = "gesture_tracks",
    foreignKeys = [ForeignKey(
        entity = Event::class,
        parentColumns = ["id"],
        childColumns = ["eventId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class GestureTrack(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventId: Long,
    val trackIndex: Int,       // 0, 1, 2, 3 (tối đa 4 tracks song song)
    val type: GestureType,     // CLICK | LONG_PRESS | SWIPE

    // ═══════════════════════════════════════════════════════════════
    // CLICK / LONG_PRESS
    //   → chỉ dùng startPointJson
    //   → startPoint.mode = FIXED  → tap đúng 1 điểm
    //   → startPoint.mode = RANDOM → random trong vùng mỗi lần tap
    // ═══════════════════════════════════════════════════════════════
    val startPointJson: String = PointConfig().toJson(), // serialize PointConfig

    // ═══════════════════════════════════════════════════════════════
    // SWIPE
    //   → dùng cả startPointJson VÀ endPointJson
    //   → startPoint.mode = FIXED  → swipe bắt đầu từ điểm cố định
    //   → startPoint.mode = RANDOM → swipe bắt đầu từ điểm random trong vùng A
    //   → endPoint.mode   = FIXED  → swipe kết thúc tại điểm cố định
    //   → endPoint.mode   = RANDOM → swipe kết thúc tại điểm random trong vùng B
    //
    //   4 combo có thể tạo ra:
    //   FIXED  → FIXED   = swipe thẳng cố định (classic)
    //   FIXED  → RANDOM  = swipe từ 1 điểm ra nhiều hướng khác nhau
    //   RANDOM → FIXED   = swipe từ nhiều điểm về 1 đích
    //   RANDOM → RANDOM  = swipe hoàn toàn tự nhiên, biến hóa nhất
    // ═══════════════════════════════════════════════════════════════
    val endPointJson: String = PointConfig().toJson(),   // chỉ dùng khi type = SWIPE

    // Waypoints trung gian của swipe (JSON array [{x,y}] — relative)
    // Nếu có waypoints → đường cong qua các điểm này
    // Nếu rỗng → đường thẳng start → end
    val waypointsJson: String = "[]",

    val durationMs: Long = 300,        // Thời gian thực hiện gesture
    val startDelayMs: Long = 0,        // Delay trước khi track này bắt đầu
    val pressureNormalized: Float = 1.0f
) {
    fun startPoint() = PointConfig.fromJson(startPointJson)
    fun endPoint()   = PointConfig.fromJson(endPointJson)
}
```

### Quy tắc tọa độ & ví dụ minh hoạ 4 combo Swipe

```
Màn hình: 1080×2400px

─── COMBO 1: FIXED → FIXED (swipe cổ điển) ───────────────────
  startPoint: mode=FIXED, fixedX=0.5, fixedY=0.8
  endPoint:   mode=FIXED, fixedX=0.5, fixedY=0.2
  → Luôn swipe từ (540, 1920) lên (540, 480)
  → Dùng cho: kéo lên đúng 1 chỗ cố định

─── COMBO 2: FIXED → RANDOM (tỏa ra) ─────────────────────────
  startPoint: mode=FIXED,  fixedX=0.5,  fixedY=0.9
  endPoint:   mode=RANDOM, region=(0.2,0.1,0.8,0.4)
  → Mỗi lần swipe bắt đầu từ (540, 2160)
  → Kết thúc tại 1 điểm random trong vùng 216..864 × 240..960
  → Dùng cho: throw/flick về nhiều hướng khác nhau

─── COMBO 3: RANDOM → FIXED (hội tụ về) ──────────────────────
  startPoint: mode=RANDOM, region=(0.1,0.7,0.9,0.85)
  endPoint:   mode=FIXED,  fixedX=0.5, fixedY=0.1
  → Bắt đầu từ điểm random dọc cạnh dưới màn hình
  → Kết thúc tại (540, 240) — luôn kéo lên đỉnh
  → Dùng cho: scroll lên đỉnh trang từ nhiều vị trí

─── COMBO 4: RANDOM → RANDOM (tự nhiên nhất) ─────────────────
  startPoint: mode=RANDOM, region=(0.3,0.6,0.7,0.75)
  endPoint:   mode=RANDOM, region=(0.3,0.1,0.7,0.35)
  → Cả start lẫn end đều random trong vùng riêng
  → Mỗi lần swipe khác nhau hoàn toàn
  → Dùng cho: scroll trang — pattern gần giống người nhất
```

### Condition
```kotlin
@Entity(
    tableName = "conditions",
    foreignKeys = [ForeignKey(
        entity = Event::class,
        parentColumns = ["id"],
        childColumns = ["eventId"],
        onDelete = ForeignKey.CASCADE
    )]
)
data class Condition(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val eventId: Long,
    val type: ConditionType,              // IMAGE | TIMER | MOTION | COMBO

    // IMAGE condition
    val imageTemplateUri: String? = null, // URI ảnh lưu nội bộ
    val regionX: Float? = null,           // Vùng so sánh (relative)
    val regionY: Float? = null,
    val regionWidth: Float? = null,
    val regionHeight: Float? = null,
    val similarityThreshold: Float = 0.90f,
    val shouldBeAbsent: Boolean = false,  // TRUE = condition đúng khi KHÔNG thấy ảnh

    // TIMER condition
    val timerIntervalMs: Long? = null,
    val timerScheduledTime: String? = null, // "HH:mm" format

    // MOTION condition
    val motionThreshold: Float? = null,   // gia tốc m/s²
    val motionAxis: String? = null,       // "X" | "Y" | "Z" | "ANY"

    // COMBO condition
    val childConditionIds: String = "[]", // JSON array
    val comboLogic: String = "AND"        // AND | OR | NOT
)
```

---

## 5. Logic Flows Chi Tiết

### Flow A — Khởi Động Engine

```
User nhấn "Start Project" 
  → ProjectListVM.startProject(projectId)
  → Check permissions: SYSTEM_ALERT_WINDOW + BIND_ACCESSIBILITY_SERVICE
  → Nếu thiếu → PermissionFlow screen
  → Nếu đủ → Intent → AutoSmartService.start(projectId)

AutoSmartService.onStartCommand()
  → Notification foreground bắt buộc (Android O+)
  → ProjectRepository.getProjectWithEvents(projectId)
  → ScreenCaptureManager.init() ← yêu cầu MediaProjection permission
  → EventScheduler.startAll(events)
  → FloatingPanelService.show() ← overlay nhỏ, nút Stop
```

### Flow B — Vòng Lặp Mỗi Event

```kotlin
// EventScheduler.kt
suspend fun runEvent(event: Event) = coroutineScope {
    while (event.repeatCount == -1 || currentRepeat < event.repeatCount) {
        
        // 1. Chờ tất cả conditions đúng
        conditionEngine.waitUntilSatisfied(event.conditions, event.conditionLogic)
        
        // 2. Kiểm tra priority — có bị block bởi event khác không?
        if (priorityQueue.isBlockedBy(event)) {
            delay(50)
            continue
        }
        
        // 3. Stop các event trong stopList
        event.stopEventIds.forEach { stopId ->
            eventJobs[stopId]?.let { job ->
                pausedEvents[stopId] = true
                job.cancel() // cancel coroutine của event bị stop
            }
        }
        
        // 4. Dispatch gesture
        gestureEngine.dispatch(event.gestureTracks)
        
        // 5. Resume các event đã stop (nếu cấu hình)
        if (event.resumeAfterStop) {
            event.stopEventIds.forEach { stopId ->
                restartEvent(stopId) // launch coroutine mới
            }
        }
        
        // 6. Delay trước lần lặp tiếp theo
        delay(event.repeatDelayMs)
        currentRepeat++
    }
}
```

### Flow C — Parallel Gesture Dispatch (KEY FEATURE) + Click Mode Resolution

```kotlin
// GestureEngine.kt
suspend fun dispatch(tracks: List<GestureTrack>) {
    val screenWidth = captureManager.screenWidth
    val screenHeight = captureManager.screenHeight

    val builder = GestureDescription.Builder()

    tracks
        .filter { it.trackIndex in 0..3 } // tối đa 4
        .forEach { track ->
            // ← BƯỚC MỚI: resolve tọa độ thực trước khi build path
            val resolvedCoord = ClickTargetResolver.resolve(track, screenWidth, screenHeight)
            val path = buildPath(track, resolvedCoord, screenWidth, screenHeight)
            builder.addStroke(
                GestureDescription.StrokeDescription(
                    path,
                    track.startDelayMs,
                    track.durationMs
                )
            )
        }

    suspendCoroutine { cont ->
        accessibilityService.dispatchGesture(
            builder.build(),
            object : GestureResultCallback() {
                override fun onCompleted(gesture: GestureDescription?) = cont.resume(Unit)
                override fun onCancelled(gesture: GestureDescription?) = cont.resume(Unit)
            },
            null
        )
    }
}
```

### Flow D — PointResolver (thay thế ClickTargetResolver, bao gồm cả Swipe)

```
Track đến GestureEngine
  │
  ▼
PointResolver.resolve(pointConfig, sw, sh)
  │
  ├─ mode == FIXED
  │     → ResolvedPoint(x = fixedX * sw, y = fixedY * sh)
  │
  └─ mode == RANDOM
        → left   = regionLeft   * sw
          top    = regionTop    * sh
          right  = regionRight  * sw
          bottom = regionBottom * sh
          → tuỳ distribution:
              UNIFORM    → nextFloat() đều trong vùng
              GAUSSIAN   → Box-Muller, tập trung trung tâm
              EDGE_AVOID → margin 5% mỗi cạnh
          → clamp vào bounds màn hình
          → ResolvedPoint(x, y)

Với CLICK / LONG_PRESS:
  startPoint → resolve → tap tại đó

Với SWIPE:
  startPoint → resolve → resolvedStart
  endPoint   → resolve → resolvedEnd  (2 lần resolve độc lập)
  → swipe từ resolvedStart đến resolvedEnd
  → mỗi lần lặp → ra đường swipe khác nhau (nếu 1 hoặc cả 2 là RANDOM)
```

private fun buildPath(track: GestureTrack, sw: Int, sh: Int): Path {
    return Path().apply {
        val startX = track.startXRatio * sw
        val startY = track.startYRatio * sh
        moveTo(startX, startY)
        
        // Nếu có waypoints → vẽ đường cong bezier
        val waypoints = parseWaypoints(track.waypointsJson)
        if (waypoints.isEmpty()) {
            // Swipe thẳng
            lineTo(track.endXRatio * sw, track.endYRatio * sh)
        } else {
            // Cubic bezier qua các waypoints
            waypoints.forEach { wp ->
                lineTo(wp.x * sw, wp.y * sh)
            }
        }
    }
}
```

---

## 6. Hệ Thống Xử Lý Ảnh (Image Engine)

### Architecture xử lý ảnh

```
MediaProjection
  → ImageReader (format: RGBA_8888)
    → acquireLatestImage() ← PHẢI release ngay sau dùng
      → Image.planes[0].buffer → Bitmap
        → crop(ROI region)
          → ImageProcessor.compare(croppedBitmap, templateBitmap)
            → Boolean (match hay không)
```

### Interface chuẩn — swap được processor

```kotlin
interface ImageProcessor {
    fun findTemplate(screen: Bitmap, template: Bitmap, threshold: Float): MatchResult?
    fun regionMatch(screen: Bitmap, template: Bitmap, region: RectF, threshold: Float): Boolean
    fun release() // giải phóng native resources
    
    data class MatchResult(val x: Float, val y: Float, val confidence: Float)
}
```

### PureKotlinProcessor — dùng mặc định

```kotlin
class PureKotlinProcessor : ImageProcessor {
    
    override fun regionMatch(
        screen: Bitmap, template: Bitmap,
        region: RectF, threshold: Float
    ): Boolean {
        val sw = screen.width; val sh = screen.height
        val rx = (region.left * sw).toInt()
        val ry = (region.top * sh).toInt()
        val rw = (region.width() * sw).toInt().coerceAtMost(template.width)
        val rh = (region.height() * sh).toInt().coerceAtMost(template.height)
        
        if (rw <= 0 || rh <= 0) return false
        
        val total = rw * rh
        val screenPx = IntArray(total)
        val tmplPx = IntArray(total)
        
        screen.getPixels(screenPx, 0, rw, rx, ry, rw, rh)
        template.getPixels(tmplPx, 0, rw, 0, 0, rw.coerceAtMost(template.width), rh.coerceAtMost(template.height))
        
        var matchCount = 0
        for (i in 0 until total) {
            if (pixelDiff(screenPx[i], tmplPx[i]) < 40) matchCount++
        }
        return matchCount.toFloat() / total >= threshold
    }
    
    // findTemplate không hỗ trợ (cần biết trước vị trí)
    override fun findTemplate(screen: Bitmap, template: Bitmap, threshold: Float): MatchResult? = null
    
    private fun pixelDiff(c1: Int, c2: Int): Int {
        val r = ((c1 shr 16) and 0xFF) - ((c2 shr 16) and 0xFF)
        val g = ((c1 shr 8) and 0xFF) - ((c2 shr 8) and 0xFF)
        val b = (c1 and 0xFF) - (c2 and 0xFF)
        return (Math.abs(r) + Math.abs(g) + Math.abs(b)) / 3
    }
    
    override fun release() {} // không cần giải phóng
}
```

### Tối ưu hiệu năng MediaProjection

```kotlin
// FrameAnalyzer.kt — đọc frame hiệu quả, tránh memory leak
class FrameAnalyzer(private val imageReader: ImageReader) {
    
    // Chỉ acquire khi thực sự cần, không chạy liên tục
    suspend fun captureFrame(): Bitmap? = withContext(Dispatchers.IO) {
        val image = imageReader.acquireLatestImage() ?: return@withContext null
        try {
            val plane = image.planes[0]
            val buffer = plane.buffer
            val pixelStride = plane.pixelStride
            val rowStride = plane.rowStride
            val rowPadding = rowStride - pixelStride * image.width
            
            val bitmap = Bitmap.createBitmap(
                image.width + rowPadding / pixelStride,
                image.height,
                Bitmap.Config.ARGB_8888
            )
            bitmap.copyPixelsFromBuffer(buffer)
            
            // Crop bỏ padding nếu có
            if (rowPadding > 0) {
                Bitmap.createBitmap(bitmap, 0, 0, image.width, image.height)
            } else bitmap
            
        } finally {
            image.close() // QUAN TRỌNG: luôn close để tránh ImageReader bị lock
        }
    }
    
    // Chỉ capture khi condition cần kiểm tra, dùng debounce
    fun startConditionalCapture(
        intervalMs: Long = 200, // check mỗi 200ms thay vì mỗi frame
        onFrame: (Bitmap) -> Unit
    ) = CoroutineScope(Dispatchers.IO).launch {
        while (isActive) {
            captureFrame()?.let { onFrame(it) }
            delay(intervalMs)
        }
    }
}
```

---

## 7. Gesture Engine — 4 Parallel Tracks

### GestureDescription API Limits (Android)

```
Tối đa stroke/gesture: phụ thuộc Android version
- Android 7.0 (API 24): 1 stroke/gesture
- Android 8.0 (API 26): nhiều strokes cùng 1 builder → PARALLEL!
→ minSdk = 26 để dùng parallel gesture
   HOẶC kiểm tra API level và fallback sequential nếu API 24-25
```

### ClickTargetResolver — Trái tim của tính năng click 2 chế độ

```kotlin
// engine/gesture/ClickTargetResolver.kt
object ClickTargetResolver {

    data class ResolvedPoint(val x: Float, val y: Float)

    fun resolve(
        track: GestureTrack,
        screenWidth: Int,
        screenHeight: Int
    ): ResolvedPoint = when (track.clickMode) {

        // ──────────────────────────────────────────────
        // CHẾ ĐỘ 1: FIXED POINT — bấm đúng 1 điểm cố định
        // ──────────────────────────────────────────────
        ClickMode.FIXED_POINT -> ResolvedPoint(
            x = track.fixedXRatio * screenWidth,
            y = track.fixedYRatio * screenHeight
        )

        // ──────────────────────────────────────────────
        // CHẾ ĐỘ 2: RANDOM REGION — random trong vùng user vẽ
        // ──────────────────────────────────────────────
        ClickMode.RANDOM_REGION -> {
            val left   = track.regionLeft   * screenWidth
            val top    = track.regionTop    * screenHeight
            val right  = track.regionRight  * screenWidth
            val bottom = track.regionBottom * screenHeight

            // Validate vùng hợp lệ
            require(right > left)   { "regionRight phải > regionLeft" }
            require(bottom > top)   { "regionBottom phải > regionTop" }

            val rng = if (track.randomSeed != null) Random(track.randomSeed) else Random.Default

            val randomX = left + rng.nextFloat() * (right - left)
            val randomY = top  + rng.nextFloat() * (bottom - top)

            // Clamp trong bounds màn hình (an toàn)
            ResolvedPoint(
                x = randomX.coerceIn(0f, screenWidth.toFloat()),
                y = randomY.coerceIn(0f, screenHeight.toFloat())
            )
        }
    }

    // Helper: tính pixel width/height của vùng random (để hiển thị trên UI)
    fun regionSizePx(track: GestureTrack, screenWidth: Int, screenHeight: Int): Pair<Int, Int> {
        val w = ((track.regionRight - track.regionLeft) * screenWidth).toInt()
        val h = ((track.regionBottom - track.regionTop) * screenHeight).toInt()
        return Pair(w, h)
    }
}
```

### PointResolver — xử lý mọi điểm (click + swipe start + swipe end)

```kotlin
// engine/gesture/PointResolver.kt
object PointResolver {

    data class ResolvedPoint(val x: Float, val y: Float)

    fun resolve(
        config: PointConfig,
        screenWidth: Int,
        screenHeight: Int
    ): ResolvedPoint = when (config.mode) {

        // ─── CHẾ ĐỘ 1: FIXED ───────────────────────────────────────
        PointMode.FIXED -> ResolvedPoint(
            x = config.fixedX * screenWidth,
            y = config.fixedY * screenHeight
        )

        // ─── CHẾ ĐỘ 2: RANDOM ──────────────────────────────────────
        PointMode.RANDOM -> {
            require(config.isValidRegion()) { "Region không hợp lệ: right/bottom phải lớn hơn left/top" }

            val left   = config.regionLeft   * screenWidth
            val top    = config.regionTop    * screenHeight
            val right  = config.regionRight  * screenWidth
            val bottom = config.regionBottom * screenHeight
            val w = right - left
            val h = bottom - top

            val rng = if (config.randomSeed != null) Random(config.randomSeed) else Random.Default

            val (rx, ry) = when (config.distribution) {
                RandomDistribution.UNIFORM -> Pair(
                    left + rng.nextFloat() * w,
                    top  + rng.nextFloat() * h
                )
                RandomDistribution.GAUSSIAN -> {
                    val gx = (gaussianSample(rng).coerceIn(-2f, 2f) / 4f + 0.5f)
                    val gy = (gaussianSample(rng).coerceIn(-2f, 2f) / 4f + 0.5f)
                    Pair(left + gx * w, top + gy * h)
                }
                RandomDistribution.EDGE_AVOID -> {
                    val m = 0.05f
                    Pair(
                        left + (m + rng.nextFloat() * (1f - 2 * m)) * w,
                        top  + (m + rng.nextFloat() * (1f - 2 * m)) * h
                    )
                }
            }

            ResolvedPoint(
                x = rx.coerceIn(0f, screenWidth.toFloat()),
                y = ry.coerceIn(0f, screenHeight.toFloat())
            )
        }
    }

    private fun gaussianSample(rng: Random): Float {
        val u1 = rng.nextFloat().coerceAtLeast(1e-7f)
        val u2 = rng.nextFloat()
        return (sqrt(-2.0 * ln(u1.toDouble())) * cos(2.0 * PI * u2)).toFloat()
    }
}
```

### GestureTrackRunner — resolve cả start lẫn end mỗi lần chạy

```kotlin
// engine/gesture/GestureTrackRunner.kt
class GestureTrackRunner(
    private val track: GestureTrack,
    private val dispatcher: GestureDispatcher,
    private val screenWidth: Int,
    private val screenHeight: Int
) {
    suspend fun run() {
        delay(track.startDelayMs)

        // Resolve NGAY LÚC CHẠY → mỗi lần lặp ra điểm khác nếu mode = RANDOM
        val start = PointResolver.resolve(track.startPoint(), screenWidth, screenHeight)

        when (track.type) {

            GestureType.CLICK -> dispatcher.click(start.x, start.y)

            GestureType.LONG_PRESS -> dispatcher.longPress(
                start.x, start.y,
                durationMs = track.durationMs
            )

            GestureType.SWIPE -> {
                // End point resolve độc lập với start — 2 vùng random riêng biệt
                val end = PointResolver.resolve(track.endPoint(), screenWidth, screenHeight)
                dispatcher.swipe(
                    startX = start.x, startY = start.y,
                    endX   = end.x,   endY   = end.y,
                    waypoints    = parseWaypoints(track.waypointsJson),
                    durationMs   = track.durationMs
                )
            }
        }
    }
}
```

### Distribution Algorithm — 3 kiểu phân phối random

```
UNIFORM (mặc định):
  Mỗi điểm trong vùng có xác suất bằng nhau
  → Nhanh, đơn giản, đủ dùng cho 90% case
  Heatmap: ░░░░░░░░  đều khắp vùng

GAUSSIAN (tự nhiên nhất):
  Tập trung về trung tâm vùng, ít rơi vào cạnh
  → Box-Muller transform, clamp ±2σ
  Heatmap: ░▒▓██▓▒░  đậm giữa, nhạt cạnh
  Dùng cho: bắt chước ngón tay người, vùng lớn

EDGE_AVOID (an toàn):
  Bỏ 5% mỗi cạnh, chỉ random trong vùng 90%×90% ở giữa
  → Tránh click sát mép button/vùng
  Heatmap: ..░░░░░..  rỗng cạnh, đều giữa
  Dùng cho: vùng nhỏ, cần tránh miss button
```

### GestureTrackRunner — mỗi track là 1 unit

```kotlin
class GestureTrackRunner(
    private val track: GestureTrack,
    private val dispatcher: GestureDispatcher,
    private val screenWidth: Int,
    private val screenHeight: Int
) {
    suspend fun run() {
        delay(track.startDelayMs)

        // Resolve tọa độ thực NGAY LÚC CHẠY (không phải lúc lưu)
        // → mỗi lần lặp lại sẽ ra điểm random khác nhau
        val target = ClickTargetResolver.resolve(track, screenWidth, screenHeight)

        when (track.type) {
            GestureType.CLICK -> dispatcher.click(target.x, target.y)
            GestureType.LONG_PRESS -> dispatcher.longPress(
                target.x, target.y, durationMs = track.durationMs
            )
            GestureType.SWIPE -> {
                // Swipe: điểm bắt đầu từ fixedX/Y, điểm kết thúc từ endX/Y
                // (Swipe không có random mode cho start/end — chỉ click mới random)
                val startX = track.fixedXRatio * screenWidth
                val startY = track.fixedYRatio * screenHeight
                val endX   = track.endXRatio   * screenWidth
                val endY   = track.endYRatio   * screenHeight
                dispatcher.swipe(
                    startX, startY, endX, endY,
                    waypoints = parseWaypoints(track.waypointsJson),
                    durationMs = track.durationMs
                )
            }
        }
    }
}
```

### Tọa độ relative — hỗ trợ mọi màn hình, mọi điểm

```kotlin
// FIXED POINT — khi user tap 1 điểm trên preview
fun recordFixedPoint(tapX: Float, tapY: Float, previewW: Int, previewH: Int): PointConfig =
    PointConfig(mode = PointMode.FIXED, fixedX = tapX / previewW, fixedY = tapY / previewH)

// RANDOM REGION — khi user kéo vẽ vùng trên preview
fun recordRandomRegion(dragStart: Offset, dragEnd: Offset, previewW: Int, previewH: Int): PointConfig =
    PointConfig(
        mode         = PointMode.RANDOM,
        regionLeft   = minOf(dragStart.x, dragEnd.x) / previewW,
        regionTop    = minOf(dragStart.y, dragEnd.y) / previewH,
        regionRight  = maxOf(dragStart.x, dragEnd.x) / previewW,
        regionBottom = maxOf(dragStart.y, dragEnd.y) / previewH
    )

// Ví dụ: kéo từ (72,192) đến (288,448) trên preview 360×640
// → PointConfig(RANDOM, left=0.2, top=0.3, right=0.8, bottom=0.7)
// → trên màn 1080×2400: vùng thực 216..864 × 720..1680

// Helper cho PointConfig
fun PointConfig.center() = when (mode) {
    PointMode.FIXED  -> Pair(fixedX, fixedY)
    PointMode.RANDOM -> Pair((regionLeft+regionRight)/2f, (regionTop+regionBottom)/2f)
}

fun PointMode.label() = if (this == PointMode.FIXED) "Cố định" else "Ngẫu nhiên"
```

---

## 8. Condition Engine

### ConditionEvaluator — đánh giá và chờ

```kotlin
class ConditionEngine(
    private val frameAnalyzer: FrameAnalyzer,
    private val imageProcessor: ImageProcessor,
    private val sensorManager: SensorManager
) {
    
    // Blocking suspend: chờ đến khi condition đúng
    suspend fun waitUntilSatisfied(
        conditions: List<Condition>,
        logic: TriggerLogic, // AND | OR
        timeoutMs: Long = Long.MAX_VALUE
    ) = withTimeout(timeoutMs) {
        while (true) {
            val results = conditions.map { evaluate(it) }
            val satisfied = when (logic) {
                TriggerLogic.AND -> results.all { it }
                TriggerLogic.OR  -> results.any { it }
            }
            if (satisfied) return@withTimeout
            delay(100) // Poll mỗi 100ms
        }
    }
    
    private suspend fun evaluate(condition: Condition): Boolean = when (condition.type) {
        ConditionType.IMAGE  -> evaluateImage(condition)
        ConditionType.TIMER  -> evaluateTimer(condition)
        ConditionType.MOTION -> evaluateMotion(condition)
        ConditionType.COMBO  -> evaluateCombo(condition)
    }
    
    private suspend fun evaluateImage(c: Condition): Boolean {
        val template = loadTemplate(c.imageTemplateUri ?: return false)
        val frame = frameAnalyzer.captureFrame() ?: return false
        val region = RectF(c.regionX!!, c.regionY!!, 
                          c.regionX + c.regionWidth!!, c.regionY + c.regionHeight!!)
        
        val matched = imageProcessor.regionMatch(frame, template, region, c.similarityThreshold)
        frame.recycle() // giải phóng ngay
        
        // shouldBeAbsent: condition đúng khi KHÔNG thấy ảnh
        return if (c.shouldBeAbsent) !matched else matched
    }
    
    private fun evaluateTimer(c: Condition): Boolean {
        return when {
            c.timerIntervalMs != null -> {
                // Interval: true mỗi N ms — dùng timestamp tracking
                val now = System.currentTimeMillis()
                (now - lastTimerTrigger.getOrDefault(c.id, 0)) >= c.timerIntervalMs
            }
            c.timerScheduledTime != null -> {
                // Scheduled: true khi đến giờ HH:mm
                val now = LocalTime.now()
                val target = LocalTime.parse(c.timerScheduledTime)
                Duration.between(target, now).abs().toMinutes() < 1
            }
            else -> false
        }
    }
    
    private fun evaluateMotion(c: Condition): Boolean {
        val acceleration = sensorAcceleration[c.motionAxis ?: "ANY"] ?: 0f
        return acceleration >= (c.motionThreshold ?: 2.0f)
    }
}
```

---

## 9. Event Scheduler & Priority System

### Priority Rules

```
Priority 1-10 (cao hơn = được thực hiện trước, được dừng event thấp hơn)

Khi Event A (priority=8) trigger:
  1. Tìm tất cả Event đang chạy có priority < 8
  2. Nếu Event A có stopEventIds chứa EventX → cancel coroutine của EventX
  3. Lưu trạng thái EventX vào pausedMap
  4. Chạy Event A
  5. Khi Event A xong → check resumeAfterStop → restart EventX từ đầu

Nếu 2 event cùng priority conflict:
  → Event nào đến trước thắng (first-come-first-served)
  → Log cảnh báo cho user
```

### State Machine mỗi Event

```
         ┌─────────────────────────────────┐
         │                                 │
    ┌────▼────┐    enable     ┌──────────┐ │
    │ DISABLED├───────────────► WAITING  │ │
    └────▲────┘               └────┬─────┘ │
         │ disable                 │ conditions met
         │               ┌─────────▼──────┐
         │               │    RUNNING     │ ◄──┐
         │               └─────────┬──────┘    │
         │                         │ done       │ resume
         │               ┌─────────▼──────┐    │
         └───────────────┤    PAUSED      ├────┘
                         │ (stopped by    │
                         │ higher prio)   │
                         └────────────────┘
```

---

## 10. UI Architecture (Jetpack Compose)

### Navigation Graph

```
MainActivity
└── NavHost
    ├── ProjectListScreen       (/)
    ├── ProjectDetailScreen     (/project/{id})
    ├── EventEditorScreen       (/project/{id}/event/{eventId})
    ├── GestureBuilderScreen    (/gesture/{trackId})
    │   └── GesturePreviewCanvas (vẽ path trực tiếp trên màn hình preview)
    └── ConditionPickerScreen   (/condition/{conditionId})
        ├── ImageConditionSetup (chụp vùng template)
        ├── TimerConditionSetup
        └── MotionConditionSetup
```

### FloatingPanel (Overlay khi engine chạy)

```kotlin
// Hiện floating panel nhỏ qua WindowManager
// Không block touch của app/game đang chạy
class FloatingPanelService : Service() {
    
    private val windowManager by lazy { getSystemService(WINDOW_SERVICE) as WindowManager }
    
    private val panelParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.END
        x = 16; y = 100
    }
    
    fun show(runningProject: String) {
        // ComposeView hoặc custom View nhỏ
        // Nút: Pause All / Stop All / Minimize
        // Hiện: tên project + số event đang chạy
    }
}
```

### PointConfigSetupScreen — Dùng chung cho mọi điểm ← REFACTOR

```kotlin
// Dùng cho: click target, swipe start point, swipe end point
// label = "Điểm bắt đầu" / "Điểm kết thúc" / "Điểm bấm"
@Composable
fun PointConfigSetupScreen(
    label: String,                          // mô tả điểm đang cấu hình
    initial: PointConfig = PointConfig(),
    onSave: (PointConfig) -> Unit
) {
    var mode by remember { mutableStateOf(initial.mode) }
    var fixedX by remember { mutableStateOf(initial.fixedX) }
    var fixedY by remember { mutableStateOf(initial.fixedY) }
    var region by remember { mutableStateOf(
        RegionRatio(initial.regionLeft, initial.regionTop, initial.regionRight, initial.regionBottom)
    ) }
    var distribution by remember { mutableStateOf(initial.distribution) }

    Column {
        Text(label, style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))

        // Tab chọn chế độ
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = mode == PointMode.FIXED,
                onClick  = { mode = PointMode.FIXED },
                label    = { Text("📍 Cố định") }
            )
            FilterChip(
                selected = mode == PointMode.RANDOM,
                onClick  = { mode = PointMode.RANDOM },
                label    = { Text("🎯 Ngẫu nhiên") }
            )
        }

        Spacer(Modifier.height(12.dp))

        // Preview canvas — dùng chung cho cả 2 mode
        ScreenPreviewCanvas(
            modifier = Modifier.fillMaxWidth().aspectRatio(9f / 19.5f)
        ) {
            when (mode) {
                PointMode.FIXED  -> FixedPointOverlay(
                    fixedX = fixedX, fixedY = fixedY,
                    onPointChanged = { x, y -> fixedX = x; fixedY = y }
                )
                PointMode.RANDOM -> RegionDragOverlay(
                    region = region,
                    onRegionChanged = { region = it }
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        // Info text
        when (mode) {
            PointMode.FIXED  -> Text("📍 Điểm: (${(fixedX*screenW).toInt()}, ${(fixedY*screenH).toInt()}) px")
            PointMode.RANDOM -> Text(
                "🎯 Vùng: ${((region.right-region.left)*screenW).toInt()} × " +
                "${((region.bottom-region.top)*screenH).toInt()} px"
            )
        }

        // Chọn kiểu phân phối (chỉ hiện khi mode = RANDOM)
        if (mode == PointMode.RANDOM) {
            Spacer(Modifier.height(12.dp))
            Text("Phân phối ngẫu nhiên:", style = MaterialTheme.typography.labelMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                RandomDistribution.values().forEach { dist ->
                    FilterChip(
                        selected = distribution == dist,
                        onClick  = { distribution = dist },
                        label    = { Text(dist.label()) }
                    )
                }
            }
            Text(
                distribution.description(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Spacer(Modifier.height(16.dp))
        Button(onClick = {
            onSave(PointConfig(
                mode         = mode,
                fixedX       = fixedX,
                fixedY       = fixedY,
                regionLeft   = region.left,
                regionTop    = region.top,
                regionRight  = region.right,
                regionBottom = region.bottom,
                distribution = distribution
            ))
        }) { Text("Lưu") }
    }
}

fun RandomDistribution.label() = when (this) {
    RandomDistribution.UNIFORM    -> "Đều"
    RandomDistribution.GAUSSIAN   -> "Tự nhiên"
    RandomDistribution.EDGE_AVOID -> "Tránh mép"
}

fun RandomDistribution.description() = when (this) {
    RandomDistribution.UNIFORM    -> "Random đều khắp vùng"
    RandomDistribution.GAUSSIAN   -> "Tập trung về giữa, ít rơi vào cạnh"
    RandomDistribution.EDGE_AVOID -> "Bỏ 5% sát cạnh, tránh miss nút"
}
```

### SwipeEditorScreen — UI cấu hình swipe với 2 điểm độc lập ← MỚI

```kotlin
// Màn hình cấu hình 1 swipe track
// User cấu hình startPoint và endPoint riêng biệt, mỗi cái có mode riêng
@Composable
fun SwipeEditorScreen(
    track: GestureTrack,
    onSave: (GestureTrack) -> Unit
) {
    var startConfig by remember { mutableStateOf(track.startPoint()) }
    var endConfig   by remember { mutableStateOf(track.endPoint()) }
    var duration    by remember { mutableStateOf(track.durationMs) }

    // Preview tổng hợp — vẽ cả start region và end region cùng lúc
    ScreenPreviewCanvas(modifier = Modifier.fillMaxWidth().aspectRatio(9f / 19.5f)) {
        // Vẽ start region/point màu xanh lá
        PointPreviewOverlay(config = startConfig, color = Color(0xFF00C853), label = "Start")
        // Vẽ end region/point màu đỏ cam
        PointPreviewOverlay(config = endConfig,   color = Color(0xFFFF6D00), label = "End")
        // Vẽ mũi tên minh hoạ hướng swipe (nối trung tâm 2 vùng)
        SwipeDirectionArrow(start = startConfig.center(), end = endConfig.center())
    }

    // Badge mô tả combo đang chọn
    SwipeComboLabel(startMode = startConfig.mode, endMode = endConfig.mode)

    Spacer(Modifier.height(12.dp))

    // Accordion: cấu hình start
    ExpandableSection(title = "📍 Điểm bắt đầu (${startConfig.mode.label()})") {
        PointConfigSetupScreen(
            label   = "Điểm bắt đầu",
            initial = startConfig,
            onSave  = { startConfig = it }
        )
    }

    // Accordion: cấu hình end
    ExpandableSection(title = "🏁 Điểm kết thúc (${endConfig.mode.label()})") {
        PointConfigSetupScreen(
            label   = "Điểm kết thúc",
            initial = endConfig,
            onSave  = { endConfig = it }
        )
    }

    // Duration slider
    Text("Thời gian vuốt: ${duration}ms")
    Slider(value = duration.toFloat(), onValueChange = { duration = it.toLong() },
           valueRange = 50f..2000f)

    Button(onClick = {
        onSave(track.copy(
            startPointJson = startConfig.toJson(),
            endPointJson   = endConfig.toJson(),
            durationMs     = duration
        ))
    }) { Text("Lưu swipe") }
}

@Composable
fun SwipeComboLabel(startMode: PointMode, endMode: PointMode) {
    val (icon, desc) = when {
        startMode == PointMode.FIXED  && endMode == PointMode.FIXED  ->
            "➡️" to "Cố định → Cố định  (swipe cổ điển)"
        startMode == PointMode.FIXED  && endMode == PointMode.RANDOM ->
            "📡" to "Cố định → Ngẫu nhiên  (tỏa ra nhiều hướng)"
        startMode == PointMode.RANDOM && endMode == PointMode.FIXED  ->
            "🎯" to "Ngẫu nhiên → Cố định  (hội tụ về 1 đích)"
        else ->
            "🌀" to "Ngẫu nhiên → Ngẫu nhiên  (tự nhiên nhất)"
    }
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(8.dp)) {
        Text("$icon  $desc", modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
             style = MaterialTheme.typography.bodySmall)
    }
}
```

### ClickEditorScreen — click/long-press chỉ cần startPoint ← MỚI

```kotlin
@Composable
fun ClickEditorScreen(track: GestureTrack, onSave: (GestureTrack) -> Unit) {
    var targetConfig by remember { mutableStateOf(track.startPoint()) }

    PointConfigSetupScreen(
        label   = if (track.type == GestureType.LONG_PRESS) "Vị trí nhấn giữ" else "Vị trí bấm",
        initial = targetConfig,
        onSave  = { cfg ->
            targetConfig = cfg
            onSave(track.copy(startPointJson = cfg.toJson()))
        }
    )
}
```

### ClickRegionSelectorOverlay — Vẽ/kéo vùng random

```kotlin
// 2 cách user có thể xác định vùng random:
// Cách 1: KÉO (drag) — tự nhiên nhất
// Cách 2: NHẬP SỐ — chính xác theo px

@Composable
fun RegionDragOverlay(
    previewWidth: Int,
    previewHeight: Int,
    onRegionSelected: (RegionRatio) -> Unit
) {
    var dragStart by remember { mutableStateOf<Offset?>(null) }
    var dragCurrent by remember { mutableStateOf<Offset?>(null) }
    var isManualInput by remember { mutableStateOf(false) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        dragStart = offset
                        dragCurrent = offset
                    },
                    onDrag = { change, _ ->
                        dragCurrent = change.position
                    },
                    onDragEnd = {
                        val start = dragStart ?: return@detectDragGestures
                        val end   = dragCurrent ?: return@detectDragGestures

                        // Normalize: left < right, top < bottom
                        val region = RegionRatio(
                            left   = minOf(start.x, end.x) / previewWidth,
                            top    = minOf(start.y, end.y) / previewHeight,
                            right  = maxOf(start.x, end.x) / previewWidth,
                            bottom = maxOf(start.y, end.y) / previewHeight
                        )

                        // Validate: vùng đủ lớn (tối thiểu 10px mỗi chiều)
                        val pxRect = region.toPxRect(previewWidth, previewHeight)
                        if (pxRect.width() >= 10f && pxRect.height() >= 10f) {
                            onRegionSelected(region)
                        }
                    }
                )
            }
    ) {
        // Vẽ hình chữ nhật vùng đang kéo
        val start = dragStart
        val current = dragCurrent
        if (start != null && current != null) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                // Nền mờ xanh lam
                drawRect(
                    color = Color(0x330088FF),
                    topLeft = Offset(minOf(start.x, current.x), minOf(start.y, current.y)),
                    size = Size(
                        abs(current.x - start.x),
                        abs(current.y - start.y)
                    )
                )
                // Viền nét đứt
                drawRect(
                    color = Color(0xFF0088FF),
                    topLeft = Offset(minOf(start.x, current.x), minOf(start.y, current.y)),
                    size = Size(abs(current.x - start.x), abs(current.y - start.y)),
                    style = Stroke(
                        width = 2f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 5f), 0f)
                    )
                )
                // Kích thước vùng (hiển thị px thực)
                val wPx = ((abs(current.x - start.x) / previewWidth) * screenWidth).toInt()
                val hPx = ((abs(current.y - start.y) / previewHeight) * screenHeight).toInt()
                drawContext.canvas.nativeCanvas.drawText(
                    "${wPx}×${hPx}px",
                    maxOf(start.x, current.x) - 60f,
                    maxOf(start.y, current.y) + 20f,
                    android.graphics.Paint().apply {
                        color = android.graphics.Color.WHITE
                        textSize = 28f
                    }
                )
            }
        }

        // Nút chuyển sang nhập số thủ công
        TextButton(
            onClick = { isManualInput = true },
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
        ) { Text("Nhập px thủ công") }
    }

    // Dialog nhập số
    if (isManualInput) {
        ManualRegionInputDialog(
            screenWidth = screenWidth,
            screenHeight = screenHeight,
            onConfirm = { left, top, w, h ->
                onRegionSelected(RegionRatio(
                    left   = left.toFloat() / screenWidth,
                    top    = top.toFloat() / screenHeight,
                    right  = (left + w).toFloat() / screenWidth,
                    bottom = (top + h).toFloat() / screenHeight
                ))
                isManualInput = false
            },
            onDismiss = { isManualInput = false }
        )
    }
}

// Dialog nhập tay: user nhập left, top, width, height bằng px
@Composable
fun ManualRegionInputDialog(
    screenWidth: Int, screenHeight: Int,
    onConfirm: (left: Int, top: Int, width: Int, height: Int) -> Unit,
    onDismiss: () -> Unit
) {
    var left by remember { mutableStateOf("") }
    var top  by remember { mutableStateOf("") }
    var w    by remember { mutableStateOf("") }
    var h    by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Nhập vùng theo px (màn hình ${screenWidth}×${screenHeight})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = left, onValueChange = { left = it },
                        label = { Text("X (left)") }, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(value = top, onValueChange = { top = it },
                        label = { Text("Y (top)") }, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = w, onValueChange = { w = it },
                        label = { Text("Rộng (px)") }, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                    OutlinedTextField(value = h, onValueChange = { h = it },
                        label = { Text("Cao (px)") }, modifier = Modifier.weight(1f),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                }
                // Preview tính toán
                val lv = left.toIntOrNull() ?: 0
                val tv = top.toIntOrNull()  ?: 0
                val wv = w.toIntOrNull()    ?: 0
                val hv = h.toIntOrNull()    ?: 0
                if (wv > 0 && hv > 0) {
                    Text(
                        "→ Vùng từ (${lv}, ${tv}) đến (${lv+wv}, ${tv+hv})",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val lv = left.toIntOrNull() ?: return@TextButton
                val tv = top.toIntOrNull()  ?: return@TextButton
                val wv = w.toIntOrNull()    ?: return@TextButton
                val hv = h.toIntOrNull()    ?: return@TextButton
                if (wv > 0 && hv > 0) onConfirm(lv, tv, wv, hv)
            }) { Text("Xác nhận") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Hủy") }
        }
    )
}
```

### GestureBuilderCanvas — vẽ swipe path

```kotlin
@Composable
fun GestureBuilderCanvas(
    onPathRecorded: (List<Offset>) -> Unit
) {
    var recordedPoints by remember { mutableStateOf(listOf<Offset>()) }
    var isRecording by remember { mutableStateOf(false) }
    
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.3f))
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { offset ->
                        isRecording = true
                        recordedPoints = listOf(offset)
                    },
                    onDrag = { change, _ ->
                        if (isRecording) {
                            recordedPoints = recordedPoints + change.position
                        }
                    },
                    onDragEnd = {
                        isRecording = false
                        onPathRecorded(recordedPoints)
                    }
                )
            }
    ) {
        // Vẽ path đã record lên màn hình
        Canvas(modifier = Modifier.fillMaxSize()) {
            if (recordedPoints.size >= 2) {
                val path = Path().apply {
                    moveTo(recordedPoints.first().x, recordedPoints.first().y)
                    recordedPoints.drop(1).forEach { lineTo(it.x, it.y) }
                }
                drawPath(path, color = Color.Cyan, style = Stroke(width = 4f))
            }
        }
    }
}
```

---

## 11. Permissions & Services

### AndroidManifest.xml

```xml
<!-- Permissions -->
<uses-permission android:name="android.permission.SYSTEM_ALERT_WINDOW"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE"/>
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"/>
<uses-permission android:name="android.permission.WAKE_LOCK"/>
<!-- Không cần INTERNET, READ_EXTERNAL_STORAGE trên Android 13+ -->

<!-- Services -->
<service
    android:name=".engine.AutoSmartService"
    android:foregroundServiceType="mediaProjection"
    android:exported="false"/>

<service
    android:name=".ui.floating.FloatingPanelService"
    android:exported="false"/>

<service
    android:name=".engine.AutoSmartAccessibilityService"
    android:permission="android.permission.BIND_ACCESSIBILITY_SERVICE"
    android:exported="true">
    <intent-filter>
        <action android:name="android.accessibilityservice.AccessibilityService"/>
    </intent-filter>
    <meta-data
        android:name="android.accessibilityservice"
        android:resource="@xml/accessibility_service_config"/>
</service>
```

### accessibility_service_config.xml

```xml
<accessibility-service xmlns:android="http://schemas.android.com/apk/res/android"
    android:accessibilityEventTypes="typeNone"
    android:canPerformGestures="true"
    android:description="@string/accessibility_description"
    android:notificationTimeout="100"
    android:settingsActivity=".MainActivity"/>
    <!-- Không lắng nghe event nào của app khác — chỉ cần quyền inject gesture -->
```

### Permission Flow

```
App mở
  → Check SYSTEM_ALERT_WINDOW → nếu thiếu → Settings.ACTION_MANAGE_OVERLAY_PERMISSION
  → Check Accessibility Service enabled → nếu thiếu → Settings.ACTION_ACCESSIBILITY_SETTINGS
  → User nhấn Start Project → request MediaProjection (dialog system)
  → Lưu MediaProjection token → start Foreground Service với token đó
```

---

## 12. Build Config & APK Size Optimization

### build.gradle.kts (app)

```kotlin
android {
    compileSdk = 36
    defaultConfig {
        minSdk = 26          // Hỗ trợ parallel gesture (Android 8+)
        targetSdk = 36
    }
    
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    
    // ABI split — giảm APK từ ~30MB xuống ~8MB
    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false
        }
    }
    
    // Nén PNG resources
    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

dependencies {
    // Core
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.3")
    
    // UI
    implementation(platform("androidx.compose:compose-bom:2024.09.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.navigation:navigation-compose:2.8.0")
    
    // Data
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")
    implementation("androidx.datastore:datastore-preferences:1.1.1")
    
    // DI
    implementation("com.google.dagger:hilt-android:2.51.1")
    ksp("com.google.dagger:hilt-compiler:2.51.1")
    
    // Image Processing (optional — chỉ thêm khi cần OpenCV feature)
    // implementation("org.opencv:opencv-android:4.9.0")
    
    // JSON
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.1")
}
```

### Ước tính kích thước APK

```
Core app (Compose + Room + Hilt):          ~4.5 MB
OpenCV native arm64-v8a (nếu dùng):        ~7 MB (ABI split)
OpenCV native armeabi-v7a (nếu dùng):     ~6 MB (ABI split)

→ Không OpenCV:  ~4.5 MB ✅ (mục tiêu < 10MB đạt được)
→ Có OpenCV:     ~11.5 MB (vượt nhẹ, chấp nhận được)
→ KHUYẾN NGHỊ: Release MVP không OpenCV trước, add sau nếu cần
```

---

## 13. Roadmap Phát Triển

### Sprint 1 — Nền tảng (Tuần 1-2)

```
[ ] Setup project: Kotlin, Compose, Hilt, Room, Coroutines
[ ] Data model: Project, Event, GestureTrack, Condition entities
[ ] Room Database + Dao + Repository
[ ] UI: ProjectListScreen — CRUD project
[ ] UI: EventEditorScreen — CRUD event cơ bản
[ ] AccessibilityService skeleton
[ ] AutoSmartService Foreground Service skeleton
[ ] Permission flow (Overlay + Accessibility + MediaProjection)
```

### Sprint 2 — Gesture Engine (Tuần 3)

```
[ ] GestureDispatcher — inject gesture qua AccessibilityService
[ ] Click + Long Press gesture
[ ] Swipe gesture single track
[ ] GestureBuilderCanvas — vẽ path swipe trên UI
[ ] 4 Parallel Track dispatch (API 26+)
[ ] Track delay + duration config

── POINT MODE (tính năng cốt lõi — áp dụng cho click VÀ swipe) ──
[ ] PointMode enum: FIXED | RANDOM
[ ] PointConfig data class (serialize → JSON → lưu Room)
[ ] RandomDistribution enum: UNIFORM / GAUSSIAN / EDGE_AVOID
[ ] PointResolver.resolve() — logic chính, dùng chung mọi điểm
[ ] PointConfigSetupScreen — UI dùng chung cho mọi loại điểm
[ ]   ├─ FixedPointOverlay — tap 1 chỗ trên preview
[ ]   ├─ RegionDragOverlay — kéo vẽ vùng, hiện kích thước px realtime
[ ]   └─ ManualRegionInputDialog — nhập left/top/width/height theo px
[ ] ClickEditorScreen — click/long-press (chỉ cần startPoint)
[ ] SwipeEditorScreen — swipe (startPoint + endPoint độc lập)
[ ]   ├─ Preview tổng hợp: vẽ cả 2 vùng + mũi tên hướng swipe
[ ]   └─ SwipeComboLabel — badge hiện combo đang chọn (4 loại)
[ ] Validation: vùng tối thiểu 10×10px, nằm trong màn hình
──────────────────────────────────────────────────────────────────

[ ] FloatingPanel overlay (Start / Stop / Pause)
[ ] Test gesture trên thiết bị thực (test cả 4 combo swipe)
```

### Sprint 3 — Condition Engine (Tuần 4)

```
[ ] MediaProjection setup + FrameAnalyzer
[ ] PureKotlinProcessor — pixel region diff
[ ] ImageCondition — chụp vùng template, so sánh
[ ] TimerCondition — interval + scheduled time
[ ] MotionCondition — SensorManager accelerometer
[ ] ComboCondition — AND/OR logic
[ ] ConditionPickerScreen — UI chọn condition
[ ] ImageRegionSelector — overlay để khoanh vùng template
```

### Sprint 4 — Priority & Event Order (Tuần 5)

```
[ ] EventScheduler với coroutine mỗi event
[ ] Priority system — stop/resume event
[ ] Event order (thứ tự thực hiện)
[ ] Event enable/disable toggle
[ ] Conflict detection UI warning
[ ] Test toàn bộ luồng end-to-end
```

### Sprint 5 — Polish & Release (Tuần 6)

```
[ ] R8 minify + ABI split
[ ] Export/Import project (JSON)
[ ] Log viewer — xem event nào đang chạy
[ ] Dark mode UI
[ ] Edge cases: màn hình xoay, app bị kill, phone sleep
[ ] Test trên nhiều thiết bị (API 26, 30, 34)
[ ] Build release APK
```

### Feature nâng cao (sau MVP)

```
[ ] OpenCV template matching (tìm vị trí không biết trước)
[ ] Pinch gesture (2 finger)
[ ] Multi-step script (if-else branching)
[ ] Cloud sync project
[ ] QR code share project
```

---

## 14. Rủi Ro & Phương Án Xử Lý

| Rủi ro | Khả năng | Phương án |
|---|---|---|
| Android kill Foreground Service | Trung bình | `START_STICKY` + `WAKE_LOCK` giữ service |
| MediaProjection bị thu hồi | Thấp | Re-request khi service restart |
| Parallel gesture không hoạt động API < 26 | Chắc chắn | Detect API, fallback sequential với delay nhỏ |
| Một số game block AccessibilityService | Có | Document rõ giới hạn này cho user |
| OpenCV tăng size APK quá nhiều | Chắc chắn | Lazy load + ABI split, default dùng PureKotlin |
| ImageReader memory leak | Dễ xảy ra | Always `image.close()` trong finally block |
| Màn hình tắt → engine dừng | Có | `WAKE_LOCK` + `Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` |

---

## Ghi Chú Quan Trọng

```
⚠️  AccessibilityService Declaration
     Khi upload lên Google Play, phải khai báo lý do dùng Accessibility
     → Với sideload APK (không qua Play) thì không cần lo vấn đề này

⚠️  Android 14+ MediaProjection
     Android 14 yêu cầu foregroundServiceType="mediaProjection" trong manifest
     Đã include trong config trên

⚠️  Parallel Gesture API 26+
     GestureDescription.Builder.addStroke() hỗ trợ nhiều strokes từ API 26
     minSdk = 26 là bắt buộc để có 4-track parallel

⚠️  Tọa độ Relative
     LUÔN lưu tọa độ dạng 0.0-1.0 ratio
     → APK hoạt động đúng trên mọi resolution màn hình
```

---

*Tài liệu tạo ngày 14/05/2026 — AutoSmart Clicker v1.0 MVP Plan*
