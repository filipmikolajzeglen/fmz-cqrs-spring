package com.filipmikolajzeglen.cqrs.spring;

import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.PlatformTransactionManager;

/** Only attach transactional advice when an imperative transaction manager is configured. */
@Configuration(proxyBeanMethods = false)
@AutoConfigureAfter(name = {
      "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration",
      "org.springframework.boot.autoconfigure.jdbc.DataSourceTransactionManagerAutoConfiguration"
})
@ConditionalOnBean(PlatformTransactionManager.class)
@Import({SpringTransactionalCommandInterceptor.class, SpringTransactionalQueryInterceptor.class})
class SpringTransactionConfiguration
{
}
