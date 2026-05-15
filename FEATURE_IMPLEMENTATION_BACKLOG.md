# AutoSmart Clicker — Implementation Plan (Build APK)

> **Base repo**: Smart Auto Clicker (github.com/buzbuz/klickr) — lấy về làm nền  
> **Mục tiêu**: Thêm các tính năng từ `AutoSmart_Clicker_Plan.md` vào repo có sẵn, build APK  
> **DB version hiện tại**: 18 (`CLICK_DATABASE_VERSION = 18`)  
> **UI pattern**: Views-based, OverlayDialog — **KHÔNG dùng Compose** (giữ nhất quán với code hiện có)

---

## PHÂN TÍCH REPO HIỆN CÓ

### Đã có sẵn ✅
| Thành phần | File / Module | Ghi chú |
|---|---|---|
| Room DB v18 | `core/smart/database` | ScenarioEntity, EventEntity, ActionEntity, ConditionEntity |
| Click action | `Click.kt` | USER_SELECTED (tọa độ px cố định) + ON_DETECTED_CONDITION |
| Swipe action | `Swipe.kt` | `from: Point`, `to: Point` — tọa độ px tuyệt đối cố định |
| GestureExecutor | `GestureExecutor.kt` | dispatchGesture, callback-based, **1 stroke/lần** |
| ActionExecutor | `ActionExecutor.kt` | executeClick + executeSwipe + có `random: Random?` |
| Image detection | `NativeDetector.kt` | OpenCV, full matchTemplate |
| ConditionsVerifier | `ConditionsVerifier.kt` | Verify IMAGE + TRIGGER conditions |
| TriggerCondition | `TriggerCondition.kt` | OnTimerReached, OnCounterCountReached, OnBroadcastReceived |
| EventEntity | `EventEntity.kt` | `priority` (thứ tự check), `enabledOnStart`, ToggleEvent action |
| UI | `feature/smart-config` | OverlayDialog-based, SwipeDialog, ClickDialog, v.v. |
| Permission flow | `SmartAutoClickerService.kt` | Accessibility + MediaProjection + Overlay |
| Foreground Service | `LocalService.kt` + `SmartAutoClickerService.kt` | Đã có |

### Cần xây thêm ❌
1. **PointMode / PointConfig / PointResolver** — FIXED vs RANDOM_REGION cho click và swipe
2. **RandomDistribution** — UNIFORM / GAUSSIAN / EDGE_AVOID
3. **RANDOM_REGION** cho Click (PositionType mới)
4. **Swipe với start+end PointConfig độc lập** (4 combo modes)
5. **DB Migration 18→19** — thêm column cho PointConfig
6. **MotionCondition** — SensorManager accelerometer trigger
7. **ScheduledTimeCondition** — trigger theo giờ HH:mm
8. **DB Migration 19→20** — thêm column cho 2 condition mới
9. **Multi-stroke gesture** — 4 parallel tracks trong 1 GestureDescription
10. **UI: PointConfigDialog** — chọn FIXED point hoặc vẽ RANDOM region
11. **UI: Cập nhật ClickDialog** — thêm RANDOM_REGION option
12. **UI: Cập nhật SwipeDialog** — start/end PointConfig độc lập
13. **UI: 2 condition type mới** trong ConditionPicker

---

## SPRINT 1 — DATA LAYER (Tuần 1)

### Task 1.1 — Tạo PointMode + RandomDistribution + PointConfig

**File tạo mới**: `core/common/actions/src/main/java/com/buzbuz/smartautoclicker/core/common/actions/model/PointConfig.kt`

```kotlin
package com.buzbuz.smartautoclicker.core.common.actions.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

enum class PointMode { FIXED, RANDOM }

enum class RandomDistribution { UNIFORM, GAUSSIAN, EDGE_AVOID }

@Serializable
data class PointConfig(
    val mode: PointMode = PointMode.FIXED,
    val fixedX: Float = 0.5f,
    val fixedY: Float = 0.5f,
    val regionLeft:   Float = 0f,
    val regionTop:    Float = 0f,
    val regionRight:  Float = 1f,
    val regionBottom: Float = 1f,
    val randomSeed: Long? = null,
    val distribution: RandomDistribution = RandomDistribution.UNIFORM,
) {
    val regionWidth  get() = regionRight - regionLeft
    val regionHeight get() = regionBottom - regionTop

    fun isValidRegion() = regionRight > regionLeft && regionBottom > regionTop

    fun center() = when (mode) {
        PointMode.FIXED  -> Pair(fixedX, fixedY)
        PointMode.RANDOM -> Pair((regionLeft + regionRight) / 2f, (regionTop + regionBottom) / 2f)
    }

    fun toJson(): String = json.encodeToString(this)

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun fromJson(s: String): PointConfig = runCatching { json.decodeFromString(s) }.getOrDefault(PointConfig())
    }
}
```

**Lưu ý**: `kotlinx-serialization-json` đã có trong `libs.versions.toml` — không cần thêm dependency.

---

### Task 1.2 — Tạo PointResolver

**File tạo mới**: `core/common/actions/src/main/java/com/buzbuz/smartautoclicker/core/common/actions/gesture/PointResolver.kt`

```kotlin
package com.buzbuz.smartautoclicker.core.common.actions.gesture

import com.buzbuz.smartautoclicker.core.common.actions.model.PointConfig
import com.buzbuz.smartautoclicker.core.common.actions.model.PointMode
import com.buzbuz.smartautoclicker.core.common.actions.model.RandomDistribution
import kotlin.math.*
import kotlin.random.Random

object PointResolver {

    data class ResolvedPoint(val x: Float, val y: Float)

    fun resolve(config: PointConfig, screenWidth: Int, screenHeight: Int): ResolvedPoint {
        return when (config.mode) {
            PointMode.FIXED -> ResolvedPoint(
                x = config.fixedX * screenWidth,
                y = config.fixedY * screenHeight,
            )
            PointMode.RANDOM -> {
                require(config.isValidRegion()) { "Region không hợp lệ" }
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
                        top  + rng.nextFloat() * h,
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
                            top  + (m + rng.nextFloat() * (1f - 2 * m)) * h,
                        )
                    }
                }
                ResolvedPoint(
                    x = rx.coerceIn(0f, screenWidth.toFloat()),
                    y = ry.coerceIn(0f, screenHeight.toFloat()),
                )
            }
        }
    }

    private fun gaussianSample(rng: Random): Float {
        val u1 = rng.nextFloat().coerceAtLeast(1e-7f)
        val u2 = rng.nextFloat()
        return (sqrt(-2.0 * ln(u1.toDouble())) * cos(2.0 * PI * u2)).toFloat()
    }
}
```

---

### Task 1.3 — Mở rộng ActionEntity (DB schema)

**File sửa**: `core/smart/database/src/main/java/com/buzbuz/smartautoclicker/core/database/entity/ActionEntity.kt`

Thêm 3 column vào `ActionEntity` data class (sau các field SWIPE):

```kotlin
// ActionType.CLICK — RANDOM_REGION mode
@ColumnInfo(name = "click_point_config_json") val clickPointConfigJson: String? = null,

// ActionType.SWIPE — PointConfig cho start/end point
@ColumnInfo(name = "swipe_from_point_config_json") val swipeFromPointConfigJson: String? = null,
@ColumnInfo(name = "swipe_to_point_config_json")   val swipeToPointConfigJson: String? = null,
```

**File sửa**: `core/smart/database/src/main/java/com/buzbuz/smartautoclicker/core/database/entity/DatabaseEnums.kt`

Thêm vào `ClickPositionType`:
```kotlin
enum class ClickPositionType {
    USER_SELECTED,
    ON_DETECTED_CONDITION,
    RANDOM_REGION,   // ← THÊM
}
```

---

### Task 1.4 — DB Migration 18 → 19

**File tạo mới**: `core/smart/database/src/main/java/com/buzbuz/smartautoclicker/core/database/migrations/Migration18to19.kt`

```kotlin
package com.buzbuz.smartautoclicker.core.database.migrations

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

val Migration18to19 = object : Migration(18, 19) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE action_table ADD COLUMN click_point_config_json TEXT")
        db.execSQL("ALTER TABLE action_table ADD COLUMN swipe_from_point_config_json TEXT")
        db.execSQL("ALTER TABLE action_table ADD COLUMN swipe_to_point_config_json TEXT")
    }
}
```

**File sửa**: `core/smart/database/src/main/java/com/buzbuz/smartautoclicker/core/database/ClickDatabase.kt`

```kotlin
// Thay CLICK_DATABASE_VERSION = 18 thành:
const val CLICK_DATABASE_VERSION = 19

// Thêm vào danh sách migrations (không dùng AutoMigration vì thêm nullable column):
.addMigrations(
    Migration1to2, Migration2to3, /* ... các migration cũ ... */
    Migration18to19,  // ← THÊM
)
```

> **Lưu ý**: ClickDatabase dùng kết hợp `autoMigrations` + `addMigrations`. Migration 18→19 KHÔNG thể dùng `@AutoMigration` vì cần thêm nullable TEXT column, phải dùng manual migration. Kiểm tra file `di/Hilt.kt` trong `core/smart/database` để thêm migration vào builder.

---

### Task 1.5 — Mở rộng domain model Click

**File sửa**: `core/smart/domain/src/main/java/com/buzbuz/smartautoclicker/core/domain/model/action/Click.kt`

```kotlin
data class Click(
    // ... các field cũ giữ nguyên ...
    val clickPointConfig: PointConfig? = null, // ← THÊM — dùng khi positionType == RANDOM_REGION
) : Action() {

    enum class PositionType {
        USER_SELECTED,
        ON_DETECTED_CONDITION,
        RANDOM_REGION;   // ← THÊM

        fun toEntity(): ClickPositionType = ClickPositionType.valueOf(name)
    }

    override fun isComplete(): Boolean =
        super.isComplete() && pressDuration != null && isPositionValid()

    private fun isPositionValid(): Boolean = when (positionType) {
        PositionType.USER_SELECTED       -> position != null
        PositionType.ON_DETECTED_CONDITION -> true
        PositionType.RANDOM_REGION        -> clickPointConfig != null && clickPointConfig.isValidRegion()
    }
}
```

Import thêm: `import com.buzbuz.smartautoclicker.core.common.actions.model.PointConfig`

---

### Task 1.6 — Mở rộng domain model Swipe

**File sửa**: `core/smart/domain/src/main/java/com/buzbuz/smartautoclicker/core/domain/model/action/Swipe.kt`

```kotlin
data class Swipe(
    // ... các field cũ giữ nguyên (from: Point?, to: Point?) ...
    val fromPointConfig: PointConfig? = null, // ← THÊM
    val toPointConfig:   PointConfig? = null, // ← THÊM
) : Action() {

    override fun isComplete(): Boolean =
        super.isComplete() && swipeDuration != null && hasValidFrom() && hasValidTo()

    private fun hasValidFrom() = from != null || (fromPointConfig != null && fromPointConfig.isValidRegion())
    private fun hasValidTo()   = to   != null || (toPointConfig   != null && toPointConfig.isValidRegion())
}
```

---

### Task 1.7 — Cập nhật ActionEntityMapper (Entity ↔ Domain)

**File sửa**: `core/smart/domain/src/main/java/com/buzbuz/smartautoclicker/core/domain/model/action/mapper/ActionDomainMapper.kt`

Trong hàm map `ActionEntity → Click`, thêm:
```kotlin
clickPointConfig = entity.clickPointConfigJson?.let { PointConfig.fromJson(it) },
```

Trong hàm map `ActionEntity → Swipe`, thêm:
```kotlin
fromPointConfig = entity.swipeFromPointConfigJson?.let { PointConfig.fromJson(it) },
toPointConfig   = entity.swipeToPointConfigJson?.let   { PointConfig.fromJson(it) },
```

**File sửa**: `ActionEntityMapper.kt` (Domain → Entity), thêm:
```kotlin
// Click
clickPointConfigJson = click.clickPointConfig?.toJson(),

// Swipe  
swipeFromPointConfigJson = swipe.fromPointConfig?.toJson(),
swipeToPointConfigJson   = swipe.toPointConfig?.toJson(),
```

Cũng thêm `RANDOM_REGION` mapping trong `ClickPositionType.toEntity()`.

---

### Task 1.8 — Cập nhật ActionExecutor (Engine)

**File sửa**: `core/smart/processing/src/main/java/com/buzbuz/smartautoclicker/core/processing/data/processor/ActionExecutor.kt`

Thêm inject `screenWidth`/`screenHeight` — lấy từ `DetectorEngine` (đã có `scalingManager` hoặc từ `ImageReader`):

```kotlin
// Constructor thêm:
private val screenWidth: Int,
private val screenHeight: Int,
```

Trong `executeClick()`, thêm case RANDOM_REGION:
```kotlin
Click.PositionType.RANDOM_REGION -> {
    val cfg = click.clickPointConfig ?: return
    val resolved = PointResolver.resolve(cfg, screenWidth, screenHeight)
    Path().apply { moveTo(Point(resolved.x.toInt(), resolved.y.toInt()), random) }
}
```

Trong `executeSwipe()`:
```kotlin
private suspend fun executeSwipe(swipe: Swipe) {
    val fromPoint: Point = when {
        swipe.fromPointConfig != null -> {
            val r = PointResolver.resolve(swipe.fromPointConfig, screenWidth, screenHeight)
            Point(r.x.toInt(), r.y.toInt())
        }
        swipe.from != null -> swipe.from
        else -> return
    }
    val toPoint: Point = when {
        swipe.toPointConfig != null -> {
            val r = PointResolver.resolve(swipe.toPointConfig, screenWidth, screenHeight)
            Point(r.x.toInt(), r.y.toInt())
        }
        swipe.to != null -> swipe.to
        else -> return
    }

    val swipeGesture = GestureDescription.Builder().buildSingleStroke(
        path = Path().apply { line(fromPoint, toPoint, random) },
        durationMs = swipe.swipeDuration!!,
        random = random,
    )
    withContext(Dispatchers.Main) { androidExecutor.dispatchGesture(swipeGesture) }
}
```

**Tìm screenWidth/Height**: Xem `ScalingManager.kt` — có `scaledSize` hoặc inject qua `DetectorEngine`.

---

### Task 1.9 — Thêm Multi-Stroke Gesture (4 parallel tracks)

**File sửa**: `core/common/actions/src/main/java/com/buzbuz/smartautoclicker/core/common/actions/gesture/GestureHelpers.kt`

Thêm:
```kotlin
data class StrokeConfig(
    val path: Path,
    val startDelayMs: Long = 0L,
    val durationMs: Long = 300L,
)

fun GestureDescription.Builder.buildMultiStroke(
    strokes: List<StrokeConfig>,
    random: Random? = null,
): GestureDescription {
    strokes.take(4).forEach { stroke ->
        addStroke(
            GestureDescription.StrokeDescription(
                stroke.path,
                stroke.startDelayMs + (random?.nextLong(-5L, 5L) ?: 0L),
                stroke.durationMs  + (random?.nextLong(-10L, 10L) ?: 0L),
            )
        )
    }
    return build()
}
```

> Multi-stroke trong 1 GestureDescription.Builder yêu cầu API 26+ (Android 8.0).  
> `minSdk` của project hiện là bao nhiêu? Kiểm tra `build.gradle.kts` — nếu < 26 thì thêm `@RequiresApi(Build.VERSION_CODES.O)`.

---

## SPRINT 2 — UI LAYER (Tuần 2)

### Task 2.1 — Tạo PointPreviewView (Custom View)

**File tạo mới**: `feature/smart-config/src/main/java/com/buzbuz/smartautoclicker/feature/smart/config/ui/common/views/PointPreviewView.kt`

Custom View extends `View`, hiển thị preview màn hình thu nhỏ:

```kotlin
class PointPreviewView @JvmOverloads constructor(ctx: Context, attrs: AttributeSet? = null) : View(ctx, attrs) {

    enum class Mode { FIXED_POINT, RANDOM_REGION }

    var mode: Mode = Mode.FIXED_POINT
        set(value) { field = value; invalidate() }

    // FIXED mode state
    var fixedXRatio: Float = 0.5f
    var fixedYRatio: Float = 0.5f

    // RANDOM mode state
    var regionLeft:   Float = 0.2f
    var regionTop:    Float = 0.3f
    var regionRight:  Float = 0.8f
    var regionBottom: Float = 0.7f

    var onFixedPointChanged: ((xRatio: Float, yRatio: Float) -> Unit)? = null
    var onRegionChanged: ((left: Float, top: Float, right: Float, bottom: Float) -> Unit)? = null

    private val crosshairPaint = Paint().apply { color = Color.CYAN; strokeWidth = 3f; style = Paint.Style.STROKE }
    private val regionFillPaint = Paint().apply { color = Color.argb(51, 0, 136, 255); style = Paint.Style.FILL }
    private val regionStrokePaint = Paint().apply {
        color = Color.rgb(0, 136, 255); strokeWidth = 3f; style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(20f, 10f), 0f)
    }

    private var dragStart: PointF? = null

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        when (mode) {
            Mode.FIXED_POINT -> drawCrosshair(canvas)
            Mode.RANDOM_REGION -> drawRegion(canvas)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (mode) {
            Mode.FIXED_POINT -> handleFixedPointTouch(event)
            Mode.RANDOM_REGION -> handleRegionDrag(event)
        }
        return true
    }

    private fun drawCrosshair(canvas: Canvas) {
        val x = fixedXRatio * width; val y = fixedYRatio * height
        canvas.drawLine(x - 30f, y, x + 30f, y, crosshairPaint)
        canvas.drawLine(x, y - 30f, x, y + 30f, crosshairPaint)
        canvas.drawCircle(x, y, 8f, crosshairPaint)
    }

    private fun drawRegion(canvas: Canvas) {
        val l = regionLeft * width; val t = regionTop * height
        val r = regionRight * width; val b = regionBottom * height
        canvas.drawRect(l, t, r, b, regionFillPaint)
        canvas.drawRect(l, t, r, b, regionStrokePaint)
    }

    private fun handleFixedPointTouch(event: MotionEvent) {
        if (event.action == MotionEvent.ACTION_DOWN || event.action == MotionEvent.ACTION_MOVE) {
            fixedXRatio = (event.x / width).coerceIn(0f, 1f)
            fixedYRatio = (event.y / height).coerceIn(0f, 1f)
            onFixedPointChanged?.invoke(fixedXRatio, fixedYRatio)
            invalidate()
        }
    }

    private fun handleRegionDrag(event: MotionEvent) {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> dragStart = PointF(event.x / width, event.y / height)
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                val ds = dragStart ?: return
                val ex = (event.x / width).coerceIn(0f, 1f)
                val ey = (event.y / height).coerceIn(0f, 1f)
                regionLeft   = minOf(ds.x, ex); regionTop    = minOf(ds.y, ey)
                regionRight  = maxOf(ds.x, ex); regionBottom = maxOf(ds.y, ey)
                if (event.action == MotionEvent.ACTION_UP) onRegionChanged?.invoke(regionLeft, regionTop, regionRight, regionBottom)
                invalidate()
            }
        }
    }
}
```

---

### Task 2.2 — Tạo PointConfigDialog

**File tạo mới**: `feature/smart-config/src/main/java/com/buzbuz/smartautoclicker/feature/smart/config/ui/action/pointconfig/PointConfigDialog.kt`

Theo pattern `OverlayDialog` như `ClickDialog.kt` và `SwipeDialog.kt` hiện có:

Layout XML (`dialog_config_point_config.xml`):
- `MaterialButtonToggleGroup`: "Cố định" | "Ngẫu nhiên"
- `PointPreviewView` (tỷ lệ 9:19.5)
- `TextView` hiển thị tọa độ/kích thước realtime
- `RadioGroup` phân phối (chỉ hiện khi RANDOM): Đều | Tự nhiên | Tránh mép
- `Button` "Nhập px thủ công" → `ManualRegionInputDialog`
- Nút Save / Dismiss trên top bar

ViewModel `PointConfigViewModel`:
- `uiState: StateFlow<PointConfigUiState>`
- `setMode(mode: PointMode)`
- `setFixedPoint(xRatio: Float, yRatio: Float)`
- `setRegion(left, top, right, bottom: Float)`
- `setDistribution(distribution: RandomDistribution)`
- `getPointConfig(): PointConfig`

Callback:
```kotlin
interface OnPointConfigCompleteListener {
    fun onSaved(config: PointConfig, tag: String)
    fun onDismissed()
}
```

---

### Task 2.3 — Cập nhật ClickDialog + ClickViewModel

**File sửa**: `feature/smart-config/src/main/java/com/buzbuz/smartautoclicker/feature/smart/config/ui/action/click/ClickDialog.kt`

Trong layout `dialog_config_action_click.xml`, thêm radio option thứ 3:
- "Ngẫu nhiên vùng" với icon region

Trong ClickDialog:
```kotlin
// Thêm xử lý RANDOM_REGION radio button
R.id.radio_random_region -> {
    viewModel.setPositionType(Click.PositionType.RANDOM_REGION)
    showPointConfigButton(true)
}
```

Nút "Cấu hình vùng" → mở `PointConfigDialog` với tag `"clickTarget"`:
```kotlin
private fun showPointConfigDialog() {
    overlayManager.navigateTo(
        context = context,
        newOverlay = PointConfigDialog(
            initialConfig = viewModel.getClickPointConfig(),
            listener = object : OnPointConfigCompleteListener {
                override fun onSaved(config: PointConfig, tag: String) {
                    viewModel.setClickPointConfig(config)
                }
                override fun onDismissed() {}
            }
        )
    )
}
```

**ClickViewModel** thêm:
```kotlin
fun setClickPointConfig(config: PointConfig) { /* update EditionRepository */ }
fun getClickPointConfig(): PointConfig = /* lấy từ edited click */ PointConfig()
```

---

### Task 2.4 — Cập nhật SwipeDialog + SwipeViewModel

**File sửa**: `feature/smart-config/src/main/java/com/buzbuz/smartautoclicker/feature/smart/config/ui/action/swipe/SwipeDialog.kt`

Thay 2 section "From X/Y" và "To X/Y" cũ:

Giữ lại nút "Select on Screen" hiện có, THÊM toggle Mode:
```
[Cố định ↔ Ngẫu nhiên] cho Điểm bắt đầu
[Cố định ↔ Ngẫu nhiên] cho Điểm kết thúc
```

Khi mode = Ngẫu nhiên → ẩn ô tọa độ, hiện nút "Cấu hình vùng" → mở `PointConfigDialog`.

Thêm `SwipeComboLabel` TextView hiển thị combo:
```kotlin
private fun updateSwipeComboLabel(fromMode: PointMode, toMode: PointMode) {
    val text = when {
        fromMode == FIXED  && toMode == FIXED  -> "Swipe cổ điển (cố định → cố định)"
        fromMode == FIXED  && toMode == RANDOM -> "Tỏa ra nhiều hướng (cố định → ngẫu nhiên)"
        fromMode == RANDOM && toMode == FIXED  -> "Hội tụ về 1 đích (ngẫu nhiên → cố định)"
        else -> "Tự nhiên nhất (ngẫu nhiên → ngẫu nhiên)"
    }
    viewBinding.textSwipeCombo.text = text
}
```

---

## SPRINT 3 — NEW CONDITIONS (Tuần 2-3)

### Task 3.1 — Thêm MotionCondition domain model

**File sửa**: `core/smart/domain/src/main/java/com/buzbuz/smartautoclicker/core/domain/model/condition/TriggerCondition.kt`

```kotlin
enum class MotionAxis { X, Y, Z, ANY }

data class OnMotionDetected(
    override val id: Identifier,
    override val eventId: Identifier,
    override val name: String,
    val threshold: Float = 2.0f,   // m/s²
    val axis: MotionAxis = MotionAxis.ANY,
) : TriggerCondition() {
    override fun isComplete(): Boolean = super.isComplete() && threshold > 0f
    override fun hashCodeNoIds(): Int = super.hashCodeNoIds() + threshold.hashCode() + axis.hashCode()
}
```

**File sửa**: `DatabaseEnums.kt` — thêm `ON_MOTION_DETECTED` vào `ConditionType`.

**File sửa**: `ConditionEntity.kt` — thêm 2 column nullable:
```kotlin
@ColumnInfo(name = "motion_threshold") val motionThreshold: Float? = null,
@ColumnInfo(name = "motion_axis")      val motionAxis: String? = null,
```

---

### Task 3.2 — Thêm ScheduledTimeCondition

**File sửa**: `TriggerCondition.kt` — thêm:

```kotlin
data class OnScheduledTimeReached(
    override val id: Identifier,
    override val eventId: Identifier,
    override val name: String,
    val scheduledTime: String,   // "HH:mm" format, 24h
) : TriggerCondition() {
    override fun isComplete(): Boolean = super.isComplete() && scheduledTime.matches(Regex("\\d{2}:\\d{2}"))
    override fun hashCodeNoIds(): Int = super.hashCodeNoIds() + scheduledTime.hashCode()
}
```

**File sửa**: `DatabaseEnums.kt` — thêm `ON_SCHEDULED_TIME` vào `ConditionType`.

**File sửa**: `ConditionEntity.kt` — thêm:
```kotlin
@ColumnInfo(name = "scheduled_time") val scheduledTime: String? = null,
```

---

### Task 3.3 — DB Migration 19 → 20

**File tạo mới**: `Migration19to20.kt`

```kotlin
val Migration19to20 = object : Migration(19, 20) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE condition_table ADD COLUMN motion_threshold REAL")
        db.execSQL("ALTER TABLE condition_table ADD COLUMN motion_axis TEXT")
        db.execSQL("ALTER TABLE condition_table ADD COLUMN scheduled_time TEXT")
    }
}
```

Bump `CLICK_DATABASE_VERSION = 20`, đăng ký migration.

---

### Task 3.4 — Cập nhật ConditionMapper

**File sửa**: `ConditionMapper.kt` (hoặc `ConditionDomainMapper.kt`)

```kotlin
// Entity → Domain
ConditionType.ON_MOTION_DETECTED -> TriggerCondition.OnMotionDetected(
    id = ..., eventId = ..., name = entity.name,
    threshold = entity.motionThreshold ?: 2.0f,
    axis = entity.motionAxis?.let { MotionAxis.valueOf(it) } ?: MotionAxis.ANY,
)

ConditionType.ON_SCHEDULED_TIME -> TriggerCondition.OnScheduledTimeReached(
    id = ..., eventId = ..., name = entity.name,
    scheduledTime = entity.scheduledTime ?: "00:00",
)
```

---

### Task 3.5 — Implement MotionConditionEvaluator

**File tạo mới**: `core/smart/processing/src/main/java/com/buzbuz/smartautoclicker/core/processing/data/processor/MotionSensor.kt`

```kotlin
class MotionSensor(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var accelX = 0f; private var accelY = 0f; private var accelZ = 0f

    fun start() {
        val sensor = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) ?: return
        sensorManager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
    }

    fun stop() = sensorManager.unregisterListener(this)

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            accelX = event.values[0]; accelY = event.values[1]; accelZ = event.values[2]
        }
    }

    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}

    fun evaluate(condition: OnMotionDetected): Boolean {
        val value = when (condition.axis) {
            MotionAxis.X   -> abs(accelX)
            MotionAxis.Y   -> abs(accelY)
            MotionAxis.Z   -> abs(accelZ)
            MotionAxis.ANY -> sqrt(accelX*accelX + accelY*accelY + accelZ*accelZ)
        }
        return value >= condition.threshold
    }
}
```

**File sửa**: `ConditionsVerifier.kt` — inject `MotionSensor`, thêm case:
```kotlin
is TriggerCondition.OnMotionDetected -> motionSensor.evaluate(condition)
is TriggerCondition.OnScheduledTimeReached -> evaluateScheduledTime(condition)
```

`evaluateScheduledTime`:
```kotlin
private fun evaluateScheduledTime(c: OnScheduledTimeReached): Boolean {
    val now = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
    return now == c.scheduledTime && !firedThisMinute.contains(c.id.databaseId)
        .also { if (it) firedThisMinute.add(c.id.databaseId) } // chống trigger nhiều lần/phút
}
```

---

### Task 3.6 — UI: Thêm Motion + ScheduledTime vào ConditionPicker

**Thư mục**: `feature/smart-config/src/main/java/com/buzbuz/smartautoclicker/feature/smart/config/ui/condition/trigger/`

Xem pattern của `OnTimerReached` UI (đã có) → tạo tương tự:

1. `MotionConditionDialog.kt` + `MotionConditionViewModel.kt`
   - Slider threshold (0.5 → 15.0 m/s²)
   - RadioGroup axis: X / Y / Z / Bất kỳ
   - Text mô tả: "Trigger khi gia tốc trên trục X vượt 3.0 m/s²"

2. `ScheduledTimeDialog.kt` + `ScheduledTimeViewModel.kt`
   - `TimePicker` (24h format)
   - Text preview: "Sẽ trigger lúc 08:30 mỗi ngày"

3. Thêm 2 option mới vào `TriggerConditionTypeSelectionDialog` (nếu có) hoặc menu chọn condition type.

---

## SPRINT 4 — PRIORITY SYSTEM (Tuần 3)

> **Lưu ý**: `EventEntity` đã có field `priority` (dùng cho thứ tự check trong scenario — thấp = check trước).  
> Tính năng mới là **stop/resume event** khi event ưu tiên cao trigger.

### Task 4.1 — Thêm stopEventIds + resumeAfterStop vào EventEntity

**File sửa**: `EventEntity.kt` — thêm:
```kotlin
@ColumnInfo(name = "stop_event_ids_json", defaultValue = "[]") val stopEventIdsJson: String = "[]",
@ColumnInfo(name = "resume_after_stop", defaultValue = "1")    val resumeAfterStop: Boolean = true,
```

**DB Migration 20 → 21**:
```sql
ALTER TABLE event_table ADD COLUMN stop_event_ids_json TEXT NOT NULL DEFAULT '[]';
ALTER TABLE event_table ADD COLUMN resume_after_stop INTEGER NOT NULL DEFAULT 1;
```

---

### Task 4.2 — Mở rộng Event domain model

**File sửa**: `core/smart/domain/src/main/java/com/buzbuz/smartautoclicker/core/domain/model/event/Event.kt`

```kotlin
// Thêm vào ImageEvent và TriggerEvent:
val stopEventIds: List<Identifier> = emptyList(),
val resumeAfterStop: Boolean = true,
```

Cập nhật `EventMapper.kt` tương ứng.

---

### Task 4.3 — Implement stop/resume trong ScenarioProcessor

**File sửa**: `core/smart/processing/src/main/java/com/buzbuz/smartautoclicker/core/processing/data/processor/ScenarioProcessor.kt`

Sau khi event conditions thỏa mãn và trước khi execute actions:
```kotlin
// Stop các event trong stopEventIds
event.stopEventIds.forEach { stopId ->
    processingState.disableEvent(stopId.databaseId)
}

// Execute actions
executeActions(event, conditionsResults)

// Resume nếu cấu hình
if (event.resumeAfterStop) {
    event.stopEventIds.forEach { stopId ->
        processingState.enableEvent(stopId.databaseId)
    }
}
```

`ProcessingState.disableEvent` / `enableEvent` đã có sẵn trong `EventsState.kt`.

---

### Task 4.4 — UI: StopEvents Selector trong EventEditor

**Tìm**: Event editor UI trong `feature/smart-config/src/main/java/com/buzbuz/smartautoclicker/feature/smart/config/ui/event/`

Thêm section "Dừng events khác" với:
- Multi-select bottom sheet (danh sách events trong cùng scenario)
- Toggle "Khôi phục sau khi xong"
- Cảnh báo conflict nếu A stop B và B stop A

---

## SPRINT 5 — BUILD CONFIG & POLISH (Tuần 4)

### Task 5.1 — Kiểm tra Build Config

**File**: `smartautoclicker/build.gradle.kts`

Đảm bảo:
```kotlin
android {
    defaultConfig { minSdk = 26 }  // Cần cho multi-stroke gesture API 26+

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    splits {
        abi {
            isEnable = true
            reset()
            include("arm64-v8a", "armeabi-v7a")
            isUniversalApk = false  // Giảm APK size ~50%
        }
    }
}
```

**File**: `proguard-rules.pro` — đảm bảo giữ:
```proguard
-keep class com.buzbuz.smartautoclicker.core.database.entity.** { *; }
-keep class com.buzbuz.smartautoclicker.core.common.actions.model.** { *; }
-keepclassmembers @kotlinx.serialization.Serializable class ** { *; }
```

---

### Task 5.2 — Kiểm tra Manifest

**File**: `smartautoclicker/src/main/AndroidManifest.xml`

Đảm bảo có:
```xml
<uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PROJECTION"/>
<!-- Android 14+ yêu cầu -->

<service android:name=".SmartAutoClickerService"
    android:foregroundServiceType="mediaProjection"
    .../>
```

---

## DEPENDENCY GRAPH — Thứ Tự Build

```
Task 1.1 (PointConfig)
  └─► 1.2 (PointResolver)
  └─► 1.3 (ActionEntity schema)
        └─► 1.4 (Migration 18→19)
              └─► 1.5 (Click domain)
              └─► 1.6 (Swipe domain)
                    └─► 1.7 (Mapper)
                          └─► 1.8 (ActionExecutor)
                                └─► 2.3 (ClickDialog)
                                └─► 2.4 (SwipeDialog)
Task 2.1 (PointPreviewView)
  └─► 2.2 (PointConfigDialog)
        └─► 2.3, 2.4

Task 3.1 (MotionCondition domain)
  └─► 3.3 (Migration 19→20)
Task 3.2 (ScheduledTime domain)
  └─► 3.3
        └─► 3.4 (ConditionMapper)
              └─► 3.5 (MotionSensor evaluator)
                    └─► 3.6 (UI Condition dialogs)

Task 4.1 (stopEventIds DB)
  └─► 4.2 (Event domain)
        └─► 4.3 (ScenarioProcessor)
              └─► 4.4 (UI Event editor)

Task 1.9 (Multi-stroke) — độc lập, có thể làm song song
Task 5.1, 5.2 — cuối cùng
```

---

## CHECKLIST TRƯỚC KHI BUILD APK

```
Data Layer
[ ] PointConfig serialize/deserialize round-trip test
[ ] DB migration 18→19: build thành công, existing data không mất
[ ] DB migration 19→20: build thành công
[ ] DB migration 20→21: build thành công
[ ] Click RANDOM_REGION mapper: toEntity() ↔ fromEntity() đúng
[ ] Swipe fromPointConfig/toPointConfig mapper đúng

Engine Layer
[ ] PointResolver.UNIFORM: điểm nằm trong vùng (test 1000 lần)
[ ] PointResolver.GAUSSIAN: phân phối tập trung giữa
[ ] PointResolver.EDGE_AVOID: không sát 5% cạnh
[ ] ActionExecutor Click RANDOM_REGION: không crash khi config null
[ ] ActionExecutor Swipe PointConfig: fallback đúng về from/to cũ
[ ] MotionSensor: register/unregister lifecycle đúng

UI Layer
[ ] PointPreviewView: touch FIXED hoạt động, drag RANDOM hoạt động
[ ] PointConfigDialog: save/dismiss callback đúng
[ ] ClickDialog: 3 radio options, RANDOM_REGION show/hide đúng
[ ] SwipeDialog: combo label cập nhật đúng khi đổi mode
[ ] ManualRegionInputDialog: validate input, convert px → ratio đúng

Build
[ ] ./gradlew assembleRelease thành công
[ ] APK size arm64-v8a < 15MB (nếu dùng OpenCV < 20MB)
[ ] Install trên API 26 (Android 8.0) — không crash
[ ] Install trên API 34 (Android 14) — không crash
[ ] Backward compat: scenario cũ load bình thường sau migration
```

---

## GHI CHÚ QUAN TRỌNG

### 1. Naming Convention
Dùng **`com.buzbuz.smartautoclicker`** — **KHÔNG** đổi package name để tránh break Accessibility Service declaration.

### 2. DB Migration Pattern
Project dùng cả `autoMigrations` (đơn giản) và manual `Migration` object. Với các column mới nullable → dùng manual migration.

File migration đặt tại: `core/smart/database/src/main/java/com/buzbuz/smartautoclicker/core/database/migrations/`

### 3. OverlayDialog Pattern
Mọi UI dialog đều extends `OverlayDialog` từ `core/common/overlays`. Tham khảo `ClickDialog.kt` để copy pattern:
- ViewModel inject qua `entryPoint`
- Layout binding qua `inflate`
- Navigate sang dialog con qua `overlayManager.navigateTo()`

### 4. PointConfig lưu trong DB
Dùng JSON string (kotlinx.serialization) thay vì multiple columns — đơn giản, extendable. Pattern này đã được dùng trong `waypointsJson` theo plan.

### 5. Screen Dimensions trong ActionExecutor
`ScalingManager` có `scaledSize: Size` — nhưng đây là kích thước ảnh scaled, không phải màn hình thật.  
Nên lấy từ `WindowManager` hoặc `DisplayMetrics`:
```kotlin
val dm = context.resources.displayMetrics
val screenWidth = dm.widthPixels
val screenHeight = dm.heightPixels
```

### 6. minSdk Check
Multi-stroke GestureDescription.Builder yêu cầu API 26. Kiểm tra `defaultConfig.minSdk` trong `build.gradle.kts`. Nếu minSdk < 26 → thêm `@RequiresApi(26)` và runtime check khi dispatch multi-stroke.

---

*Plan tạo ngày 14/05/2026 — dựa trên AutoSmart_Clicker_Plan.md + phân tích repo Smart Auto Clicker v3.5.0*
