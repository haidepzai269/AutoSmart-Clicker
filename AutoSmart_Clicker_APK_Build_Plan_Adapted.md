# AutoSmart Clicker - APK Build Plan (Repo-Adapted)

> Tai lieu nay chuyen hoa `AutoSmart_Clicker_Plan.md` thanh ke hoach xay APK thuc te dua tren repo hien co `Klick'r / SmartAutoClicker`, uu tien ra duoc APK on dinh truoc, sau do moi mo rong tinh nang.

---

## 1. Muc tieu

### 1.1 Muc tieu san pham

Xay dung va dong goi mot ban APK Android co kha nang:

- Tu dong click/swap khong can root.
- Hoat dong qua `AccessibilityService`.
- Ho tro screen capture qua `MediaProjection`.
- Co smart scenario dua tren image detection.
- Co dumb/regular mode de chay auto click co ban.
- Co the sideload va cai truc tiep bang APK.

### 1.2 Muc tieu ky thuat

- Tan dung toi da repo hien co, khong rewrite greenfield.
- Giu pipeline build/release don gian, co the lap lai.
- Uu tien build APK `F_DROID/release` truoc.
- Chi them nhung phan thieu so voi `AutoSmart_Clicker_Plan.md`.

### 1.3 Muc tieu roadmap

- Phase 1: build duoc APK baseline.
- Phase 2: chinh ten app, package, signing, release flow.
- Phase 3: bo sung gap tinh nang theo plan goc.
- Phase 4: hardening, smoke test, release.

---

## 2. Nguyen tac thuc hien

- Khong xay app moi tu dau.
- Khong dua Compose vao critical path cua MVP.
- Khong refactor rong neu khong giup build APK nhanh va on dinh hon.
- Moi thay doi lien quan build phai co cach verify bang lenh Gradle hoac ket qua artifact ro rang.
- Uu tien huong `sideload APK` truoc `Play Store`.

---

## 3. Hien trang repo da xac minh

## 3.1 Build system

- Repo la Android multi-module.
- App module hien tai la `:smartautoclicker`.
- Build logic dung convention plugins rieng trong `build-logic`.
- Co `F_DROID` va `PLAY_STORE` flavors.
- `smartautoclicker/build.gradle.kts` da co Hilt, obfuscation, signing config, release build setup.

## 3.2 Runtime va core engine

- Da co `AccessibilityService` trong `SmartAutoClickerService.kt`.
- Da co `MediaProjection` va `ImageReader`.
- Da co smart detection engine trong `core:smart:processing`.
- Da co OpenCV/native detection trong `core:smart:detection`.
- Da co dumb mode engine trong `core:dumb`.

## 3.3 Data va feature

- Da co Room database cho `Scenario`, `Event`, `Condition`, `Action`.
- Da co import/export backup.
- Da co debug/report modules.
- Da co wake lock/keep screen on support.
- Da co UI config cho click, swipe, image condition, timer/counter/broadcast trigger.

## 3.4 Blocker moi truong build

- Gradle wrapper yeu cau JVM 17 tro len.
- Moi truong hien tai dang chay Java 8.
- Day la blocker so 1 can giai quyet truoc khi build APK.

---

## 4. Doi chieu voi `AutoSmart_Clicker_Plan.md`

## 4.1 Phan da co san trong repo

- Accessibility service skeleton.
- Foreground service flow.
- Overlay + Accessibility + MediaProjection permission flow.
- Room database va data model co ban.
- Click gesture.
- Swipe gesture single track.
- Image condition.
- Timer trigger.
- Event/condition/action editor UI.
- Export/import.
- Debug/reporting.
- Release build infrastructure co ban.

## 4.2 Phan khac voi plan goc

- Plan goc dinh huong `Jetpack Compose`, repo hien tai chu yeu dung `ViewBinding`, Fragment, Overlay dialog.
- Plan goc mang huong greenfield `Project/Event/GestureTrack/Condition`, repo hien tai da co `Scenario/Event/Action/Condition`.
- Plan goc dat nang 4 parallel tracks; repo hien tai chu yeu la single-stroke click/swipe executor.

## 4.3 Phan chua thay trong repo va co the thanh task moi

- Point mode ro rang theo huong `FIXED | RANDOM | REGION`.
- 4 parallel gesture tracks dung nghia.
- Motion condition dua tren sensor.
- Compose UI migration neu van muon dat theo plan goc.

## 4.4 Mau thuan can chot som

- `AutoSmart_Clicker_Plan.md` ghi Android 7.0+ API 24.
- Cung file do lai ghi 4-track parallel can `minSdk 26`.
- Repo hien tai dang de `androidMinSdk = 24`.

### Quy tac xu ly

- Giu `minSdk 24` cho baseline APK.
- Neu 4-track parallel la bat buoc cho MVP thi tao task rieng de nang `minSdk` len 26 va danh gia tac dong.
- Neu 4-track khong bat buoc ngay, de no thanh milestone sau khi da co APK baseline.

---

## 5. Chien luoc build APK de xuat

## 5.1 Chien luoc tong

Su dung repo hien co lam nen tang chinh, sau do:

1. Khoi thong moi truong build.
2. Build duoc APK baseline khong doi nhieu logic.
3. Cat bo va thu gon nhung phan khong can cho ban APK sideload.
4. Bo sung cac gap tinh nang quan trong theo `AutoSmart_Clicker_Plan.md`.
5. Chot release pipeline on dinh.

## 5.2 Muc tieu artifact

### Artifact uu tien so 1

- `F_DROID release APK`
- Muc dich: cai truc tiep, test nhanh, it rang buoc Play Store

### Artifact uu tien so 2

- `PLAY_STORE release APK/AAB`
- Chi lam sau khi baseline sideload da on dinh

---

## 6. Mapping giua plan goc va repo hien co

| Tieu chi plan goc | Repo hien co | Huong xu ly |
|---|---|---|
| App module `app/` | `:smartautoclicker` | Giu nguyen app module hien co |
| Compose UI | ViewBinding/Fragment/overlay | Hoan Compose MVP, co the migrate sau |
| Project/Event/GestureTrack/Condition | Scenario/Event/Action/Condition | Mapping va giu model hien co |
| AccessibilityService | Da co | Giu nguyen |
| MediaProjection | Da co | Giu nguyen |
| Room DB | Da co | Giu nguyen, mo rong neu can |
| Pixel diff | Chua thay ro duong fallback Kotlin | Co the them sau neu can APK gon hon |
| OpenCV template matching | Da co | Tan dung |
| Dumb mode | Da co | Giu nguyen lam regular mode |
| Export/Import | Da co backup module | Giu nguyen |
| Log viewer/debug | Da co debug modules | Giu nguyen |
| 4 parallel tracks | Chua thay hoan chinh | Tach thanh phase rieng |

---

## 7. Build plan chi tiet theo phase

## Phase 0 - Khoi thong moi truong build

### Muc tieu

Lam cho repo build duoc bang Gradle tren may dev.

### Cong viec

- Cai JDK 17 hoac JDK 21.
- Set `JAVA_HOME`.
- Dam bao `java -version` ra 17+.
- Dam bao `gradlew.bat` dung dung JVM moi.
- Kiem tra Android SDK/NDK theo repo.

### Verification gate

- `java -version`
- `.\gradlew.bat --version`
- `.\gradlew.bat projects`

### Done when

- Gradle khong con fail vi JVM 8.

---

## Phase 1 - Xac nhan baseline build co the sinh APK

### Muc tieu

Xac nhan repo hien co build duoc artifact ma chua sua logic nghiep vu.

### Cong viec

- Chay app flavor uu tien `F_DROID`.
- Xac dinh task assemble release/dubug thuc te.
- Liet ke dependency hoac signing blocker neu co.
- Xac dinh output path artifact.

### Verification gate

- `.\gradlew.bat :smartautoclicker:assembleF_DroidDebug`
- `.\gradlew.bat :smartautoclicker:assembleF_DroidRelease`

### Done when

- Lay duoc it nhat 1 APK installable tu repo goc.

---

## Phase 2 - Chot huong APK sideload

### Muc tieu

Bien repo nay thanh mot APK co ten, package, signing va branding phu hop voi ban dong goi cua ban.

### Cong viec

- Doi ten app hien thi.
- Chot application id/package id neu can fork san pham.
- Chot icon, banner, app label.
- Xem lai keystore release.
- Chot release naming convention cho APK.

### Files du kien dong vao

- `smartautoclicker/build.gradle.kts`
- `smartautoclicker/src/main/AndroidManifest.xml`
- `smartautoclicker/src/main/res/values/strings.xml`
- icon/mipmap assets
- signing/build parameter config neu can

### Verification gate

- Build lai APK release.
- Cai APK tren thiet bi.
- Xac nhan ten app, icon, package, launch duoc.

### Done when

- Ban co APK mang thuong hieu mong muon, co the cai truc tiep.

---

## Phase 3 - Cat scope va giu nhung gi phuc vu APK

### Muc tieu

Rut gon nhung module khong can thiet cho ban dong goi dau tien, nhung khong pha build.

### Cong viec

- Danh gia co can `feature:revenue`, `feature:review`, `feature:tutorial` khong.
- Neu khong can, vo hieu hoa an toan theo flavor hoac config.
- Giu `backup`, `notifications`, `smart-config`, `core` can thiet.

### Nguyen tac

- Khong xoa module vo toi va.
- Uu tien feature flag/flavor gating hon la refactor rong.

### Verification gate

- APK build lai thanh cong.
- Luong start scenario van hoat dong.

### Done when

- APK gon hon, it phu thuoc hon, van chay on dinh.

---

## Phase 4 - Mapping tinh nang MVP theo plan goc

### Muc tieu

Dat bo tinh nang gan voi `AutoSmart_Clicker_Plan.md` nhung dua tren codebase hien tai.

### Nhung muc giu nguyen tu repo

- Smart image detection bang OpenCV/native detector.
- Dumb mode de auto click co ban.
- Condition editor va action editor hien co.

### Nhung muc can lam them neu thieu

#### 4.1 Point mode

- Them kha nang click/swipe theo:
  - fixed point
  - random point trong vung
  - offset hoac region-based config neu can

#### 4.2 Gesture config nang cao

- Swipe config ro hon cho start/end selection.
- Long press UX neu hien tai chua du tot.
- Validation toa do, kich thuoc, duration.

#### 4.3 Condition gaps

- Motion condition bang `SensorManager` neu thuc su can theo plan.
- Fallback pure Kotlin processor neu uu tien APK size va muon giam phu thuoc native.

#### 4.4 Event scheduling gap

- Xem co can nang cap priority scheduler hay khong.
- Kiem tra pause/resume/enable-disable event da dap ung den dau.

### Verification gate

- Unit test/module test neu co.
- Smoke test scenario tren may that.

### Done when

- Ban APK dap ung bo tieu chi MVP ban chap nhan.

---

## Phase 5 - Quyet dinh ve 4 parallel gesture tracks

### Muc tieu

Xu ly dung muc tieu "4 parallel tracks" trong plan ma khong lam tre baseline APK.

### Lua chon A - Defer

- Giu single-stroke engine cho MVP.
- Dua 4-track thanh phase sau.

### Lua chon B - Implement that su

- Thiet ke lai gesture builder de ho tro nhieu stroke trong mot gesture.
- Danh gia lai minSdk.
- Test API 24/25 fallback neu van giu minSdk 24.
- Neu can, nang minSdk len 26 va chap nhan doi target deployment.

### Khuyen nghi

- Khong dua 4-track vao critical path cua APK dau tien.

### Done when

- Co quyet dinh ky thuat ro rang, khong de mo ho trong backlog.

---

## Phase 6 - Release hardening

### Muc tieu

Dam bao APK dung duoc trong dieu kien gan thuc te.

### Cong viec

- Kiem tra rotation/orientation change.
- Kiem tra projection lost.
- Kiem tra screen off / keep screen on / wake lock.
- Kiem tra service restart.
- Kiem tra overlay permission flow.
- Kiem tra backup export/import.
- Kiem tra smart scenario va dumb scenario.

### Verification gate

- Smoke test tren thiet bi that.
- It nhat cac API muc tieu:
  - API 24 hoac 26
  - API 30
  - API 34+

### Done when

- APK dung duoc trong cac case co rui ro cao nhat.

---

## Phase 7 - Dong goi va xuat APK cuoi

### Muc tieu

Co quy trinh lap lai de xuat APK release.

### Cong viec

- Chot lenh build cuoi cung.
- Chot artifact naming.
- Kiem tra signing.
- Ghi ro thu muc output.
- Ghi ro cach cai tren thiet bi.

### Verification gate

- Build release thanh cong.
- APK cai duoc.
- App mo len duoc.
- Start scenario chay duoc.

### Done when

- Co 1 quy trinh release co the lap lai ma khong can doan.

---

## 8. Thu tu uu tien thuc thi

### Uu tien P0

- Phase 0
- Phase 1
- Phase 2

### Uu tien P1

- Phase 3
- Phase 6
- Phase 7

### Uu tien P2

- Phase 4 phan gap tinh nang
- Phase 5 neu can 4 parallel tracks

---

## 9. Backlog task cu the

## Task group A - Build unblock

- [ ] Cai JDK 17/21
- [ ] Set `JAVA_HOME`
- [ ] Verify `java -version`
- [ ] Verify `gradlew --version`
- [ ] Verify `gradlew projects`

## Task group B - Baseline APK

- [ ] Build debug flavor uu tien
- [ ] Build release flavor uu tien
- [ ] Xac dinh signing blocker
- [ ] Xac dinh output APK path
- [ ] Cai APK baseline len may test

## Task group C - Branding va release identity

- [ ] Doi ten app
- [ ] Chot icon
- [ ] Chot package id
- [ ] Chot keystore release
- [ ] Chot version naming

## Task group D - Feature gap closure

- [ ] Ra soat point mode cho click/swipe
- [ ] Ra soat randomization theo vung
- [ ] Ra soat motion condition
- [ ] Ra soat fallback Kotlin detector
- [ ] Ra soat 4-track gesture co bat buoc hay khong

## Task group E - Hardening

- [ ] Test permission flow
- [ ] Test projection lost
- [ ] Test wake lock
- [ ] Test rotation
- [ ] Test smart scenario
- [ ] Test dumb scenario
- [ ] Test backup import/export

## Task group F - Final export

- [ ] Build final APK
- [ ] Xac nhan install
- [ ] Xac nhan launch
- [ ] Xac nhan scenario run
- [ ] Dong goi release notes/noi dung phat hanh

---

## 10. Nhan dinh ve Compose

`AutoSmart_Clicker_Plan.md` dat trong tam vao Compose, nhung repo hien tai da co kha nhieu UI config san sang va dang phuc vu dung use case.

### Khuyen nghi

- Khong rewrite sang Compose truoc khi co APK baseline.
- Neu can Compose:
  - migrate tu man hinh cau hinh scenario moi
  - giu engine/domain/build system nguyen
  - lam theo tung feature, khong dong vao toan app mot luc

### Ket luan

Compose nen la `phase sau`, khong phai `build blocker`.

---

## 11. Nhan dinh ve APK size

Plan goc muon APK gon. Repo hien tai co OpenCV/native detection, nen APK co the lon hon huong pure Kotlin.

### Chien luoc thuc te

- Giu OpenCV cho baseline neu no giup detection on dinh.
- Sau khi co APK chay duoc, moi toi uu:
  - ABI split
  - shrink resources
  - minify
  - loai bo feature khong can
  - can nhac fallback pure Kotlin cho use case don gian

### Ket luan

Uu tien `APK chay duoc` truoc, `APK nho hon` sau.

---

## 12. Rui ro va cach xu ly

| Rui ro | Anh huong | Cach xu ly |
|---|---|---|
| Java 8 lam Gradle khong chay | Chan toan bo build | Nang JDK len 17/21 truoc |
| Signing config release thieu | Khong xuat duoc release APK | Chot keystore som |
| Repo phu thuoc Play/revenue | Build phuc tap hon | Uu tien flavor sideload/F_DROID |
| 4-track gesture can doi minSdk | Tang scope va mat thiet bi ho tro | Defer hoac tach thanh phase rieng |
| OpenCV lam APK to | Tang size artifact | Tinh sau khi baseline build xong |
| Rewrite UI sang Compose qua som | Tre release APK | Hoan Compose MVP |
| Cat module qua tay | Gay vo build/runtime | Cat theo flavor/flag, verify tung buoc |

---

## 13. Dinh nghia "Done" cho ban APK dau tien

Ban APK dau tien duoc xem la dat khi:

- Build release thanh cong tu repo nay.
- APK cai duoc tren may Android.
- App mo len duoc.
- Permission flow hoat dong.
- AccessibilityService bat duoc.
- MediaProjection xin duoc.
- Chay duoc it nhat:
  - 1 dumb scenario
  - 1 smart scenario dua tren image detection
- Backup export/import khong vo.

---

## 14. Detailed feature backlog

Detailed feature backlog source: `FEATURE_IMPLEMENTATION_BACKLOG.md` (renamed from `IMPLEMENTATION_PLAN.md`), to be executed only after Phase 0-2 pass.

---

## 15. De xuat thuc thi tiep theo

### Buoc 1

Khoi thong moi truong build va build baseline APK.

### Buoc 2

Sau khi build baseline thanh cong, moi quyet:

- doi ten app
- doi icon
- doi package
- cat feature khong can

### Buoc 3

Chi sau do moi build them gap tinh nang theo plan goc.

---

## 16. Quy tac ra quyet dinh trong qua trinh lam

Neu co xung dot giua `AutoSmart_Clicker_Plan.md` va repo hien co, uu tien:

1. Build duoc APK that su.
2. Giu engine/domain hien co neu no da dap ung use case.
3. Chi them phan thieu co gia tri truc tiep cho ban APK.
4. Khong rewrite kien truc neu chua co artifact baseline.

---

*Tai lieu nay la ban adapt theo repo hien co, muc tieu la dua ke hoach goc ve mot lo trinh co the build APK that su.*
