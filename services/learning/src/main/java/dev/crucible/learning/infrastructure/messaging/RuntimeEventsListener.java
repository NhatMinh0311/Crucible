package dev.crucible.learning.infrastructure.messaging;

import dev.crucible.learning.application.RuntimeEventHandlerService;
import dev.crucible.platform.events.EventEnvelope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.amqp.AmqpRejectAndDontRequeueException;
import org.springframework.amqp.core.*;
import org.springframework.amqp.rabbit.annotation.RabbitListener;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Khai báo hàng đợi quorum {@code learning.runtime-events} và nhận các sự kiện từ M1
 * trên exchange {@code crucible.events} (CR-DOC-03 mục 5.2, CR-MOD-M3 mục 6).
 */
@Configuration
public class RuntimeEventsListener {

    private static final Logger log = LoggerFactory.getLogger(RuntimeEventsListener.class);
    public static final String QUEUE_NAME = "learning.runtime-events";

    private final JsonMapper jsonMapper;
    private final RuntimeEventHandlerService handlerService;

    public RuntimeEventsListener(JsonMapper jsonMapper, RuntimeEventHandlerService handlerService) {
        this.jsonMapper = jsonMapper;
        this.handlerService = handlerService;
    }

    @Bean
    Queue learningRuntimeEventsQueue() {
        return QueueBuilder.durable(QUEUE_NAME).quorum().build();
    }

    @Bean
    Declarables learningRuntimeEventBindings(Queue learningRuntimeEventsQueue, TopicExchange crucibleEventsExchange) {
        return new Declarables(
                BindingBuilder.bind(learningRuntimeEventsQueue).to(crucibleEventsExchange).with("runtime.session.lost"),
                BindingBuilder.bind(learningRuntimeEventsQueue).to(crucibleEventsExchange).with("runtime.session.terminated"),
                BindingBuilder.bind(learningRuntimeEventsQueue).to(crucibleEventsExchange).with("runtime.session.resource-alert"),
                BindingBuilder.bind(learningRuntimeEventsQueue).to(crucibleEventsExchange).with("runtime.recording.available"),
                BindingBuilder.bind(learningRuntimeEventsQueue).to(crucibleEventsExchange).with("runtime.terminal.connected"),
                BindingBuilder.bind(learningRuntimeEventsQueue).to(crucibleEventsExchange).with("runtime.terminal.input-line")
        );
    }

    @RabbitListener(queues = QUEUE_NAME)
    public void onRuntimeEvent(Message message) {
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        EventEnvelope<Map<String, Object>> envelope;
        try {
            envelope = jsonMapper.readValue(
                    payload,
                    new TypeReference<EventEnvelope<Map<String, Object>>>() {}
            );
        } catch (JacksonException | IllegalArgumentException ex) {
            log.warn("Rejected malformed runtime event message: {}", ex.getMessage());
            throw new AmqpRejectAndDontRequeueException("Malformed runtime event payload", ex);
        }
        log.debug("Received runtime event id={} type={} subject={}", envelope.id(), envelope.type(), envelope.subject());
        handlerService.handleEvent(envelope);
    }
}
