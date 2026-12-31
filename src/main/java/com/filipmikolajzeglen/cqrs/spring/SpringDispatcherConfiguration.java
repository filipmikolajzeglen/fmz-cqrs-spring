package com.filipmikolajzeglen.cqrs.spring;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.filipmikolajzeglen.cqrs.core.CommandExecutor;
import com.filipmikolajzeglen.cqrs.core.CommandInterceptor;
import com.filipmikolajzeglen.cqrs.core.Dispatcher;
import com.filipmikolajzeglen.cqrs.core.DispatcherDecorator;
import com.filipmikolajzeglen.cqrs.core.DispatcherRegistry;
import com.filipmikolajzeglen.cqrs.core.ExecutionContextProvider;
import com.filipmikolajzeglen.cqrs.core.ExecutionPolicy;
import com.filipmikolajzeglen.cqrs.core.LoggingCommandInterceptor;
import com.filipmikolajzeglen.cqrs.core.LoggingQueryInterceptor;
import com.filipmikolajzeglen.cqrs.core.MdcContext;
import com.filipmikolajzeglen.cqrs.core.QueryPerformer;
import com.filipmikolajzeglen.cqrs.core.QueryInterceptor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.aop.support.AopUtils;
import org.springframework.boot.autoconfigure.ImportAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.annotation.EnableTransactionManagement;

/**
 * Spring configuration for FMZ CQRS.
 * Registers the Dispatcher bean with support for CommandExecutor and QueryPerformer,
 * as well as logging and transactional interceptors.
 */
@Slf4j
@Configuration
@EnableTransactionManagement
@ImportAutoConfiguration({SpringTransactionConfiguration.class, SpringValidationConfiguration.class})
public class SpringDispatcherConfiguration
{
   @Bean
   public ExecutionContextProvider executionContextProvider(Optional<MdcContext> mdc)
   {
      return new ExecutionContextProvider(mdc.orElseGet(MdcContext::of));
   }

   @Bean
   public Dispatcher dispatcher(
         ExecutionContextProvider contexts,
         List<ExecutionPolicy> policies,
         List<CommandExecutor<?, ?>> commandExecutors,
         List<QueryPerformer<?, ?>> queryPerformers,
         List<CommandInterceptor> commandInterceptors,
         List<QueryInterceptor> queryInterceptors)
   {
      log.info("Creating Dispatcher with: {} command executors and {} query performers", commandExecutors.size(),
            queryPerformers.size());

      List<CommandInterceptor> commands = new ArrayList<>();
      commands.add(new LoggingCommandInterceptor());
      commands.addAll(commandInterceptors);
      List<QueryInterceptor> queries = new ArrayList<>();
      queries.add(new LoggingQueryInterceptor());
      queries.addAll(queryInterceptors);
      var registry = new DispatcherRegistry(commandExecutors, queryPerformers, AopUtils::getTargetClass, contexts, policies);
      return new DispatcherDecorator(registry, commands, queries);
   }
}
