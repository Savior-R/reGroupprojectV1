import re

from fastapi.testclient import TestClient

from app.config import Settings
from app.logging_config import _clean_request_id
from app.main import create_app


def _client() -> TestClient:
    return TestClient(
        create_app(settings=Settings(ai_mock=True, service_token="test-token"))
    )


def test_health_echoes_incoming_trace_id():
    with _client() as client:
        response = client.get("/healthz", headers={"X-Trace-Id": "trace-abc-123"})

    assert response.status_code == 200
    assert response.headers["X-Trace-Id"] == "trace-abc-123"


def test_invalid_trace_id_is_replaced():
    with _client() as client:
        response = client.get("/healthz", headers={"X-Trace-Id": "bad trace id!"})

    assert response.status_code == 200
    trace_id = response.headers["X-Trace-Id"]
    assert trace_id != "bad trace id!"
    assert re.fullmatch(r"[A-Za-z0-9._-]{1,64}", trace_id)


def test_clean_request_id_accepts_safe_values_only():
    assert _clean_request_id("trace-abc.123") == "trace-abc.123"
    assert _clean_request_id("bad trace id!") is None
    assert _clean_request_id("x" * 65) is None
    assert _clean_request_id(None) is None
