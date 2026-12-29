package com.filipmikolajzeglen.cqrs.spring;

import java.util.ArrayList;
import java.util.List;

import com.filipmikolajzeglen.cqrs.core.CommandHandler;
import com.filipmikolajzeglen.cqrs.core.CommandInterceptor;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.DispatcherDecorator;
import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry;
import com.filipmikolajzeglen.cqrs.core.LoggingCommandInterceptor;
import com.filipmikolajzeglen.cqrs.core.LoggingQueryInterceptor;
import com.filipmikolajzeglen.cqrs.core.QueryHandler;
import com.filipmikolajzeglen.cqrs.core.QueryInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * Spring configuration for FMZ CQRS.
 * Registers the Dispatcher bean with support for CommandHandler and QueryHandler,
 * as well as logging and transactional interceptors.
 */
@Slf4j
@Configuration
@EnableTransactionManagement
@ImportAutoConfiguration(SpringTransactionConfiguration.class)
public class SpringDispatcherConfiguration
{
   @Bean
   public Dispatcher dispatcher(
         List<CommandHandler<?, ?>> commandHandlers,
         List<QueryHandler<?, ?>> queryHandlers,
         List<CommandInterceptor> commandInterceptors,
         List<QueryInterceptor> queryInterceptors)
   {
      log.info("Creating Dispatcher with: {} command handlers and {} query handlers", commandHandlers.size(),
            queryHandlers.size());

      List<CommandInterceptor> commands = new ArrayList<>();
      commands.add(new LoggingCommandInterceptor());
      commands.addAll(commandInterceptors);
      List<QueryInterceptor> queries = new ArrayList<>();
      queries.add(new LoggingQueryInterceptor());
      queries.addAll(queryInterceptors);
      return new DispatcherDecorator(new DispatcherRegistry(commandHandlers, queryHandlers, AopUtils::getTargetClass),
            commands, queries);
   }
}
