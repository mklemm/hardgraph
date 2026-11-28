# WildFly XA integration test

Run `./gradlew :integration-tests:wildfly-xa:test` from the project root. Gradle downloads WildFly 42.0.0.Final. The test deploys a fixture WAR into a fresh standalone full-profile server, using its own MVStore file and embedded Artemis broker.

Each transaction writes a Hardgraph receipt and either sends or consumes a JMS message through WildFly's managed `java:/JmsXA` connection factory. The test observes Hardgraph's XA callbacks, then reads the exact object revision and browses the queue in separate requests.

| Transaction | Expected result |
| --- | --- |
| Commit a send, with each participant enlisted first in turn | The receipt and message are visible after two-phase commit. |
| Mark the transaction rollback-only after sending | Both the receipt and the message are absent. |
| Inject a negative Hardgraph prepare vote after sending | Narayana rolls back the send and the receipt is absent. |
| Abort after consuming a message | The receipt is absent and the message remains queued. |
| Commit the redelivery | The consumer observes the JMS redelivery flag, the receipt is visible, and the queue is empty. |
