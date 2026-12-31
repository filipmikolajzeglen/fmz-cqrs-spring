package com.filipmikolajzeglen.cqrs.spring;

import java.io.IOException;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.filipmikolajzeglen.cqrs.core.event.Event;
import com.filipmikolajzeglen.cqrs.persistence.event.EventCodec;

record SpringEventCodec(ObjectMapper mapper) implements EventCodec
{
   @Override
   public String encode(Event event) throws IOException
   {
      return mapper.writeValueAsString(event);
   }

   @Override
   public <E extends Event> E decode(String payload, Class<E> eventType) throws IOException
   {
      return mapper.readValue(payload, eventType);
   }
}
