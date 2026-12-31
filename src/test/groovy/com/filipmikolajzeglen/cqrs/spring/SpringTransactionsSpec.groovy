package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.interceptor.TransactionAspectSupport
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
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
      !outer.notified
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
      boolean notified
      boolean reachedEnd

      protected String execute(AutonomousCommandContext context) {
         context.afterCommit { notified = true }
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

   static class WorkCommand extends AutonomousCommand<Void> {
      Closure work

      protected Void execute(AutonomousCommandContext context) {
         work(context)
         return null
      }
   }

   private int committedRows() {
      new JdbcTemplate(new DriverManagerDataSource(source.url)).queryForObject('select count(*) from entry_log', Integer)
   }

   def 'nested registrations wait for the physical commit and can observe the row from a new connection'() {
      given:
      def events = []
      def afterCommit = ctx.getBean(AfterCommit)
      def inner = new WorkCommand(work: { nested ->
         nested.execute(new StoreCommand(jdbc: jdbc))
         afterCommit.register { events << committedRows() }
      })
      def outer = new WorkCommand(work: { command ->
         command.afterCommit { events << 'first' }
         command.execute(inner)
         dispatcher.afterCommit { events << 'last' }
         assert events.empty
         assert committedRows() == 0
      })

      when:
      dispatcher.execute(outer)

      then:
      events == ['first', 1, 'last']

      when:
      dispatcher.afterCommit { events << 'outside' }

      then:
      thrown(IllegalStateException)
      events == ['first', 1, 'last']
   }

   def 'the application transaction owns the callback when rollback is #rollback'() {
      given:
      def events = []

      when:
      new TransactionTemplate(ctx.getBean(PlatformTransactionManager)).execute { status ->
         dispatcher.execute(new WorkCommand(work: { command ->
            command.execute(new StoreCommand(jdbc: jdbc))
            command.afterCommit { events << committedRows() }
         }))
         assert events.empty
         if (rollback) status.setRollbackOnly()
         return null
      }

      then:
      events == (rollback ? [] : [1])
      committedRows() == (rollback ? 0 : 1)

      where:
      rollback << [true, false]
   }

   def 'outer failure discards nested registrations and the next command runs only its own action'() {
      given:
      def events = []
      def inner = new WorkCommand(work: { command -> command.afterCommit { events << 'aborted' } })

      when:
      dispatcher.execute(new WorkCommand(work: { command ->
         command.execute(inner)
         throw new IllegalStateException('outer failure')
      }))

      then:
      thrown(IllegalStateException)
      events.empty

      when:
      dispatcher.execute(new WorkCommand(work: { command -> command.afterCommit { events << 'committed' } }))

      then:
      events == ['committed']
   }

   def 'a failed notification reports that the write already committed'() {
      given:
      def cause = new IllegalArgumentException('notification failed')
      def events = []

      when:
      dispatcher.execute(new WorkCommand(work: { command ->
         command.execute(new StoreCommand(jdbc: jdbc))
         command.afterCommit {
            events << 'first'
            throw cause
         }
         command.afterCommit { events << 'second' }
      }))

      then:
      def error = thrown(AfterCommitException)
      error.cause.is(cause)
      events == ['first']
      committedRows() == 1
   }

   def 'registration in a command that joins a read-only transaction is rejected'() {
      given:
      def events = []

      when:
      def template = new TransactionTemplate(ctx.getBean(PlatformTransactionManager))
      template.readOnly = true
      template.execute { status ->
         dispatcher.execute(new WorkCommand(work: { command -> command.afterCommit { events << 'unexpected' } }))
         return null
      }

      then:
      def error = thrown(IllegalStateException)
      error.message.contains('write transaction')
      events.empty
   }

   static class ReadContextQuery extends AutonomousQuery<String> {
      ContextKey<String> key

      protected <R> R perform(AutonomousQueryContext context, ResultStrategy<String, R> strategy) {
         return strategy.expandSingle(context.require(key))
      }
   }

   def 'the provider, nested dispatch and afterCommit share a scope up to the owning transaction, rollback=#rollback'() {
      given:
      def provider = ctx.getBean(ExecutionContextProvider)
      def callbacks = ctx.getBean(AfterCommit)
      def key = ContextKey.forAfterCommit('correlation', String)
      def local = ContextKey.of('session', String)
      def scope = ExecutionContext.empty().with(key, 'outer').with(local, 'private')
      def events = []
      def inner = new WorkCommand(work: { nested ->
         assert provider.current().require(key) == 'inner'
         assert nested.require(local) == 'private'
         assert dispatcher.perform(new ReadContextQuery(key: key), ResultStrategy.single()) == 'inner'
         callbacks.register {
            assert provider.current().find(local).empty
            events << provider.current().require(key)
         }
      })
      def outer = new WorkCommand(work: { command ->
         command.with(key, 'inner').execute(inner)
         assert provider.current().require(key) == 'outer'
         command.afterCommit {
            assert provider.current().find(local).empty
            events << provider.current().require(key)
         }
      })

      when:
      provider.runWith(ExecutionContext.empty().with(key, 'caller').with(local, 'unrelated')) {
         new TransactionTemplate(ctx.getBean(PlatformTransactionManager)).execute { status ->
            dispatcher.withContext(scope).execute(outer)
            assert provider.current().require(key) == 'caller'
            assert events.empty
            if (rollback) status.setRollbackOnly()
            return null
         }
         assert provider.current().require(key) == 'caller'
         assert provider.current().require(local) == 'unrelated'
      }

      then:
      events == (rollback ? [] : ['inner', 'outer'])
      provider.current().find(key).empty
      provider.current().find(local).empty

      where:
      rollback << [true, false]
   }

   def 'a failed afterCommit callback cannot leave metadata on the next request'() {
      given:
      def provider = ctx.getBean(ExecutionContextProvider)
      def key = ContextKey.forAfterCommit('request', String)
      def failure = new IllegalStateException('failed callback')

      when:
      dispatcher.withContext(ExecutionContext.empty().with(key, 'root')).execute(new WorkCommand(work: { command ->
         command.with(key, 'callback').afterCommit {
            assert provider.current().require(key) == 'callback'
            throw failure
         }
      }))

      then:
      def error = thrown(AfterCommitException)
      error.cause.is(failure)
      provider.current().find(key).empty
      dispatcher.execute(new WorkCommand(work: { command -> assert command.find(key).empty })) == null
   }
}
