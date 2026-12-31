package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.Dispatcher
import jakarta.persistence.EntityManager
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import spock.lang.Specification

class SpringJpaTransactionCheckSpec extends Specification {
   @EnableCqrs
   static class Application {}

   def runner = new ApplicationContextRunner().withUserConfiguration(Application)
         .withPropertyValues('fmz.cqrs.jpa.require-transactions=true')

   def "a standalone dispatcher still starts without persistence"() {
      expect:
      runner.run { ctx -> assert ctx.getBean(Dispatcher) }
   }

   def "strict JPA startup rejects #scenario before dispatch"() {
      given:
      def em = Stub(EntityManager)
      def app = runner.withBean('entityManager', EntityManager, { em })
      managers.times { n ->
         app = app.withBean('tx' + n, DataSourceTransactionManager, {
            new DataSourceTransactionManager(new DriverManagerDataSource('jdbc:h2:mem:' + UUID.randomUUID()))
         })
      }

      expect:
      app.run { ctx ->
         assert ctx.startupFailure != null
         assert ctx.startupFailure.message.contains(message)
      }

      where:
      scenario                     | managers | message
      'a missing manager'          | 0        | 'requires a transaction manager'
      'an unrelated JDBC manager'  | 1        | 'did not join'
      'two unqualified managers'   | 2        | 'unambiguous default'
   }
}
