"""Shared logging setup for the FastAPI service and the evaluation worker.

Every log line carries ``request_id`` when it is emitted inside an HTTP request. The
request id is taken from ``X-Trace-Id`` (preferred) or ``X-Request-Id`` so the same value
can be followed from Nginx / Java into Python. Invalid values are replaced rather than
echoed, which keeps newlines and other control characters out of logs.
"""

from __future__ import annotations

import contextvars
import logging
import os
import re
import time
import uuid
from collections.abc import Awaitable, Callable

from starlette.middleware.base import BaseHTTPMiddleware
from starlette.requests import Request
from starlette.responses import Response

request_id_var: contextvars.ContextVar[str] = contextvars.ContextVar(
    "request_id", default="-"
)

_VALID_REQUEST_ID = re.compile(r"[A-Za-z0-9._-]{1,64}")
_HANDLER_MARKER = "_shijiangtai_handler"
_request_logger = logging.getLogger("app.request")


class _RequestIdFilter(logging.Filter):
    """Inject the current request id into every record handled by our handler."""

    def filter(self, record: logging.LogRecord) -> bool:
        record.request_id = request_id_var.get()
        return True


def _resolve_level(level: str | None) -> int:
    name = (level or os.environ.get("LOG_LEVEL", "INFO")).upper()
    value = getattr(logging, name, None)
    return value if isinstance(value, int) else logging.INFO


def configure_logging(level: str | None = None) -> None:
    """Configure root logging once; safe to call from both entrypoints.

    Existing handlers (for example pytest's caplog) are intentionally kept. Only our
    marked stream handler is added once, so repeated ``create_app`` calls in tests do
    not duplicate output.
    """

    root = logging.getLogger()
    root.setLevel(_resolve_level(level))
    for handler in root.handlers:
        if getattr(handler, _HANDLER_MARKER, False):
            return
    handler = logging.StreamHandler()
    setattr(handler, _HANDLER_MARKER, True)
    handler.addFilter(_RequestIdFilter())
    handler.setFormatter(
        logging.Formatter(
            "%(asctime)s %(levelname)s %(name)s request_id=%(request_id)s %(message)s"
        )
    )
    root.addHandler(handler)


def _clean_request_id(value: str | None) -> str | None:
    if value is not None and _VALID_REQUEST_ID.fullmatch(value):
        return value
    return None


class RequestIdMiddleware(BaseHTTPMiddleware):
    """Attach a trace id to the context and access-log every HTTP request.

    Health probes are not logged at INFO, but they still receive the response header.
    Query strings are never logged; only the path is recorded.
    """

    async def dispatch(
        self,
        request: Request,
        call_next: Callable[[Request], Awaitable[Response]],
    ) -> Response:
        incoming = request.headers.get("x-trace-id") or request.headers.get("x-request-id")
        request_id = _clean_request_id(incoming) or uuid.uuid4().hex
        token = request_id_var.set(request_id)
        started_at = time.perf_counter()
        try:
            response = await call_next(request)
            response.headers["X-Trace-Id"] = request_id
            if request.url.path != "/healthz":
                _request_logger.info(
                    "http_request method=%s path=%s status=%s duration_ms=%.1f",
                    request.method,
                    request.url.path,
                    response.status_code,
                    (time.perf_counter() - started_at) * 1000,
                )
            return response
        except Exception:
            _request_logger.exception(
                "http_request_failed method=%s path=%s duration_ms=%.1f",
                request.method,
                request.url.path,
                (time.perf_counter() - started_at) * 1000,
            )
            raise
        finally:
            request_id_var.reset(token)
