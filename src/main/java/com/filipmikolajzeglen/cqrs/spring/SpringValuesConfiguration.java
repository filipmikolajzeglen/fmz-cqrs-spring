package com.filipmikolajzeglen.cqrs.spring;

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
   FmzValuesModule fmzValuesModule()
   {
      return new FmzValuesModule();
   }
}
