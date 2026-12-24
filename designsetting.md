# Lộ trình tái thiết kế màn hình Cài đặt (Settings Redesign Roadmap)

## 1. Tổng quan mục tiêu
Tái thiết kế toàn bộ màn hình Cài đặt của MailAI theo phong cách **Accordion Sections** gọn gàng, trực quan và hiện đại, đáp ứng các tiêu chí đã thống nhất:
- **Bố cục Accordion 5 nhóm lớn** kèm tóm tắt trạng thái ngắn gọn ở header mỗi nhóm giúp người dùng nắm bắt nhanh cấu hình hiện tại mà không cần mở rộng.
- **Thanh tìm kiếm nhanh (Quick Search Bar)** đặt ở đầu màn hình, hỗ trợ lọc tức thì các mục cài đặt/từ khóa liên quan.
- **Trạng thái mặc định thu gọn hết (All Collapsed)** khi mở màn hình, giữ giao diện gọn nhẹ.
- **Xử lý các mục dữ liệu dài (Trí nhớ, Quy tắc lọc, Thống kê)** bằng cách hiển thị tóm tắt thông minh ngay trong Accordion, kèm nút mở **Bottom Sheet / Full Sheet** chuyên dụng khi cần chỉnh sửa chi tiết.

---

## 2. Cấu trúc 5 Nhóm Accordion & Tóm tắt trạng thái

### Nhóm 1: Tài khoản & Kết nối (Accounts & Connection)
- **Tóm tắt trạng thái (Subtitle khi thu gọn):** Số tài khoản Gmail đã liên kết (Ví dụ: *"1 tài khoản · Đang hoạt động"* hoặc *"Chưa đăng nhập"*).
- **Nội dung bên trong (Khi mở rộng):**
  - Danh sách tài khoản Gmail (Avatar, tên, email, nút Xóa cache, nút Đăng xuất/Xóa tài khoản).
  - Nút *"Thêm tài khoản Google"* (OAuth2).

### Nhóm 2: Trợ lý AI & Trí nhớ (AI Assistant & Memory)
- **Tóm tắt trạng thái:** Provider đang chọn & Số mục trí nhớ (Ví dụ: *"Gemini (Hydrogen) · 12 ghi nhớ"*).
- **Nội dung bên trong (Khi mở rộng):**
  - Chọn Provider AI (Gemini / Kilo Free).
  - Chọn Model Kilo Free (nếu bật Kilo).
  - **Trí nhớ cá nhân & Tác vụ:** Hiển thị 3 mục ghi nhớ quan trọng gần nhất + Thống kê số lượng. Nút *"Quản lý trí nhớ & Tác vụ (Mở Sheet)"*.
  - Hướng dẫn tùy chỉnh AI (About Me & Response Style).
  - Ngưỡng nén lịch sử tự động (Auto-compact tokens) & Huy hiệu cache.

### Nhóm 3: Tìm kiếm Internet & Web (Web Search)
- **Tóm tắt trạng thái:** Mức độ tìm kiếm & Số API key sẵn sàng (Ví dụ: *"Chuẩn · 2 API sẵn sàng"*).
- **Nội dung bên trong (Khi mở rộng):**
  - Chọn Mức độ tìm kiếm (Standard, Deep, Deep Research).
  - Bật/tắt nhà cung cấp tìm kiếm công khai.
  - Quản lý API Key & Kiểm tra Key (Test Key / Key Pools).

### Nhóm 4: Đồng bộ, Thông báo & Thư (Sync, Notifications & Mail)
- **Tóm tắt trạng thái:** Trạng thái đồng bộ nền & Số lượng mẫu/quy tắc (Ví dụ: *"Đồng bộ mỗi 30p · 4 mẫu email · 2 quy tắc"*).
- **Nội dung bên trong (Khi mở rộng):**
  - Cài đặt đồng bộ nền (Tần suất, Wi-Fi only, Thông báo VIP).
  - Thao tác vuốt thư (Swipe Actions).
  - **Mẫu email (Templates):** Tóm tắt số lượng mẫu. Nút *"Quản lý mẫu email (Mở Sheet)"*.
  - **Quy tắc lọc cục bộ (Local Rules):** Tóm tắt số quy tắc đang bật. Nút *"Quản lý quy tắc (Mở Sheet)"*.
  - Chữ ký email theo tài khoản.

### Nhóm 5: Giao diện & Hệ thống (Appearance & System)
- **Tóm tắt trạng thái:** Chế độ giao diện hiện tại & Phiên bản (Ví dụ: *"Tối (Dark) · v1.0.0"*).
- **Nội dung bên trong (Khi mở rộng):**
  - Chế độ giao diện (Hệ thống, Sáng, Tối).
  - **Thống kê sử dụng & Cache:** Tóm tắt tổng số lượt gọi tool và cache hit. Nút *"Xem thống kê chi tiết & Xóa cache (Mở Sheet)"*.
  - Phím tắt mục About & Thông tin tác giả.

---

## 3. Trải nghiệm Tương tác & Tìm kiếm Nhanh (Search & State)

1. **Thanh tìm kiếm (Search Bar):**
   - Đặt cố định ngay dưới TopAppBar của màn hình Cài đặt.
   - Khi người dùng gõ từ khóa (ví dụ: *"chữ ký"*, *"kilo"*, *"thông báo"*, *"trí nhớ"*), hệ thống tự động lọc và **tự động mở rộng (expand)** nhóm chứa thiết lập phù hợp, làm nổi bật (highlight) mục tương ứng.
2. **Quản lý Sheet cho các mục dài:**
   - Thay vì kéo dài trang cài đặt vô tận với danh sách hàng chục quy tắc hoặc ghi nhớ, các mục này có card tóm tắt kèm nút bấm mở **Modal Bottom Sheet** (cho phép thêm/sửa/xóa trực tiếp trong sheet sạch sẽ, chuyên nghiệp).

---

## 4. Kế hoạch Triển khai (Sau khi duyệt)
1. Xây dựng component `SettingsAccordionGroup` tái sử dụng (hỗ trợ header, icon, tóm tắt trạng thái và animation mở/đóng mượt mà).
2. Tích hợp state tìm kiếm từ khóa (`searchQuery`) để filter các item trong các nhóm.
3. Chuyển đổi các section dài (Memory, Rules, Templates, Usage Stats) thành giao diện tóm tắt trong card kết hợp trigger mở Bottom Sheet.
4. Viết unit test cho logic lọc tìm kiếm cài đặt và xác thực compile.
