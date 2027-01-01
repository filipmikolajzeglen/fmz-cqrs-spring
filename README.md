# FMZ CQRS Spring

**English** · [Polski](README.pl.md)

Inject `Dispatcher` to run commands and queries. The adapter discovers `CommandExecutor` and `QueryPerformer` beans and adds logging. Validation, transactions and database operations depend on the beans available in the application.


## Installation

```xml
<dependency>
  <groupId>com.filipmikolajzeglen.cqrs</groupId>
  <artifactId>fmz-cqrs-spring</artifactId>
  <version>1.0.10-SNAPSHOT</version>
</dependency>
```

Use Java 21 and `com.filipmikolajzeglen:fmz-parent:2.0.4`. For local snapshots install the matching dependencies with `mvn clean install` first. If you use GitHub Packages, configure credentials outside the repository. Set the repository URL to the owner and repository hosting the package. The following examples configure Maven and Gradle.

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/filipmikolajzeglen/fmz-cqrs-spring</url>
  </repository>
</repositories>
```

```groovy
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/filipmikolajzeglen/fmz-cqrs-spring")
        credentials {
            username = project.findProperty("gpr.user") ?: System.getenv("USERNAME_GITHUB")
            password = project.findProperty("gpr.key") ?: System.getenv("TOKEN_GITHUB")
        }
    }
}
```

Install `com.filipmikolajzeglen:fmz-values:1.0.0-SNAPSHOT` and matching core and persistence artifacts (`2.0.5-SNAPSHOT`) before building the adapter. The dispatcher can run without a database.

## Register operations

```java
@SpringBootApplication
@EnableCqrs
public class MyApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }
}
```

Use `@Component` on the executor or performer. Implement `execute` for commands and `perform` for queries. An autonomous operation implements its own method. With [fmz-assemblers](https://github.com/filipmikolajzeglen/fmz-assemblers), register a `QueryAssembler` or `CommandAssembler` and inject the result assembler. The input assembler is the public performer or executor. One binding per DTO is enough.

```java
var first = dispatcher.perform(query, ResultStrategy.cursor(20));
if (first.hasNext()) {
    var next = dispatcher.perform(query, ResultStrategy.cursor(20, first.getNextCursor()));
    if (next.hasPrevious()) {
        var back = dispatcher.perform(query, ResultStrategy.cursor(20, next.getPreviousCursor()));
    }
}
```

## Execution context

Spring registers one `ExecutionContextProvider` for the dispatcher and its transaction interceptor. Inject it as `contexts` in a singleton and call `contexts.current()` during execution. Keys and metadata are in `com.filipmikolajzeglen.cqrs.core`.

The first two snippets define keys and start a command. The third registers a local action inside a transactional command. Here `notifications` is the application's notification service.

```java
static final ContextKey<UUID> CORRELATION_ID = ContextKey.forAfterCommit("correlationId", UUID.class);
static final ContextKey<Locale> LOCALE = ContextKey.of("locale", Locale.class);
```

```java
var execution = ExecutionContext.empty().with(CORRELATION_ID, requestId).with(LOCALE, locale);
var result = dispatcher.withContext(execution).execute(command);
```

```java
context.afterCommit(() -> notifications.confirm(contexts.current().require(CORRELATION_ID)));
```

The injected dispatcher, nested queries and DTO assemblers share the same thread scope. Use `context.with(LOCALE, Locale.ENGLISH).perform(query, strategy)` for a temporary override. A callback sees the correlation ID from registration. The locale stays local. The same filtering applies to `dispatcher.afterCommit` and the injected `AfterCommit`. An external transaction can commit later. Rollback discards all actions. The prior scope is restored on failure. Other threads start independently. Messaging uses explicit Outbox and Inbox policies.

[Core API](https://github.com/filipmikolajzeglen/fmz-cqrs-core#execution-context) · [SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy)

## MDC and application policies

Add these methods to a `@Configuration` class. Both beans are optional. `ExportQuery` and `ExportPermissions` belong to your application. The permissions service checks the currently authenticated user and can use the correlation ID for audit.

```java
@Bean
MdcContext mdcContext()
{
   return MdcContext.of(CORRELATION_ID);
}

@Bean
ExecutionPolicy exportPolicy(ExportPermissions permissions)
{
   return ExecutionPolicy.forOperation(ExportQuery.class, (context, query) -> {
      var requestId = context.require(CORRELATION_ID);
      permissions.checkCurrentUser(query, requestId);
   });
}
```

- Supply one `MdcContext` to select log fields. Add `correlation=%X{correlationId}` to your Logback pattern. An absent value masks the field during the call. FMZ restores previous values on return or failure. Only keys also marked `forAfterCommit` can appear in the callback. Outbox and Inbox use separate selections.
- The dispatcher applies all `ExecutionPolicy` beans after choosing the operation context and before interceptors. The first exception stops execution. Nested commands, queries and DTO mappings dispatched as operations get their own checks. With Inbox, policies see the receiving context. Let a denial propagate to roll back the enclosing transaction.
- Read permissions from a trusted local service. Never grant access based on MDC, the caller's snapshot or Kafka headers. Do not copy tokens or credentials to MDC.

[Core contract](https://github.com/filipmikolajzeglen/fmz-cqrs-core#mdc-and-application-policies) · [SpringExecutionPolicySpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringExecutionPolicySpec.groovy)

## Transactions and JPA

A `PlatformTransactionManager` bean activates both transaction interceptors. A top-level command opens or joins a write transaction. A standalone query requests read-only mode. A nested query uses the transaction of the calling command. Each dispatcher call has its own interceptor chain, so a failed outer command can roll back work done by inner operations. Without a manager FMZ does not start a transaction. Register application interceptors as ordered `CommandInterceptor` or `QueryInterceptor` beans.


Add `fmz-cqrs-persistence:2.0.5-SNAPSHOT` and the JPA starter. `@EnableCqrs` uses an `EntityManager` or a Spring-managed `EntityManagerFactory`. The latter supplies a transaction-bound shared proxy. Spring AOP proxies are invoked through their managed instances.

The adapter registers executors for `DatabaseCommand` and `DatabaseSuperCommand`. `DatabaseQueryPerformer` reads full entities or selected columns via `select(...).build()`. `DatabaseProjectionQueryPerformer` handles `into(...)` and `asTuple()`. Both support previous and next cursor pages.

### Require transactions for JPA commands

For applications writing through JPA, set this property in `application.properties`.

```properties
fmz.cqrs.jpa.require-transactions=true
```

On startup, FMZ calls the managed command transaction interceptor and checks `EntityManager.isJoinedToTransaction()` without writing data. If the interceptor is missing, the framework cannot choose a `PlatformTransactionManager` bean or the entity manager does not join that transaction, startup fails. When using multiple managers, configure the default for the persistence unit used by FMZ. The check is off by default and only runs when the FMZ JPA module is active. See [SpringJpaTransactionCheckSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringJpaTransactionCheckSpec.groovy).

A query cannot dispatch commands, even through an injected `Dispatcher` or inside a write transaction. FMZ raises `CommandInQueryException` before any command interceptor runs. This rule always applies to synchronous FMZ calls on the same thread, regardless of the JPA setting.

### What if the outer command catches an exception?

The FMZ command interceptor uses `@Transactional(rollbackFor = Exception.class)`. Checked exceptions escaping the command now trigger rollback in Spring too. Nested commands share the write transaction. If an inner command fails and the outer command catches the error, check the outcome at the boundary of `dispatcher.execute(outerCommand)`.

- If the outer command returns normally and the shared transaction is `rollback-only`, FMZ throws `com.filipmikolajzeglen.cqrs.core.CommandRollbackException` before commit. Its `getCause()` retains the first nested failure. Writes made before and after the catch roll back together.
- If the outer command throws, its exception propagates. A validation failure before the nested transaction interceptor does not by itself mark the transaction for rollback. Errors first detected during commit keep their original framework type.

Handle the failure outside the transaction. FMZ does not start a separate transaction for each nested command. This behaviour is independent of the JPA startup check. [SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) verifies rollback, the original cause, three levels of nesting and the next independent write on H2.

[SpringBootJpaSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringBootJpaSpec.groovy) also exercises a competing update on a second connection. Hibernate detects the stale `@Version` at commit and Spring reports `OptimisticLockingFailureException`.

### Send a notification after commit

```java
var id = saved.getId();
context.afterCommit(() -> notifications.send(id));
```

From a transactional command, `context.afterCommit(action)`, `dispatcher.afterCommit(action)` and the injected `AfterCommit.register(action)` use `TransactionSynchronizationManager.registerSynchronization`. An inner command waits for the physical commit, including a transaction opened outside the dispatcher. Rollback and commit failures discard the action. Registration from a query, outside a command or in a read-only transaction fails with `IllegalStateException`.

Actions run synchronously in registration order. If an action throws an exception, the caller committing the transaction receives `AfterCommitException` and later actions are skipped. The database write has succeeded. Avoid retrying the command. Use a separate transaction for additional database writes, and a transactional outbox when delivery must survive a process crash. [SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) checks visibility from a second connection and both commit and rollback.

## Transactional outbox

For an existing table, run [outbox-add-metadata.sql](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/src/main/resources/fmz/outbox-add-metadata.sql) before deploying the new producer or worker. Older messages have empty metadata.

1. Install [fmz/outbox.sql](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/src/main/resources/fmz/outbox.sql) in the same schema as the business data. Use the same resource-local JPA persistence unit for all operations.
2. Inside the command call `context.execute(EnqueueMessageCommand.of("example-entity.created.v1", saved.getId().toString()))`. Import `EnqueueMessageCommand` from `com.filipmikolajzeglen.cqrs.persistence.outbox`. The JPA module registers its executor. Keep the enqueue inside the transaction, before `afterCommit`.
3. On a delivery instance register one sender and set `fmz.cqrs.outbox.enabled=true`. `NotificationClient` below stands for your own client. Return after acknowledgement, throw on failure and use the UUID for deduplication.

```java
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender;

@Component
record NotificationSender(NotificationClient client) implements OutboxSender {
   @Override
   public void send(OutboxMessage message) throws Exception {
      client.sendAndWait(message.id(), message.topic(), message.payload(), message.metadata());
   }
}
```

Spring starts the worker with the application and closes it on shutdown. With polling off (the default), a producer can still enqueue. The worker retries failed delivery with exponential backoff from 1 second to 5 minutes, with no attempt limit by default. Keep the sender timeout shorter than the lease. A crash can cause redelivery. See the [settings and recovery guide](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence#transactional-outbox) and [SpringOutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringOutboxSpec.groovy).

### Export selected execution metadata

In a `@Configuration` class, use the `CORRELATION_ID` key from the execution context example. This bean selects keys for every outgoing topic. With no bean, the producer exports nothing.

```java
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxContext;
```

```java
@Bean
OutboxContext outboxContext()
{
   return OutboxContext.of(CORRELATION_ID).withCausationId();
}
```

Both raw messages and typed events capture the selected values in the business transaction. `ContextKey.forAfterCommit` is independent of this selection. The sender reads `message.metadata().get(CORRELATION_ID.name())` as text. It can be absent. Retries reuse the stored snapshot after restart. See [supported types, limits and transport scope](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence#durable-execution-metadata).

## Transactional Inbox

Install [fmz/inbox.sql](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/src/main/resources/fmz/inbox.sql) on the consumer database (PostgreSQL or H2 with `MODE=PostgreSQL`). The JPA integration provides `ProcessInboxMessageCommandExecutor` even when the Outbox worker is off. For an existing local command use `dispatcher.execute(ProcessInboxMessageCommand.of("creation-log", message, command))`.

### Restore delivery metadata

Define one receiver policy in a `@Configuration` class. The JPA integration applies it to typed events and raw Inbox commands. Without this bean only the delivery ID and local subscriber ID are set. Use the same `CORRELATION_ID` constant as in the execution context example.

```java
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxContext;
```

```java
@Bean
InboxContext inboxContext()
{
   return InboxContext.of(CORRELATION_ID, InboxContext.CAUSATION_ID);
}
```

Read `contexts.current().find(CORRELATION_ID)` and `contexts.current().require(InboxContext.MESSAGE_ID)` in your factory or executor. Each delivery gets a fresh scope before the interceptors. The caller's scope returns on success, duplicate or failure. Pass the entire envelope for raw messages. The overload taking only a UUID has no incoming attributes.

`KafkaOutboxSender` sends stored values in `fmz-metadata`. `KafkaInbox.receive` validates the header. Check the export policy for existing queued messages before upgrading. With `withCausationId()` each child carries its immediate parent's UUID as `causationId`. See [types, limits and examples](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence#incoming-execution-context).

### Typed events

With Jackson Databind, FMZ uses the application `ObjectMapper` or creates a mapper from registered Jackson modules if no mapper bean exists. A custom `EventCodec` bean takes precedence. Declare the subscription in a `@Configuration` class. The snippets show a contract, a subscription mapping it to your `LogCreationCommand`, a call inside the producing command and a separate call from the receiving listener.

```java
import com.filipmikolajzeglen.cqrs.core.event.*;
import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommand;

@EventTopic("example.created.v1")
public record ExampleEntityCreatedEvent(long id) implements Event {}
```

```java
@Bean
EventSubscription<ExampleEntityCreatedEvent> creationLog() {
    return EventSubscription.of("creation-log", ExampleEntityCreatedEvent.class,
          event -> new LogCreationCommand(event.id()));
}
```

```java
UUID messageId = context.execute(EventPublishCommand.of(new ExampleEntityCreatedEvent(id)));
```

```java
var result = dispatcher.execute(EventReceiveCommand.of("creation-log", message));
```

Use a stable subscriber ID across replicas. The receipt and local writes commit together. Acknowledge `PROCESSED` and `DUPLICATE` after the outermost transaction commits. On failure roll back and request redelivery. For Kafka register `KafkaOutboxSender` as your sender and call `dispatcher.execute(KafkaInbox.receive("creation-log", record))` in the consumer. See [Kafka setup and offset management](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence#kafka).

## Validation and JSON

A `jakarta.validation.Validator` bean enables a single `ValidationInterceptor` before the FMZ transaction interceptors. A violation raises `ConstraintViolationException`. Supplying your own interceptor of that type replaces the default. Without a validator the dispatcher skips this check. The tests use Hibernate Validator with the FMZ value extractors.


With Jackson 2 available, `@EnableCqrs` contributes one `FmzValuesModule` unless the application supplies it. Spring Boot registers it with its auto-configured `ObjectMapper`. For a manually created mapper, call `mapper.registerModule(module)`. The dispatcher can work without Jackson. Declare a `com.filipmikolajzeglen.values.ScalarCodec` bean per exposed VO. The default module collects these beans. If supplying your own module, call `addValue` before registering it.

```java
@Bean
ScalarCodec<Minutes, Integer> minutesCodec() {
    return ScalarCodec.of(Minutes.class, Integer.class, Minutes::value, Minutes::new);
}
```

Initialize missing properties to `Input.omitted()` or `Choice.useDefault()`. JSON `{}` preserves omission or delegation, `{"value":null}` supplies null, and `{"value":false}` supplies false. A bare null is a missing wrapper. A `Minutes` value uses `15`, or `{"value":15}` inside `Input<Minutes>`. Quoted and fractional numbers are invalid.

## Tests

[SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) · [SpringValidationSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValidationSpec.groovy) · [SpringValuesSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValuesSpec.groovy) · [SpringOutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringOutboxSpec.groovy) · [SpringInboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringInboxSpec.groovy)

## Client API security

To build the adapter locally also install `fmz-assemblers` then `fmz-security`. The dependency on `com.filipmikolajzeglen:fmz-security:1.0.0-SNAPSHOT` is optional for applications. Add it when using client authorization. With `@EnableCqrs`, register a single `ClientSettings` bean with a YAML path, `SecretSource` and internal `ExecutionPolicy`.

```java
@Bean
ClientSettings clientSettings() {
   return new ClientSettings(Path.of("clients.yml"), source, internalPolicy);
}
```

The adapter discovers `@ApiOperation` on executors, performers and assemblers, registers `ClientSecurity` as a dispatcher policy and exposes `ClientApi`. Without a settings bean existing dispatch behavior is unchanged. Inject `ClientApi` in the transport adapter, pass the server-matched route and call `execute` or `perform` synchronously. Do not separately register the same internal rule as a global policy rejecting DTOs.

[FMZ Security](https://github.com/filipmikolajzeglen/fmz-security) / [Vault KV v2](https://github.com/filipmikolajzeglen/fmz-security-vault) / [ExampleEntity](https://github.com/filipmikolajzeglen/fmz-cqrs-example)
