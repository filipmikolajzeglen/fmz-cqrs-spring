package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.*
import com.filipmikolajzeglen.cqrs.persistence.database.*
import jakarta.persistence.Entity
import jakarta.persistence.Id
import org.springframework.boot.autoconfigure.EnableAutoConfiguration
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import spock.lang.Specification

class SpringBootJpaSpec extends Specification {

   @EnableCqrs
   @EnableAutoConfiguration
   static class Application {}

   @Entity
   static class ServiceRow {
      @Id Long serviceId
      String label
   }

   def "enable CQRS in Boot with auto-configured JPA and roll back a nested bulk update"() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(Application).run { ctx ->
         def dispatcher = ctx.getBean(Dispatcher)
         dispatcher.execute(DatabaseCommand.create(new ServiceRow(serviceId: 1L, label: 'Before')))
         def query = DatabaseQuery.builder(ServiceRow).property('serviceId').equalTo(1L).build()
         def update = DatabaseSuperCommand.update(ServiceRow).set('label', 'After').where(query)
         try {
            dispatcher.execute(new Abort(update: update))
            throw new AssertionError('Expected failure')
         } catch (IllegalStateException ex) {
            assert ex.message == 'abort'
         }
         assert dispatcher.perform(query, ResultStrategy.single()).label == 'Before'
         assert dispatcher.execute(update) == 1
         assert dispatcher.perform(query, ResultStrategy.single()).label == 'After'
      }
   }

   static class Abort extends AutonomousCommand<Void> {
      DatabaseSuperCommand update

      protected Void execute(AutonomousCommandContext context) {
         assert context.execute(update) == 1
         throw new IllegalStateException('abort')
      }
   }
}
