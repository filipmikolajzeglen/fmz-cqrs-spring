package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.Dispatcher
import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseProjectionQueryPerformer
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseCommandExecutor
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseSuperCommandExecutor
import jakarta.persistence.EntityManager
import org.springframework.aop.framework.ProxyFactory
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import spock.lang.Specification

class SpringDispatcherConfigurationSpec extends Specification {

   def 'should create dispatcher and sample executor and performer beans'() {
      given:
      def context = new AnnotationConfigApplicationContext(
            SpringDispatcherConfiguration, SampleCommandExecutor, SampleQueryPerformer
      )

      expect:
      context.getBean(Dispatcher) != null
      context.getBean(SampleCommandExecutor) != null
      context.getBean(SampleQueryPerformer) != null

      cleanup:
      context.close()
   }

   @EnableCqrs
   static class Application {}

   def "enable CQRS without a persistence unit or a transaction manager"() {
      given:
      def ctx = new AnnotationConfigApplicationContext(Application, SampleCommandExecutor, SampleQueryPerformer)
      def dispatcher = ctx.getBean(Dispatcher)

      expect:
      dispatcher.execute(new SampleCommand('test')) == 'Handled command: test'
      dispatcher.perform(new SampleQuery('test'), ResultStrategy.single()) == 'Result for: test'
      ctx.getBeansOfType(DatabaseCommandExecutor).isEmpty()

      cleanup:
      ctx.close()
   }

   def "discover persistence components only when EntityManager is present"() {
      given:
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('entityManager', Stub(EntityManager))
      ctx.register(Application)
      ctx.refresh()

      expect:
      ctx.getBean(DatabaseProjectionQueryPerformer)
      ctx.getBean(DatabaseSuperCommandExecutor)
      ctx.getBean(DatabaseCommandExecutor)
      ctx.getBean(Dispatcher)

      cleanup:
      ctx.close()
   }

   def "resolve a JDK proxy by its target type and retain proxy advice"() {
      given:
      def proxy = new ProxyFactory(new SampleCommandExecutor())
      def calls = []
      proxy.addAdvice({ invocation ->
         calls << invocation.method.name
         invocation.proceed()
      } as org.aopalliance.intercept.MethodInterceptor)
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('executor', proxy.proxy)
      ctx.register(Application)
      ctx.refresh()

      expect:
      ctx.getBean(Dispatcher).execute(new SampleCommand('proxy')) == 'Handled command: proxy'
      calls.count('execute') == 1

      cleanup:
      ctx.close()
   }
}
