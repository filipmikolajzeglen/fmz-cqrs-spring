package com.filipmikolajzeglen.cqrs.spring;

import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.CommandInvocation;
import com.filipmikolajzeglen.cqrs.core.ExecutionContextProvider;
import com.filipmikolajzeglen.cqrs.core.TransactionalCommandInterceptor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Transactional command interceptor for Spring.
 * Marks command handling as transactional using Spring's @Transactional support.
 */
public class SpringTransactionalCommandInterceptor extends TransactionalCommandInterceptor
{
   public SpringTransactionalCommandInterceptor(ExecutionContextProvider contexts)
   {
      super(contexts);
   }

   @Override
   @Transactional(rollbackFor = Exception.class)
   public <TYPE> TYPE intercept(Command<TYPE> command, CommandInvocation<TYPE> next)
   {
      return super.intercept(command, next);
   }

   @Override
   protected void registerAfterCommit(Runnable action)
   {
      if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()
            || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
      {
         throw new IllegalStateException("afterCommit requires an active Spring write transaction");
      }
      TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization()
      {
         @Override
         public void afterCommit()
         {
            action.run();
         }
      });
   }

   @Override
   protected boolean isRollbackOnly()
   {
      return TransactionAspectSupport.currentTransactionStatus().isRollbackOnly();
   }
}
