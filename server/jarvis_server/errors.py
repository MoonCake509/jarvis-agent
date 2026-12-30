"""Единый формат ошибок API: {"error": {"code": "...", "message": "..."}}."""

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import ValidationError
from starlette.exceptions import HTTPException as StarletteHTTPException


class ApiError(Exception):
    def __init__(self, status: int, code: str, message: str):
        super().__init__(message)
        self.status = status
        self.code = code
        self.message = message


def unauthorized(message: str = "Требуется авторизация") -> ApiError:
    return ApiError(401, "unauthorized", message)


def forbidden(message: str = "Доступ запрещён") -> ApiError:
    return ApiError(403, "forbidden", message)


def not_found(message: str = "Ресурс не найден") -> ApiError:
    return ApiError(404, "not_found", message)


def validation_error(message: str) -> ApiError:
    return ApiError(422, "validation_error", message)


def not_configured(message: str) -> ApiError:
    return ApiError(503, "not_configured", message)


def error_body(code: str, message: str) -> dict:
    return {"error": {"code": code, "message": message}}


def _describe(err: dict) -> str:
    t = str(err.get("type", ""))
    loc = [str(x) for x in err.get("loc", []) if x not in ("body", "query", "path")]
    field = ".".join(loc)
    if t == "json_invalid":
        return "Некорректный JSON в теле запроса"
    msg = str(err.get("msg", "некорректное значение"))
    if msg.startswith("Value error, "):
        msg = msg[len("Value error, "):]
    if t == "missing":
        msg = "обязательное поле"
    elif t in ("int_parsing", "float_parsing", "int_type", "float_type", "int_from_float"):
        msg = "ожидается число"
    elif t in ("string_type",):
        msg = "ожидается строка"
    elif t in ("bool_parsing", "bool_type"):
        msg = "ожидается true или false"
    elif t in ("list_type",):
        msg = "ожидается список"
    elif t in ("dict_type", "model_attributes_type", "model_type"):
        msg = "ожидается объект"
    if field:
        return f"Поле «{field}»: {msg}"
    return msg


def _format_errors(errors) -> str:
    try:
        errs = list(errors)
    except TypeError:
        errs = []
    if not errs:
        return "Некорректный запрос"
    return "; ".join(_describe(e) for e in errs[:3])


def install_error_handlers(app: FastAPI) -> None:
    @app.exception_handler(ApiError)
    async def _api_error(request: Request, exc: ApiError):
        return JSONResponse(status_code=exc.status, content=error_body(exc.code, exc.message))

    @app.exception_handler(RequestValidationError)
    async def _req_validation(request: Request, exc: RequestValidationError):
        return JSONResponse(status_code=422, content=error_body("validation_error", _format_errors(exc.errors())))

    @app.exception_handler(ValidationError)
    async def _pyd_validation(request: Request, exc: ValidationError):
        return JSONResponse(status_code=422, content=error_body("validation_error", _format_errors(exc.errors())))

    @app.exception_handler(StarletteHTTPException)
    async def _http(request: Request, exc: StarletteHTTPException):
        if exc.status_code == 404:
            return JSONResponse(status_code=404, content=error_body("not_found", "Ресурс не найден"))
        if exc.status_code == 405:
            return JSONResponse(status_code=405, content=error_body("validation_error", "Метод не поддерживается"))
        if exc.status_code == 401:
            return JSONResponse(status_code=401, content=error_body("unauthorized", "Требуется авторизация"))
        if exc.status_code == 403:
            return JSONResponse(status_code=403, content=error_body("forbidden", "Доступ запрещён"))
        return JSONResponse(status_code=exc.status_code, content=error_body("validation_error", str(exc.detail)))

    @app.exception_handler(Exception)
    async def _unhandled(request: Request, exc: Exception):
        return JSONResponse(status_code=500, content=error_body("internal_error", "Внутренняя ошибка сервера"))
