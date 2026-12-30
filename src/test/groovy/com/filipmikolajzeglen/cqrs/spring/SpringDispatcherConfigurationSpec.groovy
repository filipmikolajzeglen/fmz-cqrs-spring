package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.Dispatcher
import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseProjectionQueryHandler
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseCommandHandler
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseSuperCommandHandler
import jakarta.persistence.EntityManager
import org.springframework.aop.framework.ProxyFactory
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import spock.lang.Specification

class SpringDispatcherConfigurationSpec extends Specification {

   def 'should create dispatcher and sample handlers beans'() {
      given:
      def context = new AnnotationConfigApplicationContext(
            SpringDispatcherConfiguration, SampleCommandHandler, SampleQueryHandler
      )

      expect:
      context.getBean(Dispatcher) != null
      context.getBean(SampleCommandHandler) != null
      context.getBean(SampleQueryHandler) != null

      cleanup:
      context.close()
   }

   @EnableCqrs
   static class Application {}

   def "enable CQRS without a persistence unit or a transaction manager"() {
      given:
      def ctx = new AnnotationConfigApplicationContext(Application, SampleCommandHandler, SampleQueryHandler)
      def dispatcher = ctx.getBean(Dispatcher)

      expect:
      dispatcher.execute(new SampleCommand('test')) == 'Handled command: test'
      dispatcher.perform(new SampleQuery('test'), ResultStrategy.single()) == 'Result for: test'
      ctx.getBeansOfType(DatabaseCommandHandler).isEmpty()

      cleanup:
      ctx.close()
   }

   def "discover persistence handlers only when EntityManager is present"() {
      given:
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('entityManager', Stub(EntityManager))
      ctx.register(Application)
      ctx.refresh()

      expect:
      ctx.getBean(DatabaseProjectionQueryHandler)
      ctx.getBean(DatabaseSuperCommandHandler)
      ctx.getBean(DatabaseCommandHandler)
      ctx.getBean(Dispatcher)

      cleanup:
      ctx.close()
   }

   def "resolve a JDK proxy by its target type and retain proxy advice"() {
      given:
      def proxy = new ProxyFactory(new SampleCommandHandler())
      def calls = []
      proxy.addAdvice({ invocation ->
         calls << invocation.method.name
         invocation.proceed()
      } as org.aopalliance.intercept.MethodInterceptor)
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('handler', proxy.proxy)
      ctx.register(Application)
      ctx.refresh()

      expect:
      ctx.getBean(Dispatcher).execute(new SampleCommand('proxy')) == 'Handled command: proxy'
      calls.count('handle') == 1

      cleanup:
      ctx.close()
   }
}
