package com.filipmikolajzeglen.cqrs.spring

import com.fasterxml.jackson.core.type.TypeReference
import com.fasterxml.jackson.databind.ObjectMapper
import com.filipmikolajzeglen.values.Choice
import com.filipmikolajzeglen.values.Input
import com.filipmikolajzeglen.values.jackson.FmzValuesModule
import org.springframework.boot.test.context.FilteredClassLoader
import org.springframework.boot.test.context.runner.ApplicationContextRunner
import spock.lang.Specification

class SpringValuesSpec extends Specification {
   @EnableCqrs
   static class Application {}

   def "enable CQRS provides a single Jackson module for nested arguments"() {
      expect:
      new ApplicationContextRunner().withUserConfiguration(Application).run { ctx ->
         assert ctx.getBeansOfType(FmzValuesModule).size() == 1
         def mapper = new ObjectMapper().registerModule(ctx.getBean(FmzValuesModule))
         def type = new TypeReference<Choice<Input<Boolean>>>() {}
         assert mapper.readValue('{"value":{"value":false}}', type) == Choice.of(Input.of(false))
         assert mapper.writeValueAsString(Input.of(null)) == '{"value":null}'
      }
   }

   def "enable CQRS also works without Jackson"() {
      expect:
      new ApplicationContextRunner().withClassLoader(new FilteredClassLoader('com.fasterxml.jackson.databind'))
            .withUserConfiguration(Application).run { ctx ->
         assert !ctx.containsBean('fmzValuesModule')
         assert ctx.containsBean('dispatcher')
      }
   }
}
