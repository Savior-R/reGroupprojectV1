# 2026-12-19 M4 评测音频缺失导致表达维度丢失修复

## 1. 现象与原因

报告 `partial_reasons=["AUDIO_MISSING","DIMENSION_FAILED"]`、缺少表达维度；worker 日志多次出现：

```
media_audio_download_failed cause=ConnectError
evaluation job done ... status=partial dimensions=4
```

根因有两处：

1. **预签名 URL 主机不可达**：`EvaluationInputService` 调 `RecordingObjectStorage.presignGet()`，MinIO 适配器按浏览器公开端点 `M3_MINIO_PUBLIC_ENDPOINT=http://localhost:9000` 签名；eval-worker 在容器内请求 `localhost:9000` 指向自身，连接失败（`ConnectError`）。
2. **音频容器格式不匹配**：浏览器录制音频为 `audio/webm`（Opus），但 `MediaCapability.audio_features()` 只调用 `analyze_wav()`（`wave.open` 仅支持 PCM WAV），且 worker 镜像未安装 ffmpeg；即使下载成功也会返回 `None`。

表达维度 `_expression()` 在 `context.audio is None` 时直接返回缺失 `AUDIO_MISSING`，不出表达维度 → 整体 `partial` 无总分。

## 2. 改动

| 文件 | 改动 |
|---|---|
| `server/src/main/java/com/shijiangtai/m3classroom/application/port/RecordingObjectStorage.java` | 新增 `presignInternalGet(objectKey, ttl)` 默认方法（默认委托 `presignGet`，测试 / 内存适配器兼容） |
| `server/src/main/java/com/shijiangtai/m3classroom/infrastructure/storage/MinioRecordingObjectStorage.java` | 新增绑定内部端点（`m3.minio.endpoint`）的 `internalPresignClient`，`presignInternalGet` 用内部端点签名 URL |
| `server/src/main/java/com/shijiangtai/m4eval/application/EvaluationInputService.java` | manifest 的录像 URL 改用 `objectStorage.presignInternalGet(..., 15min)`，worker 可从 Compose 内网 `http://minio:9000` 下载；回放 API 仍用公开端点 |
| `ai/Dockerfile` | 安装 `ffmpeg`（apt `--no-install-recommends`），ai / eval-worker 共用 |
| `ai/app/capabilities/media.py` | 新增 `analyze_audio()`：WAV 直接解析，其他容器（WebM/Opus 等）经 ffmpeg 解码为 16 kHz 单声道 s16le PCM 后计算 RMS；下载后在线程中解码，失败记录 `media_audio_decode_failed` |
| `ai/app/capabilities/evaluation.py` | 音频缺失时表达维度不再整体丢失：使用语速 / 口头禅 / 流畅度子项并重归一化，`pause` / `volume` 置空，置信度上限 0.6，保留 `AUDIO_MISSING` partial reason |
| `ai/tests/evaluation/test_media.py`、`test_evaluation_capability.py` | 补充 `analyze_audio` 测试；更新无音频场景断言：表达维度仍在、无 pause/volume 子项、`AUDIO_MISSING`、置信度 ≤ 0.6 |
| `docs/design/06-M4-AI评测与反馈.md`、`docs/implementation/08-Python-AI-实现设计.md` | 记录 manifest 内部预签名 URL、worker ffmpeg 解码与音频缺失降级规则 |

## 3. 验证

| 项目 | 命令 / 场景 | 结果 |
|---|---|---|
| 后端定向 | `docker compose --profile test run --rm test gradle test --no-daemon --console=plain --tests 'com.shijiangtai.m4eval.application.EvaluationInputServiceTest' --tests 'com.shijiangtai.m4eval.application.EvaluationApplicationServiceTest' --tests 'com.shijiangtai.m4eval.api.EvaluationDtoContractTest' --tests 'com.shijiangtai.m4eval.application.EvaluationReportQueryServiceTest'` | 通过（`BUILD SUCCESSFUL`） |
| Python 评测定向 | `cd ai && .venv/bin/python -m pytest tests/evaluation/test_media.py tests/evaluation/test_evaluation_capability.py tests/evaluation/test_worker_engine.py tests/evaluation/test_evaluation_metrics.py tests/evaluation/test_worker_concurrency.py -q` | 通过（36 passed） |
| 真实 manifest | eval-worker 内调用 `GET /internal/evaluations/01a28db0-.../input/manifest` | 三条录像 URL host 均为 `minio:9000`（内部可达） |
| 真实 WebM 解析 | eval-worker 内以 manifest 的 `audio.webm` 调用 `MediaCapability.audio_features()` | 返回 `pause_ratio=0.78, long_pause_ratio=0.11, volume_low_ratio=0.78`（原 ConnectError 消失） |
| 镜像重建 | 重建并重启 `app` / `ai` / `eval-worker`，worker 内 `ffmpeg -version` | ffmpeg 5.1.9，容器运行正常，app history `UP` |

> 说明：此前已生成的 partial 报告不会自动重跑（M4 不提供手动重跑）；新提交会走修复后的链路并产生表达维度。Python 全量测试中 `tests/test_config.py::test_live_mode_requires_all_provider_keys` 失败是因为本地 `ai/.env` 已配置真实密钥（该测试假设缺少密钥），与本次改动无关。跨模块改动经全项目整合授权执行，待 AI / M4 Owner 追认。
