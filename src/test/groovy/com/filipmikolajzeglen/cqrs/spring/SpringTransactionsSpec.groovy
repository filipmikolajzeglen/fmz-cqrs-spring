package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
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
      ctx.register(SpringDispatcherConfiguration)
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

      protected Boolean execute(AutonomousCommandContext context) {
         assert TransactionSynchronizationManager.isActualTransactionActive()
         jdbc.update('insert into entry_log values (1)')
         def readOnly = context.perform(new ReadModeQuery(), ResultStrategy.single())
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
}
