# 首轮后端全量测试失败摘要（2026-12-14）

首轮结果：1090 tests, 2 failed（均为 `WsHeartbeatIT` 上下文加载）。
根因：PostgreSQL `max_connections=100` 被多个 Spring 上下文连接池耗尽。

```
WsHeartbeatIT > pongResponseKeepsConnectionOpen() FAILED
    Caused by: org.flywaydb.core.internal.exception.sqlExceptions.FlywaySqlUnableToConnectToDbException
        Caused by: org.postgresql.util.PSQLException
WsHeartbeatIT > missingPongCloses4004WithinPongTimeout() FAILED
```

PostgreSQL 侧证据（节选）：

```
2026-12-14 02:22:07.118 UTC [787] FATAL:  sorry, too many clients already
2026-12-14 02:22:07.614 UTC [794] FATAL:  sorry, too many clients already
2026-12-14 02:22:12.120 UTC [795] FATAL:  sorry, too many clients already
2026-12-14 02:22:12.763 UTC [803] FATAL:  sorry, too many clients already
2026-12-14 02:22:13.172 UTC [804] FATAL:  sorry, too many clients already
```

修复：`server/src/main/resources/application-test.yml` 增加
`spring.datasource.hikari.maximum-pool-size: 4`；重跑 1090 tests / 0 failed。
