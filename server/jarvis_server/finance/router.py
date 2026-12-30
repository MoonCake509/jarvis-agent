"""HTTP-эндпоинты раздела «Финансы»."""

import math

from fastapi import APIRouter, Depends, Query, Request
from pydantic import BaseModel, field_validator

from .. import clock
from ..deps import get_conn
from ..errors import validation_error
from ..utils import parse_date, parse_dt
from . import service
from .csv_import import StatementError, parse_statement

router = APIRouter(prefix="/finance", tags=["finance"])


def _check_finite(value, name: str = "значение") -> float:
    v = float(value)
    if not math.isfinite(v):
        raise ValueError(f"{name}: ожидается конечное число")
    return v


def _date_or_none(value):
    if value is None:
        return None
    if isinstance(value, str) and not value.strip():
        return None
    return parse_date(value).isoformat()


def _parse_anchor(date_str: str | None):
    if date_str is None or not str(date_str).strip():
        return clock.today()
    return parse_date(date_str)


class TransactionIn(BaseModel):
    amount: float
    currency: str | None = None
    category: str | None = None
    description: str | None = None
    date: str | None = None
    merchant: str | None = None

    @field_validator("amount")
    @classmethod
    def _v_amount(cls, v):
        return _check_finite(v, "amount")

    @field_validator("date")
    @classmethod
    def _v_date(cls, v):
        return _date_or_none(v)


class SubscriptionIn(BaseModel):
    name: str
    amount: float
    period: str = "month"
    next_charge: str | None = None

    @field_validator("name")
    @classmethod
    def _v_name(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("название не может быть пустым")
        return v

    @field_validator("amount")
    @classmethod
    def _v_amount(cls, v):
        v = _check_finite(v, "amount")
        if v < 0:
            raise ValueError("сумма не может быть отрицательной")
        return v

    @field_validator("period")
    @classmethod
    def _v_period(cls, v):
        p = (v or "month").strip().lower()
        if p not in service.SUBSCRIPTION_PERIODS:
            raise ValueError("период: допустимо day, week, month, year")
        return p

    @field_validator("next_charge")
    @classmethod
    def _v_next(cls, v):
        return _date_or_none(v)


class RuleIn(BaseModel):
    pattern: str
    category: str
    priority: int = 0

    @field_validator("pattern")
    @classmethod
    def _v_pattern(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("шаблон не может быть пустым")
        return v

    @field_validator("category")
    @classmethod
    def _v_category(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("категория не может быть пустой")
        return v


class BudgetIn(BaseModel):
    category: str
    limit: float

    @field_validator("category")
    @classmethod
    def _v_category(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("категория не может быть пустой")
        return v

    @field_validator("limit")
    @classmethod
    def _v_limit(cls, v):
        v = _check_finite(v, "limit")
        if v < 0:
            raise ValueError("лимит не может быть отрицательным")
        return v


class BillIn(BaseModel):
    name: str
    amount: float
    due_date: str

    @field_validator("name")
    @classmethod
    def _v_name(cls, v):
        v = (v or "").strip()
        if not v:
            raise ValueError("название не может быть пустым")
        return v

    @field_validator("amount")
    @classmethod
    def _v_amount(cls, v):
        v = _check_finite(v, "amount")
        if v < 0:
            raise ValueError("сумма не может быть отрицательной")
        return v

    @field_validator("due_date")
    @classmethod
    def _v_due(cls, v):
        if v is None or not str(v).strip():
            raise ValueError("ожидается дата ГГГГ-ММ-ДД")
        return parse_date(v).isoformat()


class ProfileIn(BaseModel):
    salary_day: int | None = None
    monthly_income: float | None = None
    balance: float | None = None
    currency: str | None = None
    savings_category: str | None = None

    @field_validator("salary_day")
    @classmethod
    def _v_salary_day(cls, v):
        if v is None:
            return None
        if not (1 <= int(v) <= 31):
            raise ValueError("день зарплаты: от 1 до 31")
        return int(v)

    @field_validator("monthly_income")
    @classmethod
    def _v_income(cls, v):
        if v is None:
            return None
        v = _check_finite(v, "monthly_income")
        if v < 0:
            raise ValueError("доход не может быть отрицательным")
        return v

    @field_validator("balance")
    @classmethod
    def _v_balance(cls, v):
        if v is None:
            return None
        return _check_finite(v, "balance")

    @field_validator("currency", "savings_category")
    @classmethod
    def _v_text(cls, v):
        if v is None:
            return None
        v = v.strip()
        if not v:
            raise ValueError("значение не может быть пустым")
        return v


# ---------- импорт и операции ----------

@router.post("/import")
async def finance_import(request: Request, format: str = Query("csv"), conn=Depends(get_conn)):
    if (format or "").strip().lower() != "csv":
        raise validation_error("Поддерживается только format=csv")
    body = await request.body()
    try:
        rows, skipped = parse_statement(body)
    except StatementError as exc:
        raise validation_error(str(exc))
    return service.import_statement(conn, rows, skipped)


@router.get("/transactions")
def finance_transactions(
    conn=Depends(get_conn),
    from_: str | None = Query(None, alias="from"),
    to: str | None = None,
    category: str | None = None,
    limit: int = 100,
    offset: int = 0,
):
    if limit < 1 or limit > 1000:
        raise validation_error("limit: допустимо от 1 до 1000")
    if offset < 0:
        raise validation_error("offset: не может быть отрицательным")
    try:
        return service.list_transactions(
            conn, from_str=from_ or None, to_str=to or None, category=category or None, limit=limit, offset=offset
        )
    except ValueError as exc:
        raise validation_error(str(exc))


@router.post("/transactions")
def finance_create_transaction(body: TransactionIn, conn=Depends(get_conn)):
    return service.create_transaction(
        conn,
        amount=body.amount,
        currency=body.currency or "RUB",
        category=body.category or "",
        description=body.description or "",
        merchant=body.merchant or "",
        date_str=body.date,
    )


# ---------- сводки ----------

@router.get("/summary")
def finance_summary(period: str = "month", date: str | None = None, conn=Depends(get_conn)):
    try:
        anchor = _parse_anchor(date)
        return service.build_summary(conn, period, anchor)
    except ValueError as exc:
        raise validation_error(str(exc))


@router.get("/compare")
def finance_compare(period: str = "month", date: str | None = None, conn=Depends(get_conn)):
    try:
        anchor = _parse_anchor(date)
        return service.build_compare(conn, period, anchor)
    except ValueError as exc:
        raise validation_error(str(exc))


# ---------- подписки ----------

@router.get("/subscriptions")
def finance_subscriptions(conn=Depends(get_conn)):
    return service.list_subscriptions(conn)


@router.post("/subscriptions")
def finance_create_subscription(body: SubscriptionIn, conn=Depends(get_conn)):
    return service.create_subscription(
        conn, name=body.name, amount=body.amount, period=body.period, next_charge=body.next_charge
    )


@router.delete("/subscriptions/{sub_id}")
def finance_delete_subscription(sub_id: int, conn=Depends(get_conn)):
    return service.delete_subscription(conn, sub_id)


# ---------- до зарплаты ----------

@router.get("/until-salary")
def finance_until_salary(conn=Depends(get_conn)):
    return service.until_salary(conn)


# ---------- бюджет ----------

@router.get("/budget")
def finance_budget(month: str | None = None, conn=Depends(get_conn)):
    try:
        return service.get_budget(conn, month)
    except ValueError as exc:
        raise validation_error(str(exc))


@router.post("/budget")
def finance_set_budget(body: BudgetIn, conn=Depends(get_conn)):
    return service.set_budget(conn, category=body.category, limit=body.limit)


# ---------- правила ----------

@router.get("/rules")
def finance_rules(conn=Depends(get_conn)):
    return service.list_rules(conn)


@router.post("/rules")
def finance_create_rule(body: RuleIn, conn=Depends(get_conn)):
    return service.create_rule(conn, pattern=body.pattern, category=body.category, priority=body.priority)


@router.delete("/rules/{rule_id}")
def finance_delete_rule(rule_id: int, conn=Depends(get_conn)):
    return service.delete_rule(conn, rule_id)


# ---------- счета ----------

@router.get("/bills")
def finance_bills(conn=Depends(get_conn)):
    return service.list_bills(conn)


@router.post("/bills")
def finance_create_bill(body: BillIn, conn=Depends(get_conn)):
    return service.create_bill(conn, name=body.name, amount=body.amount, due_date=body.due_date)


@router.post("/bills/{bill_id}/pay")
def finance_pay_bill(bill_id: int, conn=Depends(get_conn)):
    return service.pay_bill(conn, bill_id)


# ---------- сбережения и профиль ----------

@router.get("/savings")
def finance_savings(year: int | None = None, conn=Depends(get_conn)):
    y = year if year is not None else clock.today().year
    if y < 2000 or y > 2100:
        raise validation_error("year: допустимо от 2000 до 2100")
    return service.savings(conn, y)


@router.get("/profile")
def finance_profile(conn=Depends(get_conn)):
    return service.get_profile(conn)


@router.post("/profile")
def finance_update_profile(body: ProfileIn, conn=Depends(get_conn)):
    changes = body.model_dump(exclude_unset=True, exclude_none=True)
    return service.update_profile(conn, changes)
