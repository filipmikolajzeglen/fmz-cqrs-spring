package com.filipmikolajzeglen.cqrs.spring;

import com.filipmikolajzeglen.cqrs.core.CommandExecutor;
import org.springframework.stereotype.Service;

@Service
class SampleCommandExecutor implements CommandExecutor<SampleCommand, String>
{
   @Override
   public String execute(SampleCommand command)
   {
      return "Handled command: " + command.input;
   }
}
