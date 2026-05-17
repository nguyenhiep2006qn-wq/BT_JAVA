# AI Contest Assistant — IOI / ICPC

## Chạy nhanh

- Cài JDK 21 hoặc mới hơn.
- Mở thư mục `demo/`.
- Chạy `run.bat`.
- Dán Groq API key vào ô trên cùng trong giao diện.
- Chọn model, nhập đề bằng text hoặc chọn ảnh.

## Chức năng

- Nhập đề bằng text hoặc ảnh.
- OCR ảnh bằng Tesseract nếu máy có cài `tesseract`.
- Phân tích đề bằng Groq.
- Sinh testcase.
- Sinh code AC / WA / TLE.
- Compile & Judge với `g++`.
- Xuất báo cáo.

## Ghi chú

- Nếu chưa có Tesseract, phần ảnh vẫn mở nhưng OCR sẽ báo chưa khả dụng.
- Phần compile & judge cần `g++` trong PATH.
