# AutoSmart Clicker — Hướng dẫn sử dụng

Hướng dẫn cho hai tính năng riêng của bản này so với Klick'r gốc:

1. **Random zone** — click/vuốt ngẫu nhiên trong một vùng, thay vì luôn đúng một điểm.
2. **Multi-track** — tối đa 4 gesture chạy **song song** trong cùng một event.

> Giao diện app bằng tiếng Anh, nên các nhãn dưới đây ghi nguyên văn tiếng Anh để bạn dò trên màn hình.

---

## 0. Cấu trúc cần nắm trước

Một **Scenario** chứa nhiều **Event**. Mỗi Event gồm:

- **Conditions** — điều kiện (ảnh cần so khớp trên màn hình)
- **Actions** — hành động chạy khi điều kiện thoả (Click, Swipe, Pause, ...)

Quy tắc quan trọng nhất của bản này:

> **Gesture chỉ chạy song song khi nằm trong CÙNG MỘT event và ở các Track khác nhau.**
> Các event khác nhau luôn chạy **tuần tự**, không bao giờ song song.

---

## 1. Random zone — click ngẫu nhiên trong một vùng

Có **hai trường hợp**, và cách làm khác hẳn nhau. Chọn đúng trường hợp của bạn.

### Trường hợp A — Click vào vị trí bạn tự chọn

Đây là trường hợp có **Random zone thật sự**.

1. Mở Event → tab **Actions** → chọn/thêm một **Click**
2. Ở mục **Click type**, chọn icon **bên trái** (click theo vị trí — *On position*)
3. Xuất hiện mục **Position mode** với hai icon:

   | Icon | Nhãn | Ý nghĩa |
   |---|---|---|
   | Trái | **Fixed position** | Luôn bấm đúng 1 điểm (như bản gốc) |
   | **Phải** | **Random zone** | Bấm ngẫu nhiên trong vùng bạn vẽ |

4. **Bấm icon bên phải (Random zone)**
5. Mục bên dưới đổi tên thành **Click zone**, nội dung *"Draw a zone on screen"* → **bấm vào dòng đó**
6. Màn hình chuyển sang chế độ vẽ vùng, có thanh menu nổi:

   | Nút | Chức năng |
   |---|---|
   | **Rectangle zone** | Kéo để vẽ hình chữ nhật |
   | **Ellipse zone** | Kéo để vẽ hình elip / vòng tròn |
   | **Freeform zone** | Vẽ tự do bằng ngón tay, vùng khép kín theo nét vẽ |
   | **Clear zone** | Xoá vùng đang vẽ, vẽ lại |
   | **Confirm** (✓) | Lưu vùng |
   | **Cancel** (✕) | Huỷ |

7. Vẽ xong → bấm **Confirm**
8. Quay lại dialog, dòng **Click zone** hiển thị ví dụ `Ellipse zone (240×180)` hoặc `Freeform zone (18 pts)`
9. Bấm **Save**

Mỗi lần scenario chạy, app lấy **một điểm ngẫu nhiên mới** trong vùng đó. Phân bố đều — với elip, điểm không bị dồn về tâm.

### Trường hợp B — Click vào chỗ tìm thấy ảnh điều kiện

Khi **Click type** đặt ở icon **bên phải** (*On detected condition*), app bấm vào tâm ảnh vừa nhận diện được. Vị trí đó do màn hình quyết định, nên **mục Position mode / Random zone sẽ biến mất** — đây là chủ ý, không phải lỗi.

Muốn ngẫu nhiên trong trường hợp này, dùng **Click offset**:

1. Bấm vào mục **Click offset**
2. Điền 4 ô:

   | Ô | Ý nghĩa |
   |---|---|
   | **X**, **Y** | Dời tâm bấm đi bao nhiêu pixel so với tâm ảnh |
   | **±X (px)**, **±Y (px)** | Biên độ ngẫu nhiên quanh điểm đó |

   Ví dụ `X=0, Y=0, ±X=30, ±Y=20` → mỗi lần bấm rơi ngẫu nhiên trong khung 60×40 px quanh tâm ảnh.

3. Bấm **Save**

> ⚠️ **Bẫy cần nhớ:** phần **±X/±Y chỉ hoạt động khi bật Anti-detection** trong cài đặt scenario (**Anti-detection → Enabled**). Nếu để **Disabled**, app chạy đúng như khai báo và ±X/±Y bị bỏ qua.
>
> **Random zone ở trường hợp A thì không phụ thuộc** — nó luôn ngẫu nhiên, bật hay tắt Anti-detection đều vậy.

### Với Swipe

Swipe có **hai** vùng độc lập, mỗi đầu một mục **Position mode** riêng:

- **From zone** — điểm bắt đầu vuốt lấy ngẫu nhiên trong vùng này
- **To zone** — điểm kết thúc vuốt lấy ngẫu nhiên trong vùng này

Cách làm giống hệt trường hợp A, làm hai lần cho hai đầu. Có thể chỉ đặt zone cho một đầu và để đầu kia cố định.

Swipe còn có **Swipe type**: `Linear` (thẳng), `Curve` (cong), `Zigzag`, `Bounce` — chọn kiểu quỹ đạo cho giống thao tác người thật hơn.

---

## 2. Multi-track — 4 gesture chạy song song

### Cách 1: Multi-Track Wizard (nhanh, dựng khung sẵn)

1. Vào Scenario → tab **Image Events** (danh sách event)
2. **Nhấn GIỮ** nút **+** tròn ở góc dưới bên phải

   > Bấm thường = tạo event trống như bình thường.
   > **Nhấn giữ** = mở **Multi-Track Wizard**. Đây là chỗ dễ bỏ sót nhất.

3. Điền:
   - **Name prefix** — tiền tố tên, ví dụ `Combat`
   - **Number of tracks** — `2 Tracks` / `3 Tracks` / `4 Tracks`
   - **Track 1 action** … **Track 4 action** — mỗi track chọn **Click** hoặc **Swipe**
4. Bấm **Save**

Wizard tạo ra **một event duy nhất** chứa N action, đã gán sẵn Track 1..N, rồi mở thẳng màn hình cấu hình event đó.

5. Tại đó bạn **phải** hoàn thiện, nếu không sẽ không lưu được:
   - Tab **Conditions** → thêm **ít nhất 1 ảnh điều kiện**
   - Tab **Actions** → mở từng action, đặt vị trí (Fixed position hoặc Random zone)
6. Bấm **Save**

> Wizard **không tự lưu** event. Nếu bạn thoát ra giữa chừng, không có gì được ghi lại.

### Cách 2: Làm thủ công (kiểm soát hoàn toàn)

Dùng khi bạn muốn thêm track vào một event đã có sẵn.

1. Mở event → tab **Actions** → thêm Click hoặc Swipe
2. Trong dialog, tìm dropdown **Track** → chọn `Track 1` / `Track 2` / `Track 3` / `Track 4`
3. Lặp lại cho từng action, **mỗi action một Track khác nhau**
4. Bấm **Save**

### Quy tắc Track — đọc kỹ phần này

| Tình huống | Kết quả |
|---|---|
| 4 action, **cùng 1 event**, Track 1/2/3/4 | ✅ **Chạy song song** — 4 ngón chạm cùng lúc |
| 4 action, **cùng 1 event**, đều Track 1 | ⏱️ Chạy **nối tiếp** trong cùng một gesture, cái sau bắt đầu khi cái trước xong |
| 4 action, **4 event khác nhau** | ⏱️ Chạy **tuần tự**, mỗi event đợi event trước xong |

Kỹ thuật bên dưới: các action cùng event được gộp thành **một** `GestureDescription` gửi cho Android, mỗi Track là một stroke riêng, tất cả bắt đầu tại mốc thời gian 0. Đó là multi-touch thật, không phải bấm nhanh liên tiếp.

Chèn một **Pause** vào giữa danh sách action sẽ **cắt** nhóm song song: các action trước Pause bắn cùng lúc, đợi hết Pause, rồi các action sau bắn cùng lúc.

---

## 3. Tra cứu nhanh

| Bạn muốn | Bấm ở đâu |
|---|---|
| Click ngẫu nhiên trong vùng | Click → **Click type** icon trái → **Position mode** → icon **Random zone** → bấm dòng **Click zone** → vẽ → **Confirm** |
| Ngẫu nhiên quanh ảnh điều kiện | Click → **Click type** icon phải → mục **Click offset** → điền **±X**, **±Y** → bật **Anti-detection** |
| Vuốt từ vùng này sang vùng kia | Swipe → **From zone** và **To zone**, mỗi đầu một **Position mode** |
| Tạo nhanh 2-4 track | Danh sách event → **nhấn giữ** nút **+** |
| Thêm track vào event có sẵn | Mở action → dropdown **Track** → chọn Track khác |
| Đổi kiểu quỹ đạo vuốt | Swipe → **Swipe type**: Linear / Curve / Zigzag / Bounce |

---

## 4. Lỗi thường gặp

**Không thấy mục "Position mode".**
Bạn đang ở chế độ *On detected condition*. Chuyển **Click type** sang icon bên trái, hoặc dùng **Click offset** thay thế (mục 1B).

**Nút Save bị mờ, không bấm được.**
Event chưa đủ điều kiện lưu. Kiểm tra: có ít nhất 1 condition chưa, mọi Click đã có vị trí hoặc zone chưa, mọi Swipe đã có cả điểm đầu và điểm cuối chưa.

**Đặt 4 action nhưng chúng bấm lần lượt chứ không cùng lúc.**
Kiểm tra chúng có nằm **cùng một event** không, và mỗi cái có **Track khác nhau** không. Đây là lỗi phổ biến nhất.

**Bấm ±X/±Y nhưng lần nào cũng bấm đúng một chỗ.**
**Anti-detection** đang **Disabled**. Vào cài đặt scenario bật lên.

**Vùng Freeform vẽ quá mỏng hoặc quá lõm.**
App thử lấy điểm ngẫu nhiên 1000 lần; thất bại thì rơi về trọng tâm đa giác. Vẽ vùng dày dặn hơn để phân bố đều thật sự.

**Cập nhật APK không được, báo lỗi cài đặt.**
Bản debug (`com.autosmart.clicker.debug`) và bản release (`com.autosmart.clicker`) là **hai app khác nhau**, không cài đè lên nhau. Muốn chuyển: **Backup/Export** scenario ở app cũ → cài app mới → **Import**.

---

## 5. Giới hạn kỹ thuật

| Giới hạn | Giá trị |
|---|---|
| Số track tối đa | **4** |
| Số stroke tối đa Android cho phép trong 1 gesture | 10 (nên 4 track luôn nằm trong giới hạn) |
| Thời lượng tối đa 1 gesture | 60 giây |
| Số lần thử lấy điểm trong vùng Freeform | 1000, sau đó dùng trọng tâm |
