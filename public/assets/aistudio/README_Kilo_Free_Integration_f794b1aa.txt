KILO FREE MODEL INTEGRATION — SOURCE EXTRACT

Nguồn: AndroidHarness.zip (source code, không phải R8 mapping).
Các file được đặt trực tiếp ở thư mục gốc ZIP, không có thư mục cha/con.

CÁC FILE CHÍNH
- HarnessProvider.kt: cấu hình provider Harness; Kilo Gateway URL; model mặc định kilo-auto/free; lọc model miễn phí; định tuyến request sang Kilo; gửi request ẩn danh và streaming.
- ModelCatalog.kt: tải và phân tích danh mục model qua API /models theo chuẩn OpenAI-compatible.
- OpenAiCompatProvider.kt: tạo request chat/completions, xử lý SSE/streaming và phản hồi.
- HarnessFreeLimit.kt: nhận diện, chuẩn hóa lỗi quota/rate-limit của free tier.
- ProviderRepository.kt: refresh, lưu và khôi phục catalog model Kilo/Harness; chọn keyless credential.
- Llm.kt: đăng ký HarnessProvider trong ProviderFactory.
- RetryPolicy.kt: chính sách retry chung.

TEST / XÁC MINH
- LiveKiloWorkflowDeviceTest.kt: kiểm thử workflow Kilo trên thiết bị.
- HarnessProviderTest.kt: kiểm thử logic provider.
- HarnessFreeLimitTest.kt: kiểm thử quota/rate-limit.
- ModelCatalogTest.kt: kiểm thử phân tích catalog.

LUỒNG TỔNG QUÁT (theo source)
1. ProviderRepository refresh catalog của Harness.
2. ModelCatalog gọi endpoint models của provider.
3. HarnessProvider.parseKiloCatalog chỉ nhận model có isFree=true VÀ supported_parameters chứa "tools".
4. Danh sách được lưu; model mặc định là kilo-auto/free.
5. Khi chat, HarnessProvider route model trong pool tới https://api.kilo.ai/api/gateway, dùng OpenAiCompatProvider và bỏ Authorization/x-api-key (anonymous/keyless).
6. Kết quả streaming được chuyển về app; HarnessFreeLimit chuẩn hóa lỗi quota.

LƯU Ý
- "Free" được xác định theo metadata isFree=true trong catalog, không chỉ dựa vào hậu tố :free.
- Anonymous/keyless nghĩa là app không gửi API key của người dùng đến Kilo ở nhánh pooled này; không đồng nghĩa dịch vụ không có giới hạn. Source có ghi chú giới hạn khoảng 200 request/giờ/IP, nhưng giới hạn thực tế do dịch vụ quyết định và có thể thay đổi.
- ZIP này chỉ gom các file liên quan trực tiếp và test hỗ trợ; không bao gồm toàn bộ dependency của dự án nên không thể build độc lập.
