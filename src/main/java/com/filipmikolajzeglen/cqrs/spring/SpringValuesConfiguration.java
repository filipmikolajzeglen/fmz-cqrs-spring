package com.filipmikolajzeglen.cqrs.spring;

import java.util.List;

import com.filipmikolajzeglen.values.ScalarCodec;
import com.filipmikolajzeglen.values.jackson.FmzValuesModule;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "com.fasterxml.jackson.databind.ObjectMapper")
class SpringValuesConfiguration
{
   @Bean
   @ConditionalOnMissingBean
   FmzValuesModule fmzValuesModule(List<ScalarCodec<?, ?>> codecs)
   {
      var module = new FmzValuesModule();
      codecs.forEach(module::addValue);
      return module;
   }
}
