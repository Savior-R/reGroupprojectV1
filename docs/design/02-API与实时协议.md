# 02 API 与实时协议

> 上位文档：[需求规格说明书](../requirements/需求规格说明书.md)、[00 总体设计](00-总体设计.md)、[01 数据模型与迁移](01-数据模型与迁移.md)
> 版本：V2.10（0 名在课学生允许创建任务）　状态：第一版契约冻结　更新日期：2026-12-19
> 范围：M1—M7；M8 暂缓
> 风格：REST / JSON + WebSocket + Kafka；Java 提供公开 API，Python 只提供内部 AI API

## 1. 通用约定

- 基础路径：`/api/v1`；JSON；UTF-8；字段统一 `snake_case`（Java DTO 配置 `PropertyNamingStrategies.SNAKE_CASE`）。
- ID：UUID 字符串。
- 时间：REST 使用 ISO 8601 UTC；课堂事件 / WS 使用 session 相对毫秒 `at_ms`。
- HTTP 方法：GET 查询、POST 创建 / 动作、PUT 整体更新、PATCH 局部更新、DELETE 删除或退出。
- 认证：`Authorization: Bearer <JWT>`；WebSocket 使用短时效 ticket。
- 公开接口：注册、密码 / 邮箱验证码登录、邮箱验证码发送、微信扫码 / 回调 / 状态 / ticket exchange、注册选项、健康检查；其余默认需要认证。

## 2. 认证与网关

### 2.1 JWT

- HS256；有效期 2 小时；不做 refresh token。
- Claims：`sub`（account_id）、`roles`（授权角色数组，如 `["teacher","admin"]`）、`account_type`（主身份：student / teacher / admin / system_admin）、`school_id`（可空）、`exp`、`iat`、`jti`。V27 起 `admin` 为学校管理员、`system_admin` 为系统管理员（平台级，无 `school_id`）。
- Java 使用 Spring Security 7.1 + OAuth2 Resource Server 校验 JWT；`/api/**` 为 stateless resource server；`/internal/**` 使用单独 filter chain，要求内部 token。
- URL 级权限由自定义 `AuthorizationManager` 查询 `api_permissions` + `account_type_permissions`；**token 的 `roles` 可多值，判定取各角色权限的并集**（教师兼管理员，V14）；service 层仍做资源级权限。
- 学校管理员未绑定学校时 `school_id` 为空；建校后返回新 token。系统管理员无学校归属，`school_id` 始终为空。
- 公开注册 / OAuth 引导注册仅接受 student / teacher / admin；`system_admin` 账号由数据库初始化（V27 唯一初始账号 `sysadmin`），不开放注册与 CRUD。
- 用户名密码、邮箱验证码、微信扫码三种登录方式签发同一 claims 的 JWT；OAuth / 邮箱均不改变 token 有效期与角色范围。

### 2.2 Nginx `auth_request`

```nginx
# 公开接口：不经过 auth_request
location = /api/v1/auth/login               { proxy_pass http://java_app; }
location = /api/v1/auth/login/email         { proxy_pass http://java_app; }
location = /api/v1/auth/email/code          { proxy_pass http://java_app; }
location = /api/v1/auth/oauth/wechat/qr     { proxy_pass http://java_app; }
location = /api/v1/auth/oauth/wechat/callback { proxy_pass http://java_app; }
location = /api/v1/auth/oauth/wechat/status { proxy_pass http://java_app; }
location = /api/v1/auth/oauth/wechat/exchange { proxy_pass http://java_app; }
location = /api/v1/auth/oauth/wechat/register { proxy_pass http://java_app; }
location = /api/v1/auth/register            { proxy_pass http://java_app; }
location ^~ /api/v1/public/                 { proxy_pass http://java_app; }
location = /actuator/health      { proxy_pass http://java_app; }

# 受保护 API
location /api/ {
    auth_request /_auth;

    auth_request_set $account_id   $upstream_http_x_account_id;
    auth_request_set $account_type $upstream_http_x_account_type;
    auth_request_set $school_id    $upstream_http_x_school_id;

    proxy_set_header X-Account-Id   $account_id;
    proxy_set_header X-Account-Type $account_type;
    proxy_set_header X-School-Id    $school_id;

    proxy_pass http://java_app;
}

# WebSocket 不走 auth_request；Java 握手 GETDEL 校验 ticket
location /ws/ {
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_read_timeout 3600s;
    proxy_buffering off;
    proxy_pass http://java_app;
}

# 内部接口不暴露公网
location /internal/ { deny all; }

location = /_auth {
    internal;
    proxy_pass http://java_app/internal/auth/verify;
    proxy_pass_request_body off;
    proxy_set_header Content-Length "";
    proxy_set_header X-Original-URI $request_uri;
    proxy_set_header X-Internal-Token $INTERNAL_SERVICE_TOKEN;
}
```

- Java `/internal/auth/verify` 只对受保护 API 做认证：验签、过期、角色、学校；返回 200 + 身份头，或 401 / 403。
- 公开接口由 Nginx 直接绕过 `auth_request`；不再依赖 Spring 的 `permitAll` 穿过网关。
- `/_auth` 带内部 service token；`/internal/**` 由 Nginx `deny all`，公网不可达。
- 接口权限和资源级权限在 Java 过滤器 / service 层完成；Nginx 不解析 JWT。
- 外部请求进入 Nginx 时清掉 `X-Account-*` / `X-Internal-Token`，只信任 `auth_request` / 内部调用写入的值。

### 2.3 WebSocket ticket

- `POST /api/v1/sessions/{session_id}/ws-ticket` 返回：

```json
{
  "ticket": "opaque-short-lived-ticket",
  "expires_at": "2026-11-02T12:00:30Z"
}
```

- ticket 30 秒有效、一次性；绑定 `session_id` + `account_id`。
- 存储：Redis `SETEX ws_ticket:{ticket} 30`，value 为 `{session_id, account_id}`；握手时 `GETDEL`，缺失 / 过期返回 4001。
- WebSocket 握手：`/ws/v1/sessions/{session_id}?ticket=...`。
- 不接受长期 JWT 放 query，避免日志泄露。
- 控制 WS 断线进入 **30 秒 grace**：session 保持 `in_progress`，`SessionActor` 与运行时状态保留；30 秒内可重新申请 ticket 并重连。
- 重连握手：客户端发 `session.resume {last_seq, recording_state}`；`recording_state=active` 才允许恢复，`lost`（页面刷新 / MediaRecorder 丢失）直接 failed。
- 页面刷新、浏览器崩溃、Java 重启不做恢复；只有控制 WS 传输中断且页面仍存活时允许 grace。
- 感知 WS 断线不进入 grace，只影响 ASR / OCR；录制继续，M4 标记 partial。
- 30 秒未重连：写 `session.failed`，清理临时录像；后续 ticket 返回 409 `SESSION_FAILED`。
- M9 聊天 WS 使用独立 ticket：`POST /api/v1/chat/ws-ticket` 绑定 `account_id`，握手 `/ws/v1/chat?ticket=...`；ticket 30 秒一次性，失败关闭 4001。聊天 WS 只推送，不承载发送命令。

## 3. 接口权限

- `m1_auth.api_permissions` 存接口目录；`m1_auth.account_type_permissions` 存账号类型映射；seed 只读。
- Spring Security 自定义 `AuthorizationManager` 按 `method + path_pattern` 匹配，默认拒绝；公开接口白名单。
- 资源级权限仍在 service 层：
  - 学生可看本校全部启用课程（跨专业可加入）；只能操作自己的课程关系。
  - 教师可只读检索本校课程；只有本组课程可管理、查看任务 / 名单 / 统计；任务、提交、报告按课程老师组校验。
  - 学校管理员（`admin`）只能管理本校元数据；不能创建课程；不能访问 M7 评分 / 统计 / 导出。
  - 系统管理员（`system_admin`）不管理学校，只能访问 `/api/v1/system/**`（日志中心、数据大屏、只读审计）与本人认证接口；访问学校业务 API 返回 403。
  - M5 题库按 `school_id` 隔离。
  - M6 训练结果仅学生本人可见。
- 关键权限码：

| 权限码 | 说明 |
|---|---|
| `admin:school` | 管理本校学校信息 |
| `admin:org` | 专业 / 班级维护与导入 |
| `admin:teacher_majors` | 修改本校教师专业范围 |
| `system:logs` | 查看运行日志（仅系统管理员） |
| `system:dashboard` | 查看系统数据大屏（仅系统管理员） |
| `system:audit` | 查看系统只读审计（登录审计 / 课程审计 / 课堂事件；仅系统管理员） |
| `course:read` | 查看课程 |
| `course:create` | 创建课程（仅教师） |
| `course:manage` | 编辑课程名称 / 结束日期 |
| `course:archive` | 归档 / 恢复课程（仅管理员） |
| `course:join` / `course:leave` | 学生加入 / 退出课程 |
| `course:members:read` | 查看课程老师组 / 学生名单（本组教师 / 本校管理员） |
| `course:members:manage` | 管理课程老师组 / 学生 |
| `task:read` | 查看任务 |
| `task:create` | 创建 / 编辑任务（创建即发布） |
| `task:close` | 关闭任务 |
| `task:assignments:read` | 查看任务分配与提交名单 |
| `session:start` | 开始试讲 / 训练 |
| `session:read` | 查看本人或本课程 session |
| `session:submit` | 提交试讲 |
| `session:replay` | 回放录像 |
| `session:events:read` | 查看课堂事件 |
| `evaluation:read` | 查看 AI 评测报告 |
| `question_bank:read` | 查看题库 |
| `question_bank:manage` | 管理题库 |
| `training:template:personal` | 创建 / 编辑 / 删除个人模板、复制教师发布 |
| `training:template:read` | 查看自己的发布 / 学生可见发布 |
| `training:template:manage` | 发布 / 下架训练模板 |
| `training:session:start` | 开始训练 |
| `training:record:read` | 查看训练记录 |
| `training:record:manage` | 选中 / 删除训练记录 |
| `teacher_eval:config` | 设置任务 AI / 教师权重与打分模式 |
| `teacher_eval:read` | 查看评分名单 / 统计 / 排行榜 |
| `teacher_eval:write` | 录入 / 修改教师评分 |
| `teacher_eval:export` | 导出 CSV |
| `student_result:read` | 学生查看本人最终分 |
| `ws:session` | 建立课堂 WebSocket |

### 3.1 账号类型 → 权限矩阵

| 权限码 | 学生 | 教师 | 学校管理员 | 系统管理员 |
|---|---|---|---|---|
| `admin:school` | — | — | ✓ | — |
| `system:logs` | — | — | — | ✓ |
| `system:dashboard` | — | — | — | ✓ |
| `system:audit` | — | — | — | ✓ |
| `admin:org` | — | — | ✓ | — |
| `admin:teacher_majors` | — | — | ✓ | — |
| `course:read` | ✓ | ✓ | ✓ | — |
| `course:create` | — | ✓ | — | — |
| `course:manage` | — | ✓ | ✓ | — |
| `course:archive` | — | — | ✓ | — |
| `course:join` / `course:leave` | ✓ | — | — | — |
| `course:members:read` | — | ✓（本组） | ✓（本校） | — |
| `course:members:manage` | — | ✓ | ✓ | — |
| `task:read` | ✓ | ✓ | — | — |
| `task:create` | — | ✓ | — | — |
| `task:close` | — | ✓ | — | — |
| `task:assignments:read` | — | ✓ | — | — |
| `session:start` | ✓ | — | — | — |
| `session:read` | ✓（本人） | ✓（本课程） | — | — |
| `session:submit` | ✓ | — | — | — |
| `session:replay` | ✓（本人） | ✓（本课程） | — | — |
| `session:events:read` | ✓（本人） | ✓（本课程） | — | — |
| `evaluation:read` | ✓（本人） | ✓（本课程） | — | — |
| `question_bank:read` | — | ✓ | ✓ | — |
| `question_bank:manage` | — | ✓ | ✓ | — |
| `training:template:personal` | ✓ | ✓ | — | — |
| `training:template:read` | ✓ | ✓ | — | — |
| `training:template:manage` | — | ✓ | — | — |
| `training:session:start` | ✓ | — | — | — |
| `training:record:read` / `manage` | ✓ | — | — | — |
| `teacher_eval:config` | — | ✓ | — | — |
| `teacher_eval:read` | — | ✓ | — | — |
| `teacher_eval:write` | — | ✓ | — | — |
| `teacher_eval:export` | — | ✓ | — | — |
| `student_result:read` | ✓ | — | — | — |
| `ws:session` | ✓ | — | — | — |
| `chat:use` | ✓ | ✓ | ✓ | — |
| `notification:read` | ✓ | ✓ | ✓ | — |
| `search:use` | ✓ | ✓ | — | — |

> 表中“本人 / 本课程”只是粗粒度说明，具体资源级校验在 service 层完成。管理员一律不能访问 M7 评分、统计、导出。

## 4. 对外 REST API

### 4.1 M1 账号与组织

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| POST | `/api/v1/auth/register` | 公开 | 注册；必须确认 `account_type`，注册后不可变更；无类型切换接口 |
| POST | `/api/v1/auth/login` | 公开 | 用户名 + 密码登录，返回 JWT |
| POST | `/api/v1/auth/email/code` | 公开 | 发送邮箱登录验证码；统一 202，不暴露邮箱是否存在 |
| POST | `/api/v1/auth/login/email` | 公开 | 邮箱 + 验证码登录，返回 JWT |
| POST | `/api/v1/auth/email/bind/code` | 登录 | 向待绑定邮箱发送验证码 |
| POST | `/api/v1/auth/email/bind` | 登录 | 校验验证码并绑定 / 换绑邮箱 |
| DELETE | `/api/v1/auth/email` | 登录 | 解绑邮箱（需当前密码） |
| GET | `/api/v1/auth/oauth/wechat/qr` | 公开 | 创建微信扫码 state / 授权 URL，返回二维码内容与过期时间 |
| GET | `/api/v1/auth/oauth/wechat/callback` | 公开（微信回调） | 微信 code + state 回调；服务端换 openid / unionid，不返回 token |
| GET | `/api/v1/auth/oauth/wechat/status` | 公开 | 轮询扫码状态；授权后返回一次性 ticket |
| POST | `/api/v1/auth/oauth/wechat/exchange` | 公开 | login_ticket 换 JWT |
| POST | `/api/v1/auth/oauth/wechat/register` | 公开（registration_ticket） | OAuth 引导注册：创建账号 + 绑定微信 |
| POST | `/api/v1/auth/oauth/wechat/bind` | 登录 | 登录后绑定微信（需扫码 ticket） |
| DELETE | `/api/v1/auth/oauth/wechat` | 登录 | 解绑微信（需当前密码；最后一个登录方式拒绝） |
| GET | `/api/v1/auth/me` | 登录 | 当前账号信息 |
| GET | `/api/v1/public/schools` | 公开 | 注册可选学校 |
| GET | `/api/v1/public/schools/{school_id}/majors` | 公开 | 学校专业 |
| GET | `/api/v1/public/schools/{school_id}/grades` | 公开 | 年级选项 |
| GET | `/api/v1/public/classes` | 公开 | 按学校 / 专业 / 年级查班级 |
| POST | `/api/v1/admin/schools` | `admin:school` | 未绑定管理员创建学校 |
| GET | `/api/v1/admin/school` | `admin:school` | 本校信息 |
| PATCH | `/api/v1/admin/school` | `admin:school` | 修改本校信息 |
| GET / POST | `/api/v1/admin/majors` | `admin:org` | 专业列表 / 新增 |
| PATCH | `/api/v1/admin/majors/{major_id}` | `admin:org` | 编辑 / 停用专业 |
| POST | `/api/v1/admin/majors/import` | `admin:org` | CSV / Excel 导入；整批回滚 |
| GET | `/api/v1/admin/imports/templates/{type}` | `admin:org` | 下载导入模板；`type` 为 `major` 或 `class` |
| GET / POST | `/api/v1/admin/classes` | `admin:org` | 班级列表 / 新增 |
| PATCH | `/api/v1/admin/classes/{class_id}` | `admin:org` | 编辑 / 停用班级 |
| POST | `/api/v1/admin/classes/import` | `admin:org` | CSV / Excel 导入；整批回滚 |
| GET | `/api/v1/admin/teachers` | `admin:teacher_majors` | 本校教师列表（含 `roles`） |
| PUT | `/api/v1/admin/teachers/{account_id}/majors` | `admin:teacher_majors` | 修改教师专业范围 |
| PUT | `/api/v1/admin/teachers/{account_id}/roles` | `admin:roles` | 授予 / 撤销管理员角色（`{"admin":true}`）；不改主身份，需重新登录生效 |
| GET | `/api/v1/system/logs` | `system:logs` | 日志中心（系统管理员）：按服务 / 级别 / `trace_id` / 关键字 / 时间查询；`limit` 默认 200，最大 1000 |
| GET | `/api/v1/system/dashboard/overview` | `system:dashboard` | 系统数据大屏（系统管理员）：跨校聚合统计；`days` 默认 7（1—90），含指标 / 趋势 / 分布 / 学校 Top 5 |
| GET | `/api/v1/system/audit` | `system:audit` | 只读审计（系统管理员）：`category=login\|course\|classroom`，可选 `from` / `to`（ISO-8601 Instant）、`keyword`、`limit`（默认 100，1—500）；仅查询业务库审计表，不写业务表 |

#### 4.1.1 邮箱验证码与微信扫码

```json
POST /api/v1/auth/email/code
{"email":"user@example.com","purpose":"login"}
→ 202 {"accepted":true}

POST /api/v1/auth/login/email
{"email":"user@example.com","code":"123456"}
→ 200 {"token":"...","expires_at":"...","me":{...}}
```

```json
GET /api/v1/auth/oauth/wechat/qr
→ 200 {"state":"...","authorize_url":"https://open.weixin.qq.com/connect/qrconnect?...",
        "expires_at":"..."}

GET /api/v1/auth/oauth/wechat/status?state=...
→ 200 {"status":"pending|scanned|authorized|needs_registration|expired|failed",
        "ticket":"..."}          # authorized 时一次性 login_ticket
                                  # needs_registration 时 registration_ticket

POST /api/v1/auth/oauth/wechat/exchange
{"ticket":"..."} → 200 {"token":"...","expires_at":"...","me":{...}}

POST /api/v1/auth/oauth/wechat/register
{"ticket":"...","account_type":"student","username":"张三","password":"********",
 "school_id":"...","major_id":"...","class_id":"..."} → 201 {"token":"...","me":{...}}
```

- 需登录的绑定 / 解绑接口使用 `auth:self` 权限码（M1 seed）；公开登录 / 扫码 / 回调接口不写入 `api_permissions`，由 Nginx 白名单 + Spring `permitAll` 放行。
- **URL 级权限由 `PermissionAuthorizationManager` 按 `api_permissions` 表判定**（RBAC）：`/api/v1/auth/**`、`/api/v1/admin/**` 与 `/api/v1/system/**` 已接入（M1）；表中查不到规则一律拒绝（fail closed），避免漏配被默认放行。M2—M7 路径暂用「登录即可」，待各自 owner 核对权限种子后再切换。
- 系统管理员隔离：仅拥有 `system_admin` 角色的账号访问其余 `/api/v1/**`（学校业务 API）由 `SecurityConfig` 统一返回 403；学校管理员 / 教师 / 学生访问 `/api/v1/system/**` 由权限表拒绝（403）。
- 旧 `admin:logs` 与旧路径 `/api/v1/admin/logs` 在 V27 删除 / 不可访问。
- 数据级校域（跨校拒绝）不属 RBAC 范畴，仍由服务层 `CROSS_SCHOOL_ACCESS` 校验；两者互补：RBAC 管「能不能调这个接口」，数据权限管「能操作哪些行」。
- 所有失败统一 `UNAUTHORIZED` 或 `VALIDATION_ERROR`，不区分邮箱 / 账号 / 微信身份是否存在。
- 验证码限流：重发 60 秒；邮箱 5 次 / 小时；IP 20 次 / 小时；超限 429 `RATE_LIMITED`。
- 微信 state / ticket 过期、重放、provider 失败：`VALIDATION_ERROR` / `SERVICE_UNAVAILABLE`；不签发 JWT。
- `auth_login_events` 记录 `event_type`（`login` / `bind` / `unbind`）/ method / provider / success / ip / user_agent；响应与日志不含验证码、access token、JWT 以外的敏感值。

### 4.2 M2 课程

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/courses` | `course:read` | 课程列表；学生默认本校启用课程，`scope=joined` 只返回本人已加入课程；教师仅本组课程；管理员本校全部（含归档） |
| GET | `/api/v1/courses/teacher-candidates` | `course:read` | 建课老师组候选；`major_ids` 必填，同校同专业教师 |
| GET | `/api/v1/courses/{course_id}/audit-logs` | `course:read` | 最近课程元数据变更；`limit` 默认 3，最大 50；老师组 / 管理员可读 |
| POST | `/api/v1/courses` | `course:create` | 教师创建课程；`name` / `major_ids` 必填，`code` / `description` / `teacher_ids` / `end_at` 可选 |
| GET | `/api/v1/courses/{course_id}` | `course:read` | 课程详情；教师仅可读本组课程，非本组返回 `TEACHER_NOT_IN_GROUP` |
| PATCH | `/api/v1/courses/{course_id}` | `course:manage` | 编辑名称 / `end_at` |
| POST | `/api/v1/courses/{course_id}/archive` | `course:archive` | 管理员归档 |
| POST | `/api/v1/courses/{course_id}/restore` | `course:archive` | 管理员恢复 |
| GET | `/api/v1/courses/{course_id}/teachers` | `course:members:read` | 老师组 |
| POST | `/api/v1/courses/{course_id}/teachers` | `course:members:manage` | 添加教师 |
| DELETE | `/api/v1/courses/{course_id}/teachers/{account_id}` | `course:members:manage` | 移出教师 |
| GET | `/api/v1/courses/{course_id}/students` | `course:members:read` | 学生名单；`include_history` 可含退出 / 移出 |
| POST | `/api/v1/courses/{course_id}/students/class` | `course:members:manage` | 按班级批量添加；逐行结果 |
| POST | `/api/v1/courses/{course_id}/students/account` | `course:members:manage` | 按账号 ID 添加；单条 |
| DELETE | `/api/v1/courses/{course_id}/students/{account_id}` | `course:members:manage` | 移出学生 |
| POST | `/api/v1/courses/{course_id}/join` | `course:join` | 学生加入 |
| POST | `/api/v1/courses/{course_id}/leave` | `course:leave` | 学生退出 |

- 2026-12-05 契约变更：学生可检索本校全部启用课程并跨专业加入；`course_majors` 不再作为学生可见性 / 加入 / 拉人校验条件，仅用于课程分类与教师创建 / 老师组校验。

### 4.3 M3 课堂与录制

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/student/tasks` | `task:read` | 学生任务列表 |
| GET | `/api/v1/student/tasks/{task_id}` | `task:read` | 学生任务详情 / 面试前检查；按角色裁剪 |
| GET | `/api/v1/courses/{course_id}/tasks` | `task:read` | 课程任务列表 |
| POST | `/api/v1/courses/{course_id}/tasks` | `task:create` | 创建并发布任务；可传 `source_training_template_id` 从本人教师模板预填 |
| GET | `/api/v1/tasks/{task_id}` | `task:read` | 任务详情 |
| PATCH | `/api/v1/tasks/{task_id}` | `task:create` | 编辑任务；仅无 session / 提交时允许，成功后生成新配置快照与分配名单 |
| POST | `/api/v1/tasks/{task_id}/close` | `task:close` | 关闭任务 |
| DELETE | `/api/v1/tasks/{task_id}` | `task:create` | 软删除任务；课程老师组；有进行中 session 时拒绝 |
| POST | `/api/v1/tasks/{task_id}/material` | `task:create` | 上传 / 替换参考材料（multipart） |
| GET | `/api/v1/tasks/{task_id}/material` | `task:read` | 材料元数据 + 解析文本（教师组） |
| DELETE | `/api/v1/tasks/{task_id}/material` | `task:create` | 删除参考材料 |
| GET | `/api/v1/tasks/{task_id}/assignments` | `task:assignments:read` | 分配与提交名单 |
| POST | `/api/v1/tasks/{task_id}/sessions` | `session:start` | 学生创建试讲 session |
| GET | `/api/v1/sessions/{session_id}` | `session:read` | session 详情 |
| POST | `/api/v1/sessions/{session_id}/start` | `session:start` | 开始录制 / 课堂（幂等兜底） |
| POST | `/api/v1/sessions/{session_id}/end` | `session:start` | 结束课堂 |
| POST | `/api/v1/sessions/{session_id}/cancel` | `session:start` | 取消未开始 / 进行中的任务 session；abort multipart |
| POST | `/api/v1/sessions/{session_id}/submit` | `session:submit` | 提交试讲 |
| GET | `/api/v1/sessions/{session_id}/replay` | `session:replay` | 回放数据 |
| GET | `/api/v1/sessions/{session_id}/events` | `session:events:read` | 事件历史 |
| GET | `/api/v1/sessions/{session_id}/texts` | `session:read` | 统一文本流（教师 / 学生 / 考官），按时间 / 说话人过滤 |
| GET | `/api/v1/sessions/{session_id}/recordings` | `session:read` | 录像列表 |
| POST | `/api/v1/sessions/{session_id}/recordings/{stream_type}/multipart/start` | `session:start` | 创建 MinIO multipart，返回 `upload_id` / `part_size` / `object_key` |
| POST | `/api/v1/sessions/{session_id}/recordings/{stream_type}/multipart/part-url` | `session:start` | 获取下一段 part 预签名 PUT URL |
| POST | `/api/v1/sessions/{session_id}/recordings/{stream_type}/multipart/complete` | `session:start` | 提交 parts、duration、size、mime、offset_ms（可选，缺省 0） |
| POST | `/api/v1/sessions/{session_id}/recordings/{stream_type}/multipart/abort` | `session:start` | 中止 multipart，清理分片 |
| POST | `/api/v1/sessions/{session_id}/ws-ticket` | `ws:session` | WebSocket ticket |
| POST | `/api/v1/sessions/{session_id}/perception/screen` | `session:start` | 上传屏幕截图（JPEG + `at_ms` + `change_score`）；202，Java 异步 OCR |

- `stream_type`：`camera` / `screen` / `audio`。
- 分片：MediaRecorder timeslice 5 秒，缓冲至 5 MB 上传；第一段保留，补 WebM 时长后重传 part 1 再 complete。
- `complete` 的 `offset_ms`：该路录制开始相对本轮 t0（最早启动的录制流）的毫秒偏移，非负，缺省 0；服务端写入 `sessions.stream_offsets` 与 `recording_streams.offset_ms`，回放 manifest 原样返回。
- 提交按模式校验 `required_streams`：自由 / 情景 camera + screen + audio；结构化面试 camera + audio；缺任一必需流返回 `RECORDING_INCOMPLETE` 并列出缺失流。
- 回放只支持 Chrome / Edge 的 WebM。
- 感知通道：`WS /ws/v1/sessions/{session_id}/perception?ticket=...` 只传二进制音频；控制 WS 只传命令 / 事件。
- 结构化面试复用同一套 session / WS，区别在任务 `mode=interview` 与题目配置。
- 训练 session 复用 `/api/v1/training/sessions`，不进入学生任务列表。
- 2026-11-16 起，训练 session 也走同一套 `/api/v1/sessions/{id}`、WS 控制通道与三路录制接口；`SessionView.task_id` 为 `null`、`session_type=training`，录制对象键为 `recordings/{school_id}/training/{session_id}/{stream}.webm`。
- M7 学生成绩详情 `/api/v1/submissions/{submission_id}/result` 增加 `session_id` 字段，用于前端跳转 M3 回放页；`ai_report_url` / `replay_url` 保留兼容，但前端改用内部报告与回放路由。
- **学生可见性**：学生任务 / session / WS 快照不得返回 `reference_material`、`answer_points`、`rubric_weights`、虚拟学生参数与个性文本；只返回课题、模式、时长、虚拟学生姓名 / 头像 / 状态。教师组任务详情可返回完整配置。
- **开始 / 结束**：课堂进行中以 WS 命令 `session.start` / `teacher.end_session` 为主；REST `/start` / `/end` 只做服务端幂等兜底，不作为页面刷新恢复。页面刷新按 recording_state=lost 处理，session failed。

### 4.4 M4 评测

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/submissions/{submission_id}/evaluation` | `evaluation:read` | 按提交件查评测 |
| GET | `/api/v1/evaluations/{evaluation_id}` | `evaluation:read` | 评测详情 / 状态 |
| GET | `/api/v1/evaluations/{evaluation_id}/report` | `evaluation:read` | 报告：总分、维度、雷达、建议 |
| GET | `/api/v1/evaluations/{evaluation_id}/issues` | `evaluation:read` | 问题定位与建议 |
| GET | `/api/v1/training/records/{record_id}/evaluation` | `evaluation:read` | 训练评测报告（06 §9.2 DTO），仅本人；由 M4 提供，M6 复用 |

- 不提供手动重跑；失败由系统自动重试。
- `partial` 报告展示已完成维度，不展示总分。
- `failed` 请求 `/report` 返回 422 `EVALUATION_FAILED`；失败原因从 `/evaluations/{id}` 查询。

### 4.5 M5 题库

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/question-bank/categories` | `question_bank:read` | 类别列表 |
| POST | `/api/v1/question-bank/categories` | `question_bank:manage` | 新增类别 |
| PATCH | `/api/v1/question-bank/categories/{category_id}` | `question_bank:manage` | 编辑 / 停用类别 |
| GET | `/api/v1/question-bank/questions` | `question_bank:read` | 题目列表 / 筛选 / 分页 |
| POST | `/api/v1/question-bank/questions` | `question_bank:manage` | 新增题目 |
| PATCH | `/api/v1/question-bank/questions/{question_id}` | `question_bank:manage` | 编辑 / 停用题目 |
| POST | `/api/v1/admin/question-bank/demo-init` | `question_bank:manage` | 仅 demo profile：初始化本校演示题库 |

- 题目字段仅 `stem`、`answer_points`、`category_id`、`status`。
- M3 结构化面试选题复用 `GET /question-bank/questions`；发布时快照。

### 4.6 M6 训练

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET / POST | `/api/v1/training/my-templates` | `training:template:personal` | 本人个人模板列表 / 从零创建 |
| GET / PATCH | `/api/v1/training/my-templates/{template_id}` | `training:template:personal` | 本人模板详情 / 编辑；发布中教师配置锁定 |
| DELETE | `/api/v1/training/my-templates/{template_id}` | `training:template:personal` | 软删除；自动下架发布、释放额度、清理关联记录 / 材料 |
| POST | `/api/v1/training/my-templates/from-publication` | `training:template:personal` | 学生复制教师发布到个人模板 |
| GET | `/api/v1/training/my-templates/{template_id}/task-config` | `training:template:personal` | 教师任务预填配置 |
| POST | `/api/v1/training/template-materials` | `training:template:personal` | 上传 / 解析模板参考材料 |
| DELETE | `/api/v1/training/template-materials/{material_id}` | `training:template:personal` | 删除未附着模板材料 |
| GET | `/api/v1/training/publications` | `training:template:manage` | 本人发布列表（教师） |
| POST | `/api/v1/training/my-templates/{template_id}/publications` | `training:template:manage` | 发布到课程 |
| POST | `/api/v1/training/publications/{publication_id}/unpublish` | `training:template:manage` | 下架发布 |
| GET | `/api/v1/student/training/templates` | `training:template:read` | 学生可见的教师发布 |
| GET | `/api/v1/student/training/templates/{publication_id}` | `training:template:read` | 学生发布公开配置 |
| POST | `/api/v1/training/materials` | `training:session:start` | 上传自由训练参考材料 |
| DELETE | `/api/v1/training/materials/{material_id}` | `training:session:start` | 删除未使用材料 |
| POST | `/api/v1/training/sessions` | `training:session:start` | 开始训练；传 `template_id` 或 `publication_id` |
| GET | `/api/v1/training/sessions/{session_id}` | `training:session:start` | 训练 session |
| POST | `/api/v1/training/sessions/{session_id}/end` | `training:session:start` | 结束训练 |
| POST | `/api/v1/training/sessions/{session_id}/cancel` | `training:session:start` | 取消未开始训练 |
| POST | `/api/v1/training/records` | `training:record:manage` | 选中一次训练生成评测 |
| GET | `/api/v1/training/records` | `training:record:read` | 本人训练记录 |
| GET | `/api/v1/training/records/{record_id}` | `training:record:read` | 本人记录详情 |
| DELETE | `/api/v1/training/records/{record_id}` | `training:record:manage` | 删除训练记录 |

- 旧 `/api/v1/training/templates`（GET / POST）与 `/api/v1/training/templates/{template_id}/unpublish` 由 `my-templates` / `publications` 接口替代；迁移期可保留只读兼容，代码迁移完成后删除。

### 4.7 M7 教师评测

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/tasks/{task_id}/grading-config` | `teacher_eval:config` | 任务 AI / 教师权重与模式 |
| PUT | `/api/v1/tasks/{task_id}/grading-config` | `teacher_eval:config` | 设置权重 / 模式 |
| DELETE | `/api/v1/tasks/{task_id}/teacher-scores` | `teacher_eval:config` | 清空任务全部教师评分并解锁 |
| GET | `/api/v1/tasks/{task_id}/grading-submissions` | `teacher_eval:read` | 评分名单与状态 |
| PUT | `/api/v1/submissions/{submission_id}/teacher-score` | `teacher_eval:write` | 单条教师评分 / 评语 |
| POST | `/api/v1/tasks/{task_id}/teacher-scores/batch` | `teacher_eval:write` | 批量保存 |
| GET | `/api/v1/tasks/{task_id}/stats` | `teacher_eval:read` | 任务 / 班级统计、薄弱项 |
| GET | `/api/v1/tasks/{task_id}/leaderboard` | `teacher_eval:read` | 排行榜 |
| GET | `/api/v1/courses/{course_id}/stats` | `teacher_eval:read` | 课程统计 |
| GET | `/api/v1/tasks/{task_id}/export` | `teacher_eval:export` | CSV 导出 |
| GET | `/api/v1/student/results` | `student_result:read` | 学生本人成绩列表 |
| GET | `/api/v1/submissions/{submission_id}/result` | `student_result:read` / `teacher_eval:read` | 学生本人 / 老师组最终分 / 评语 |

- 管理员没有 `teacher_eval:*` 权限，访问返回 403。
- M7 统计只使用 `completed` 最终分；`pending_*` / `ai_partial` / `ai_failed` 单独计数。
- `GET /submissions/{submission_id}/result` 返回 `session_id`，前端据此进入 `/student/sessions/{session_id}/review`；报告入口使用 `/submissions/{submission_id}/report`，不再直接打开内部 API URL。
- `GET /tasks/{task_id}/grading-submissions` 的每行新增 `session_id`，教师评分页据此内嵌 M3 回放；M3 仍按课程老师组 + 已提交校验访问。

### 4.8 M9 消息与通知

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/chat/contacts` | `chat:use` | 可聊天联系人（同校 + 共享课程 / 管理员规则） |
| GET | `/api/v1/chat/conversations` | `chat:use` | 会话列表、最后消息、未读数、在线状态 |
| POST | `/api/v1/chat/conversations` | `chat:use` | 打开或创建与 `peer_account_id` 的会话 |
| GET | `/api/v1/chat/conversations/{conversation_id}/messages` | `chat:use` | 消息历史，`before` / `limit` 翻页 |
| POST | `/api/v1/chat/conversations/{conversation_id}/messages` | `chat:use` | 发送文本消息，`client_message_id` 幂等 |
| POST | `/api/v1/chat/conversations/{conversation_id}/read` | `chat:use` | 推进当前账号已读游标 |
| POST | `/api/v1/chat/ws-ticket` | `chat:use` | 一次性 WebSocket ticket（30 秒） |
| GET | `/api/v1/notifications` | `notification:read` | 通知列表（消息 + 系统）与未读计数 |
| GET | `/api/v1/notifications/unread-count` | `notification:read` | 导航栏铃铛计数 |
| POST | `/api/v1/notifications/read-all` | `notification:read` | 全部已读（会话 + 系统通知） |
| POST | `/api/v1/notifications/{notification_id}/read` | `notification:read` | 单条已读；`message:<conversation_id>` 表示会话 |

- 会话对规范化 `user_low < user_high`；同一对用户同校唯一。
- 联系人 / 会话不返回邮箱、手机号等 PII；消息正文不写日志。
- 非参与者统一 404 `CHAT_CONVERSATION_NOT_FOUND`；跨校 / 无共享课程 / 自己与自己 403 `CHAT_NOT_ELIGIBLE`。
- 详细 DTO 与时序见 [17 M9 消息与通知](17-M9-消息与通知.md)。

### 4.9 M10 全局搜索

| 方法 | 路径 | 权限 | 说明 |
|---|---|---|---|
| GET | `/api/v1/search` | `search:use` | `q` / `type` / `page` / `size` / `cursor`；按角色范围返回分组结果、计数、高亮、`has_more` / `next_cursor` |
| GET | `/api/v1/search/suggest` | `search:use` | 可选；标题建议，v1 可先不实现 |

- 学生：本校全部课程、本人任务 / 报告 / 模板；教师：自己的课程与任务、全校题库、自己的模板；管理员无 `search:use`，API 403。
- 深分页：`page * size` 超过 `max-result-window`（默认 10,000）后必须回传上一页的 `next_cursor`；后端用 `search_after`，不支持任意跳页。
- ES / Kafka 不可用返回 503 `SEARCH_UNAVAILABLE`；不返回未授权计数或正文。
- 详细索引与同步见 [18 M10 全局搜索](18-M10-全局搜索.md)。

## 5. 内部 API

### 5.1 Java 内部接口

| 方法 | 路径 | 调用方 | 说明 |
|---|---|---|---|
| GET / POST | `/internal/auth/verify` | Nginx | 验 JWT，返回身份头 |
| POST | `/internal/evaluations/{evaluation_id}/start` | Python worker | 标记评测开始；幂等 |
| GET | `/internal/evaluations/{evaluation_id}/input/manifest` | Python worker | 配置、session、录像 URL、counts、flags |
| GET | `/internal/evaluations/{evaluation_id}/input/texts` | Python worker | 统一文本分页 |
| GET | `/internal/evaluations/{evaluation_id}/input/frames` | Python worker | 帧分页 |
| GET | `/internal/evaluations/{evaluation_id}/input/events` | Python worker | 事件分页 |
| POST | `/internal/evaluations/{evaluation_id}/result` | Python worker | 回传评测结果；幂等 |
| POST | `/internal/evaluations/{evaluation_id}/fail` | Python worker | 回传失败 / partial |
| POST | `/internal/search/reindex` | 运维 / M10 indexer | 全量重建 ES 索引；可选 `type=course|task|report|question|template`；内部令牌保护，不经 Nginx 公网路由 |

- 内部接口只接受内网 / service token；不经过 Nginx 公网路由。
- `result` 请求体：

```json
{
  "job_id": "uuid",
  "attempt": 1,
  "status": "completed",
  "model_version": "deepseek-flash",
  "prompt_version": "m4-eval-v1",
  "rubric_version": "m4-rubric-v1",
  "dimensions": [
    {"dimension": "content", "score": 82.5, "sub_scores": {}, "confidence": 0.86}
  ],
  "issues": [
    {"dimension": "content", "start_ms": 12000, "end_ms": 18000, "severity": "medium", "evidence": "...", "suggestion": "..."}
  ],
  "partial_reasons": [],
  "input_flags": {},
  "token_usage": {"prompt": 12000, "completion": 1800}
}
```

- `attempt` 与 `job_id` 一起用于幂等；Java 只接受当前 attempt，旧 attempt 忽略。
- 输入分页接口按 `after_id` / `after_ts` / `after_seq` 游标，默认 500 / 200 / 500 条。

### 5.2 Python AI 内部接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/internal/v1/llm/chat` | 文本对话 / 流式 |
| POST | `/internal/v1/llm/json` | 结构化 JSON 输出 |
| POST | `/internal/v1/ocr` | 图片 OCR，返回文本 / 框 / 置信度 |
| POST | `/internal/v1/vision/analyze` | 关键帧视觉分析 |
| WS | `/internal/v1/asr/stream` | 流式 ASR |
| POST | `/internal/v1/classroom/question` | 生成虚拟学生提问 |
| POST | `/internal/v1/classroom/answer` | 生成学生回答 |
| POST | `/internal/v1/classroom/classify` | 教师话语分类 |

- Python 服务无状态；请求自带上下文；响应返回 `model_version` / `prompt_version`。
- `classroom/question` / `answer` 返回 `{text, context_sufficient, input_question_complete, output_complete, missing, confidence, model_version, prompt_version}`；Java 根据 flags 扩窗重试（2 → 4 → 6 分钟，最多 3 次）。
- 认证：`X-Service-Token` 或 mTLS；只在内网暴露。
- 统一错误格式与 REST 相同。

## 6. WebSocket 协议

### 6.1 连接

```text
WS /ws/v1/sessions/{session_id}?ticket=...             # 控制通道：命令 / 事件
WS /ws/v1/sessions/{session_id}/perception?ticket=...  # 感知通道：二进制 PCM 音频
```

- 仅 session 所属学生可连接；`session_type` 为 `task` 或 `training`。
- 握手校验 ticket + session + account；失败关闭 4001。
- 控制通道连接后服务端发送 `session.snapshot`，包含 `last_seq`、当前状态、面试当前题 / `answer_id` / 剩余时间、虚拟学生当前状态、录制状态。
- 控制通道断线进入 30 秒 grace；session 保持 `in_progress`，`SessionActor` 内存状态保留；30 秒内可重新申请 ticket 重连。
- 重连后客户端发 `session.resume {last_seq, recording_state}`；`recording_state=active` 才允许恢复；服务端回 `session.resumed` 并补发 `last_seq` 之后的事件。
- 页面刷新 / 浏览器崩溃 / `recording_state=lost` / 30 秒超时 / Java 重启：session `failed`，不做恢复。
- 感知通道首条 JSON：`{type:"audio.start", format:"pcm16", sample_rate:16000, channels:1}`；随后二进制音频帧；`audio.stop` 结束；不使用事件信封。
- 感知通道失败只影响 ASR / OCR，录制继续（M4 partial）；感知 WS 可独立重连。

### 6.2 信封

服务端事件：

```json
{
  "v": 1,
  "type": "student.hand_raised",
  "event_id": "uuid",
  "seq": 42,
  "at_ms": 12345,
  "session_id": "uuid",
  "payload": {}
}
```

客户端命令：

```json
{
  "v": 1,
  "type": "teacher.call_on",
  "command_id": "uuid",
  "payload": {"student_id": "uuid", "hand_raise_id": "uuid"}
}
```

- `seq` 按 session 单调递增；初始连接由 `session.snapshot.last_seq` + 后续事件保证连续；重连时用 `session.resume.last_seq` 补发，补不齐才失败。
- `session.time_tick` / `ping` 不回放；快照已包含当前计时。
- `at_ms` 是 session 相对毫秒；客户端只用它渲染，不用本地计时器判断。
- `command_id` 用于幂等；服务端回 `server.ack`。
- 消息大小限制 64 KB；超限关闭 4005。

### 6.3 客户端命令

| 命令 | payload | 说明 |
|---|---|---|
| `recording.ready` | `{streams:[{stream_type,status}]}` | 客户端录制器就绪；服务端确认必需流 |
| `session.start` | `{}` | 开始课堂；前置 `recording.ready` |
| `session.resume` | `{last_seq, recording_state}` | 30 秒 grace 内重连；`recording_state=active/lost` |
| `teacher.ask_class` | `{}` | 向全班提问，触发举手窗口；intent=answer |
| `teacher.ask_student_question` | `{}` | **2026-12-19 起已关闭**：返回错误 `FORBIDDEN`「虚拟学生自主提问功能已关闭」；原为让学生提问、触发举手窗口 intent=student_question |
| `teacher.call_on` | `{student_id, hand_raise_id}` | 点名 |
| `teacher.mark_answer` | `{answer_id, correctness}` | 对 / 错 / 不完整 |
| `teacher.manage_student` | `{student_id, action}` | 提醒 / 管理纪律 |
| `teacher.end_dialogue` | `{dialogue_id}` | 只结束当前对话，回 `waiting_hands`；不结束整个问答 |
| `teacher.end_qa` | `{}` | 结束整个问答，回到讲解 |
| `teacher.end_session` | `{}` | 结束试讲 |
| `interview.next_question` | `{}` | 下一题 |
| `interview.end` | `{}` | 结束面试 |
| `time.sync` | `{client_time_ms}` | 时钟同步 |
| `pong` | `{client_time_ms}` | 心跳响应 |

- `correctness`：`correct` / `partial` / `wrong`。
- `action`：`remind` 等；后续扩展。
- 非法状态下的命令返回 `error`，不改变状态。

### 6.4 服务端事件

| 事件 | payload | 说明 |
|---|---|---|
| `session.snapshot` | `{state, mode, public_config, virtual_students, interview, recording, last_seq, elapsed_ms}` | 连接 / 重连的初始状态；`interview` 只含当前题、题号、`answer_id`、剩余时间；不含参考材料 / 答案要点 / 虚拟学生参数 |
| `session.started` | `{started_at_ms}` | 课堂开始（t0） |
| `session.time_tick` | `{elapsed_ms, remaining_ms?, discipline_level, states}` | 每秒 tick；不落库回放 |
| `session.ended` | `{reason, duration_ms}` | 课堂结束 |
| `session.failed` | `{reason, error_code?}` | 30 秒 grace 超时 / 录制丢失 / 技术失败 |
| `session.resumed` | `{last_seq, server_time_ms}` | 重连成功；随后补发缺失事件 |
| `recording.ready_ack` | `{required_streams, ok}` | 服务端确认录制器就绪，允许 session.start |
| `session.state` | `{state}` | session 状态变化 |
| `classroom.state_changed` | `{from, to, qa_phase, trigger}` | 讲解 / 问答 / 结束切换 |
| `classroom.question_asked` | `{intent, source}` | 老师提问 / 让学生提问 |
| `classroom.question_suggested` | `{confidence}` | 语音低置信，等待教师确认 |
| `classroom.hand_window_timeout` | `{hand_raise_ids}` | 30 秒未点名 |
| `classroom.qa_ended` | `{reason}` | 问答结束 |
| `classroom.discipline_level_changed` | `{from, to, distracted_count, whispering_count, noisy_ratio, avg_attention, duration_ms, reason}` | 课堂纪律聚合；record-only |
| `student.state_changed` | `{student_id, from, to, reason}` | 单个学生行为状态变化 |
| `student.hand_raised` | `{student_id, hand_raise_id, reason?, question_preview?}` | 举手；`reason=prompted`（本轮）/ `spontaneous`（A 阶段预留）；`question_preview` 只作 UI，权威文本用 `text_id` |
| `student.hand_lowered` | `{student_id, hand_raise_id, reason}` | 放下手 |
| `student.question` | `{student_id, text_id, question_id, dialogue_id?, turn?}` | 学生提问；全文在 `session_texts` |
| `student.answer` | `{student_id, answer_id, text_id, quality, dialogue_id?, turn?}` | 学生回答；全文在 `session_texts` |
| `student.follow_up` | `{student_id, answer_id, text_id, dialogue_id?, turn?}` | 追问；全文在 `session_texts` |
| `teacher.called_on` | `{student_id, hand_raise_id?}` | 点名 |
| `teacher.marked` | `{answer_id, correctness}` | 对 / 错 / 不完整；仅教师手动写 |
| `teacher.management_action` | `{student_id, action}` | 提醒 / 管理 |
| `teacher.reply` | `{dialogue_id, turn, text_id, intent, confidence, student_name?, polarity?}` | 教师回合；评论 / 追问 / 坐下 / 结束问答前写入；全文在 `session_texts` |
| `teacher.intent_classified` | `{text_id, primary_intent, confidence, intents:[{label, confidence}], student_name?, polarity?, model_version}` | 教师意图分类结果；record-only，不代表动作已执行 |
| `dialogue.started` | `{dialogue_id, student_id, initiator}` | 对话开始；`initiator=teacher` / `student` |
| `dialogue.ended` | `{dialogue_id, student_id, reason, rounds}` | 对话结束；`reason` 含 `teacher` / `sit_down` / `no_follow_up` / `max_rounds` / `qa_ended` / `qa_restarted` / `session_ended` |
| `discipline.event` | `{level, student_ids, event_type}` | 走神 / 说话 / 吵闹；与 05A 对齐 |
| `interview.question_shown` | `{question_id, order, total, text}` | 面试题目 |
| `interview.answer_started` / `interview.answer_ended` | `{question_id, answer_id}` | 回答时间线 |
| `interview.next_question` | `{question_id, order}` | 下一题 |
| `interview.ended` | `{}` | 面试结束 |
| `submission.created` | `{submission_id}` | 提交成功（M3 任务） |
| `perception.screen_changed` | `{frame_id, at_ms, frame_type}` | 屏幕 OCR / 变化 |
| `perception.acoustic` | `{at_ms, event, value}` | 音量 / 停顿 / 语速异常 |
| `recording.status` | `{stream_type, status}` | 录制状态（由录制模块产生） |
| `server.ack` | `{command_id, ok}` | 命令确认 |
| `error` | `{code, message, command_id}` | 错误 |
| `ping` | `{server_time_ms}` | 心跳 |

- `teacher.intent_classified` 是 record-only 数据事件：每条课堂教师 ASR final 都会写，表示分类器判断的意图；它不代表动作已执行。
- `teacher.reply` 只在教师话语实际构成对话回合或结束动作时写；评论、追问、坐下、结束问答都先写 `teacher.reply`，再由 `dialogue.*` / `classroom.*` 表达状态变化。
- `dialogue.started.initiator`、`dialogue.ended.rounds`、`student.*.dialogue_id/turn` 为增量字段；旧客户端可忽略，不影响既有字段。
- `teacher.end_dialogue` 只结束当前对话回 `waiting_hands`；语音「坐下 / 请坐」走 `dialogue.ended(sit_down)` + `classroom.qa_ended(sit_down)` → `lecturing`，两者语义不同。

### 6.5 心跳、时钟与关闭

- 服务端每 15 秒发 `ping`；客户端回 `pong`；30 秒无响应关闭 4004。
- 客户端可发 `time.sync`；服务端回 `at_ms` / `server_time_ms`，客户端计算偏移。
- 关闭码：
  - 4001：认证 / ticket 无效
  - 4002：session 已失败或不可用
  - 4003：状态不允许
  - 4004：心跳超时
  - 4005：消息过大 / 消费过慢
- 控制 WS 关闭：
  - `in_progress`：进入 30 秒 grace，不立即 failed；超时未重连才 failed。
  - `preparing`：30 秒内可重连；超时取消 / failed。
  - `ended / reviewing / submitted`：正常关闭，不改变状态。
- 客户端在 grace 内显示“连接中断，30 秒内重连”；页面刷新 / 录制器丢失按 failed 处理。
- 30 秒内重连成功：`session.resumed` + 补发事件；超过 30 秒：关闭 4002，session failed。

### 6.6 M9 聊天 WebSocket

连接：`/ws/v1/chat?ticket=<one-time-ticket>`；ticket 由 `POST /api/v1/chat/ws-ticket` 获取，30 秒一次性。握手失败允许完成，handler 关闭 4001。

客户端 → 服务端：

```json
{"type":"ping"}
```

服务端 → 客户端：

```json
{"type":"connected","account_id":"uuid"}
{"type":"pong"}
{"type":"message.created","conversation_id":"uuid","message":{"id":"uuid","sender_account_id":"uuid","body":"...","created_at":"...","read":false}}
{"type":"conversation.read","conversation_id":"uuid","reader_account_id":"uuid"}
```

- 只推送，不发消息；发送统一走 REST，保证校验、幂等与事务。
- 无序号与重放；断线后前端重新拉取会话与消息。
- 在线状态为进程内连接态，不持久化。

## 7. Kafka 评测队列协议

### 7.1 评测任务

- Broker：Kafka（KRaft 单节点，`kafka:9092`，Compose 默认核心服务）；Java 为生产者，Python eval-worker 为消费者。
- Topic：`evaluation.jobs`；死信 topic：`evaluation.dead`；consumer group：`eval-workers`；Compose `kafka-init` 预建 `evaluation.jobs` 与 `evaluation.dead`（dead 保留 30 天），未预建时 broker 自动创建。
- 消息 key：`evaluation_id`（同一评测的重试落在同一分区）；value 为 UTF-8 JSON（snake_case）：

```json
{
  "job_id": "uuid",
  "evaluation_id": "uuid",
  "source_type": "task_submission",
  "source_id": "uuid",
  "session_id": "uuid",
  "attempt": 1,
  "published_at": "2026-11-20T08:00:00Z"
}
```

- `attempt` 为整数（>=1）；死信 `evaluation.dead` 的 payload 在上述字段基础上增加 `reason`（无原因时为空字符串）。
- 消息不携带全文；worker 通过 `/internal/evaluations/{id}/input/*` 拉取配置、录像 URL、文本 / 帧 / 事件分页。
- Java 创建 `evaluations` + `evaluation_jobs` 提交后 produce；produce 失败时任务保持 `queued`，由调度器重投。
- Python worker `getmany` 消费 → 处理 → 回调 Java → 手动 `commit` offset（`enable_auto_commit=false`）。
- 回调失败不提交该 offset（提交位置停在失败消息处），由 Java `evaluation_jobs` 调度器按 15 / 60 / 180 秒退避与 10 分钟 stale 规则重投；超过最大尝试次数写入 `evaluation.dead`（Java 标记 `failed` / `partial`）。
- 无效 JSON / 不满足 `JobMessage` 的消息直接丢弃并 commit；consumer 名 `worker-{hostname}-{pid}`（`client.id`）。
- 默认 broker 保留 7 天；DLQ 用于排障，不自动重放。

### 7.2 结果回调

```http
POST /internal/evaluations/{evaluation_id}/result
X-Service-Token: ...
Idempotency-Key: {job_id}
```

- Java 按 `evaluation_id` 幂等 upsert；重复回调不重复计分。
- `status`：`completed` / `partial` / `failed`。
- Python 不保存评测结果；结果只存在 Java PostgreSQL。

## 8. 错误、分页与幂等

### 8.1 错误格式

```json
{
  "code": "COURSE_ARCHIVED",
  "message": "课程已归档",
  "details": {"course_id": "uuid"},
  "trace_id": "uuid"
}
```

- 所有应用响应带 `X-Trace-Id` 响应头，值与响应体 `trace_id`、服务端日志 MDC 一致；Nginx 限流 429 也返回该头。
- 请求方可带 `X-Trace-Id`；合法格式为 `[A-Za-z0-9._-]{1,64}`，缺失或非法时由服务端生成，避免日志注入。
- Nginx 优先沿用调用方传入的 `X-Trace-Id`，缺失时用 `$request_id` 生成并透传给 Java；Java 调 Python 内部接口时继续透传。
- Python 内部接口同时接受 `X-Trace-Id` / `X-Request-Id`；详细约定见 [16 日志与可观测](16-日志与可观测.md)。

### 8.2 HTTP 状态码

| 状态码 | 场景 |
|---|---|
| 400 | 参数校验失败 |
| 401 | 未认证 / token 过期 |
| 403 | 无权限 / 跨校 / 角色不符 |
| 404 | 资源不存在 |
| 409 | 版本冲突 / 幂等冲突 / 状态冲突 |
| 422 | 业务规则不允许 |
| 429 | 限流 |
| 500 | 内部错误 |
| 502 | AI / 上游返回非法结果 |
| 503 | AI / 题库 / 依赖服务不可用 |

### 8.2.1 首批错误码

| code | HTTP | 说明 |
|---|---|---|
| `VALIDATION_ERROR` | 400 | 参数校验失败 |
| `UNAUTHORIZED` | 401 | 未认证 |
| `TOKEN_EXPIRED` | 401 | token 过期 |
| `FORBIDDEN` | 403 | 无权限 |
| `CROSS_SCHOOL_ACCESS` | 403 | 跨校访问 |
| `ROLE_NOT_ALLOWED` | 403 | 角色不允许 |
| `RESOURCE_NOT_FOUND` | 404 | 资源不存在 |
| `VERSION_CONFLICT` | 409 | 乐观锁冲突 |
| `DUPLICATE_RESOURCE` | 409 | 重复创建 |
| `IDEMPOTENCY_CONFLICT` | 409 | 幂等键冲突 |
| `RATE_LIMITED` | 429 | 限流 |
| `INTERNAL_ERROR` | 500 | 内部错误 |
| `SERVICE_UNAVAILABLE` | 503 | 依赖服务不可用 |
| `USERNAME_TAKEN` | 409 | 用户名已占用 |
| `EMAIL_TAKEN` | 409 | 邮箱已绑定其他账号（统一文案，不泄露账号） |
| `OAUTH_IDENTITY_TAKEN` | 409 | 微信身份已绑定其他账号 |
| `OAUTH_STATE_INVALID` | 400 | state / ticket 过期、重放或已使用 |
| `OAUTH_PROVIDER_UNAVAILABLE` | 503 | 微信 / 邮件服务不可用 |
| `SCHOOL_ALREADY_BOUND` | 409 | 管理员已绑定学校 |
| `CLASS_NOT_MATCHED` | 422 | 无匹配班级 |
| `CLASS_DISABLED` | 422 | 班级已停用，不能注册 / 加入 |
| `MAJOR_DISABLED` | 422 | 专业已停用 |
| `LAST_LOGIN_METHOD` | 422 | 不能解绑最后一个可用登录方式 |
| `COURSE_ARCHIVED` | 422 | 课程已归档 |
| `COURSE_MAJOR_MISMATCH` | 422 | 课程专业范围不符 |
| `COURSE_NAME_TAKEN` | 409 | 课程名称在本校已存在 |
| `ALREADY_JOINED` | 409 | 已加入课程 |
| `TEACHER_NOT_IN_GROUP` | 403 | 不在课程老师组 |
| `LAST_TEACHER` | 422 | 不能移出最后一名教师 |
| `CLASS_NOT_ELIGIBLE` | 422 | 班级不在课程专业范围 |
| `TASK_HAS_SESSIONS` | 409 | 任务存在进行中 session，不能编辑 / 删除 |
| `TASK_HAS_SUBMISSIONS` | 409 | 任务已有提交，不能编辑 |
| `TASK_DELETED` | 409 | 任务已软删除 |
| `TASK_VERSION_CONFLICT` | 409 | 任务并发编辑冲突 |
| `TASK_CLOSED` | 422 | 任务已关闭 |
| `TASK_NO_STUDENTS` | 422 | 保留错误码（历史）；课程无在课学生现已允许发布，不再返回 |
| `COURSE_ENDED` | 422 | 课程已结束，不能新建 / 发布任务 |
| `INVALID_END_AT` | 422 | 结束时间早于当前时间或格式非法 |
| `TASK_CONFIG_INVALID` | 422 | 任务配置不完整或字段非法 |
| `REFERENCE_MATERIAL_MISSING` | 422 | 参考材料缺失 |
| `MATERIAL_NOT_APPLICABLE` | 422 | 结构化面试不需要参考材料 |
| `MATERIAL_PARSE_FAILED` | 422 | 材料解析失败 |
| `MATERIAL_TOO_LARGE` | 422 | 材料超过 20 MB 或解析文本超限 |
| `MATERIAL_TYPE_UNSUPPORTED` | 422 | 材料格式不支持 |
| `WEIGHT_SUM_INVALID` | 422 | 权重和不为 100% |
| `QUESTION_COUNT_INVALID` | 422 | 面试题目数量不在 1—10 |
| `QUESTION_DUPLICATED` | 422 | 面试题目重复 |
| `INTERVIEW_NO_MORE_QUESTIONS` | 422 | 已是最后一题 |
| `SESSION_ACTIVE_EXISTS` | 409 | 已有进行中的面试 session |
| `SESSION_STATE_INVALID` | 409 | session 状态不允许 |
| `SESSION_FAILED` | 409 | session 已失败，不能重连 / 继续 |
| `RECORDING_INCOMPLETE` | 422 | 必需录制流不完整（按模式） |
| `WS_TICKET_INVALID` | 401 | WS ticket 无效 |
| `WS_SESSION_FORBIDDEN` | 403 | 无权连接该 session |
| `EVALUATION_NOT_READY` | 409 | 评测未完成 |
| `EVALUATION_FAILED` | 422 | 评测失败 |
| `EVALUATION_INPUT_INCOMPLETE` | 422 | 输入缺失，无法评测 |
| `EVALUATION_TIMEOUT` | 503 | 评测超时 |
| `EVALUATION_INVALID_RESULT` | 502 | worker 回调结果非法 |
| `EVALUATION_ATTEMPT_STALE` | 409 | 过期 attempt 回调 |
| `AI_SERVICE_UNAVAILABLE` | 503 | AI 服务不可用 |
| `AI_TIMEOUT` | 503 | AI 调用超时 |
| `AI_OUTPUT_INVALID` | 502 | AI 返回格式错误 |
| `QUESTION_BANK_EMPTY` | 422 | 题库为空 |
| `QUESTION_DISABLED` | 422 | 题目已停用 |
| `ANSWER_POINTS_MISSING` | 422 | 答案要点缺失 |
| `QUESTION_IN_USE` | 409 | 题目被任务引用 |
| `TRAINING_TEMPLATE_NOT_FOUND` | 404 | 模板不存在或不可见 |
| `TRAINING_TEMPLATE_INVALID` | 422 | 模板字段 / 快照非法 |
| `TRAINING_TEMPLATE_UNAVAILABLE` | 422 | 模板已删除 / 不属于当前角色 / 发布不可用 |
| `TRAINING_TEMPLATE_LIMIT` | 409 | 每个账号 active 模板已达 30 |
| `TRAINING_TEMPLATE_LOCKED` | 409 | 教师模板存在 published 发布，配置锁定 |
| `TRAINING_TEMPLATE_COPY_FAILED` | 502 | 复制模板材料对象失败；整体回滚 |
| `TRAINING_PUBLICATION_EXISTS` | 409 | 同模板 + 课程已有 published 发布 |
| `TRAINING_PUBLICATION_NOT_FOUND` | 404 | 发布不存在或不可见 |
| `TRAINING_PUBLICATION_UNAVAILABLE` | 422 | 发布已下架 / 课程不可用 |
| `TRAINING_NOT_ELIGIBLE` | 422 | 教师 / 学生 / 课程不满足发布或训练条件 |
| `TRAINING_SESSION_ACTIVE` | 409 | 已有进行中的训练 session |
| `TRAINING_CONFIG_INVALID` | 422 | 请求配置非法（来源二选一、时长 / 权重 / 虚拟学生越界） |
| `TRAINING_CONFIG_IMMUTABLE` | 422 | 试图在 session 中覆盖模板时长 / 权重 / 课题 / 材料 |
| `TRAINING_MATERIAL_INVALID` | 422 | 训练参考材料不可用 |
| `TRAINING_RECORD_LIMIT` | 422 | 自动删除最旧记录失败时的内部兜底 |
| `TRAINING_RECORD_EXPIRED` | 404 | 训练记录已过期 / 删除；对外统一 404 |
| `TASK_TEMPLATE_INVALID` | 422 | M3A 预填时模板不可用 |
| `TASK_TEMPLATE_MATERIAL_COPY_FAILED` | 502 | M3A 复制模板材料到任务材料失败 |
| `GRADING_CONFIG_INVALID` | 422 | 权重 / 打分模式非法 |
| `GRADING_CONFIG_LOCKED` | 409 | 首次评分后权重 / 模式已锁定 |
| `GRADING_CONFIG_VERSION_CONFLICT` | 409 | 评分配置版本冲突 |
| `TEACHER_SCORE_INVALID` | 422 | 分数 / 维度 / 评语非法 |
| `TEACHER_SCORE_CONFLICT` | 409 | 教师评分版本冲突 |
| `SUBMISSION_NOT_SUBMITTED` | 422 | 提交件不存在或未提交 |
| `AI_SCORE_NOT_READY` | 409 | AI 分未完成，无法计算最终分 |
| `DATA_INCONSISTENT` | 422 | M3 / M4 数据缺失或 ID 不一致 |
| `EXPORT_TOO_LARGE` | 422 | 导出超过 10000 行 |
| `CHAT_NOT_ELIGIBLE` | 403 | 不同校 / 无共享课程 / 自己与自己，不能建立会话 |
| `CHAT_CONVERSATION_NOT_FOUND` | 404 | 会话不存在或当前账号不是参与者 |
| `CHAT_MESSAGE_INVALID` | 422 | 消息为空或超过 2000 字 |
| `SEARCH_UNAVAILABLE` | 503 | Elasticsearch / Kafka 搜索依赖不可用 |

### 8.3 分页

- 业务列表：Query `page`（1 起）、`size`（默认 20，最大 100）、`sort`。
- 课堂事件：`after_seq` + `limit`（默认 100，最大 500），按 `seq` 升序；不使用 page/size。
- 文本 / 帧：按 session + 时间范围查询，不做通用分页。
- 业务列表响应：

```json
{"items": [], "total": 0, "page": 1, "size": 20}
```

### 8.4 幂等与并发

- **通用 REST 幂等键**（`IdempotencyFilter` + `ops.idempotency_records`，2026-12-19 实现）：
  - 请求头 `Idempotency-Key`：可选，1—128 位 `[A-Za-z0-9._:-]`；非法返回 400 `VALIDATION_ERROR`。仅作用于 `/api/v1/**` 的 POST / PUT / PATCH / DELETE；GET / HEAD / OPTIONS、`multipart/form-data` 上传与 `/internal/**` 不拦截；未带该头的请求保持原行为。
  - 作用域：已认证账号（JWT `sub` / 测试身份头 `X-Account-Id`），未登录为 `anonymous`；唯一键 `(scope, idempotency_key)`。
  - 请求指纹：`SHA-256(method + path + 排序后的 query + 原始 body)`；同 key 不同指纹返回 409 `IDEMPOTENCY_CONFLICT`。
  - 生命周期：首请求先写入 `in_progress` 预留；执行成功（2xx）后缓存状态码、`Content-Type`、响应体，TTL 24 小时（`app.idempotency.ttl`，可配）；重复请求原样重放并带响应头 `Idempotency-Replayed: true`。
  - 冲突：同 key 且首请求仍在处理中返回 409 `IDEMPOTENCY_CONFLICT`；预留超过 5 分钟未完成（`app.idempotency.in-progress-timeout`）或已过期可被后续请求接管。
  - 失败不缓存：非 2xx 响应或处理异常会释放预留并返回原结果，客户端可修正后使用同一 key 重试。
  - 存储不可用返回 503 `SERVICE_UNAVAILABLE`。
- 业务唯一键兜底：`submission_id`、`source_type + source_id`、`submission_id` 教师评分。
- WebSocket 命令：`command_id` 幂等（M3 会话 actor 命令历史去重）；M9 消息：`client_message_id` 幂等。
- 乐观锁：M7 教师评分 `version`，冲突 409；M5 编辑可选 `version`（P1）。
- 批量保存按行返回结果，允许部分成功。

## 9. Nginx 配置要点

- `/api/` → Java；`/ws/` → Java；Vue 静态资源由 Nginx 托管。
- 静态资源实现（2026-12-19）：`nginx/Dockerfile` 多阶段构建 `npm ci && npm run build`，把 `frontend/dist` 复制到镜像 `/usr/share/nginx/html`；模板配置 `root`、`try_files $uri $uri/ /index.html` SPA fallback、`/assets/` 长缓存与 `/index.html` `no-cache`、gzip。开发模式仍由 Vite 提供前端（`scripts/dev.sh up` 默认）；打包模式 `scripts/dev.sh up --nginx`（gateway profile）访问 8081。
- `auth_request` 只做认证；权限在 Java。
- WebSocket：

```nginx
location /ws/ {
    # 不做 auth_request；Java 握手 GETDEL 校验 ?ticket=
    proxy_http_version 1.1;
    proxy_set_header Upgrade $http_upgrade;
    proxy_set_header Connection "upgrade";
    proxy_read_timeout 3600s;
    proxy_buffering off;
    proxy_pass http://java_app;
}
```

- `client_max_body_size`：材料上传路由 25 MB，屏幕截图路由 5 MB；录像走 MinIO 预签名直传，Nginx 不代理大文件。
- MinIO：独立 HTTPS 子域，预签名 URL 指向公网 HTTPS host；配置 CORS；Nginx 不代理大文件。
- 限流：登录、注册、邮箱验证码、微信二维码、AI 触发接口分别 `limit_req`；登录 / 注册默认 5 次 / 分钟，burst 5；邮箱验证码 60 秒重发、邮箱 5 次 / 小时、IP 20 次 / 小时；微信二维码按 IP 限流。
- 公开数据接口（`/api/v1/public/**`）单独一个 `limit_req` zone：**30 次 / 分钟 / IP，burst 20**；命中限流返回 **429**（`limit_req_status 429`，Nginx 默认的 503 语义不对），响应体为与后端一致的 JSON `{"code":"RATE_LIMITED",...}`（Nginx 默认 HTML 错误页前端无法解析）。这些接口本身免认证，限流是防止组织数据被脚本批量镜像的唯一手段；响应同时带 `Cache-Control: public, max-age=60`，削减正常用户的重复请求。
- **限流只存在于网关层**：`docker-compose.yml` 的 `nginx` 服务在 `gateway` profile 下才启动。直连应用端口（本地 `bootRun` 或未启网关的内网访问）没有任何限流，且 dev profile 还接受 `X-Account-*` 请求头身份——**生产必须只暴露网关，不映射应用端口**。本地验证限流需 `docker compose --profile gateway up -d nginx`。
- 清掉外部 `X-Account-*` / `X-Internal-Token`；`/internal/` 公网 `deny all`。

## 10. OpenAPI 与契约测试

- Java 使用 springdoc 生成 `/v3/api-docs`；按模块分组。
- Python 内部 API 生成 OpenAPI，Java 侧用契约测试校验请求 / 响应。
- 权限覆盖：
  - CI 必须通过“路由 → `api_permissions`”覆盖率检查，缺失则构建失败；
  - 启动时扫描并记录 `ERROR` 日志，但不阻止启动；
  - 默认拒绝，漏配即 403；公开接口维护白名单。
- WebSocket 事件表与 M3 必需事件对齐；增加事件必须同步文档与测试。
- Kafka 消息字段版本化：`payload_version`，Python 与 Java 兼容旧版本。

## 11. 开放问题

| 编号 | 事项 | 当前处理 |
|---|---|---|
| Q1 | JSON 字段命名 | 已确认：全局 `snake_case`；Java Jackson 全局配置；前端类型一致 |
| Q2 | 分页方式 | 已确认：业务列表 `page/size`；事件 `after_seq + limit`；帧 / 文本按时间范围 |
| Q3 | WS ticket 存储 | 已确认：Redis `SETEX` + `GETDEL`，30 秒 TTL，一次性 |
| Q4 | MinIO 访问方式 | 已确认：预签名 URL 直连 MinIO；独立端口 / 子域 + CORS；Nginx 不代理大文件 |
| Q5 | 训练 WS | 已确认：复用 `/ws/v1/sessions/{id}`；`session_type=training`；按类型分支终态与权限 |
| Q6 | 权限表路径匹配 | 已确认：Spring `PathPattern`；CI 强制覆盖率、启动告警 |
| Q7 | 错误码清单 | 已确认：按本文件首批错误码；后续按模块补充，格式不变 |
