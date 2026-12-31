package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import com.filipmikolajzeglen.cqrs.persistence.database.*
import jakarta.persistence.Access
import jakarta.persistence.AccessType
import jakarta.persistence.Entity
import jakarta.persistence.Id
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.transaction.support.TransactionSynchronizationManager
import spock.lang.Specification

class SpringBootJpaSpec extends Specification {

   @EnableCqrs
   @EnableAutoConfiguration
   static class Application {}

   static record LabelView(String label) {}

   @Entity
   static class ServiceRow {
      @Id Long serviceId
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
}
