"""HTTP-эндпоинты раздела «Почта»."""

from collections import Counter
from urllib.parse import quote

from fastapi import APIRouter, Depends, Query, Request
from fastapi.responses import Response
from pydantic import BaseModel

from .. import clock
from ..errors import not_configured, not_found, validation_error
from ..utils import iso_dt, make_period, parse_date, parse_dt
from .source import MailNotConfigured, MailSource, MailUnavailable

router = APIRouter(prefix="/mail", tags=["mail"])

MAIL_SUMMARY_PERIODS = ("week", "month")
_NOT_CONFIGURED_MSG = "Почта не настроена: задайте JARVIS_IMAP_HOST, JARVIS_IMAP_USER, JARVIS_IMAP_PASSWORD"


def _source(request: Request) -> MailSource:
    src = request.app.state.mail_source
    if src is None:
        raise not_configured(_NOT_CONFIGURED_MSG)
    return src


def _call(fn):
    try:
        return fn()
    except MailNotConfigured as exc:
        raise not_configured(str(exc))
    except MailUnavailable as exc:
        raise not_configured(str(exc))


def _content_disposition(name: str) -> str:
    """Заголовок для скачивания вложения; кириллица — по RFC 5987 (filename*)."""
    clean = name.replace("\\", "_").replace("/", "_").replace('"', "")
    try:
        clean.encode("ascii")
        return f'attachment; filename="{clean}"'
    except UnicodeEncodeError:
        suffix = ""
        if "." in clean:
            raw_suffix = "." + clean.rsplit(".", 1)[1]
            suffix = raw_suffix.encode("ascii", "ignore").decode("ascii")
        return f"attachment; filename=\"attachment{suffix}\"; filename*=UTF-8''{quote(clean)}"


class SendIn(BaseModel):
    to: str
    subject: str = ""
    text: str


class ReplyIn(BaseModel):
    text: str


@router.get("/messages")
def mail_messages(
    request: Request,
    limit: int = 50,
    unread_only: bool = False,
    query: str | None = None,
    from_: str | None = Query(None, alias="from"),
    since: str | None = None,
):
    if limit < 1 or limit > 500:
        raise validation_error("limit: допустимо от 1 до 500")
    since_val = None
    if since is not None and since.strip():
        try:
            since_val = parse_dt(since).date().isoformat()
        except ValueError as exc:
            raise validation_error(f"since: {exc}")
    src = _source(request)
    items, total = _call(
        lambda: src.list_messages(
            limit=limit, unread_only=unread_only, query=query or None, sender=from_ or None, since=since_val
        )
    )
    return {"items": [m.to_list_item() for m in items], "total": total}


@router.get("/messages/{message_id}")
def mail_message(message_id: str, request: Request):
    src = _source(request)
    msg = _call(lambda: src.get_message(message_id))
    if msg is None:
        raise not_found("Письмо не найдено")
    return msg.to_full()


@router.get("/unread-count")
def mail_unread_count(request: Request):
    src = _source(request)
    return {"count": _call(lambda: src.unread_count())}


@router.get("/summary")
def mail_summary(request: Request, period: str = "week"):
    p = (period or "").strip().lower()
    if p not in MAIL_SUMMARY_PERIODS:
        raise validation_error("period: допустимо week или month")
    pr = make_period(p, clock.today())
    src = _source(request)
    items, _ = _call(lambda: src.list_messages(limit=None, since=pr.start.isoformat()))
    in_period = [m for m in items if m.date and pr.start.isoformat() <= m.date[:10] <= pr.end.isoformat()]
    in_period.sort(key=lambda m: (m.date, m.id), reverse=True)
    total = len(in_period)
    unread = sum(1 for m in in_period if m.unread)
    counter = Counter(m.from_ for m in in_period if m.from_)
    senders = [{"from": s, "count": n} for s, n in sorted(counter.items(), key=lambda kv: (-kv[1], kv[0]))[:5]]
    subjects = [m.subject for m in in_period if m.subject][:5]
    attachments = sum(len(m.attachments) for m in in_period)
    word = "За неделю" if p == "week" else "За месяц"
    text = f"{word} ({pr.label}): писем — {total}, непрочитанных — {unread}, вложений — {attachments}."
    if senders:
        text += f" Чаще пишут: {senders[0]['from']} ({senders[0]['count']})."
    return {
        "period": pr.to_dict(),
        "total": total,
        "unread": unread,
        "senders": senders,
        "subjects": subjects,
        "attachments": attachments,
        "text": text,
    }


@router.get("/messages/{message_id}/attachments/{name:path}")
def mail_attachment(message_id: str, name: str, request: Request):
    src = _source(request)
    found = _call(lambda: src.get_attachment(message_id, name))
    if found is None:
        raise not_found("Вложение не найдено")
    data, content_type = found
    headers = {"Content-Disposition": _content_disposition(name)}
    return Response(content=data, media_type=content_type or "application/octet-stream", headers=headers)


@router.post("/send")
def mail_send(body: SendIn, request: Request):
    if not (body.to or "").strip():
        raise validation_error("Поле «to»: обязательное поле")
    src = _source(request)
    _call(lambda: src.send(body.to.strip(), body.subject or "", body.text or ""))
    return {"sent": True}


@router.post("/messages/{message_id}/reply")
def mail_reply(message_id: str, body: ReplyIn, request: Request):
    src = _source(request)
    msg = _call(lambda: src.get_message(message_id))
    if msg is None:
        raise not_found("Письмо не найдено")
    subject = msg.subject or ""
    if not subject.lower().startswith("re:"):
        subject = f"Re: {subject}".strip()
    _call(lambda: src.send(msg.from_, subject, body.text or ""))
    return {"sent": True}
