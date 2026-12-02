package ru.yandex.practicum.stats.collector.kafka;

import org.apache.avro.io.BinaryEncoder;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumWriter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.UserActionAvro;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.CompletableFuture;

@Component
public class UserActionPublisher {
    private final KafkaTemplate<String, byte[]> kafkaTemplate;
    private final String topic;

    public UserActionPublisher(KafkaTemplate<String, byte[]> kafkaTemplate,
                               @Value("${recommendations.kafka.topics.user-actions}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.topic = topic;
    }

    public CompletableFuture<SendResult<String, byte[]>> publish(UserActionAvro action) throws IOException {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            BinaryEncoder encoder = EncoderFactory.get().binaryEncoder(output, null);
            new SpecificDatumWriter<UserActionAvro>(UserActionAvro.class).write(action, encoder);
            encoder.flush();
            return kafkaTemplate.send(topic, Long.toString(action.getUserId()), output.toByteArray());
        }
    }
}
