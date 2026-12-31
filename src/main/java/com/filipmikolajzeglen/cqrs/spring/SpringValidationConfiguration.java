package com.filipmikolajzeglen.cqrs.spring;

import com.filipmikolajzeglen.cqrs.core.ValidationInterceptor;
import jakarta.validation.Validator;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;

@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "jakarta.validation.Validator")
@AutoConfigureAfter(name = "org.springframework.boot.autoconfigure.validation.ValidationAutoConfiguration")
class SpringValidationConfiguration
{
   @Bean
   @ConditionalOnBean(Validator.class)
   @ConditionalOnMissingBean(ValidationInterceptor.class)
   @Order(Ordered.HIGHEST_PRECEDENCE)
   ValidationInterceptor fmzValidationInterceptor(Validator validator)
   {
      return new ValidationInterceptor(validator);
   }
}
