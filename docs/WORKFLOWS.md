# End-to-End Workflows

This document describes the end-to-end behavior for every application entry point.

## HTTP Workflows

### Create Channel — `POST /channels`

1. Client submits channel name, type, routing keys, and optional consumption type.
2. `ChannelApi.createChannel` calls `ChannelService.createChannel`.
3. Service validates:
   - routing keys are not empty;
   - channel name has no whitespace;
   - channel name is unique.
4. `ChannelRepository.save` persists:
   - row in `channels`;
   - rows in `routing_keys`;
   - row in `queues` when applicable.
5. `routing_keys` insert trigger creates circuit-breaker rows in `channel_circuit_breakers` with `CLOSED` state.
6. API returns `201 Created` with channel data and routing-key circuit state.

### Find Channel — `GET /channels/{name}`

1. API calls `ChannelService.findByName`.
2. Repository loads the channel, routing keys, queue consumption type, and circuit states.
3. API returns `200 OK` with channel response or `404 Not Found`.

### Delete Channel — `DELETE /channels/{name}`

1. API checks that the channel exists.
2. `ChannelService.deleteByName` deletes the channel.
3. Related rows with `ON DELETE CASCADE` are removed where defined, such as channel links and circuit breakers.
4. API returns `204 No Content`.

### Add Routing Key — `POST /channels/{name}/routing-keys`

1. API receives the new routing key.
2. Service loads the channel by name.
3. Service rejects duplicate routing keys.
4. Repository inserts into `routing_keys`.
5. Trigger creates a closed circuit breaker for the new route.
6. API returns `204 No Content`.

### Create Channel Link — `POST /channels/links`

1. API receives source and target channel/routing-key names.
2. `ChannelLinkService.linkChannels` loads source and target using strict channel/routing-key lookup.
3. Service validates compatibility:
   - a standard queue cannot link to a stream or FIFO queue.
4. Repository inserts a `channel_links` row with `enabled=true`.
5. API returns `201 Created` with the link.

### Get Channel Link — `GET /channels/links/{linkId}`

1. API loads the link by id.
2. If present, API loads source and target channel names.
3. API returns `200 OK`; if absent, `404 Not Found`.

### List Outgoing Links — `GET /channels/{channelName}/links/outgoing`

1. API asks service for links from the named channel.
2. Service resolves channel name to id.
3. Repository finds links by `source_channel_id`.
4. API resolves target channel names.
5. API returns the links.

### List Incoming Links — `GET /channels/{channelName}/links/incoming`

1. API asks service for links to the named channel.
2. Service resolves channel name to id.
3. Repository finds links by `target_channel_id`.
4. API resolves source channel names.
5. API returns the links.

### Delete Channel Link — `DELETE /channels/links/{linkId}`

1. Service verifies the link exists.
2. Repository deletes the link.
3. API returns `204 No Content`.

### Enable/Disable Channel Link — `PUT /channels/links/{linkId}/enable|disable`

1. Service verifies the link exists.
2. Repository updates `enabled` to `true` or `false`.
3. API returns `204 No Content`.

### Create Producer — `POST /producers`

1. API receives a producer name.
2. `ProducerService.createProducer` validates name format.
3. Repository inserts into `producers`.
4. API returns `201 Created`.

### Find Producer — `GET /producers/{name}`

1. API calls producer service.
2. Repository finds by unique name.
3. API returns `200 OK` or `404 Not Found`.

### Delete Producer — `DELETE /producers/{name}`

1. API verifies producer exists.
2. Service deletes by name.
3. API returns `204 No Content`.

### Publish Message — `POST /producers/messages`

1. API receives channel name, producer name, routing key, message JSON string, and headers JSON string.
2. `ProducerService.publishMessage` performs strict lookup of channel and routing key.
3. Service loads producer by name.
4. Service checks `channel.canWriteMessage(routingKey)`:
   - for standard/non-open routes, continue to `messages` insert;
   - for FIFO/stream route with open circuit, save directly to DLQ and return a failed-like message response.
5. Normal path:
   - `MessageRepository.save` inserts into `messages` with `READY` status.
   - Trigger `insert_into_message_log` copies it to `message_log`.
   - Trigger `route_message_after_insert` copies it to enabled target links if this is not already a linked message.
   - PostgreSQL publication emits insert events for logical replication.
6. API records publish metrics.
7. API returns `201 Created` with `MessageResponse`.

### Poll Queue — `POST /queues/poll`

1. API receives channel name, routing key, and polling count.
2. API loads channel by name; missing channel returns `404`.
3. API gets queue consumption type.
4. For `STANDARD`:
   - repository selects READY messages plus retryable stale IN_FLIGHT messages;
   - query takes route-level advisory lock;
   - rows are selected with `FOR UPDATE SKIP LOCKED`;
   - selected rows are updated to `IN_FLIGHT`, `last_delivered=now()`, `delivered_times+1`.
5. For `FIFO`:
   - repository selects READY messages only when no message for the route is currently IN_FLIGHT;
   - same locking and state update are applied.
6. API records poll metrics.
7. API loads producers for returned messages.
8. API returns `200 OK` with message responses.

### Dequeue Message — `DELETE /queues/messages/{messageId}`

1. API loads message by id; missing message returns `404`.
2. API loads channel for metrics/logging.
3. `PollingQueue.dequeue` checks the message is not `READY`.
4. Repository deletes from `messages`.
5. Trigger `mark_as_delivered_in_message_log` marks matching `message_log` rows as `processed=true` because the deleted status was not `FAILED`.
6. API records dequeue metrics.
7. API returns `204 No Content`.

### Mark Message Failed — `POST /queues/messages/{messageId}/failed`

1. API loads message by id; missing message returns `404`.
2. API loads channel for metrics/logging.
3. Polling service updates message status to `FAILED`.
4. Trigger `auto_delete_on_failed` inserts the failed message into `dead_letter_queue` and deletes it from `messages` and `message_log`.
5. The delete fires `open_circuit_on_failed_delete` before deletion:
   - if the route is FIFO or stream, the circuit is opened;
   - remaining READY/IN_FLIGHT messages for the route are moved to DLQ;
   - moved message logs are cleaned up.
6. API records failure metrics.
7. API returns `204 No Content`.

### Bulk Mark Failed — `POST /queues/messages/failed/bulk`

1. API rejects empty `messageIds` with `400 Bad Request`.
2. Polling service updates matching messages to `FAILED`.
3. Failure triggers process each updated row as in the single-message failure workflow.
4. API returns the ids processed by the update.

### Bulk Dequeue — `POST /queues/messages/dequeue/bulk`

1. API rejects empty `messageIds` with `400 Bad Request`.
2. Service loads existing messages.
3. If any are `READY`, service raises an error.
4. Repository deletes matching messages.
5. Delete trigger marks message logs processed.
6. API returns processed ids.

### List DLQ Messages — `GET /dead-letter-queue/channels/{channelName}/routing-keys/{routingKey}`

1. API receives channel/routing key plus optional page parameters.
2. Service validates channel and routing key.
3. Repository queries `dead_letter_queue` by channel id and routing key with pagination.
4. API loads producers.
5. API returns DLQ message responses.

### Recover Single DLQ Message — `POST /dead-letter-queue/messages/{messageId}/recover`

1. Service finds DLQ entry by `message_id`.
2. Service loads channel.
3. Repository deletes the DLQ entry.
4. `MessageRepository.reinsertFromDlq` reinserts into `messages` with:
   - same message id;
   - same timestamp/payload/headers;
   - `READY` status;
   - `last_delivered=null`;
   - `delivered_times=0`.
5. Insert triggers create a new message log and may route linked messages.
6. Service records recovery metrics.
7. API returns recovered `MessageResponse`.

### Recover Multiple DLQ Messages — `POST /dead-letter-queue/messages/recover`

1. Service loads DLQ entries for supplied message ids.
2. If none are found, it raises an error.
3. Repository deletes found DLQ entries.
4. Each entry is reinserted into `messages` as `READY`.
5. Metrics are recorded per channel/routing key group.
6. API returns recovered message responses.

### Recover All DLQ Messages for Route — `POST /dead-letter-queue/channels/{channelName}/routing-keys/{routingKey}/recover`

1. Service validates channel/routing key.
2. Repository loads all DLQ entries for the route.
3. If none exist, returns an empty recovery result.
4. Repository deletes all route DLQ entries.
5. Entries are reinserted into `messages` as `READY`.
6. API returns recovered count.

### List Open Circuits — `GET /circuit-breakers/open`

1. Service queries all `OPEN` circuit breakers.
2. API loads channel names for circuit channel ids.
3. API returns circuit responses.

### List Channel Circuits — `GET /circuit-breakers/channels/{channelName}`

1. Service loads the channel.
2. Repository lists circuit breakers by channel id.
3. API returns circuit responses.

### Get Circuit — `GET /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}`

1. Service validates channel/routing key.
2. Repository loads circuit breaker by channel id and routing key.
3. API returns `200 OK` with circuit or `204 No Content`.

### Get Circuit State — `GET /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}/state`

1. Service validates channel/routing key.
2. Repository returns the current circuit state.
3. API returns `{ state, circuitBreaker: null }`.

### Close Circuit — `POST /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}/close`

1. Service validates channel/routing key.
2. If already `CLOSED`, no state change occurs and recovered count is 0.
3. Repository sets circuit to `CLOSED`.
4. Service records circuit-closed metrics.
5. API returns success.

### Close Circuit and Recover — `POST /circuit-breakers/channels/{channelName}/routing-keys/{routingKey}/close?recover=true`

1. Service validates channel/routing key.
2. If circuit is closed, recovered count is 0.
3. Repository closes circuit.
4. Service recovers all DLQ messages for the route.
5. Recovered entries are inserted into `messages` as `READY`.
6. API returns success and recovered count.

### Retrigger Message — `POST /recovery/messages/{messageId}/retrigger`

1. API calls `MessageRecoveryService.retriggerMessage`.
2. Repository finds the message in `message_log`.
3. Service returns the log record; it does not reinsert or republish it automatically.
4. API loads channel and producer names.
5. API returns `MessageLogResponse` for caller-side replay/retrigger handling.

## WebSocket Workflows

### Stream Subscription — `/ws/streaming/{channelName}/{routingKey}`

#### Connection open

1. Client opens a WebSocket for a channel/routing key.
2. `MessageStreamingApi.onOpen` extracts path parameters.
3. `ConnectionRouter.add` validates channel/routing key.
4. Router stores:
   - connection id -> internal route;
   - internal route -> connection ids;
   - connection metadata for cleanup/metrics.
5. API records WebSocket connected metrics.

#### Message delivery

1. A producer publishes a message to a stream channel.
2. Message row is inserted into `messages`.
3. PostgreSQL logical replication emits the insert through `wal2json`.
4. `PGReplicationConsumerImpl` reads the WAL change and converts it to a `Message`.
5. `PGReplicationController` receives the message from the coroutine channel.
6. Controller loads the channel.
7. If the channel is a queue, controller skips it.
8. If the channel is a stream:
   - controller retrieves matching connection ids from `ConnectionRouter`;
   - loads producer;
   - serializes `MessageResponse`;
   - sends it to all matching open WebSocket connections;
   - records streamed metrics per send.
9. Controller starts a new transaction and dequeues the streamed message from `messages`.
10. Delete trigger marks `message_log.processed=true`.

#### Connection close

1. `MessageStreamingApi.onClose` removes the connection id from routing tables.
2. If metadata exists, disconnect metrics are recorded.

### Recovery Stream — `/ws/recovery/{channelName}/{routingKey}`

#### Connection open

1. Client opens recovery WebSocket.
2. `MessageRecoveryApi.onOpen` extracts channel/routing-key path params.
3. Server schedules a 30-second idle timeout.
4. Server sends `ReadyToStreamResponse` with connection id and instructions.

#### Client sends recovery request

1. Client sends `RecoveryStreamRequest`.
2. Server cancels idle timeout.
3. Server parses request.
4. Server builds `BatchStreamInput` with connection id, batch size, and delay.
5. If `streamAll=true`:
   - service validates channel/routing key;
   - pages through all `message_log` rows for the route.
6. If `streamAll=false`:
   - request must include `from`;
   - service pages through `message_log` rows between `from` and optional `to`.
7. For each page:
   - service loads producer names;
   - maps logs to `MessageLogResponse`;
   - sends a JSON array to the WebSocket;
   - sleeps for `delayInMs`.
8. After streaming all pages, server sends `{ "message": "Streaming complete" }`.

#### Error or idle timeout

- If parsing or streaming fails, server sends `{ "error": "..." }`.
- If no request is sent within 30 seconds, server sends an idle-timeout error and closes the connection.

## Background Workflows

### Replication Consumer Startup

1. `PGReplicationController` starts on application startup.
2. It obtains a `PGReplicationConsumer` from `PGReplicationConsumerFactory`.
3. It launches one coroutine to consume PostgreSQL replication changes.
4. It launches another coroutine to receive decoded `Message` objects and stream them to WebSocket clients.

### PostgreSQL Replication Slot Setup

1. `PGReplicationConsumerImpl` opens a replication-mode PostgreSQL connection.
2. It attempts to drop slot `messages_slot` if it already exists.
3. It creates logical replication slot `messages_slot` with `wal2json`.
4. It starts a logical replication stream for `public.messages` insert actions only.
5. Each insert change is decoded into a domain `Message` and sent to the in-process coroutine channel.

### Circuit Metrics Sync

1. `CircuitBreakerService` initializes open-circuit metrics on startup.
2. Every 30 seconds, scheduled job `syncOpenCircuitsGauge` queries all open circuits.
3. Observability gauge is updated with the current count.

## Trigger-Driven Workflows

### Channel Link Fan-Out

1. Message inserted into `messages`.
2. `route_message_after_insert` checks `origin_message_id`.
3. If this is an original message, trigger finds enabled links for source channel/routing key.
4. Trigger inserts copies for each target route.
5. Copies have `origin_message_id` set, preventing recursive fan-out.

### DLQ Routing on Failure

1. Application updates message status to `FAILED`.
2. `auto_delete_on_failed` inserts row into DLQ.
3. Trigger deletes active message and removes its message log.
4. `open_circuit_on_failed_delete` may open the route circuit and move remaining messages to DLQ.

### Successful Processing Audit

1. Application deletes a non-failed message after processing.
2. `mark_as_delivered_in_message_log` sets corresponding `message_log.processed=true`.
3. Recovery APIs can later distinguish processed and unprocessed historical messages.
