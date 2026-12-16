"""Daily AWS cost report sent to Telegram.

Runs once a day (EventBridge Scheduler, 08:00 Asia/Ho_Chi_Minh) and reports, from Cost Explorer:
- yesterday's cost per service (usage only: credits and refunds are left out, so the real spend shows
  even while promotional credits pay the bill),
- the change against the 7 days before,
- month-to-date usage, credits applied and the amount actually payable,
- the forecast for the current month.

Cost Explorer days are UTC. At 08:00 in Vietnam (01:00 UTC) yesterday's UTC day is complete, but AWS may
still revise it for up to 24 hours, so the figures are labelled as provisional.

Each run makes 2 Cost Explorer API calls (0.01 USD each).

Environment variables:
  TELEGRAM_CHAT_ID       chat or channel id that receives the report
  TELEGRAM_TOKEN_PARAM   SSM SecureString parameter holding the bot token
  USD_TO_VND             fixed exchange rate for the VND line (default 25400)
  ALERT_INCREASE_PCT     warn when yesterday exceeds the 7-day average by this percent (default 30)
  MIN_LINE_USD           services below this amount are grouped as "Khác" (default 0.01)
  REPORT_TITLE           first line of the message (default "AWS AuctionHub")
"""

import datetime as dt
import html
import json
import os
import urllib.parse
import urllib.request
from collections import defaultdict

import boto3

# Cost Explorer is a global service served from us-east-1.
ce = boto3.client("ce", region_name="us-east-1")
ssm = boto3.client("ssm")

USAGE_FILTER = {"Not": {"Dimensions": {"Key": "RECORD_TYPE", "Values": ["Credit", "Refund"]}}}

SHORT_NAMES = {
    "Amazon Elastic Compute Cloud - Compute": "EC2 (máy chủ ECS, NAT)",
    "EC2 - Other": "EC2 khác (ổ EBS, IP, data)",
    "Amazon Relational Database Service": "RDS PostgreSQL",
    "Amazon ElastiCache": "ElastiCache Valkey",
    "Amazon Elastic Load Balancing": "Load Balancer (ALB)",
    "Elastic Load Balancing": "Load Balancer (ALB)",
    "Amazon Elastic Container Service": "ECS",
    "Amazon EC2 Container Registry (ECR)": "ECR (kho image)",
    "Amazon Elastic Container Registry Public": "ECR Public",
    "AWS Lambda": "Lambda (AI)",
    "Amazon CloudFront": "CloudFront",
    "Amazon Simple Storage Service": "S3",
    "Amazon Virtual Private Cloud": "VPC (IPv4 công khai)",
    "AmazonCloudWatch": "CloudWatch (log)",
    "Amazon Route 53": "Route 53",
    "AWS WAF": "WAF",
    "AWS Key Management Service": "KMS",
    "AWS Secrets Manager": "Secrets Manager",
    "AWS Systems Manager": "Systems Manager",
    "Amazon Simple Email Service": "SES (email)",
    "AWS Cost Explorer": "Cost Explorer (báo cáo này)",
    "Amazon Simple Notification Service": "SNS",
    "Tax": "Thuế",
}


def fmt_usd(value):
    return f"{value:,.2f}".replace(",", " ")


def fmt_vnd(value):
    return f"{round(value):,}".replace(",", ".") + " đ"


def fmt_day(day):
    return day.strftime("%d/%m/%Y")


def short_name(service):
    return SHORT_NAMES.get(service, service.replace("Amazon ", "").replace("AWS ", ""))


def get_costs(start, end):
    """Daily cost per (service, record type) between start (inclusive) and end (exclusive)."""
    usage = defaultdict(lambda: defaultdict(float))  # day -> service -> usage cost
    credits = defaultdict(float)  # day -> credits and refunds (negative)
    token = None
    while True:
        kwargs = {
            "TimePeriod": {"Start": start.isoformat(), "End": end.isoformat()},
            "Granularity": "DAILY",
            "Metrics": ["UnblendedCost"],
            "GroupBy": [
                {"Type": "DIMENSION", "Key": "SERVICE"},
                {"Type": "DIMENSION", "Key": "RECORD_TYPE"},
            ],
        }
        if token:
            kwargs["NextPageToken"] = token
        resp = ce.get_cost_and_usage(**kwargs)
        for period in resp["ResultsByTime"]:
            day = dt.date.fromisoformat(period["TimePeriod"]["Start"])
            for group in period["Groups"]:
                service, record_type = group["Keys"]
                amount = float(group["Metrics"]["UnblendedCost"]["Amount"])
                if record_type in ("Credit", "Refund"):
                    credits[day] += amount
                else:
                    usage[day][service] += amount
        token = resp.get("NextPageToken")
        if not token:
            return usage, credits


def get_forecast(today):
    """Forecast of the usage cost from today to the end of the month, or None when AWS has too little data."""
    next_month = (today.replace(day=1) + dt.timedelta(days=32)).replace(day=1)
    try:
        resp = ce.get_cost_forecast(
            TimePeriod={"Start": today.isoformat(), "End": next_month.isoformat()},
            Metric="UNBLENDED_COST",
            Granularity="MONTHLY",
            Filter=USAGE_FILTER,
        )
        return float(resp["Total"]["Amount"])
    except ce.exceptions.DataUnavailableException:
        return None


def build_report(usage, credits, forecast_rest, today, cfg):
    yesterday = today - dt.timedelta(days=1)
    month_start = yesterday.replace(day=1)
    rate, min_line = cfg["rate"], cfg["min_line"]

    by_service = usage.get(yesterday, {})
    total = sum(by_service.values())
    prev_days = [yesterday - dt.timedelta(days=i) for i in range(1, 8)]
    prev_totals = [sum(usage.get(d, {}).values()) for d in prev_days]
    known = [t for t in prev_totals if t > 0]
    avg7 = sum(known) / len(known) if known else 0.0

    month_usage = sum(sum(s.values()) for d, s in usage.items() if d >= month_start)
    month_credits = sum(c for d, c in credits.items() if d >= month_start)
    month_payable = max(month_usage + month_credits, 0.0)

    lines = [
        f"💰 <b>{html.escape(cfg['title'])}</b>",
        f"Chi phí ngày <b>{fmt_day(yesterday)}</b> (giờ UTC, số liệu tạm tính)",
        "",
    ]

    rows, other = [], 0.0
    for service, amount in sorted(by_service.items(), key=lambda kv: kv[1], reverse=True):
        if amount < min_line:
            other += amount
        else:
            rows.append((short_name(service), amount))
    if other >= 0.005:  # skip a "Khác" line that would print as 0.00
        rows.append(("Khác", other))
    if rows:
        width = max(len(name) for name, _ in rows)
        table = "\n".join(f"{name.ljust(width)}  {fmt_usd(amount).rjust(7)}" for name, amount in rows)
        lines.append(f"<pre>{html.escape(table)}</pre>")
    else:
        lines.append("Không có chi phí nào được ghi nhận.")

    lines.append(f"<b>Tổng hôm qua: {fmt_usd(total)} USD</b> (~{fmt_vnd(total * rate)})")
    if avg7 > 0:
        change = (total - avg7) / avg7 * 100
        arrow = "▲" if change >= 0 else "▼"
        lines.append(f"Trung bình 7 ngày trước: {fmt_usd(avg7)} USD ({arrow} {abs(change):.0f}%)")
        if change >= cfg["alert_pct"] and total - avg7 >= 0.05:
            lines.append(f"⚠️ <b>Chi phí tăng {change:.0f}% so với trung bình 7 ngày.</b> Kiểm tra lại các dịch vụ bên trên.")

    lines += [
        "",
        f"📅 <b>Tháng {yesterday.month:02d}/{yesterday.year}</b> (tới hết {fmt_day(yesterday)})",
        f"Chi phí dùng: {fmt_usd(month_usage)} USD (~{fmt_vnd(month_usage * rate)})",
        f"Credit đã trừ: {fmt_usd(-month_credits)} USD",
        f"<b>Phải trả: {fmt_usd(month_payable)} USD</b>",
    ]
    if forecast_rest is not None and today.month == yesterday.month:
        forecast_month = month_usage + forecast_rest
        lines.append(f"Dự báo cả tháng: {fmt_usd(forecast_month)} USD (~{fmt_vnd(forecast_month * rate)})")
    if month_usage > 0 and month_payable == 0:
        lines.append("✅ Credit đang trả toàn bộ chi phí.")

    lines += ["", f"<i>Tỉ giá quy đổi cố định: 1 USD = {fmt_vnd(rate)}</i>"]
    return "\n".join(lines)


def send_telegram(token, chat_id, text):
    data = urllib.parse.urlencode(
        {"chat_id": chat_id, "text": text, "parse_mode": "HTML", "disable_web_page_preview": "true"}
    ).encode()
    req = urllib.request.Request(f"https://api.telegram.org/bot{token}/sendMessage", data=data)
    with urllib.request.urlopen(req, timeout=15) as resp:
        body = json.loads(resp.read())
    if not body.get("ok"):
        raise RuntimeError(f"Telegram rejected the message: {body.get('description')}")


def config():
    return {
        "chat_id": os.environ["TELEGRAM_CHAT_ID"],
        "token_param": os.environ["TELEGRAM_TOKEN_PARAM"],
        "rate": float(os.environ.get("USD_TO_VND", "25400")),
        "alert_pct": float(os.environ.get("ALERT_INCREASE_PCT", "30")),
        "min_line": float(os.environ.get("MIN_LINE_USD", "0.01")),
        "title": os.environ.get("REPORT_TITLE", "AWS AuctionHub"),
    }


def lambda_handler(event, context):
    cfg = config()
    token = ssm.get_parameter(Name=cfg["token_param"], WithDecryption=True)["Parameter"]["Value"]
    # A manual test can pass {"date": "YYYY-MM-DD"} to report the day before that date.
    today = dt.date.fromisoformat(event["date"]) if event and event.get("date") else dt.datetime.now(dt.timezone.utc).date()
    yesterday = today - dt.timedelta(days=1)
    start = min(yesterday - dt.timedelta(days=7), yesterday.replace(day=1))
    try:
        usage, credits = get_costs(start, today)
        forecast_rest = get_forecast(today)
        text = build_report(usage, credits, forecast_rest, today, cfg)
    except Exception as exc:  # report the failure instead of failing silently
        send_telegram(token, cfg["chat_id"], f"❌ Không lấy được báo cáo chi phí AWS ngày {fmt_day(yesterday)}: {html.escape(str(exc))}")
        raise
    send_telegram(token, cfg["chat_id"], text)
    return {"ok": True, "day": yesterday.isoformat()}
