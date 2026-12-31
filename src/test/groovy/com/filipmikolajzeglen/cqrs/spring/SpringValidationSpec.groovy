package com.filipmikolajzeglen.cqrs.spring

import com.filipmikolajzeglen.cqrs.core.Dispatcher
import com.filipmikolajzeglen.cqrs.core.ResultStrategy
import com.filipmikolajzeglen.cqrs.core.ValidationInterceptor
import jakarta.validation.ConstraintViolationException
import jakarta.validation.Validation
import jakarta.validation.Validator
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import org.springframework.context.annotation.AnnotationConfigApplicationContext
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.springframework.jdbc.datasource.DriverManagerDataSource
import org.springframework.transaction.support.TransactionSynchronizationManager
import spock.lang.Specification

class SpringValidationSpec extends Specification {
   @EnableCqrs
   static class Application {}

   def "enable CQRS validates commands and queries when a validator bean is present"() {
      given:
      def factory = Validation.buildDefaultValidatorFactory()
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('validator', factory.validator)
      ctx.register(Application, SampleCommandExecutor, SampleQueryPerformer)
      ctx.refresh()
      def dispatcher = ctx.getBean(Dispatcher)
      assert ctx.getBeansOfType(ValidationInterceptor).size() == 1

      when:
      dispatcher.execute(new SampleCommand(' '))

      then:
      def commandError = thrown(ConstraintViolationException)
      commandError.constraintViolations.first().rootBeanClass == SampleCommand

      when:
      dispatcher.perform(new SampleQuery(''), ResultStrategy.single())

      then:
      def queryError = thrown(ConstraintViolationException)
      queryError.constraintViolations.first().rootBeanClass == SampleQuery
      dispatcher.execute(new SampleCommand('valid')) == 'Handled command: valid'
      dispatcher.perform(new SampleQuery('valid'), ResultStrategy.single()) == 'Result for: valid'

      cleanup:
      ctx.close()
      factory.close()
   }

   def "validation runs once before the FMZ transaction interceptor"() {
      given:
      def validator = Mock(Validator)
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('validator', validator)
      ctx.beanFactory.registerSingleton('transactionManager',
            new DataSourceTransactionManager(new DriverManagerDataSource('jdbc:h2:mem:validate')))
      ctx.register(Application, SampleCommandExecutor, SampleQueryPerformer)
      ctx.refresh()
      def dispatcher = ctx.getBean(Dispatcher)

      when:
      dispatcher.execute(new SampleCommand('valid'))
      dispatcher.perform(new SampleQuery('valid'), ResultStrategy.single())

      then:
      2 * validator.validate(_, _) >> {
         assert !TransactionSynchronizationManager.isActualTransactionActive()
         [] as Set
      }

      cleanup:
      ctx.close()
   }

   def "validation is optional with no validator bean or API"() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(Application).withClassLoader(loader).run { ctx ->
         assert !ctx.containsBean('fmzValidationInterceptor')
         assert ctx.containsBean('dispatcher')
      }

      where:
      loader << [new FilteredClassLoader('jakarta.validation'), SpringValidationSpec.classLoader]
   }

   def "an application interceptor replaces the default validation bean"() {
      given:
      def validator = Mock(Validator)
      def custom = new ValidationInterceptor(validator)
      def ctx = new AnnotationConfigApplicationContext()
      ctx.beanFactory.registerSingleton('validator', validator)
      ctx.beanFactory.registerSingleton('customValidation', custom)
      ctx.register(Application, SampleCommandExecutor, SampleQueryPerformer)
      ctx.refresh()

      expect:
      ctx.getBeansOfType(ValidationInterceptor) == [customValidation: custom]

      cleanup:
      ctx.close()
   }
}
