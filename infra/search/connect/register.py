#!/usr/bin/env python3
"""Register (or update) the Debezium PostgreSQL connector.

Runs once in the `search-connect-init` Compose service. Values are templated
from the environment so the same file works for the dev and demo databases.
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

CONNECT_URL = os.environ.get("KAFKA_CONNECT_URL", "http://connect:8083").rstrip("/")
CONNECTOR_NAME = os.environ.get("CONNECTOR_NAME", "shijiangtai-search")
TEMPLATE = Path("/connect/postgres-connector.json")
REPLACEMENTS = {
    "__POSTGRES_USER__": os.environ.get("POSTGRES_USER", "shijiangtai"),
    "__POSTGRES_PASSWORD__": os.environ.get("POSTGRES_PASSWORD", "shijiangtai_dev"),
    "__POSTGRES_DB__": os.environ.get("POSTGRES_DB", "shijiangtai"),
    # 10M 深分页 demo 可改为 no_data，配合 indexer 启动重建；普通 demo 保持 initial。
    "__SNAPSHOT_MODE__": os.environ.get("DEBEZIUM_SNAPSHOT_MODE", "initial"),
}


def wait_for_connect(timeout_seconds: int = 180) -> None:
    deadline = time.time() + timeout_seconds
    last_error = None
    while time.time() < deadline:
        try:
            with urllib.request.urlopen(f"{CONNECT_URL}/connectors", timeout=5) as response:
                if response.status == 200:
                    return
        except (urllib.error.URLError, TimeoutError) as error:
            last_error = error
        time.sleep(2)
    raise SystemExit(f"Kafka Connect did not become ready: {last_error}")


def main() -> None:
    config = json.loads(TEMPLATE.read_text(encoding="utf-8"))
    # Replace placeholders after parsing so passwords containing quotes or
    # backslashes cannot break the JSON document.
    for key, value in config.items():
        if isinstance(value, str):
            for placeholder, replacement in REPLACEMENTS.items():
                value = value.replace(placeholder, replacement)
            config[key] = value

    wait_for_connect()
    request = urllib.request.Request(
        f"{CONNECT_URL}/connectors/{CONNECTOR_NAME}/config",
        data=json.dumps(config).encode("utf-8"),
        method="PUT",
        headers={"Content-Type": "application/json"},
    )
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            body = response.read().decode("utf-8")
    except urllib.error.HTTPError as error:
        body = error.read().decode("utf-8", errors="replace")
        raise SystemExit(f"Connector registration failed ({error.code}): {body}")
    print(f"Registered Debezium connector {CONNECTOR_NAME}: {body[:200]}")


if __name__ == "__main__":
    try:
        main()
    except Exception as error:  # noqa: BLE001 - container init must print the cause
        print(f"Connector init failed: {error}", file=sys.stderr)
        raise
