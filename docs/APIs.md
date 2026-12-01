# APIs

Sintropy Engine exposes HTTP APIs with JSON request/response bodies and WebSocket APIs for asynchronous streaming and recovery.

## HTTP APIs

### Channels

Base path: `/channels`

#### `POST /channels`

Creates a channel and its routing keys.

Request:

```json
{
  "name": "orders",
  "channelType": "QUEUE",
  "routingKeys": ["created"],
  "consumptionType": "STANDARD"
}
```

Fields:
- `channelType`: `QUEUE` or `STREAM`.
- `consumptionType`: required for queue semantics; values are `STANDARD` or `FIFO`. Streams do not use queue polling but behave as FIFO/order-sensitive channels for circuit-breaker purposes.

Responses:
- `201 Created` with `ChannelResponse`.
- Errors may be raised for duplicate names, invalid names, empty routing keys, or invalid queue configuration.

Response shape:

```json
{
  "name": "orders",
  "channelType": "QUEUE",
  "routingKeys": ["created"],
  "consumptionType": "STANDARD",
  "routingKeysCircuitState": [
    { "routingKey": "created", "circuitState": "CLOSED" }
  ]
}
```

#### `GET /channels/{name}`

Finds a channel by name.

Responses:
- `200 OK` with `ChannelResponse`.
- `404 Not Found` when the channel does not exist.

#### `DELETE /channels/{name}`

Deletes a channel by name.

Responses:
- `204 No Content`.
- `404 Not Found` when the channel does not exist.

#### `POST /channels/{name}/routing-keys`

Adds a routing key to an existing channel.

Request:

```json
{ "routingKey": "cancelled" }
```

Responses:
- `204 No Content`.
- Errors may be raised for missing channels or duplicate routing keys.

### Channel Links

Channel links automatically route newly published messages from a source channel/routing key to a target channel/routing key.

Base path: `/channels`

#### `POST /channels/links`

Creates a link.

Request:

```json
{
  "sourceChannelName": "orders",
  "targetChannelName": "billing",
  "sourceRoutingKey": "created",
  "targetRoutingKey": "charge"
}
```

Responses:
- `201 Created` with `ChannelLinkResponse`.

Response shape:

```json
{
  "channelLinkId": "uuid",
  "sourceChannelName": "orders",
  "targetChannelName": "billing",
  "sourceRoutingKey": "created",
  "targetRoutingKey": "charge",
  "enabled": true
}
```

Validation:
- Both channels and routing keys must exist.
- A `STANDARD` queue cannot link to a stream or FIFO queue because standard queues do not guarantee ordering.

#### `GET /channels/links/{linkId}`

Returns a link by id.

Responses:
- `200 OK` with `ChannelLinkResponse`.
- `404 Not Found` when absent.

#### `GET /channels/{channelName}/links/outgoing`

Lists links where `channelName` is the source.

Response: `200 OK` with an array of `ChannelLinkResponse`.

#### `GET /channels/{channelName}/links/incoming`

Lists links where `channelName` is the target.

Response: `200 OK` with an array of `ChannelLinkResponse`.

#### `DELETE /channels/links/{linkId}`

Deletes a link.

Response: `204 No Content`.

#### `PUT /channels/links/{linkId}/enable`

Enables a link.

Response: `204 No Content`.

#### `PUT /channels/links/{linkId}/disable`

Disables a link.

Response: `204 No Content`.

### Producers

Base path: `/producers`

#### `POST /producers`

Creates a producer.

Request:

```json
{ "name": "checkout-service" }
```

Responses:
- `201 Created` with `ProducerResponse`.

Response shape:

```json
{ "name": "checkout-service" }
```

#### `GET /producers/{name}`

Finds a producer by name.

Responses:
- `200 OK` with `ProducerResponse`.
- `404 Not Found`.

#### `DELETE /producers/{name}`

Deletes a producer by name.

Responses:
- `204 No Content`.
- `404 Not Found`.

#### `POST /producers/messages`

Publishes a message into a channel/routing key.

Request:

```json
{
  "channelName": "orders",
  "producerName": "checkout-service",
  "routingKey": "created",
  "message": "{\"orderId\":\"123\"}",
  "headers": "{\"traceId\":\"abc\"}"
}
```

Notes:
- `message` and `headers` are strings containing JSON; they are stored as JSONB.
- The channel, routing key, and producer must exist.
- If the target is FIFO/order-sensitive and its circuit is open, the message is written directly to the dead-letter queue and returned as failed.

Responses:
- `201 Created` with `MessageResponse`.

Response shape:

```json
{
  "messageId": "uuid",
  "timestamp": "2026-05-22T10:00:00Z",
  "channelName": "orders",
  "producerName": "checkout-service",
  "routingKey": "created",
  "message": "{\"orderId\":\"123\"}",
  "headers": "{\"traceId\":\"abc\"}",
  "status": "READY",
  "lastDelivered": null,
  "deliveredTimes": 0,
  "originMessageId": null
}
```

### Queues and Message Acknowledgement

Base path: `/queues`

#### `POST /queues/poll`

Polls messages from a queue channel.

Request:

```json
{
  "channelName": "orders",
  "routingKey": "created",
  "pollingCount": 10
}
```

Behavior:
- `STANDARD`: returns READY messages and stale retryable IN_FLIGHT messages. Polled messages are marked `IN_FLIGHT`, `lastDelivered` is updated, and `deliveredTimes` is incremented.
- `FIFO`: returns READY messages only when there is no existing IN_FLIGHT message for the same channel/routing key. Messages are marked `IN_FLIGHT`.
- PostgreSQL advisory locks and `FOR UPDATE SKIP LOCKED` prevent concurrent consumers from receiving the same message.

Responses:
- `200 OK` with an array of `MessageResponse`.
- `404 Not Found` when the channel does not exist.

#### `DELETE /queues/messages/{messageId}`

Dequeues/acknowledges a message after successful processing.

Behavior:
- The message must exist and must not be in `READY` state.
- Deleting the row marks the corresponding `message_log` entry as processed via trigger.

Responses:
- `204 No Content`.
- `404 Not Found` when the message does not exist.

#### `POST /queues/messages/{messageId}/failed`

Marks a message as failed.

Behavior:
- The message is updated to `FAILED`.
- Database triggers move it to `dead_letter_queue`, delete it from `messages`, and remove its `message_log` record.
- On FIFO queues and streams, another trigger opens the circuit and moves remaining READY/IN_FLIGHT messages for the same channel/routing key to the DLQ.

Responses:
- `204 No Content`.
- `404 Not Found` when the message does not exist.

#### `POST /queues/messages/failed/bulk`

Bulk-marks messages as failed.

Request:

```json
{ "messageIds": ["uuid-1", "uuid-2"] }
```

Responses:
- `200 OK` with `{ "processed": ["uuid-1"] }`.
- `400 Bad Request` when `messageIds` is empty.

#### `POST /queues/messages/dequeue/bulk`

Bulk-dequeues messages.

Request:

```json
{ "messageIds": ["uuid-1", "uuid-2"] }
```

Behavior:
- All existing target messages must be non-READY; READY messages cause an error.

Responses:
- `200 OK` with `{ "processed": ["uuid-1"] }`.
- `400 Bad Request` when `messageIds` is empty.

### Dead Letter Queue

Base path: `/dead-letter-queue`

#### `GET /dead-letter-queue/channels/{channelName}/routing-keys/{routingKey}?pageSize=100&page=0`

Lists DLQ entries for a channel/routing key.

Responses:
- `200 OK` with an array of `DeadLetterMessageResponse`.

Response shape:

```json
{
  "messageId": "uuid",
  "timestamp": "2026-05-22T10:00:00Z",
  "channelName": "orders",
  "producerName": "checkout-service",
  "routingKey": "created",
  "message": { "orderId": "123" },
  "headers": { "traceId": "abc" },
  "originMessageId": null,
  "deliveredTimes": 1,
  "failedAt": "2026-05-22T10:01:00Z"
}
```

#### `POST /dead-letter-queue/messages/{messageId}/recover`

Recovers a single message from the DLQ by reinserting it into `messages` as `READY`.

Response: `200 OK` with `MessageResponse`.

#### `POST /dead-letter-queue/messages/recover`

Recovers multiple messages.

Request:

```json
{ "messageIds": ["uuid-1", "uuid-2"] }
```

Response: `200 OK` with an array of `MessageResponse`.

#### `POST /dead-letter-queue/channels/{channelName}/routing-keys/{routingKey}/recover`

Recovers all DLQ messages for a channel/routing key.

Response:

```json
{ "recoveredCount": 42 }
```

### Circuit Breakers

Base path: `/circuit-breakers`

Circuit breakers exist per channel/routing key. They are created automatically when routing keys are inserted.

#### `GET /circuit-breakers/open`

Lists all open circuits.

Response: `200 OK` with an array of `CircuitBreakerResponse`.

#### `GET /circuit-breakers/channels/{channelName}`

Lists all circuits for a channel.

Response: `200 OK` with an array of `CircuitBreakerResponse`.

#### `GET /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}`

Returns the circuit breaker for a channel/routing key.

Responses:
- `200 OK` with `CircuitBreakerResponse`.
- `204 No Content` when absent.

Response shape:

```json
{
  "channelName": "orders",
  "routingKey": "created",
  "state": "OPEN",
  "openedAt": "2026-05-22T10:02:00Z",
  "failedMessageId": "uuid"
}
```

#### `GET /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}/state`

Returns only the circuit state wrapper.

Response:

```json
{ "state": "CLOSED", "circuitBreaker": null }
```

#### `POST /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}/close?recover=true`

Closes an open circuit. If `recover=true`, all DLQ messages for that channel/routing key are recovered into `messages`.

Response:

```json
{ "success": true, "recoveredCount": 12 }
```

### Recovery

Base path: `/recovery`

#### `POST /recovery/messages/{messageId}/retrigger`

Fetches a message from `message_log` and returns it for manual retriggering/replay by the caller.

Response: `200 OK` with `MessageLogResponse`.

Response shape:

```json
{
  "messageId": "uuid",
  "timestamp": "2026-05-22T10:00:00Z",
  "channelName": "orders",
  "producerName": "checkout-service",
  "routingKey": "created",
  "message": "{\"orderId\":\"123\"}",
  "headers": "{\"traceId\":\"abc\"}",
  "processed": true,
  "originMessageId": null
}
```

## WebSocket APIs

### Message Streaming

Endpoint: `/ws/streaming/{channelName}/{routingKey}`

Purpose: Subscribe clients to real-time messages for stream channels.

Open behavior:
1. The server validates that the channel and routing key exist.
2. The connection id is registered in the in-memory `ConnectionRouter` under the internal channel-id/routing-key route.
3. Metrics are recorded.

Message delivery behavior:
1. Inserts into `messages` are emitted by PostgreSQL logical replication through the `messages_pub_insert_only` publication and `wal2json`.
2. `PGReplicationController` receives inserted rows.
3. Queue-channel messages are ignored by the streaming controller.
4. Stream-channel messages are serialized as `MessageResponse` and sent to all matching WebSocket connections.
5. After delivery attempt, the message is dequeued from `messages` in a new transaction.

Close behavior:
- The connection is removed from `ConnectionRouter`; disconnect metrics are recorded.

Server-to-client message shape: `MessageResponse` JSON.

### Message Log Recovery Streaming

Endpoint: `/ws/recovery/{channelName}/{routingKey}`

Purpose: Stream historical `message_log` records to a client in batches.

On open, the server sends:

```json
{
  "connectionId": "connection-id",
  "channelName": "orders",
  "routingKey": "created",
  "message": "Ready to stream. Send recovery request within 30 seconds."
}
```

The client must send a request within 30 seconds or the server closes the connection.

Client request:

```json
{
  "batchSize": 500,
  "delayInMs": 100,
  "from": "2026-05-22T00:00:00Z",
  "to": "2026-05-23T00:00:00Z",
  "streamAll": false
}
```

Fields:
- `batchSize`: page size for each emitted batch; default `500`.
- `delayInMs`: delay between batches; default `100`.
- `from`: required when `streamAll=false`.
- `to`: optional upper timestamp bound.
- `streamAll`: when `true`, streams all historical messages for the channel/routing key.

Server messages:
- One JSON array of `MessageLogResponse` per batch.
- Completion:

```json
{ "message": "Streaming complete" }
```

- Error:

```json
{ "error": "message" }
```
