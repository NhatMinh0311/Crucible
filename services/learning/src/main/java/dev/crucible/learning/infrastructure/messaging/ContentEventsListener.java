package dev.crucible.learning.infrastructure.messaging;

import dev.crucible.learning.application.ContentEventHandlerService;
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
 * Khai báo hàng đợi quorum {@code learning.content-events} và nhận các sự kiện từ M2
 * trên exchange {@code crucible.events} (CR-DOC-03 mục 5.2, CR-MOD-M3 mục 6).
 */
@Configuration
public class ContentEventsListener {

    private static final Logger log = LoggerFactory.getLogger(ContentEventsListener.class);
    public static final String QUEUE_NAME = "learning.content-events";

    private final JsonMapper jsonMapper;
    private final ContentEventHandlerService handlerService;

    public ContentEventsListener(JsonMapper jsonMapper, ContentEventHandlerService handlerService) {
        this.jsonMapper = jsonMapper;
        this.handlerService = handlerService;
    }

    @Bean
    Queue learningContentEventsQueue() {
        return QueueBuilder.durable(QUEUE_NAME).quorum().build();
    }

    @Bean
    Declarables learningContentEventBindings(Queue learningContentEventsQueue, TopicExchange crucibleEventsExchange) {
        return new Declarables(
                BindingBuilder.bind(learningContentEventsQueue).to(crucibleEventsExchange).with("content.lab.published"),
                BindingBuilder.bind(learningContentEventsQueue).to(crucibleEventsExchange).with("content.attempt.step-checked"),
                BindingBuilder.bind(learningContentEventsQueue).to(crucibleEventsExchange).with("content.attempt.resumed"),
                BindingBuilder.bind(learningContentEventsQueue).to(crucibleEventsExchange).with("content.attempt.graded")
        );
    }

    @RabbitListener(queues = QUEUE_NAME)
    public void onContentEvent(Message message) {
        String payload = new String(message.getBody(), StandardCharsets.UTF_8);
        EventEnvelope<Map<String, Object>> envelope;
        try {
            envelope = jsonMapper.readValue(
                    payload,
                    new TypeReference<EventEnvelope<Map<String, Object>>>() {}
            );
        } catch (JacksonException | IllegalArgumentException ex) {
            log.warn("Rejected malformed content event message: {}", ex.getMessage());
            throw new AmqpRejectAndDontRequeueException("Malformed content event payload", ex);
        }
        log.debug("Received content event id={} type={} subject={}", envelope.id(), envelope.type(), envelope.subject());
        handlerService.handleEvent(envelope);
    }
}
