package com.filipmikolajzeglen.cqrs.spring;

import com.filipmikolajzeglen.cqrs.core.Command;
import com.filipmikolajzeglen.cqrs.core.CommandInvocation;
import com.filipmikolajzeglen.cqrs.core.TransactionalCommandInterceptor;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;

/**
 * Transactional command interceptor for Spring.
 * Marks command handling as transactional using Spring's @Transactional support.
 */
public class SpringTransactionalCommandInterceptor extends TransactionalCommandInterceptor
{
   @Override
   @Transactional(rollbackFor = Exception.class)
   public <TYPE> TYPE intercept(Command<TYPE> command, CommandInvocation<TYPE> next)
   {
      return super.intercept(command, next);
   }

   @Override
   protected boolean isRollbackOnly()
   {
      return TransactionAspectSupport.currentTransactionStatus().isRollbackOnly();
   }
}
