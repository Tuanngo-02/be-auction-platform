# Báo cáo chi phí AWS hằng ngày qua Telegram

Mỗi sáng **08:00 giờ Việt Nam**, Lambda `ah-prod-cost-report` đọc Cost Explorer và gửi vào Telegram:

- chi phí **ngày hôm qua** theo từng dịch vụ (chỉ tính phần sử dụng, **bỏ credit và refund**, nên vẫn thấy chi phí thật khi đang dùng credit);
- so sánh với trung bình 7 ngày trước, cảnh báo ⚠️ khi tăng từ 30% trở lên;
- tổng từ đầu tháng: chi phí dùng, credit đã trừ, số tiền phải trả, dự báo cả tháng.

```
EventBridge Scheduler (cron 0 8 * * ? *, Asia/Ho_Chi_Minh)
  └─► Lambda ah-prod-cost-report (Python 3.12, arm64, 128 MB)
        ├─ Cost Explorer: get_cost_and_usage (theo SERVICE + RECORD_TYPE) + get_cost_forecast
        ├─ SSM: /auctionhub/prod/TELEGRAM_BOT_TOKEN (SecureString)
        └─► Telegram Bot API sendMessage → chat TELEGRAM_CHAT_ID
```

Số liệu là của **ngày UTC hôm qua** (07:00 hôm trước tới 07:00 hôm nay giờ VN) và AWS có thể còn điều chỉnh trong 24 giờ.
Chi phí của chính báo cáo: 2 lần gọi Cost Explorer × 0,01 USD ≈ **0,6 USD/tháng**; Lambda và Scheduler nằm trong mức miễn phí.
Nếu lấy số liệu lỗi, bot gửi tin ❌ kèm lý do thay vì im lặng.

## Tài nguyên trên AWS (ap-southeast-1)

| Tài nguyên | Tên | Ghi chú |
|---|---|---|
| Lambda | `ah-prod-cost-report` | Code: `lambda_function.py` (không cần thư viện ngoài) |
| IAM role của Lambda | `ah-prod-cost-report` | `AWSLambdaBasicExecutionRole` + chỉ `ce:GetCostAndUsage`, `ce:GetCostForecast`, `ssm:GetParameter` đúng tham số token |
| IAM role của Scheduler | `ah-prod-cost-report-scheduler` | Chỉ `lambda:InvokeFunction` cho function trên |
| Lịch chạy | `ah-prod-daily-cost-report` | `cron(0 8 * * ? *)`, múi giờ `Asia/Ho_Chi_Minh`, thử lại 2 lần |
| Bot token | SSM `/auctionhub/prod/TELEGRAM_BOT_TOKEN` | SecureString, bot `@notification_awsbot` |

## Biến môi trường của Lambda

| Biến | Giá trị hiện tại | Ý nghĩa |
|---|---|---|
| `TELEGRAM_CHAT_ID` | `-1005948590928` (nhóm **Awsmain**) | Nhóm/kênh nhận báo cáo; bot phải ở trong nhóm (kênh thì phải là admin có quyền Post Messages). Khi Telegram nâng nhóm thường lên supergroup, ID đổi sang dạng `-100…` và ID cũ không dùng được nữa |
| `TELEGRAM_TOKEN_PARAM` | `/auctionhub/prod/TELEGRAM_BOT_TOKEN` | Tên tham số SSM chứa token |
| `USD_TO_VND` | `25400` | Tỉ giá cố định cho dòng VND |
| `ALERT_INCREASE_PCT` | `30` | Ngưỡng % tăng so với trung bình 7 ngày để cảnh báo |
| `MIN_LINE_USD` | `0.01` | Dịch vụ dưới mức này gộp vào dòng "Khác" |
| `REPORT_TITLE` | `AWS AuctionHub` | Dòng tiêu đề |

## Thao tác thường dùng

Gửi báo cáo ngay (test). Truyền `{"date":"YYYY-MM-DD"}` để báo cáo ngày trước ngày đó:

```powershell
aws lambda invoke --region ap-southeast-1 --function-name ah-prod-cost-report --cli-binary-format raw-in-base64-out --payload '{}' out.json
```

Cập nhật code sau khi sửa `lambda_function.py`:

```powershell
Compress-Archive -Force -Path infra\cost-report\lambda_function.py -DestinationPath $env:TEMP\cost-report.zip; aws lambda update-function-code --region ap-southeast-1 --function-name ah-prod-cost-report --zip-file fileb://$env:TEMP\cost-report.zip
```

Đổi giờ gửi (ví dụ 07:30) hoặc tạm dừng:

```powershell
aws scheduler update-schedule --region ap-southeast-1 --name ah-prod-daily-cost-report --schedule-expression "cron(30 7 * * ? *)" --schedule-expression-timezone Asia/Ho_Chi_Minh --flexible-time-window Mode=OFF --target file://target.json
```

(`update-schedule` cần gửi lại toàn bộ cấu hình; dễ nhất là sửa trên Console: **EventBridge → Schedules → ah-prod-daily-cost-report → Edit**, hoặc **Disable** để tạm dừng.)

Xem chi phí thật trên Console: **Billing → Cost Explorer → More filters → Charge type → Exclude only: Credit, Refund**, Group by **Service**, Granularity **Daily**.
