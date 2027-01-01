package com.filipmikolajzeglen.cqrs.spring;

import java.util.List;

import com.filipmikolajzeglen.cqrs.core.*;
import com.filipmikolajzeglen.security.*;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Opt in with an application-owned ClientSettings bean. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnClass(name = "com.filipmikolajzeglen.security.ClientSettings")
@ConditionalOnBean(ClientSettings.class)
public class SpringClientSecurityConfiguration
{
   @Bean(destroyMethod = "close")
   ClientSecurity fmzClientSecurity(ClientSettings settings, List<CommandExecutor<?, ?>> commands,
         List<QueryPerformer<?, ?>> queries)
   {
      return ClientSecurity.start(settings, commands, queries, AopUtils::getTargetClass);
   }

   @Bean
   ClientApi fmzClientApi(Dispatcher dispatcher, ClientSecurity security)
   {
      return new ClientApi(dispatcher, security);
   }
}
