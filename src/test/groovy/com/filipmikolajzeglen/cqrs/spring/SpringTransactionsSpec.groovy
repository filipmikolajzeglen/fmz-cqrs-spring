package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.interceptor.TransactionAspectSupport
import org.springframework.transaction.support.TransactionSynchronizationManager
import spock.lang.Specification

class SpringTransactionsSpec extends Specification {
   def ctx = new AnnotationConfigApplicationContext()
   def source = new DriverManagerDataSource('jdbc:h2:mem:' + UUID.randomUUID() + ';DB_CLOSE_DELAY=-1')
   def jdbc = new JdbcTemplate(source)
   Dispatcher dispatcher

   def setup() {
      jdbc.execute('create table entry_log (id int)')
      ctx.beanFactory.registerSingleton('transactionManager', new DataSourceTransactionManager(source))
      ctx.register(SpringDispatcherConfiguration, AttemptWriteQuery, SampleCommandExecutor)
      ctx.refresh()
      dispatcher = ctx.getBean(Dispatcher)
   }

   def cleanup() {
      ctx.close()
      jdbc.execute('SHUTDOWN')
   }

   def "open a read-only transaction and join the existing write transaction on nested reads"() {
      expect:
      !TransactionSynchronizationManager.isActualTransactionActive()
      dispatcher.perform(new ReadModeQuery(), ResultStrategy.single())
      !dispatcher.execute(new StoreCommand(jdbc: jdbc))
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 1
      !TransactionSynchronizationManager.isActualTransactionActive()
   }

   def "a failure after inserting a row rolls back the entire command"() {
      when:
      dispatcher.execute(new StoreCommand(jdbc: jdbc, fail: true))

      then:
      def e = thrown(IllegalStateException)
      e.message == 'abort'
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 0
      !TransactionSynchronizationManager.isActualTransactionActive()
   }

   static class StoreCommand extends AutonomousCommand<Boolean> {
      JdbcTemplate jdbc
      boolean fail
      boolean checked

      protected Boolean execute(AutonomousCommandContext context) {
         assert TransactionSynchronizationManager.isActualTransactionActive()
         jdbc.update('insert into entry_log values (1)')
         def readOnly = context.perform(new ReadModeQuery(), ResultStrategy.single())
         if (checked) throw new IOException('checked failure')
         if (fail) throw new IllegalStateException('abort')
         return readOnly
      }
   }

   static class ReadModeQuery extends AutonomousQuery<Boolean> {
      protected <R> R perform(AutonomousQueryContext context, ResultStrategy<Boolean, R> strategy) {
         assert TransactionSynchronizationManager.isActualTransactionActive()
         return strategy.expandSingle(TransactionSynchronizationManager.isCurrentTransactionReadOnly())
      }
   }

   def "a query cannot borrow the write transaction through its injected dispatcher"() {
      given:
      def query = ctx.getBean(AttemptWriteQuery)

      when:
      dispatcher.perform(query, ResultStrategy.single())

      then:
      thrown(CommandInQueryException)
      !TransactionSynchronizationManager.isActualTransactionActive()

      when:
      dispatcher.execute(new InsertThenQueryCommand(jdbc: jdbc, query: query))

      then:
      thrown(CommandInQueryException)
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 0
      !TransactionSynchronizationManager.isActualTransactionActive()
      dispatcher.execute(new SampleCommand('allowed')) == 'Handled command: allowed'
   }

   static class InsertThenQueryCommand extends AutonomousCommand<String> {
      JdbcTemplate jdbc
      AttemptWriteQuery query

      protected String execute(AutonomousCommandContext context) {
         jdbc.update('insert into entry_log values (1)')
         return context.perform(query, ResultStrategy.single())
      }
   }

   def 'catching the failure of a nested command cannot commit any of the writes'() {
      given:
      def outer = new CatchFailureCommand(jdbc: jdbc)

      when:
      dispatcher.execute(outer)

      then:
      def error = thrown(CommandRollbackException)
      error.cause.is(outer.caught)
      error.message.contains('CatchFailureCommand')
      outer.caught?.message == 'abort'
      outer.rollbackOnly
      outer.reachedEnd
      !TransactionSynchronizationManager.isActualTransactionActive()
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 0

      when:
      dispatcher.execute(new StoreCommand(jdbc: jdbc))

      then:
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 1
   }

   static class CatchFailureCommand extends AutonomousCommand<String> {
      JdbcTemplate jdbc
      Exception caught
      boolean checked
      boolean rollbackOnly
      boolean reachedEnd

      protected String execute(AutonomousCommandContext context) {
         insert(10)
         try {
            context.execute(new StoreCommand(jdbc: jdbc, fail: true, checked: checked))
         } catch (Exception failure) {
            caught = failure
            rollbackOnly = TransactionAspectSupport.currentTransactionStatus().isRollbackOnly()
         }
         insert(20)
         reachedEnd = true
         return 'ignored'
      }

      private void insert(int id) {
         jdbc.update('insert into entry_log values (?)', id)
      }
   }

   def 'a checked failure escaping a nested command also marks the shared transaction'() {
      given:
      def outer = new CatchFailureCommand(jdbc: jdbc, checked: true)

      when:
      dispatcher.execute(outer)

      then:
      def error = thrown(CommandRollbackException)
      error.cause instanceof IOException
      error.cause.message == 'checked failure'
      outer.rollbackOnly && outer.reachedEnd
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 0
   }

   def 'catching a nested rollback at a third level preserves the same original failure'() {
      given:
      def middle = new CatchFailureCommand(jdbc: jdbc)
      def outer = new CatchRollbackCommand(inner: middle)

      when:
      dispatcher.execute(outer)

      then:
      def error = thrown(CommandRollbackException)
      error.is(outer.caught)
      error.cause.is(middle.caught)
      jdbc.queryForObject('select count(*) from entry_log', Integer) == 0
   }

   static class CatchRollbackCommand extends AutonomousCommand<String> {
      CatchFailureCommand inner
      CommandRollbackException caught

      protected String execute(AutonomousCommandContext context) {
         try {
            return context.execute(inner)
         } catch (CommandRollbackException failure) {
            caught = failure
            return 'ignored'
         }
      }
   }
}
