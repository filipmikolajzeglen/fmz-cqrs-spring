package com.filipmikolajzeglen.cqrs.spring

import com.fasterxml.jackson.databind.ObjectMapper
import com.filipmikolajzeglen.cqrs.core.*
import com.filipmikolajzeglen.cqrs.core.event.*
import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommand
import com.filipmikolajzeglen.cqrs.persistence.inbox.*
import com.filipmikolajzeglen.cqrs.persistence.outbox.*
import jakarta.validation.ConstraintViolationException
import jakarta.validation.constraints.NotBlank
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.Bean
import org.springframework.jdbc.core.JdbcTemplate
import spock.lang.Specification

class SpringInboxSpec extends Specification {
   @EventTopic('created.v1')
   static class CreatedEvent implements Event {
      @NotBlank String label
   }

   @EnableCqrs
   @EnableAutoConfiguration
   static class Application {
      @Bean
      ObjectMapper mapper() { new ObjectMapper() }

      @Bean
      EventSubscription<CreatedEvent> auditSubscription() {
         EventSubscription.of('audit', CreatedEvent, { e -> EnqueueMessageCommand.of('logged.v1', e.label) })
      }
   }

   def runner = new ApplicationContextRunner().withUserConfiguration(Application)
         .withPropertyValues('spring.sql.init.schema-locations=classpath:fmz/outbox.sql,classpath:fmz/inbox.sql',
               'spring.datasource.url=jdbc:h2:mem:' + UUID.randomUUID() + ';MODE=PostgreSQL')

   def 'the application mapper and subscription round-trip typed events without a worker'() {
      expect:
      runner.run { ctx ->
         def dispatcher = ctx.getBean(Dispatcher)
         def db = ctx.getBean(JdbcTemplate)
         def id = dispatcher.execute(EventPublishCommand.of(new CreatedEvent(label: 'ABC')))
         def row = db.queryForMap('select topic, payload from fmz_outbox')
         def message = new OutboxMessage(id, row.topic, row.payload)
         assert row.topic == 'created.v1'
         assert dispatcher.execute(EventReceiveCommand.of('audit', message)) == InboxResult.PROCESSED
         assert dispatcher.execute(EventReceiveCommand.of('audit', message)) == InboxResult.DUPLICATE
         assert db.queryForObject("select payload from fmz_outbox where topic = 'logged.v1'", String) == 'ABC'
      }
   }

   static class FailingCommand extends AutonomousCommand<Void> {
      protected Void execute(AutonomousCommandContext context) {
         context.execute(EnqueueMessageCommand.of('before-failure', 'data'))
         throw new IllegalStateException('abort')
      }
   }

   def 'failure rolls back the inbox receipt and nested outbox insert together'() {
      expect:
      runner.run { ctx ->
         def dispatcher = ctx.getBean(Dispatcher)
         def db = ctx.getBean(JdbcTemplate)
         def id = UUID.randomUUID()
         try {
            dispatcher.execute(ProcessInboxMessageCommand.of('audit', id, new FailingCommand()))
            throw new AssertionError('Expected failure')
         } catch (IllegalStateException expected) {
            assert expected.message == 'abort'
         }
         assert db.queryForObject('select count(*) from fmz_inbox', Integer) == 0
         assert db.queryForObject('select count(*) from fmz_outbox', Integer) == 0
         def retry = ProcessInboxMessageCommand.of('audit', id, EnqueueMessageCommand.of('retry', 'data'))
         assert dispatcher.execute(retry) == InboxResult.PROCESSED
         assert dispatcher.execute(retry) == InboxResult.DUPLICATE
         assert db.queryForObject('select topic from fmz_outbox', String) == 'retry'
      }
   }

   def 'the validation interceptor rejects an invalid event before enqueue'() {
      expect:
      runner.run { ctx ->
         try {
            ctx.getBean(Dispatcher).execute(EventPublishCommand.of(new CreatedEvent(label: ' ')))
            throw new AssertionError('Expected validation')
         } catch (ConstraintViolationException expected) {
            assert expected.constraintViolations*.propertyPath*.toString() == ['event.label']
         }
         assert ctx.getBean(JdbcTemplate).queryForObject('select count(*) from fmz_outbox', Integer) == 0
      }
   }

   def 'raw inbox commands remain available without Jackson'() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(SpringOutboxSpec.Application)
            .withClassLoader(new FilteredClassLoader('com.fasterxml.jackson.databind'))
            .withPropertyValues('spring.sql.init.schema-locations=classpath:fmz/outbox.sql,classpath:fmz/inbox.sql',
                  'spring.datasource.url=jdbc:h2:mem:' + UUID.randomUUID() + ';MODE=PostgreSQL')
            .run { ctx ->
               assert !ctx.containsBean('eventPublishCommandExecutor')
               def receive = ProcessInboxMessageCommand.of('audit', UUID.randomUUID(), EnqueueMessageCommand.of('raw', 'ok'))
               assert ctx.getBean(Dispatcher).execute(receive) == InboxResult.PROCESSED
            }
   }

   static class InspectCommand extends AutonomousCommand<Void> {
      Closure action
      protected Void execute(AutonomousCommandContext context) {
         action(context)
         null
      }
   }

   def 'Spring scopes receipt, lazy factory, command and afterCommit without leaking into the next delivery'() {
      given:
      def key = ContextKey.forAfterCommit('request', UUID)
      def denied = ContextKey.of('private', String)
      def id = UUID.randomUUID()
      def request = UUID.randomUUID()
      def parent = ExecutionContext.empty().with(denied, 'outer').with(key, UUID.randomUUID())
      def message = new OutboxMessage(id, 'test', 'body', [request: request.toString(), private: 'unknown'])
      def calls = []

      expect:
      runner.withBean(InboxContext, { InboxContext.of(key) }).run { ctx ->
         def dispatcher = ctx.getBean(Dispatcher)
         def provider = ctx.getBean(ExecutionContextProvider)
         def receive = ProcessInboxMessageCommand.of('audit', message, {
            calls << provider.current().require(key)
            assert provider.current().find(denied).empty
            new InspectCommand(action: { command ->
               assert command.require(InboxContext.MESSAGE_ID) == id
               assert command.require(InboxContext.SUBSCRIBER_ID) == 'audit'
               command.afterCommit {
                  assert provider.current().find(InboxContext.MESSAGE_ID).empty
                  calls << provider.current().require(key)
               }
            })
         })
         provider.runWith(parent) {
            assert dispatcher.execute(receive) == InboxResult.PROCESSED
            assert dispatcher.execute(receive) == InboxResult.DUPLICATE
            assert provider.current().is(parent)
            def legacy = ProcessInboxMessageCommand.of('audit', UUID.randomUUID(), new InspectCommand(action: { command ->
               assert command.find(key).empty
               assert command.find(denied).empty
            }))
            assert dispatcher.execute(legacy) == InboxResult.PROCESSED
            assert provider.current().is(parent)
         }
         assert calls == [request, request]
         assert provider.current().find(key).empty
      }
   }

   def 'a failing lazy factory restores the parent and leaves the message available for retry'() {
      given:
      def key = ContextKey.of('source', String)
      def message = new OutboxMessage(UUID.randomUUID(), 'topic', 'body', [source: 'message'])

      expect:
      runner.withBean(InboxContext, { InboxContext.of(key) }).run { ctx ->
         def dispatcher = ctx.getBean(Dispatcher)
         def provider = ctx.getBean(ExecutionContextProvider)
         def db = ctx.getBean(JdbcTemplate)
         provider.runWith(ExecutionContext.empty().with(key, 'caller')) {
            try {
               dispatcher.execute(ProcessInboxMessageCommand.of('audit', message, {
                  assert provider.current().require(key) == 'message'
                  throw new IllegalStateException('failure')
               }))
               throw new AssertionError('Expected failure')
            } catch (IllegalStateException failure) {
               assert failure.message == 'failure'
            }
            assert db.queryForObject('select count(*) from fmz_inbox', Long) == 0
            assert provider.current().require(key) == 'caller'
            assert dispatcher.execute(ProcessInboxMessageCommand.of('audit', message,
                  EnqueueMessageCommand.of('retry', 'ok'))) == InboxResult.PROCESSED
            assert provider.current().require(key) == 'caller'
         }
      }
   }
}
