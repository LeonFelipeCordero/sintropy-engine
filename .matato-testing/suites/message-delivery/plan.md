# Message delivery — V5 config scope

Target: http://localhost:8080 (WebSocket target: ws://localhost:8080).
Only use the disposable local application. No application changes or custom test code.
This is a narrower executable scope than the earlier r2 proposal, not evidence that all r2 assertions are covered.

## Fixture and execution

The delivery suite reuses producer `matato-test-producer` and channels `matato-standard`, `matato-fifo`, and `matato-stream`, all with routing key `test`. QUEUE channels use STANDARD and FIFO respectively. The STREAM channel requires real logical replication.

Before each full delivery run, run the separate `message-fixture-setup` suite on the empty disposable database. Successful cleanup removes these fixtures. Its four independent scenarios first require absence, then create their resource through HTTP. Existing resources block their setup scenario without modifying them. To create only a missing resource, execute its scenario ID (`fixture.producer`, `fixture.standard`, `fixture.fifo`, or `fixture.stream`). Setup is not a dependency that runs automatically.

Run from the project Git root:

```sh
~/.cargo/bin/matato-testing execute message-fixture-setup
~/.cargo/bin/matato-testing execute message-delivery
```

Do not use wildcard execution: it includes both setup and delivery, and suite ordering is not fixture dependency ordering.

Each delivery scenario verifies its producer and channel first. Queue scenarios then require an empty poll. This is a mutating precondition: if READY messages exist, polling moves them to IN_FLIGHT and blocks the scenario. An empty result does not prove there are no old IN_FLIGHT messages. Use dedicated empty queues with no other consumers. Inspect and reset the fixture before rerunning after any failure; do not blindly retry.

## Scenario: standard.delivery

Publish and consume message 1, then publish and consume messages 2 and 3 while earlier deliveries remain unacknowledged. Each publish expects 201; each poll expects 200 and the expected payload, headers, routing, IN_FLIGHT status, and first-delivery count. Publishing each next message only after the prior delivery avoids assuming STANDARD ordering. Require an empty poll while all three are in flight. Acknowledge captured delivery IDs with DELETE (204), then require an empty poll.

## Scenario: fifo.ordered-delivery

Publish messages 1, 2, and 3 before consuming. Poll one at a time and assert sequence through distinct payloads. Before each acknowledgment, another poll must be empty. DELETE each captured delivery ID (204) to release the next message. Require an empty poll after all acknowledgments.

## Scenario: stream.fanout-delivery

Connect two subscribers before publishing three messages. Each subscriber must receive all three expected messages, matching captured publish IDs, payloads, headers, channel, producer, and routing key. Each receive has a 10-second deadline, not one shared observation window. Close connections on success; the runner drops remaining connections on failure.

## State and cleanup

Queue acknowledgment removes delivered messages but leaves their message logs. STREAM delivery has application-managed message removal.

The final scenario, `stream.fanout-delivery`, has a scenario-level cleanup request: `DELETE /admin/database`, expecting HTTP 204. During a full suite run, the runner executes all scenarios in order, even after earlier assertion failures, and attempts this cleanup after the final scenario's steps, including when those steps fail. Cleanup errors are reported. This is not a guarantee after forced process termination.

Cleanup deletes ALL application data, including producers, channels, messages, message logs, DLQ entries, circuit breakers, channel links, and IaC records. Schema and migration history remain. Use only the disposable local dev/test database with no concurrent clients; never a shared target. Run fixture setup again before the next delivery run.

Selecting only `standard.delivery` or `fifo.ordered-delivery` does not run this cleanup. Selecting `stream.fanout-delivery` does run it and deletes all application data, not only STREAM data. Fixture setup itself does not clean up, because delivery needs those resources.

## Format limitations and excluded checks

The current HTTP schema cannot compare response fields against earlier captures, compare sets, assert array length, parse nested JSON strings, generate unique run names, or branch on an existing producer. Queue checks therefore verify distinct payloads, not publish-to-delivery ID equality or exact result cardinality. The dedicated producer is reused by GET; missing fixtures block rather than triggering conditional creation. Payload and header strings use PostgreSQL JSONB formatting.

WebSocket receive skips nonmatching messages. These checks establish receipt of matching events, not exact-once delivery or ordering. The format cannot assert silence on another routing key or reject extra messages. Those earlier r2 assertions remain blocked, rather than silently counted as passing. A successful upgrade is used as the connection boundary; the API exposes no subscription-ready acknowledgment.

DLQ, circuit breakers, recovery, storage inspection, load, disconnected subscribers, durable replay, and cross-routing isolation are out of scope. No request retry or polling retry is configured.
