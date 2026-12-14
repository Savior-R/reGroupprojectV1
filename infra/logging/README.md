# 日志采集（Loki + Alloy）

- `loki/`：Loki 单机配置，文件系统存储，保留 168 小时；不发布宿主端口。
- `alloy/`：通过只读 `/var/run/docker.sock` 发现全部容器，按 compose service 打 `service` 标签并推送 Loki。
- 启动：`docker compose up -d loki alloy`
- 排查：`docker compose logs -f loki alloy`
- 容量：数据在命名卷 `loki-data`；需要缩短保留期时改 `limits_config.retention_period` 后重启 Loki。
- 安全：`docker.sock` 只读挂载；不要把 Loki 端口发布到宿主机或公网。
