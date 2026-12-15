package com.financetracker.notification.messaging;

import com.financetracker.notification.web.CorrelationIdFilter;
import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.stereotype.Component;

/**
 * Continues the id of the request that caused the event, so one search finds the request and
 * everything it started in other services. Spring Boot applies this bean to every listener.
 */
@Component
class CorrelationIdInterceptor implements RecordInterceptor<Object, Object> {

    @Override
    public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> record,
                                                    Consumer<Object, Object> consumer) {
        Header id = record.headers().lastHeader("correlationId");
        if (id != null) {
            MDC.put(CorrelationIdFilter.MDC_KEY, new String(id.value(), StandardCharsets.UTF_8));
        }
        return record;
    }

    /** The thread handles the next record too, which may belong to another request or to none. */
    @Override
    public void afterRecord(ConsumerRecord<Object, Object> record, Consumer<Object, Object> consumer) {
        MDC.remove(CorrelationIdFilter.MDC_KEY);
    }
}
