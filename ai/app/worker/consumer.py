"""Kafka consumer for ``evaluation.jobs`` (06 §5.1, 02 §7).

Offsets are committed manually only after the evaluation and the Java callback succeed (or the
attempt is stale / the message is invalid and dropped). A failed callback or unknown error leaves
the offset uncommitted at that message, so Kafka can redeliver it; the Java job scheduler also
retries queued / stale jobs with the documented 15 / 60 / 180 s backoff and dead-letters after the
maximum attempts.
"""

from __future__ import annotations

import asyncio
import json
import logging
from dataclasses import dataclass, field
from typing import Any

from pydantic import ValidationError

from app.schemas.evaluation import JobMessage
from app.worker.callback import CallbackError
from app.worker.config import WorkerSettings
from app.worker.engine import DONE, STALE, EvaluationEngine

try:  # worker image installs ``aiokafka``; tests may inject a fake consumer instead.
    from aiokafka import AIOKafkaConsumer
    from aiokafka.structs import OffsetAndMetadata, TopicPartition
except ImportError:  # pragma: no cover - exercised only when the extra is absent

    AIOKafkaConsumer = None

    class TopicPartition:  # type: ignore[no-redef]
        def __init__(self, topic: str, partition: int) -> None:
            self.topic = topic
            self.partition = partition

        def __hash__(self) -> int:
            return hash((self.topic, self.partition))

        def __eq__(self, other: object) -> bool:
            return (
                isinstance(other, TopicPartition)
                and self.topic == other.topic
                and self.partition == other.partition
            )

        def __repr__(self) -> str:
            return f"TopicPartition({self.topic!r}, {self.partition})"

    class OffsetAndMetadata:  # type: ignore[no-redef]
        def __init__(self, offset: int, metadata: str = "") -> None:
            self.offset = offset
            self.metadata = metadata


logger = logging.getLogger(__name__)


@dataclass
class _PartitionState:
    next_commit: int | None = None
    results: dict[int, bool] = field(default_factory=dict)


class EvalWorker:
    def __init__(
        self,
        settings: WorkerSettings,
        engine: EvaluationEngine,
        consumer: Any | None = None,
    ) -> None:
        self._settings = settings
        self._engine = engine
        self._consumer: Any = consumer
        self._semaphore = asyncio.Semaphore(max(1, settings.worker_concurrency))
        self._tasks: set[asyncio.Task[None]] = set()
        self._offsets: dict[Any, _PartitionState] = {}
        self._committed: dict[Any, int] = {}
        self._commit_lock = asyncio.Lock()

    async def run(self, stop: asyncio.Event | None = None) -> None:
        if self._consumer is None:
            if AIOKafkaConsumer is None:
                raise RuntimeError(
                    "aiokafka package is not installed; add 'aiokafka>=0.11' to the worker environment"
                )
            brokers = [
                server.strip()
                for server in self._settings.kafka_bootstrap_servers.split(",")
                if server.strip()
            ]
            self._consumer = AIOKafkaConsumer(
                self._settings.kafka_topic,
                bootstrap_servers=brokers,
                group_id=self._settings.consumer_group,
                client_id=self._settings.consumer(),
                enable_auto_commit=False,
                auto_offset_reset=self._settings.auto_offset_reset,
                max_poll_records=self._settings.batch_size,
            )
        stop = stop or asyncio.Event()
        settings = self._settings
        consumer = self._consumer
        await consumer.start()
        try:
            logger.info(
                "eval worker started consumer=%s topic=%s group=%s bootstrap=%s",
                settings.consumer(),
                settings.kafka_topic,
                settings.consumer_group,
                settings.kafka_bootstrap_servers,
            )
            while not stop.is_set():
                await self._read_once()
        finally:
            await self._drain()
            await self._commit_if_possible()
            await consumer.stop()
            self._consumer = None
            logger.info("eval worker stopped")

    async def _read_once(self) -> None:
        settings = self._settings
        try:
            batches = await self._consumer.getmany(
                timeout_ms=settings.block_ms,
                max_records=settings.batch_size,
            )
        except asyncio.CancelledError:
            raise
        except Exception as exc:
            logger.warning("kafka_poll_failed error=%s", type(exc).__name__)
            await asyncio.sleep(1.0)
            return
        for topic_partition, records in (batches or {}).items():
            for record in records or []:
                self._track(topic_partition, record.offset)
                self._schedule(topic_partition, record)
        self._prune_tasks()

    def _track(self, topic_partition: Any, offset: int) -> None:
        state = self._offsets.get(topic_partition)
        if state is None:
            state = _PartitionState()
            self._offsets[topic_partition] = state
        if state.next_commit is None:
            state.next_commit = offset

    def _schedule(self, topic_partition: Any, record: Any) -> None:
        task = asyncio.create_task(self._handle(topic_partition, record))
        self._tasks.add(task)
        task.add_done_callback(self._tasks.discard)

    async def _handle(self, topic_partition: Any, record: Any) -> None:
        offset = record.offset
        message = _parse_message(record.value)
        if message is None:
            logger.error(
                "dropping invalid evaluation message topic=%s partition=%s offset=%s",
                getattr(topic_partition, "topic", ""),
                getattr(topic_partition, "partition", ""),
                offset,
            )
            await self._finish(topic_partition, offset, True)
            return

        async with self._semaphore:
            try:
                outcome = await self._engine.run(message)
            except asyncio.CancelledError:
                raise
            except CallbackError as exc:
                logger.warning(
                    "callback failed; leaving offset uncommitted topic=%s partition=%s "
                    "offset=%s evaluation_id=%s error=%s",
                    getattr(topic_partition, "topic", ""),
                    getattr(topic_partition, "partition", ""),
                    offset,
                    message.evaluation_id,
                    exc,
                )
                await self._finish(topic_partition, offset, False)
                return
            except Exception as exc:  # never commit an unknown failure
                logger.exception(
                    "unhandled evaluation error topic=%s partition=%s offset=%s "
                    "evaluation_id=%s error=%s",
                    getattr(topic_partition, "topic", ""),
                    getattr(topic_partition, "partition", ""),
                    offset,
                    message.evaluation_id,
                    type(exc).__name__,
                )
                await self._finish(topic_partition, offset, False)
                return

        if outcome in {DONE, STALE}:
            await self._finish(topic_partition, offset, True)
        else:
            logger.warning(
                "unexpected outcome; leaving offset uncommitted topic=%s partition=%s "
                "offset=%s outcome=%s",
                getattr(topic_partition, "topic", ""),
                getattr(topic_partition, "partition", ""),
                offset,
                outcome,
            )
            await self._finish(topic_partition, offset, False)

    async def _finish(self, topic_partition: Any, offset: int, success: bool) -> None:
        state = self._offsets.get(topic_partition)
        if state is None:
            state = _PartitionState()
            self._offsets[topic_partition] = state
        if state.next_commit is None:
            state.next_commit = offset
        state.results[offset] = success
        if success:
            while state.results.get(state.next_commit) is True:
                del state.results[state.next_commit]
                state.next_commit += 1  # type: ignore[operator]
        await self._commit_if_possible()

    async def _commit_if_possible(self) -> None:
        async with self._commit_lock:
            if self._consumer is None:
                return
            pending: dict[Any, int] = {}
            for topic_partition, state in self._offsets.items():
                if state.next_commit is None:
                    continue
                # Commit the next offset to consume. If the current offset failed,
                # this stays at the failed offset (never past it).
                if state.next_commit > self._committed.get(topic_partition, -1):
                    pending[topic_partition] = state.next_commit
            if not pending:
                return
            try:
                await self._consumer.commit(
                    {
                        topic_partition: OffsetAndMetadata(offset, "")
                        for topic_partition, offset in pending.items()
                    }
                )
                self._committed.update(pending)
            except asyncio.CancelledError:
                raise
            except Exception as exc:
                logger.warning("kafka_commit_failed error=%s", type(exc).__name__)

    def _prune_tasks(self) -> None:
        if len(self._tasks) > self._settings.batch_size * 4:
            logger.warning("evaluation worker backlog tasks=%s", len(self._tasks))

    async def _drain(self) -> None:
        if not self._tasks:
            return
        pending = list(self._tasks)
        try:
            await asyncio.wait_for(
                asyncio.gather(*pending, return_exceptions=True), timeout=30.0
            )
        except asyncio.TimeoutError:
            for task in pending:
                task.cancel()
            await asyncio.gather(*pending, return_exceptions=True)


def _parse_message(raw: Any) -> JobMessage | None:
    try:
        if isinstance(raw, (bytes, bytearray)):
            raw = raw.decode("utf-8")
        if isinstance(raw, str):
            payload = json.loads(raw)
        elif isinstance(raw, dict):
            payload = raw
        else:
            return None
        if not isinstance(payload, dict):
            return None
        return JobMessage.model_validate(payload)
    except (UnicodeDecodeError, json.JSONDecodeError, ValidationError, TypeError):
        return None
