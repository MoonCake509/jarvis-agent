"""Бизнес-логика раздела «Финансы»."""

import calendar
import hashlib
import re
import sqlite3
from datetime import date, datetime, timedelta

from .. import clock
from ..errors import not_found, validation_error
from ..utils import (
    PERIODS_FINANCE,
    clean_number,
    days_between,
    make_period,
    money,
    month_bounds,
    prev_month,
    parse_date,
    parse_dt,
)

SUBSCRIPTION_PERIODS = ("day", "week", "month", "year")
_MONTH_RE = re.compile(r"^\d{4}-(0[1-9]|1[0-2])$")


def _now_iso() -> str:
    return clock.now().strftime("%Y-%m-%dT%H:%M:%S")


# ---------- операции ----------

def tx_to_dict(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "date": row["date"],
        "amount": money(row["amount"]),
        "currency": row["currency"],
        "category": row["category"],
        "description": row["description"],
        "merchant": row["merchant"],
        "source": row["source"],
    }


def fetch_rules(conn: sqlite3.Connection) -> list[sqlite3.Row]:
    return conn.execute("SELECT * FROM rules ORDER BY priority DESC, id ASC").fetchall()


def create_transaction(
    conn: sqlite3.Connection,
    *,
    amount: float,
    currency: str = "RUB",
    category: str = "",
    description: str = "",
    merchant: str = "",
    date_str: str | None = None,
    source: str = "manual",
) -> dict:
    from .categorize import categorize

    d = parse_date(date_str) if date_str else clock.today()
    amount = money(amount)
    category = (category or "").strip()
    if not category:
        category = categorize(description, merchant, amount, fetch_rules(conn))
    cur = conn.execute(
        "INSERT INTO transactions (date, amount, currency, category, description, merchant, source, dedup_key, created_at) "
        "VALUES (?, ?, ?, ?, ?, ?, ?, NULL, ?)",
        (d.isoformat(), amount, (currency or "RUB").strip().upper() or "RUB", category, description or "", merchant or "", source, _now_iso()),
    )
    row = conn.execute("SELECT * FROM transactions WHERE id = ?", (cur.lastrowid,)).fetchone()
    return tx_to_dict(row)


def statement_dedup_key(row) -> str:
    raw = f"{row.date.isoformat()}|{money(row.amount):.2f}|{row.currency}|{row.description}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def import_statement(conn: sqlite3.Connection, rows, skipped: int) -> dict:
    from .categorize import categorize

    rules = fetch_rules(conn)
    imported = 0
    duplicates = 0
    cats: dict[str, float] = {}
    dates: list[date] = []
    for r in rows:
        key = statement_dedup_key(r)
        exists = conn.execute("SELECT 1 FROM transactions WHERE dedup_key = ?", (key,)).fetchone()
        if exists:
            duplicates += 1
            continue
        category = (r.category or "").strip() or categorize(r.description, "", r.amount, rules)
        conn.execute(
            "INSERT INTO transactions (date, amount, currency, category, description, merchant, source, dedup_key, created_at) "
            "VALUES (?, ?, ?, ?, ?, '', 'csv', ?, ?)",
            (r.date.isoformat(), money(r.amount), r.currency, category, r.description, key, _now_iso()),
        )
        imported += 1
        cats[category] = cats.get(category, 0.0) + abs(float(r.amount))
        dates.append(r.date)
    ordered = sorted(cats.items(), key=lambda kv: (-kv[1], kv[0]))
    return {
        "imported": imported,
        "duplicates": duplicates,
        "skipped": skipped,
        "from": min(dates).isoformat() if dates else None,
        "to": max(dates).isoformat() if dates else None,
        "categories": {k: money(v) for k, v in ordered},
    }


def list_transactions(
    conn: sqlite3.Connection,
    *,
    from_str: str | None = None,
    to_str: str | None = None,
    category: str | None = None,
    limit: int = 100,
    offset: int = 0,
) -> dict:
    where = []
    params: list = []
    if from_str:
        where.append("date >= ?")
        params.append(parse_date(from_str).isoformat())
    if to_str:
        where.append("date <= ?")
        params.append(parse_date(to_str).isoformat())
    if category:
        where.append("category = ?")
        params.append(category.strip())
    clause = (" WHERE " + " AND ".join(where)) if where else ""
    total = conn.execute(f"SELECT COUNT(*) AS n FROM transactions{clause}", params).fetchone()["n"]
    rows = conn.execute(
        f"SELECT * FROM transactions{clause} ORDER BY date DESC, id DESC LIMIT ? OFFSET ?",
        params + [limit, offset],
    ).fetchall()
    return {"items": [tx_to_dict(r) for r in rows], "total": total}


# ---------- сводки ----------

def _expense_totals(conn: sqlite3.Connection, start: date, end: date) -> tuple[float, int, dict[str, float]]:
    rows = conn.execute(
        "SELECT category, amount FROM transactions WHERE date >= ? AND date <= ? AND amount < 0",
        (start.isoformat(), end.isoformat()),
    ).fetchall()
    by: dict[str, float] = {}
    total = 0.0
    count = 0
    for r in rows:
        amt = -float(r["amount"])
        cat = (r["category"] or "").strip() or "прочее"
        by[cat] = by.get(cat, 0.0) + amt
        total += amt
        count += 1
    return money(total), count, by


def build_summary(conn: sqlite3.Connection, period: str, anchor: date) -> dict:
    period = (period or "month").strip().lower()
    if period not in PERIODS_FINANCE:
        raise ValueError(f"неизвестный период «{period}»: допустимо {', '.join(PERIODS_FINANCE)}")
    all_from = all_to = None
    if period == "all":
        row = conn.execute("SELECT MIN(date) AS mn, MAX(date) AS mx FROM transactions").fetchone()
        if row and row["mn"]:
            all_from = parse_date(row["mn"])
        if row and row["mx"]:
            all_to = parse_date(row["mx"])
    p = make_period(period, anchor, all_from, all_to)
    total, count, by = _expense_totals(conn, p.start, p.end)
    items = [
        {
            "category": c,
            "amount": money(a),
            "share": round(a / total, 4) if total > 0 else 0.0,
        }
        for c, a in sorted(by.items(), key=lambda kv: (-kv[1], kv[0]))
    ]
    if p.prev_start and p.prev_end:
        prev_total, _, _ = _expense_totals(conn, p.prev_start, p.prev_end)
        delta = money(total - prev_total)
        delta_pct = round((total - prev_total) / prev_total * 100.0, 1) if prev_total > 0 else 0.0
    else:
        prev_total = 0.0
        delta = money(total)
        delta_pct = 0.0
    return {
        "period": p.to_dict(),
        "total": money(total),
        "count": count,
        "by_category": items,
        "previous": {"total": money(prev_total), "delta": delta, "delta_pct": delta_pct},
    }


def build_compare(conn: sqlite3.Connection, period: str, anchor: date) -> dict:
    period = (period or "month").strip().lower()
    if period not in PERIODS_FINANCE:
        raise ValueError(f"неизвестный период «{period}»: допустимо {', '.join(PERIODS_FINANCE)}")
    current = build_summary(conn, period, anchor)
    if period == "all":
        previous = {
            "period": {"from": None, "to": None, "label": "нет предыдущего периода"},
            "total": 0.0,
            "count": 0,
            "by_category": [],
            "previous": {"total": 0.0, "delta": 0.0, "delta_pct": 0.0},
        }
    elif period == "today":
        previous = build_summary(conn, "yesterday", anchor)
    elif period == "yesterday":
        previous = build_summary(conn, "yesterday", anchor - timedelta(days=1))
    elif period == "week":
        previous = build_summary(conn, "week", anchor - timedelta(days=7))
    else:  # month
        py, pm = prev_month(anchor.year, anchor.month)
        previous = build_summary(conn, "month", date(py, pm, 1))
    cur_total = current["total"]
    prev_total = previous["total"]
    delta_total = money(cur_total - prev_total)
    delta_pct = round((cur_total - prev_total) / prev_total * 100.0, 1) if prev_total > 0 else 0.0
    cats: dict[str, dict] = {}
    for it in previous["by_category"]:
        cats[it["category"]] = {"category": it["category"], "current": 0.0, "previous": it["amount"], "delta": 0.0}
    for it in current["by_category"]:
        entry = cats.setdefault(it["category"], {"category": it["category"], "current": 0.0, "previous": 0.0, "delta": 0.0})
        entry["current"] = it["amount"]
    for entry in cats.values():
        entry["delta"] = money(entry["current"] - entry["previous"])
    by_category = sorted(cats.values(), key=lambda e: (-e["current"], -e["previous"], e["category"]))
    return {
        "current": current,
        "previous": previous,
        "delta": {"total": delta_total, "delta_pct": delta_pct},
        "by_category": by_category,
    }


# ---------- подписки ----------

def sub_to_dict(row: sqlite3.Row) -> dict:
    return {
        "id": row["id"],
        "name": row["name"],
        "amount": money(row["amount"]),
        "period": row["period"],
        "next_charge": row["next_charge"],
        "active": bool(row["active"]),
    }


def list_subscriptions(conn: sqlite3.Connection) -> dict:
    rows = conn.execute("SELECT * FROM subscriptions ORDER BY id").fetchall()
    return {"items": [sub_to_dict(r) for r in rows]}


def create_subscription(conn: sqlite3.Connection, *, name: str, amount: float, period: str, next_charge: str | None) -> dict:
    cur = conn.execute(
        "INSERT INTO subscriptions (name, amount, period, next_charge, active, created_at) VALUES (?, ?, ?, ?, 1, ?)",
        (name, money(amount), period, next_charge, _now_iso()),
    )
    row = conn.execute("SELECT * FROM subscriptions WHERE id = ?", (cur.lastrowid,)).fetchone()
    return sub_to_dict(row)


def delete_subscription(conn: sqlite3.Connection, sub_id: int) -> dict:
    cur = conn.execute("DELETE FROM subscriptions WHERE id = ?", (sub_id,))
    if cur.rowcount == 0:
        raise not_found("Подписка не найдена")
    return {"deleted": True}


# ---------- «до зарплаты» ----------

def _salary_date(year: int, month: int, salary_day: int) -> date:
    last = calendar.monthrange(year, month)[1]
    return date(year, month, min(salary_day, last))


def until_salary(conn: sqlite3.Connection) -> dict:
    profile = get_profile(conn)
    today = clock.today()
    sd = int(profile["salary_day"])
    cand = _salary_date(today.year, today.month, sd)
    if cand < today:
        if today.month == 12:
            cand = _salary_date(today.year + 1, 1, sd)
        else:
            cand = _salary_date(today.year, today.month + 1, sd)
    days_left = (cand - today).days
    balance = float(profile["balance"])
    subs_due = 0.0
    for r in conn.execute("SELECT amount, next_charge FROM subscriptions WHERE active = 1"):
        nc = r["next_charge"]
        if not nc:
            continue
        try:
            d = parse_date(nc)
        except ValueError:
            continue
        if d <= cand:
            subs_due += float(r["amount"])
    bills_due = 0.0
    for r in conn.execute("SELECT amount, due_date FROM bills WHERE paid = 0"):
        try:
            d = parse_date(r["due_date"])
        except ValueError:
            continue
        if d <= cand:
            bills_due += float(r["amount"])
    left = money(balance - subs_due - bills_due)
    daily = money(left / days_left) if days_left > 0 else money(left)
    return {
        "next_salary_date": cand.isoformat(),
        "days_left": days_left,
        "balance": money(balance),
        "left": left,
        "daily_budget": daily,
        "currency": profile["currency"],
    }


# ---------- бюджет ----------

def _parse_month(month_str: str | None) -> str:
    if not month_str:
        t = clock.today()
        return f"{t.year:04d}-{t.month:02d}"
    s = month_str.strip()
    if not _MONTH_RE.match(s):
        raise ValueError(f"некорректный месяц «{month_str}»: ожидается ГГГГ-ММ")
    return s


def _budget_item(conn: sqlite3.Connection, category: str, limit: float, spent_map: dict[str, float]) -> dict:
    spent = money(spent_map.get(category, 0.0))
    limit = money(limit)
    return {
        "category": category,
        "limit": limit,
        "spent": spent,
        "remaining": money(limit - spent),
        "exceeded": spent > limit,
    }


def _spent_by_category(conn: sqlite3.Connection, month_str: str) -> dict[str, float]:
    y, m = int(month_str[:4]), int(month_str[5:7])
    start, end = month_bounds(y, m)
    rows = conn.execute(
        "SELECT category, SUM(-amount) AS spent FROM transactions "
        "WHERE amount < 0 AND date >= ? AND date <= ? GROUP BY category",
        (start.isoformat(), end.isoformat()),
    ).fetchall()
    return {(r["category"] or "").strip(): float(r["spent"] or 0.0) for r in rows}


def get_budget(conn: sqlite3.Connection, month_str: str | None) -> dict:
    month = _parse_month(month_str)
    spent_map = _spent_by_category(conn, month)
    rows = conn.execute("SELECT category, limit_amount FROM budgets ORDER BY category").fetchall()
    items = [_budget_item(conn, r["category"], r["limit_amount"], spent_map) for r in rows]
    return {"month": month, "items": items}


def set_budget(conn: sqlite3.Connection, *, category: str, limit: float) -> dict:
    category = category.strip()
    conn.execute(
        "INSERT INTO budgets (category, limit_amount, updated_at) VALUES (?, ?, ?) "
        "ON CONFLICT(category) DO UPDATE SET limit_amount = excluded.limit_amount, updated_at = excluded.updated_at",
        (category, money(limit), _now_iso()),
    )
    month = _parse_month(None)
    spent_map = _spent_by_category(conn, month)
    return _budget_item(conn, category, limit, spent_map)


# ---------- правила ----------

def rule_to_dict(row: sqlite3.Row) -> dict:
    return {"id": row["id"], "pattern": row["pattern"], "category": row["category"], "priority": int(row["priority"])}


def list_rules(conn: sqlite3.Connection) -> dict:
    rows = fetch_rules(conn)
    return {"items": [rule_to_dict(r) for r in rows]}


def create_rule(conn: sqlite3.Connection, *, pattern: str, category: str, priority: int) -> dict:
    cur = conn.execute(
        "INSERT INTO rules (pattern, category, priority, created_at) VALUES (?, ?, ?, ?)",
        (pattern.strip(), category.strip(), int(priority), _now_iso()),
    )
    row = conn.execute("SELECT * FROM rules WHERE id = ?", (cur.lastrowid,)).fetchone()
    return rule_to_dict(row)


def delete_rule(conn: sqlite3.Connection, rule_id: int) -> dict:
    cur = conn.execute("DELETE FROM rules WHERE id = ?", (rule_id,))
    if cur.rowcount == 0:
        raise not_found("Правило не найдено")
    return {"deleted": True}


# ---------- счета ----------

def bill_to_dict(row: sqlite3.Row, today: date | None = None) -> dict:
    today = today or clock.today()
    try:
        days_left = (parse_date(row["due_date"]) - today).days
    except ValueError:
        days_left = 0
    return {
        "id": row["id"],
        "name": row["name"],
        "amount": money(row["amount"]),
        "due_date": row["due_date"],
        "days_left": days_left,
        "paid": bool(row["paid"]),
    }


def list_bills(conn: sqlite3.Connection) -> dict:
    today = clock.today()
    rows = conn.execute("SELECT * FROM bills ORDER BY due_date ASC, id ASC").fetchall()
    return {"items": [bill_to_dict(r, today) for r in rows]}


def create_bill(conn: sqlite3.Connection, *, name: str, amount: float, due_date: str) -> dict:
    cur = conn.execute(
        "INSERT INTO bills (name, amount, due_date, paid, created_at) VALUES (?, ?, ?, 0, ?)",
        (name.strip(), money(amount), due_date, _now_iso()),
    )
    row = conn.execute("SELECT * FROM bills WHERE id = ?", (cur.lastrowid,)).fetchone()
    return bill_to_dict(row)


def pay_bill(conn: sqlite3.Connection, bill_id: int) -> dict:
    row = conn.execute("SELECT * FROM bills WHERE id = ?", (bill_id,)).fetchone()
    if row is None:
        raise not_found("Счёт не найден")
    if not row["paid"]:
        conn.execute("UPDATE bills SET paid = 1, paid_at = ? WHERE id = ?", (_now_iso(), bill_id))
        row = conn.execute("SELECT * FROM bills WHERE id = ?", (bill_id,)).fetchone()
    return bill_to_dict(row)


def unpaid_bills_count(conn: sqlite3.Connection) -> int:
    return conn.execute("SELECT COUNT(*) AS n FROM bills WHERE paid = 0").fetchone()["n"]


# ---------- сбережения ----------

def savings(conn: sqlite3.Connection, year: int) -> dict:
    profile = get_profile(conn)
    category = profile["savings_category"]
    start = date(year, 1, 1)
    end = date(year, 12, 31)
    rows = conn.execute(
        "SELECT date, amount FROM transactions WHERE category = ? AND date >= ? AND date <= ?",
        (category, start.isoformat(), end.isoformat()),
    ).fetchall()
    by_month: dict[str, float] = {f"{year:04d}-{m:02d}": 0.0 for m in range(1, 13)}
    total = 0.0
    for r in rows:
        key = r["date"][:7]
        if key in by_month:
            v = abs(float(r["amount"]))
            by_month[key] += v
            total += v
    return {
        "year": year,
        "total": money(total),
        "by_month": [{"month": m, "amount": money(v)} for m, v in sorted(by_month.items())],
    }


# ---------- профиль ----------

def get_profile(conn: sqlite3.Connection) -> dict:
    conn.execute("INSERT OR IGNORE INTO profile (id) VALUES (1)")
    row = conn.execute("SELECT * FROM profile WHERE id = 1").fetchone()
    return {
        "salary_day": int(row["salary_day"]),
        "monthly_income": money(row["monthly_income"]),
        "balance": money(row["balance"]),
        "currency": row["currency"],
        "savings_category": row["savings_category"],
    }


def update_profile(conn: sqlite3.Connection, changes: dict) -> dict:
    current = get_profile(conn)
    current.update(changes)
    conn.execute(
        "UPDATE profile SET salary_day = ?, monthly_income = ?, balance = ?, currency = ?, savings_category = ? WHERE id = 1",
        (
            int(current["salary_day"]),
            money(current["monthly_income"]),
            money(current["balance"]),
            current["currency"],
            current["savings_category"],
        ),
    )
    return get_profile(conn)
