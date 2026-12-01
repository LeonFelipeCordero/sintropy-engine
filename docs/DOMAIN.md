# Domain, Entities, Operations, and Glossary

## What Sintropy Engine Does

Sintropy Engine is a message broker implemented with Quarkus, Kotlin, PostgreSQL, jOOQ, and WebSockets. It lets producers publish JSON messages to named channels and routing keys, then lets consumers receive those messages either by HTTP polling or real-time WebSocket streaming.

The application supports two delivery models:

1. **Queue delivery**
   - Consumers call HTTP polling endpoints.
   - Queue channels can be `STANDARD` or `FIFO`.
   - Standard queues prioritize throughput and allow retry of stale in-flight messages.
   - FIFO queues preserve route-level ordering by preventing new delivery while another message is in flight.

2. **Stream delivery**
   - Consumers subscribe through WebSockets.
   - PostgreSQL logical replication (`wal2json`) detects inserts into `messages`.
   - Stream messages are delivered to connected WebSocket clients in real time.
   - Stream channels are treated as order-sensitive for circuit-breaker behavior.

The engine also provides:
- **Channel links** for automatic message routing/fan-out between channels.
- **Dead-letter queue (DLQ)** for failed or blocked messages.
- **Circuit breakers** per channel/routing key for FIFO and stream routes.
- **Message log recovery** for replaying historical messages.
- **Infrastructure-as-Code models** and file hash tracking for declarative broker setup.
- **Observability hooks** for publishing, polling, streaming, failures, recovery, WebSocket connections, and circuit state.

## Domains

### Channel Domain

Responsible for channel and routing-key configuration.

Main classes:
- `ChannelApi`
- `ChannelService`
- `ChannelRepository`
- `Channel`

Responsibilities:
- Create channels.
- Delete channels.
- Add routing keys.
- Find channels by name/id.
- Attach routing-key circuit state to channel responses.

Rules:
- A channel name must not contain whitespace.
- A channel must have at least one routing key when created.
- A routing key cannot be duplicated for the same channel.
- Queue channels have a consumption type (`STANDARD` or `FIFO`).

### Channel Link Domain

Responsible for automatic routing from one channel/routing key to another.

Main classes:
- `ChannelLinkApi`
- `ChannelLinkService`
- `ChannelLinkRepository`
- `ChannelLink`

Responsibilities:
- Create, delete, enable, and disable links.
- List incoming/outgoing links.
- Validate source and target compatibility.

Rules:
- Source channel/routing key and target channel/routing key must exist.
- `STANDARD` queues cannot route to streams or FIFO queues because they do not guarantee ordering.
- Link execution is database-trigger-driven after message insert.
- Linked messages store `originMessageId` to avoid recursive routing.

### Producer Domain

Responsible for producer registration and message publication.

Main classes:
- `ProducerApi`
- `ProducerService`
- `ProducerRepository`
- `Producer`

Responsibilities:
- Create, find, and delete producers.
- Publish messages to channels/routing keys.

Rules:
- Producer names must not contain whitespace.
- Producer must exist before publishing.
- Target channel/routing key must exist before publishing.
- If a FIFO/stream route circuit is open, new messages are sent directly to DLQ instead of `messages`.

### Consumption Domain

Responsible for queue polling, message acknowledgement, failure handling, WebSocket streaming, DLQ, circuit breakers, and recovery.

Main classes:
- Queue polling: `QueueApi`, `PollingQueue`, `PollingStandardQueue`, `PollingFifoQueue`, `MessageRepository`
- Streaming: `MessageStreamingApi`, `ConnectionRouter`, `PGReplicationController`, `PGReplicationConsumerImpl`
- DLQ: `DeadLetterQueueApi`, `DeadLetterQueueService`, `DeadLetterQueueRepository`
- Circuit breakers: `CircuitBreakerApi`, `CircuitBreakerService`, `CircuitBreakerRepository`
- Recovery: `MessageRecoveryRestApi`, `MessageRecoveryApi`, `MessageRecoveryService`

Responsibilities:
- Poll queue messages.
- Mark messages failed.
- Dequeue successfully processed messages.
- Stream messages to WebSocket subscribers.
- Move failed messages to DLQ.
- Recover messages from DLQ.
- Close circuits.
- Replay message logs.

### Infrastructure-as-Code Domain

Responsible for declarative configuration models and tracking IaC file state.

Main classes:
- `IaC`
- `ChannelIaC`
- `ProducerIaC`
- `ChannelLinkIaC`
- `IaCFile`
- `IaCService`
- `IaCRepository`

Responsibilities:
- Represent desired channels, producers, and channel links.
- Store file names and hashes in `iac_files` to detect changes.

## Entities

### `Channel`

A logical message destination.

Fields:
- `channelId`: internal UUID.
- `name`: public name.
- `channelType`: `QUEUE` or `STREAM`.
- `routingKeys`: accepted routing keys.
- `consumptionType`: `STANDARD` or `FIFO` for queues.
- `routingKeysCircuitState`: circuit state per routing key.

Important methods:
- `containsRoutingKey(routingKey)`
- `getConsumptionOrFail()`
- `canWriteMessage(routingKey)`
- `isFifo()` — true for streams and FIFO queues.
- `isCircuitOpen(routingKey)`

### `ChannelLink`

A route between a source channel/routing key and a target channel/routing key.

Fields:
- `channelLinkId`
- `sourceChannelId`
- `targetChannelId`
- `sourceRoutingKey`
- `targetRoutingKey`
- `enabled`
- audit timestamps

### `Producer`

A publisher identity.

Fields:
- `producerId`
- `name`

### `Message`

An active message in the broker.

Fields:
- `messageId`
- `originMessageId`
- `timestamp`
- `channelId`
- `producerId`
- `routingKey`
- `message` JSONB payload
- `headers` JSONB metadata
- `status`: `READY`, `IN_FLIGHT`, `FAILED`
- `lastDelivered`
- `deliveredTimes`

### `MessageLog`

A historical record of a message insert.

Fields:
- Same core message identity/payload fields as `Message`.
- `processed`: whether the message was successfully dequeued.

Use cases:
- Recovery streaming.
- Manual retrigger/replay support.
- Auditing message flow.

### `DeadLetterMessage`

A failed or blocked message stored in the dead-letter queue.

Fields:
- `dlqEntryId`
- `messageId`
- original message metadata and payload
- `deliveredTimes`
- `failedAt`

### `ChannelCircuitBreaker`

A circuit breaker for a channel/routing key.

Fields:
- `circuitId`
- `channelId`
- `routingKey`
- `state`: `CLOSED` or `OPEN`
- `openedAt`
- `failedMessageId`

## Operations

### Channel Operations

- Create a channel with routing keys.
- Find channel by name/id.
- Delete channel.
- Add routing key.
- Automatically create/delete per-routing-key circuit breakers.

### Producer Operations

- Create producer.
- Find producer.
- Delete producer.
- Publish message.

### Queue Operations

- Poll messages.
- Mark messages in flight.
- Dequeue/acknowledge messages.
- Mark messages failed.
- Bulk fail/dequeue messages.

### Stream Operations

- Open WebSocket subscription.
- Register connection by route.
- Consume PostgreSQL logical replication inserts.
- Deliver stream-channel messages to connected clients.
- Dequeue delivered streamed messages.

### DLQ Operations

- List DLQ messages by channel/routing key.
- Recover one message.
- Recover multiple messages.
- Recover all messages for a route.

### Circuit-Breaker Operations

- List open circuits.
- List circuits for a channel.
- Get route circuit state.
- Close circuit.
- Close circuit and recover DLQ messages.

### Recovery Operations

- Retrigger one message from `message_log`.
- Stream historical message logs in batches through WebSocket.

## Glossary

| Term | Meaning |
|---|---|
| Channel | Named destination for messages. A channel is either a queue or a stream. |
| Queue | A channel consumed through HTTP polling. |
| Stream | A channel consumed through WebSockets in real time. |
| Routing key | A string partition within a channel. Messages are published and consumed by channel plus routing key. |
| Producer | Registered publisher that sends messages into the broker. |
| Message | JSON payload plus headers stored in the active `messages` table. |
| Header | JSON metadata stored with a message. |
| STANDARD queue | Queue mode that allows throughput-oriented polling and retry of stale in-flight messages. |
| FIFO queue | Queue mode that preserves order by allowing delivery only when no message for the same route is in flight. |
| IN_FLIGHT | Message state after polling/delivery and before final success/failure. |
| READY | Message state available to be delivered. |
| FAILED | Message state used to initiate DLQ routing. |
| Dequeue | Delete a processed message from `messages`; this acknowledges successful processing. |
| Dead-letter queue / DLQ | Storage for failed messages and messages blocked by open circuits. |
| Circuit breaker | Per-channel/routing-key state that blocks writes to order-sensitive routes after failure. |
| Open circuit | State where new FIFO/stream route messages go directly to DLQ. |
| Closed circuit | Normal state where messages may be written to `messages`. |
| Channel link | Automatic route that copies new messages from one channel/routing key to another. |
| Origin message id | The source message id for a linked/routed message. |
| Message log | Historical record of message inserts used for recovery/replay. |
| Logical replication | PostgreSQL mechanism used to stream inserts from `messages` to the application. |
| `wal2json` | PostgreSQL logical replication output plugin used to convert WAL changes to JSON. |
| Advisory lock | PostgreSQL lock used to coordinate queue polling per channel/routing key. |
| IaC | Infrastructure as Code; declarative desired broker configuration. |
