from __future__ import annotations

import json
from dataclasses import dataclass
from typing import Any

from app.schemas.evaluation import JobMessage
from app.worker.callback import CallbackError
from app.worker.config import WorkerSettings
from app.worker.consumer import EvalWorker, TopicPartition, _parse_message
from app.worker.engine import DONE, STALE

FIELDS = {
    "job_id": "44444444-4444-4444-4444-444444444444",
    "evaluation_id": "11111111-1111-1111-1111-111111111111",
    "source_type": "task_submission",
    "source_id": "33333333-3333-3333-3333-333333333333",
    "session_id": "22222222-2222-2222-2222-222222222222",
    "attempt": 1,
    "published_at": "2026-11-20T08:00:00Z",
}


@dataclass
class FakeRecord:
    offset: int
    value: Any


class FakeEngine:
    def __init__(self, outcome: str = DONE, error: Exception | None = None) -> None:
        self.outcome = outcome
        self.error = error
        self.messages: list[JobMessage] = []

    async def run(self, message: JobMessage) -> str:
        self.messages.append(message)
        if self.error:
            raise self.error
        return self.outcome


class FakeConsumer:
    def __init__(self, batches: dict[Any, list[FakeRecord]] | None = None) -> None:
        self.batches = batches or {}
        self.committed: dict[Any, int] = {}
        self.commit_calls = 0

    async def getmany(self, *, timeout_ms: int = 0, max_records: int | None = None):
        return self.batches

    async def commit(self, offsets: dict[Any, Any]) -> None:
        self.commit_calls += 1
        for topic_partition, metadata in offsets.items():
            self.committed[topic_partition] = metadata.offset


def _worker(engine: FakeEngine) -> tuple[EvalWorker, FakeConsumer, TopicPartition]:
    settings = WorkerSettings(kafka_bootstrap_servers="kafka:9092")
    consumer = FakeConsumer()
    worker = EvalWorker(settings, engine, consumer=consumer)  # type: ignore[arg-type]
    return worker, consumer, TopicPartition("evaluation.jobs", 0)


async def test_done_commits_the_next_offset() -> None:
    engine = FakeEngine(DONE)
    worker, consumer, tp = _worker(engine)
    worker._track(tp, 5)

    await worker._handle(tp, FakeRecord(5, json.dumps(FIELDS)))

    assert consumer.committed == {tp: 6}
    assert engine.messages[0].attempt == 1


async def test_stale_attempt_is_committed() -> None:
    worker, consumer, tp = _worker(FakeEngine(STALE))
    worker._track(tp, 10)

    await worker._handle(tp, FakeRecord(10, json.dumps(FIELDS)))

    assert consumer.committed == {tp: 11}


async def test_callback_failure_does_not_commit_past_the_failed_offset() -> None:
    engine = FakeEngine(DONE)
    worker, consumer, tp = _worker(engine)
    worker._track(tp, 0)
    worker._track(tp, 1)

    await worker._handle(tp, FakeRecord(0, json.dumps(FIELDS)))
    assert consumer.committed == {tp: 1}

    worker._engine = FakeEngine(error=CallbackError("java down"))  # type: ignore[assignment]
    await worker._handle(tp, FakeRecord(1, json.dumps(FIELDS)))

    # Offset 1 is the failed message; the committed position must not move past it.
    assert consumer.committed == {tp: 1}


async def test_first_failure_does_not_mark_the_message_as_processed() -> None:
    worker, consumer, tp = _worker(FakeEngine(error=CallbackError("java down")))
    worker._track(tp, 0)

    await worker._handle(tp, FakeRecord(0, json.dumps(FIELDS)))

    assert consumer.committed.get(tp, 0) == 0


async def test_invalid_message_is_dropped_and_committed() -> None:
    worker, consumer, tp = _worker(FakeEngine())
    worker._track(tp, 7)

    await worker._handle(tp, FakeRecord(7, json.dumps({"attempt": 1})))

    assert consumer.committed == {tp: 8}


async def test_read_once_tracks_and_dispatches_batch() -> None:
    engine = FakeEngine(DONE)
    settings = WorkerSettings(kafka_bootstrap_servers="kafka:9092")
    tp = TopicPartition("evaluation.jobs", 0)
    consumer = FakeConsumer({tp: [FakeRecord(3, json.dumps(FIELDS))]})
    worker = EvalWorker(settings, engine, consumer=consumer)  # type: ignore[arg-type]

    await worker._read_once()
    await worker._drain()

    assert consumer.committed == {tp: 4}
    assert len(engine.messages) == 1


def test_bytes_and_string_payloads_are_decoded() -> None:
    encoded = json.dumps(FIELDS).encode()
    assert _parse_message(encoded) == JobMessage.model_validate(FIELDS)
    assert _parse_message(json.dumps(FIELDS)) == JobMessage.model_validate(FIELDS)
    assert _parse_message(b"not-json") is None
    assert _parse_message(123) is None
