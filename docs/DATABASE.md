# Database Schema, Functions, Triggers, and Publications

The database is PostgreSQL. Migrations live in `src/main/resources/db/migration` and use generated UUIDv7 values through `uuidv7()`.

## Enum Types

| Type | Values | Purpose |
|---|---|---|
| `channel_type` | `QUEUE`, `STREAM` | Distinguishes polled queue channels from WebSocket streaming channels. |
| `consumption_type` | `STANDARD`, `FIFO` | Queue consumption strategy. |
| `message_status_type` | `READY`, `IN_FLIGHT`, `FAILED` | Current message lifecycle state in `messages`. |
| `circuit_state` | `CLOSED`, `OPEN` | Circuit-breaker state per channel/routing key. |

Implicit casts from `varchar` are created for these enum types.

## Tables

### `channels`

Stores logical destinations for messages.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `channel_id` | `uuid` | PK, default `uuidv7()` | Channel identifier. |
| `name` | `varchar(256)` | not null, unique index `channels_name_idx` | Public channel name. |
| `channel_type` | `channel_type` | not null | `QUEUE` or `STREAM`. |
| `created_at` | `timestamptz` | not null default `now()` | Creation time. |
| `updated_at` | `timestamptz` | not null default `now()` | Update time. |

### `routing_keys`

Declares the allowed routing keys for each channel.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `routing_key` | `varchar(128)` | PK part | Routing key string. |
| `channel_id` | `uuid` | PK part, FK `channels(channel_id)` | Owning channel. |

Primary key: `(routing_key, channel_id)`.

### `queues`

Stores queue-only configuration.

| Column | Type | Constraints | Notes |
|---|---|---|---|
| `channel_id` | `uuid` | PK, FK `channels(channel_id)` | Queue channel. |
| `consumption_type` | `consumption_type` | not null | `STANDARD` or `FIFO`. |

### `producers`

Stores message publishers.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `producer_id` | `uuid` | PK, default `uuidv7()` | Producer identifier. |
| `name` | `varchar(128)` | not null, unique index `producers_name_idx` | Public producer name. |
| `created_at` | `timestamptz` | not null default `now()` | Creation time. |
| `updated_at` | `timestamptz` | not null default `now()` | Update time. |

### `messages`

The active message store used by queue polling and stream delivery.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `message_id` | `uuid` | PK, default `uuidv7()` | Message identifier. |
| `origin_message_id` | `uuid` | nullable | Original message id for messages routed through channel links. |
| `timestamp` | `timestamptz` | not null default `now()` | Original message timestamp. |
| `channel_id` | `uuid` | not null, FK `channels(channel_id)` | Destination channel. |
| `producer_id` | `uuid` | not null, FK `producers(producer_id)` | Publishing producer. |
| `routing_key` | `varchar(128)` | not null | Destination routing key. |
| `message` | `jsonb` | not null | Message payload. |
| `headers` | `jsonb` | not null | Message metadata. |
| `status` | `message_status_type` | not null default `READY` | Active state. |
| `last_delivered` | `timestamptz` | nullable | Last poll/delivery attempt. |
| `delivered_times` | `int4` | not null default `0` | Delivery attempt count. |
| `created_at` | `timestamptz` | not null default `now()` | Creation time. |
| `updated_at` | `timestamptz` | not null default `now()` | Update time. |

Indexes:
- `messages_polling_idx` on `(channel_id, routing_key, status, last_delivered, delivered_times)`.
- `messages_origin_message_idx` on `(origin_message_id)`.

### `message_log`

Historical message/event log populated from `messages` inserts.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `message_id` | `uuid` | PK part | Message id. |
| `origin_message_id` | `uuid` | nullable | Original message id for linked messages. |
| `timestamp` | `timestamptz` | not null | Message timestamp. |
| `channel_id` | `uuid` | PK part, FK `channels(channel_id)` | Channel. |
| `producer_id` | `uuid` | not null, FK `producers(producer_id)` | Producer. |
| `routing_key` | `varchar(128)` | not null | Routing key. |
| `message` | `jsonb` | not null | Payload snapshot. |
| `headers` | `jsonb` | not null | Header snapshot. |
| `processed` | `bool` | not null default `false` | Set to true when successfully dequeued. |
| `created_at` | `timestamptz` | not null | From original message row. |
| `updated_at` | `timestamptz` | not null | Updated by processing trigger. |

Primary key: `(message_id, timestamp, channel_id)`.

### `channel_links`

Configures automatic fan-out/routing from one channel/routing key to another.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `channel_link_id` | `uuid` | PK, default `uuidv7()` | Link identifier. |
| `source_channel_id` | `uuid` | not null, FK `channels(channel_id)` ON DELETE CASCADE | Source channel. |
| `target_channel_id` | `uuid` | not null, FK `channels(channel_id)` ON DELETE CASCADE | Target channel. |
| `source_routing_key` | `varchar(255)` | not null | Source routing key. |
| `target_routing_key` | `varchar(255)` | not null | Target routing key. |
| `created_at` | `timestamptz` | default `now()` | Creation time. |
| `updated_at` | `timestamptz` | default `now()` | Update time. |
| `enabled` | `boolean` | default `true` | Whether route is active. |

Constraints/indexes:
- Unique `(source_channel_id, target_channel_id, source_routing_key, target_routing_key)`.
- `idx_channel_links_source` on `(source_channel_id, source_routing_key)`.
- `idx_channel_links_target` on `(target_channel_id)`.

### `dead_letter_queue`

Stores failed messages and messages rejected because an order-sensitive circuit is open.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `dlq_entry_id` | `uuid` | PK, default `uuidv7()` | DLQ row id. |
| `message_id` | `uuid` | not null default `uuidv7()` | Original message id. |
| `timestamp` | `timestamptz` | not null default `now()` | Original message timestamp. |
| `channel_id` | `uuid` | not null, FK `channels(channel_id)` | Channel. |
| `producer_id` | `uuid` | not null, FK `producers(producer_id)` | Producer. |
| `routing_key` | `varchar(128)` | not null | Routing key. |
| `message` | `jsonb` | not null | Payload. |
| `headers` | `jsonb` | not null | Headers. |
| `origin_message_id` | `uuid` | nullable | Origin message for linked routes. |
| `delivered_times` | `int4` | not null | Delivery attempts at failure time. |
| `failed_at` | `timestamptz` | not null default `now()` | Failure time. |
| `created_at` | `timestamptz` | not null default `now()` | Creation time. |
| `updated_at` | `timestamptz` | not null default `now()` | Update time. |

Indexes:
- `dlq_channel_routing_idx` on `(channel_id, routing_key)`.
- `dlq_message_id_idx` on `(message_id)`.
- `dlq_failed_at_idx` on `(failed_at)`.

### `iac_files`

Tracks Infrastructure-as-Code file hashes.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `file_id` | `uuid` | PK, default `uuidv7()` | File record id. |
| `file_name` | `varchar(256)` | not null, unique index `iac_files_file_name_idx` | IaC file name. |
| `hash` | `varchar(64)` | not null | File hash. |
| `created_at` | `timestamptz` | not null default `now()` | Creation time. |
| `updated_at` | `timestamptz` | not null default `now()` | Update time. |

### `channel_circuit_breakers`

Stores circuit state for each channel/routing key.

| Column | Type | Constraints / Default | Notes |
|---|---|---|---|
| `circuit_id` | `uuid` | PK, default `uuidv7()` | Circuit id. |
| `channel_id` | `uuid` | not null, FK `channels(channel_id)` ON DELETE CASCADE | Channel. |
| `routing_key` | `varchar(128)` | not null | Routing key. |
| `state` | `circuit_state` | not null default `CLOSED` | Current state. |
| `opened_at` | `timestamptz` | nullable | When circuit opened. |
| `failed_message_id` | `uuid` | nullable | Failure that opened the circuit. |
| `created_at` | `timestamptz` | not null default `now()` | Creation time. |
| `updated_at` | `timestamptz` | not null default `now()` | Update time. |

Constraints/indexes:
- Unique `(channel_id, routing_key)`.
- `idx_circuit_breakers_channel_routing` on `(channel_id, routing_key)`.
- `idx_circuit_breakers_state` on `(state)`.

## Functions and Triggers

### `messages_to_message_log()` / `insert_into_message_log`

Trigger:
- `AFTER INSERT ON messages FOR EACH ROW`

Behavior:
- Copies every inserted message into `message_log`.
- Sets `processed=false`.
- Preserves message id, timestamp, origin id, channel, producer, routing key, payload, headers, and audit timestamps.

Purpose:
- Provides an append-style history for recovery/replay workflows.

### `mark_message_log_item_as_processed()` / `mark_as_delivered_in_message_log`

Trigger:
- `AFTER DELETE ON messages FOR EACH ROW`

Behavior:
- If the deleted message status was not `FAILED`, updates matching `message_log` rows to `processed=true` and `updated_at=now()`.
- Failed messages are not marked processed.

Purpose:
- Treats successful dequeue/removal from `messages` as processing completion.

### `route_message_to_linked_channels()` / `route_message_after_insert`

Trigger:
- `AFTER INSERT ON messages FOR EACH ROW`

Behavior:
- If `NEW.origin_message_id IS NOT NULL`, returns immediately to prevent recursive link routing.
- Finds enabled `channel_links` where source channel/routing key match the new message.
- Inserts one new `messages` row per matching link, with:
  - `origin_message_id = NEW.message_id`
  - target channel/routing key
  - same timestamp, producer, payload, headers
  - `status = READY`

Purpose:
- Implements automatic message routing/fan-out between channels.

### `route_message_to_dql()` / `auto_delete_on_failed`

Trigger:
- `AFTER UPDATE OF status ON messages FOR EACH ROW WHEN (NEW.status = 'FAILED')`

Behavior:
- When status transitions to `FAILED`, inserts a copy into `dead_letter_queue`.
- Deletes the message from `messages`.
- Deletes its `message_log` row.
- Returns `NULL` to prevent the update row from remaining in `messages`.

Purpose:
- Moves failed active messages to DLQ automatically.

Note: The migration/function name uses `dql` in `route_message_to_dql`, but the table is `dead_letter_queue`; this appears to be a naming typo.

### `create_circuit_breaker_for_routing_key()` / `create_circuit_breaker_on_routing_key_insert`

Trigger:
- `AFTER INSERT ON routing_keys FOR EACH ROW`

Behavior:
- Inserts a `channel_circuit_breakers` row in `CLOSED` state for the new channel/routing key.
- Uses `ON CONFLICT DO NOTHING`.

Purpose:
- Ensures every routing key has a circuit-breaker record.

### `delete_circuit_breaker_for_routing_key()` / `delete_circuit_breaker_on_routing_key_delete`

Trigger:
- `AFTER DELETE ON routing_keys FOR EACH ROW`

Behavior:
- Deletes the matching circuit breaker.

Purpose:
- Keeps circuit-breaker rows aligned with routing-key configuration.

### `open_circuit_on_failed_message_delete()` / `open_circuit_on_failed_delete`

Trigger:
- `BEFORE DELETE ON messages FOR EACH ROW`

Behavior:
1. Ignores non-FAILED deleted messages.
2. Checks whether the channel is order-sensitive:
   - channel type is `STREAM`, or
   - queue consumption type is `FIFO`.
3. If order-sensitive:
   - Sets the matching circuit breaker to `OPEN`.
   - Sets `opened_at=now()` and `failed_message_id=OLD.message_id`.
   - Deletes all remaining READY/IN_FLIGHT messages for the same channel/routing key from `messages` and inserts them into `dead_letter_queue`.
   - Cleans up `message_log` rows for moved messages.

Purpose:
- Stops further processing for FIFO/stream routes after a failure to preserve ordering and prevent later messages from being processed before the failed one is handled.

## Publication and Logical Replication

### `messages_pub_insert_only`

Definition:

```sql
CREATE PUBLICATION messages_pub_insert_only
FOR TABLE messages
WITH (publish = 'insert');
```

Runtime usage:
- `PGReplicationConsumerImpl` creates/drops logical replication slot `messages_slot` using the `wal2json` output plugin.
- It streams only inserts from `public.messages`.
- `PGReplicationController` consumes inserted rows and forwards stream-channel messages to WebSocket subscribers.

## Important Database Behaviors

### Polling and Locking

Queue poll queries use:
- `pg_try_advisory_xact_lock(hash(channel_id + routing_key))` to serialize polling per route.
- `FOR UPDATE SKIP LOCKED` to avoid row contention.

Standard queue polling returns:
- `READY` messages.
- `IN_FLIGHT` messages whose `last_delivered` is older than 15 minutes and `delivered_times < 4`.

FIFO queue polling returns:
- `READY` messages only if there are no `IN_FLIGHT` messages for the same channel/routing key.

### Message Lifecycle in Tables

Normal success:
1. Row inserted into `messages`.
2. Insert trigger creates `message_log` row with `processed=false`.
3. Consumer polls/streams message.
4. Message is deleted from `messages`.
5. Delete trigger marks `message_log.processed=true`.

Failure:
1. Message status is set to `FAILED`.
2. Failure trigger copies row to `dead_letter_queue`.
3. Message is deleted from `messages`.
4. For FIFO/stream routes, circuit trigger opens circuit and moves remaining route messages to DLQ.
5. Failed/moved message logs are removed by failure/circuit cleanup logic.
