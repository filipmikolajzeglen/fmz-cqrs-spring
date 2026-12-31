package com.filipmikolajzeglen.cqrs.spring;

import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSettings;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxWorker;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.event.ContextRefreshedEvent;

/** Require a configured JPA worker whenever delivery is explicitly enabled. */
@Configuration(proxyBeanMethods = false)
@Lazy(false)
@ConditionalOnClass(OutboxWorker.class)
@ConditionalOnProperty(name = OutboxSettings.ENABLED, havingValue = "true")
class SpringOutboxStartup implements ApplicationListener<ContextRefreshedEvent>
{
   private final OutboxWorker worker;

   SpringOutboxStartup(OutboxWorker worker)
   {
      this.worker = worker;
   }

   @Override
   public void onApplicationEvent(ContextRefreshedEvent event)
   {
      worker.start();
   }
}
