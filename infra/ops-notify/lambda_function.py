"""Forwards AWS operational alerts to Telegram.

Sources handled:
- SNS topic ah-prod-ops-alerts, which receives
    * CloudWatch alarm state changes (JSON message), and
    * AWS Budgets notifications (plain-text message);
- EventBridge rules for ECS events (task crashed, service deployment failed), sent straight to this function;
- a manual test: {"test": true}.

The alarm's AlarmDescription is written in Vietnamese and used as the headline, so the message reads well
without knowing CloudWatch metric names.

Environment variables:
  TELEGRAM_CHAT_ID       chat or group that receives the alerts
  TELEGRAM_TOKEN_PARAM   SSM SecureString parameter holding the bot token
"""

import datetime as dt
import html
import json
import os
import urllib.parse
import urllib.request

import boto3

ssm = boto3.client("ssm")
VN_TZ = dt.timezone(dt.timedelta(hours=7))
_token = None


def esc(value):
    return html.escape(str(value or ""))


def vn_time(value=None):
    """ISO time (or now) shown in Vietnam time."""
    if value:
        try:
            moment = dt.datetime.fromisoformat(str(value).replace("Z", "+00:00").replace("+0000", "+00:00"))
        except ValueError:
            return esc(value)
    else:
        moment = dt.datetime.now(dt.timezone.utc)
    return moment.astimezone(VN_TZ).strftime("%H:%M:%S %d/%m/%Y")


def telegram_token():
    global _token
    if _token is None:
        _token = ssm.get_parameter(Name=os.environ["TELEGRAM_TOKEN_PARAM"], WithDecryption=True)["Parameter"]["Value"]
    return _token


def send(text):
    data = urllib.parse.urlencode(
        {
            "chat_id": os.environ["TELEGRAM_CHAT_ID"],
            "text": text[:4000],
            "parse_mode": "HTML",
            "disable_web_page_preview": "true",
        }
    ).encode()
    req = urllib.request.Request(f"https://api.telegram.org/bot{telegram_token()}/sendMessage", data=data)
    with urllib.request.urlopen(req, timeout=15) as resp:
        body = json.loads(resp.read())
    if not body.get("ok"):
        raise RuntimeError(f"Telegram rejected the message: {body.get('description')}")


def format_alarm(alarm):
    state = alarm.get("NewStateValue")
    if state not in ("ALARM", "OK"):
        return None  # INSUFFICIENT_DATA is noise (e.g. no traffic at night)
    if state == "OK" and alarm.get("OldStateValue") != "ALARM":
        return None  # "recovered" only makes sense after a real alarm (a new alarm goes INSUFFICIENT_DATA -> OK)
    headline = esc(alarm.get("AlarmDescription") or alarm.get("AlarmName"))
    if state == "ALARM":
        lines = [f"🚨 <b>SỰ CỐ: {headline}</b>"]
    else:
        lines = [f"✅ <b>ĐÃ ỔN ĐỊNH LẠI: {headline}</b>"]
    lines += [
        f"Cảnh báo: <code>{esc(alarm.get('AlarmName'))}</code>",
        f"Trạng thái: {esc(alarm.get('OldStateValue'))} → <b>{esc(state)}</b>",
        f"Lý do: {esc((alarm.get('NewStateReason') or '')[:300])}",
        f"Thời điểm: {vn_time(alarm.get('StateChangeTime'))}",
    ]
    return "\n".join(lines)


def format_budget(subject, message):
    body = "\n".join(line.strip() for line in (message or "").splitlines() if line.strip())
    return "\n".join(
        [
            "💸 <b>CẢNH BÁO NGÂN SÁCH AWS</b>",
            esc(subject),
            "",
            f"<pre>{esc(body[:1500])}</pre>",
            f"Thời điểm: {vn_time()}",
        ]
    )


def format_ecs(event):
    detail = event.get("detail", {})
    kind = event.get("detail-type")
    if kind == "ECS Task State Change":
        revision = (detail.get("taskDefinitionArn") or "").rsplit("/", 1)[-1]
        container = (detail.get("containers") or [{}])[0]
        return "\n".join(
            [
                "🔁 <b>BACKEND BỊ DỪNG BẤT THƯỜNG</b> (ECS sẽ tự chạy task mới)",
                f"Service: <code>{esc(detail.get('group'))}</code>, revision <code>{esc(revision)}</code>",
                f"Lý do: {esc(detail.get('stoppedReason'))}",
                f"Mã thoát: {esc(container.get('exitCode'))} {esc(container.get('reason'))}".rstrip(),
                f"Thời điểm: {vn_time(detail.get('stoppedAt') or event.get('time'))}",
                "Xem log: <code>aws logs tail /ecs/ah-prod-api --since 15m</code>",
            ]
        )
    if kind == "ECS Deployment State Change":
        service = (event.get("resources") or [""])[0].rsplit("/", 1)[-1]
        return "\n".join(
            [
                "❌ <b>DEPLOY BACKEND THẤT BẠI</b> (ECS đã quay về revision trước)",
                f"Service: <code>{esc(service)}</code>",
                f"Lý do: {esc(detail.get('reason'))}",
                f"Thời điểm: {vn_time(event.get('time'))}",
            ]
        )
    return None


def lambda_handler(event, context):
    messages = []
    if event.get("test"):
        messages.append(f"🧪 Kênh cảnh báo vận hành AuctionHub hoạt động bình thường ({vn_time()}).")
    elif event.get("source") == "aws.ecs":
        messages.append(format_ecs(event))
    for record in event.get("Records", []):
        sns = record.get("Sns", {})
        raw, subject = sns.get("Message", ""), sns.get("Subject") or ""
        try:
            payload = json.loads(raw)
        except ValueError:
            payload = None
        if isinstance(payload, dict) and "AlarmName" in payload:
            messages.append(format_alarm(payload))
        else:
            messages.append(format_budget(subject, raw))
    sent = 0
    for text in filter(None, messages):
        send(text)
        sent += 1
    return {"sent": sent}
