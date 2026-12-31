package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import com.filipmikolajzeglen.cqrs.persistence.database.*
import jakarta.persistence.Access
import jakarta.persistence.AccessType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table
import jakarta.persistence.Version
import org.springframework.dao.OptimisticLockingFailureException
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.transaction.support.TransactionSynchronizationManager
import spock.lang.Specification

import javax.sql.DataSource

class SpringBootJpaSpec extends Specification {

   @EnableCqrs
   @EnableAutoConfiguration
   static class Application {}

   static record LabelView(String label) {}

   @Entity
   @Table(name = 'service_row')
   static class ServiceRow {
      @Id @Column(name = 'service_id') Long serviceId
      @Version Long version
      @jakarta.persistence.Transient
      private String storedLabel

      @Access(AccessType.PROPERTY)
      String getLabel() { return storedLabel }
      void setLabel(String value) { storedLabel = value }
   }

   def "enable CQRS in Boot with auto-configured JPA and roll back a nested bulk update"() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(Application)
            .withPropertyValues('fmz.cqrs.jpa.require-transactions=true').run { ctx ->
         assert ctx.containsBean('fmzJpaTransactionCheck')
         def dispatcher = ctx.getBean(Dispatcher)
         dispatcher.execute(DatabaseCommand.create(new ServiceRow(serviceId: 1L, label: 'Before')))
         def query = DatabaseQuery.builder(ServiceRow).property('serviceId').equalTo(1L).build()
         def update = DatabaseSuperCommand.update(ServiceRow).set('label', 'After').where(query)
         try {
            dispatcher.execute(new AbortCommand(update: update))
            throw new AssertionError('Expected failure')
         } catch (IllegalStateException ex) {
            assert ex.message == 'abort'
         }
         assert dispatcher.perform(query, ResultStrategy.single()).label == 'Before'
         assert dispatcher.execute(update) == 1
         assert dispatcher.perform(query, ResultStrategy.single()).label == 'After'
         def narrow = DatabaseQuery.builder(ServiceRow).select('label').build()
         def strategy = ResultStrategy.single().transformed({ row ->
            assert TransactionSynchronizationManager.isActualTransactionActive()
            assert TransactionSynchronizationManager.isCurrentTransactionReadOnly()
            assert row.serviceId == null
            return new LabelView(row.label)
         } as java.util.function.Function)
         def mapped = dispatcher.perform(narrow, strategy)
         assert mapped == new LabelView('After')
         assert dispatcher.perform(query.select('label').into(LabelView), ResultStrategy.single()) == new LabelView('After')
      }
   }

   static class AbortCommand extends AutonomousCommand<Void> {
      DatabaseSuperCommand update

      protected Void execute(AutonomousCommandContext context) {
         assert context.execute(update) == 1
         throw new IllegalStateException('abort')
      }
   }

   def "a version conflict during commit keeps the Spring optimistic locking exception"() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(Application).run { ctx ->
         def dispatcher = ctx.getBean(Dispatcher)
         dispatcher.execute(DatabaseCommand.create(new ServiceRow(serviceId: 2L, label: 'Before')))
         def command = new StaleUpdateCommand(source: ctx.getBean(DataSource))
         try {
            dispatcher.execute(command)
            throw new AssertionError('Expected an optimistic locking failure')
         } catch (OptimisticLockingFailureException expected) {
            assert command.reachedEnd
            assert !command.notified
         }
         assert dispatcher.perform(command.query, ResultStrategy.single()).label == 'Winner'
      }
   }

   static class StaleUpdateCommand extends AutonomousCommand<Void> {
      DataSource source
      def query = DatabaseQuery.builder(ServiceRow).property('serviceId').equalTo(2L).build()
      boolean reachedEnd
      boolean notified

      protected Void execute(AutonomousCommandContext context) {
         def row = context.perform(query, ResultStrategy.single())
         row.label = 'Stale'
         // The second connection commits before Hibernate flushes the managed entity.
         source.connection.withCloseable { connection ->
            connection.createStatement().withCloseable { statement ->
               assert statement.executeUpdate("update service_row set label = 'Winner', version = version + 1 where service_id = 2") == 1
            }
         }
         context.afterCommit { notified = true }
         reachedEnd = true
         return null
      }
   }
}
