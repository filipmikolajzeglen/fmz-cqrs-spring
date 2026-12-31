package com.filipmikolajzeglen.cqrs.spring;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.databind.Module;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.filipmikolajzeglen.cqrs.core.event.EventSubscription;
import com.filipmikolajzeglen.cqrs.core.CommandInterceptor;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseCommandExecutor;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseProjectionQueryPerformer;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseQueryPerformer;
import com.filipmikolajzeglen.cqrs.persistence.database.DatabaseSuperCommandExecutor;
import com.filipmikolajzeglen.cqrs.persistence.database.JpaTransactionCheck;
import com.filipmikolajzeglen.cqrs.persistence.event.EventCodec;
import com.filipmikolajzeglen.cqrs.persistence.event.EventPublishCommandExecutor;
import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommandExecutor;
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxContext;
import com.filipmikolajzeglen.cqrs.persistence.inbox.ProcessInboxMessageCommandExecutor;
import com.filipmikolajzeglen.cqrs.persistence.outbox.EnqueueMessageCommandExecutor;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxContext;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSettings;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxWorker;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.core.env.Environment;
import org.springframework.orm.jpa.SharedEntityManagerCreator;

/** Use a supplied EntityManager or a transaction-bound proxy for the application's persistence unit. */
@Configuration(proxyBeanMethods = false)
@AutoConfigureAfter(name = "org.springframework.boot.autoconfigure.orm.jpa.HibernateJpaAutoConfiguration")
@ConditionalOnClass({EntityManager.class, DatabaseCommandExecutor.class})
@Conditional(SpringPersistenceModuleConfiguration.HasPersistence.class)
public class SpringPersistenceModuleConfiguration
{
   private final EntityManager entityManager;

   public SpringPersistenceModuleConfiguration(ObjectProvider<EntityManager> managers,
         ObjectProvider<EntityManagerFactory> factories)
   {
      entityManager = managers.getIfAvailable(() ->
            SharedEntityManagerCreator.createSharedEntityManager(factories.getObject()));
   }

   @Bean
   @Lazy(false)
   @ConditionalOnProperty(name = JpaTransactionCheck.PROPERTY, havingValue = "true")
   SmartInitializingSingleton fmzJpaTransactionCheck(ObjectProvider<CommandInterceptor> interceptors)
   {
      // Spring may expose the managed interceptor through a JDK interface proxy.
      return () -> JpaTransactionCheck.verify(entityManager, interceptors.stream()
            .filter(bean -> SpringTransactionalCommandInterceptor.class.isAssignableFrom(AopUtils.getTargetClass(bean)))
            .findFirst().orElse(null));
   }

   @Bean
   public ProcessInboxMessageCommandExecutor processInboxMessageCommandExecutor(Optional<InboxContext> inbox)
   {
      return new ProcessInboxMessageCommandExecutor(entityManager, inbox.orElseGet(InboxContext::of));
   }

   @Bean
   @ConditionalOnClass(name = "com.fasterxml.jackson.databind.ObjectMapper")
   @ConditionalOnMissingBean(EventCodec.class)
   EventCodec eventCodec(ObjectProvider<ObjectMapper> mapper, ObjectProvider<Module> modules)
   {
      return new SpringEventCodec(mapper.getIfAvailable(() ->
            new ObjectMapper().registerModules(modules.orderedStream().toList())));
   }

   @Bean
   @ConditionalOnBean(EventCodec.class)
   EventPublishCommandExecutor eventPublishCommandExecutor(EventCodec codec)
   {
      return new EventPublishCommandExecutor(codec);
   }

   @Bean
   @ConditionalOnBean(EventCodec.class)
   EventReceiveCommandExecutor eventReceiveCommandExecutor(EventCodec codec, List<EventSubscription<?>> subscriptions,
         Optional<InboxContext> inbox)
   {
      return new EventReceiveCommandExecutor(codec, subscriptions, inbox.orElseGet(InboxContext::of));
   }

   @Bean
   public EnqueueMessageCommandExecutor enqueueMessageCommandExecutor(Optional<OutboxContext> outboxContext)
   {
      return new EnqueueMessageCommandExecutor(entityManager, outboxContext.orElseGet(OutboxContext::of));
   }

   @Bean(destroyMethod = "close")
   @ConditionalOnProperty(name = OutboxSettings.ENABLED, havingValue = "true")
   OutboxWorker outboxWorker(OutboxSender sender, Environment environment)
   {
      return new OutboxWorker(entityManager.getEntityManagerFactory(), sender,
            OutboxSettings.from(environment::getProperty));
   }

   @Bean
   public DatabaseQueryPerformer<?> databaseQueryPerformer()
   {
      return new DatabaseQueryPerformer<>(entityManager);
   }

   @Bean
   public DatabaseCommandExecutor<?> databaseCommandExecutor()
   {
      return new DatabaseCommandExecutor<>(entityManager);
   }

   @Bean
   public DatabaseProjectionQueryPerformer<?, ?> databaseProjectionQueryPerformer()
   {
      return new DatabaseProjectionQueryPerformer<>(entityManager);
   }

   @Bean
   public DatabaseSuperCommandExecutor databaseSuperCommandExecutor()
   {
      return new DatabaseSuperCommandExecutor(entityManager);
   }

   static class HasPersistence extends AnyNestedCondition
   {
      HasPersistence()
      {
         super(ConfigurationPhase.REGISTER_BEAN);
      }

      @ConditionalOnBean(EntityManager.class)
      static class WithManager {}

      @ConditionalOnClass(SharedEntityManagerCreator.class)
      @ConditionalOnBean(EntityManagerFactory.class)
      static class WithFactory {}
   }
}
