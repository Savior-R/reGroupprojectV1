-- M9 消息与通知：1:1 会话、消息、已读游标、系统通知与权限。
-- 设计见 docs/design/17-M9-消息与通知.md；需求见 docs/requirements/M9-消息与通知.md。

CREATE SCHEMA IF NOT EXISTS m9_chat;

CREATE TABLE m9_chat.conversations (
    id              uuid PRIMARY KEY,
    school_id       uuid NOT NULL,
    user_low        uuid NOT NULL,
    user_high       uuid NOT NULL,
    created_at      timestamptz NOT NULL,
    last_message_at timestamptz NOT NULL,
    CONSTRAINT uq_chat_conversations_pair UNIQUE (school_id, user_low, user_high),
    CONSTRAINT ck_chat_conversations_pair CHECK (user_low < user_high)
);

CREATE INDEX ix_chat_conversations_low
    ON m9_chat.conversations (user_low, last_message_at DESC);
CREATE INDEX ix_chat_conversations_high
    ON m9_chat.conversations (user_high, last_message_at DESC);

CREATE TABLE m9_chat.messages (
    id                uuid PRIMARY KEY,
    conversation_id   uuid NOT NULL
        REFERENCES m9_chat.conversations (id) ON DELETE CASCADE,
    sender_account_id uuid NOT NULL,
    client_message_id varchar(64) NOT NULL,
    body              text NOT NULL,
    created_at        timestamptz NOT NULL,
    CONSTRAINT ck_chat_messages_body
        CHECK (char_length(body) BETWEEN 1 AND 2000),
    CONSTRAINT uq_chat_messages_client
        UNIQUE (conversation_id, sender_account_id, client_message_id)
);

CREATE INDEX ix_chat_messages_conversation
    ON m9_chat.messages (conversation_id, created_at DESC, id DESC);

CREATE TABLE m9_chat.read_cursors (
    conversation_id uuid NOT NULL
        REFERENCES m9_chat.conversations (id) ON DELETE CASCADE,
    account_id      uuid NOT NULL,
    last_read_at    timestamptz NOT NULL,
    PRIMARY KEY (conversation_id, account_id)
);

CREATE TABLE m9_chat.notifications (
    id                   uuid PRIMARY KEY,
    school_id            uuid NOT NULL,
    recipient_account_id uuid NOT NULL,
    type                 varchar(16) NOT NULL,
    title                varchar(120) NOT NULL,
    body                 varchar(500) NOT NULL,
    link                 varchar(255),
    read_at              timestamptz,
    created_at           timestamptz NOT NULL,
    CONSTRAINT ck_chat_notifications_type CHECK (type IN ('system'))
);

CREATE INDEX ix_chat_notifications_recipient
    ON m9_chat.notifications (recipient_account_id, created_at DESC);

-- API 权限：M9 所有登录角色可用。
WITH routes(module, protocol, method, path_pattern, perm_code) AS (
  VALUES
    ('M9', 'REST', 'GET',  '/api/v1/chat/contacts', 'chat:use'),
    ('M9', 'REST', 'GET',  '/api/v1/chat/conversations', 'chat:use'),
    ('M9', 'REST', 'POST', '/api/v1/chat/conversations', 'chat:use'),
    ('M9', 'REST', 'GET',  '/api/v1/chat/conversations/{conversation_id}/messages', 'chat:use'),
    ('M9', 'REST', 'POST', '/api/v1/chat/conversations/{conversation_id}/messages', 'chat:use'),
    ('M9', 'REST', 'POST', '/api/v1/chat/conversations/{conversation_id}/read', 'chat:use'),
    ('M9', 'REST', 'POST', '/api/v1/chat/ws-ticket', 'chat:use'),
    ('M9', 'REST', 'GET',  '/api/v1/notifications', 'notification:read'),
    ('M9', 'REST', 'GET',  '/api/v1/notifications/unread-count', 'notification:read'),
    ('M9', 'REST', 'POST', '/api/v1/notifications/read-all', 'notification:read'),
    ('M9', 'REST', 'POST', '/api/v1/notifications/{notification_id}/read', 'notification:read'),
    ('WS', 'WS',   'CONNECT', '/ws/v1/chat', 'chat:use')
),
ranked AS (
  SELECT *,
         row_number() OVER (PARTITION BY perm_code ORDER BY module, protocol, method, path_pattern) AS rn
  FROM routes
)
INSERT INTO m1_auth.api_permissions (code, name, module, protocol, method, path_pattern, description)
SELECT
  CASE WHEN rn = 1 THEN perm_code ELSE perm_code || '#' || rn::text END,
  module || ' ' || perm_code,
  module,
  protocol,
  method,
  path_pattern,
  perm_code
FROM ranked
ON CONFLICT DO NOTHING;

INSERT INTO m1_auth.account_type_permissions (account_type_id, permission_id)
SELECT at.id, p.id
FROM m1_auth.account_types at
JOIN m1_auth.api_permissions p
  ON p.description IN ('chat:use', 'notification:read')
WHERE at.code IN ('student', 'teacher', 'admin')
ON CONFLICT DO NOTHING;
