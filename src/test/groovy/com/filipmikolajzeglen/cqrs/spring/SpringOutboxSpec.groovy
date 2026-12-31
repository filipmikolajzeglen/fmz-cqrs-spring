package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import com.filipmikolajzeglen.cqrs.persistence.outbox.*
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.jdbc.core.JdbcTemplate
import spock.lang.Specification
import spock.util.concurrent.PollingConditions

import java.util.concurrent.CopyOnWriteArrayList

class SpringOutboxSpec extends Specification {
   @EnableCqrs
   @EnableAutoConfiguration
   static class Application {}

   @EnableCqrs
   static class WithoutJpa {}

   def runner = new ApplicationContextRunner().withUserConfiguration(Application)
         .withPropertyValues('spring.sql.init.schema-locations=classpath:fmz/outbox.sql')

   def 'the producer can write without starting the worker and queries cannot enqueue'() {
      expect:
      runner.run { ctx ->
         assert !ctx.containsBean('outboxWorker')
         def dispatcher = ctx.getBean(Dispatcher)
         def id = dispatcher.execute(EnqueueMessageCommand.of('topic.v1', 'one'))
         try {
            dispatcher.perform(new EnqueueQuery(dispatcher: dispatcher), ResultStrategy.single())
            throw new AssertionError('Expected the query guard to reject the command')
         } catch (CommandInQueryException expected) {
            assert expected.message.contains('EnqueueMessageCommand')
         }
         assert ctx.getBean(JdbcTemplate).queryForObject('select id from fmz_outbox', String) == id.toString()
      }
   }

   static class EnqueueQuery extends AutonomousQuery<Integer> {
      Dispatcher dispatcher

      protected <R> R perform(AutonomousQueryContext context, ResultStrategy<Integer, R> strategy) {
         dispatcher.execute(EnqueueMessageCommand.of('topic.v1', 'forbidden'))
         strategy.expandSingle(1)
      }
   }

   def 'enabling the worker requires a sender'() {
      expect:
      runner.withPropertyValues('fmz.cqrs.outbox.enabled=true').run { ctx ->
         assert ctx.startupFailure != null
         assert ctx.startupFailure.message.contains('OutboxSender')
      }
   }

   def 'the worker polls automatically and honours the attempt limit'() {
      given:
      def attempts = new CopyOnWriteArrayList<UUID>()
      def sender = { message ->
         attempts << message.id()
         throw new IllegalStateException('offline')
      } as OutboxSender

      expect:
      runner.withPropertyValues('fmz.cqrs.outbox.enabled=true', 'fmz.cqrs.outbox.poll-interval-ms=50',
            'fmz.cqrs.outbox.initial-retry-ms=80', 'fmz.cqrs.outbox.max-attempts=2')
            .withBean(OutboxSender, { sender }).run { ctx ->
         def id = ctx.getBean(Dispatcher).execute(EnqueueMessageCommand.of('topic.v1', 'payload'))
         new PollingConditions(timeout: 10).eventually {
            assert ctx.getBean(JdbcTemplate).queryForObject(
                  'select count(*) from fmz_outbox where failed_at is not null and attempts = 2', Long) == 1
         }
         assert attempts == [id, id]
      }
   }

   def 'enabling delivery without a persistence unit fails at startup'() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(WithoutJpa)
            .withPropertyValues('fmz.cqrs.outbox.enabled=true').run { ctx ->
         assert ctx.startupFailure != null
         assert ctx.startupFailure.message.contains('OutboxWorker')
      }
   }
}
