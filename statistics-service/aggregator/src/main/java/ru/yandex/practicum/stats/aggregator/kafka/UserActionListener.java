package ru.yandex.practicum.stats.aggregator.kafka;

import org.apache.avro.io.BinaryEncoder;
import org.apache.avro.io.DecoderFactory;
import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificDatumWriter;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConsumerSeekAware;
import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.yandex.practicum.stats.aggregator.service.SimilarityCalculator;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

@Component
public class UserActionListener implements ConsumerSeekAware {
    private static final Logger log = LoggerFactory.getLogger(UserActionListener.class);
    private static final String SOURCE_OFFSET_HEADER = "ewm-user-action-offset";

    private final SimilarityCalculator calculator;
    private final KafkaTemplate<String, byte[]> kafkaTemplate;
    private final String similarityTopic;

    public UserActionListener(SimilarityCalculator calculator, KafkaTemplate<String, byte[]> kafkaTemplate,
                              @Value("${recommendations.kafka.topics.events-similarity}") String similarityTopic) {
        this.calculator = calculator;
        this.kafkaTemplate = kafkaTemplate;
        this.similarityTopic = similarityTopic;
    }

    @Override
    public void onPartitionsAssigned(Map<TopicPartition, Long> assignments, ConsumerSeekCallback callback) {
        // The calculator keeps its state in memory and rebuilds it from the topic on assignment.
        calculator.reset();
        callback.seekToBeginning(assignments.keySet());
    }

    @KafkaListener(topics = "${recommendations.kafka.topics.user-actions}")
    public void onAction(ConsumerRecord<String, byte[]> record) {
        if (record.value() == null) {
            return;
        }
        calculator.process(readAction(record.value()), updates -> publish(updates, record.offset()));
    }

    private UserActionAvro readAction(byte[] payload) {
        try {
            return new SpecificDatumReader<>(UserActionAvro.class)
                    .read(null, DecoderFactory.get().binaryDecoder(payload, null));
        } catch (IOException | RuntimeException exception) {
            throw new InvalidUserActionException(exception);
        }
    }

    private void publish(List<EventSimilarityAvro> similarities, long sourceOffset) {
        byte[] source = ByteBuffer.allocate(Long.BYTES).putLong(sourceOffset).array();
        CompletableFuture<?>[] writes = similarities.stream()
                .map(similarity -> {
                    ProducerRecord<String, byte[]> record = new ProducerRecord<>(
                            similarityTopic,
                            similarity.getEventA() + ":" + similarity.getEventB(),
                            encode(similarity));
                    record.headers().add(SOURCE_OFFSET_HEADER, source);
                    return kafkaTemplate.send(record);
                })
                .toArray(CompletableFuture<?>[]::new);
        CompletableFuture.allOf(writes).join();
        for (EventSimilarityAvro similarity : similarities) {
            log.debug("Published similarity: eventA={}, eventB={}, score={}",
                    similarity.getEventA(), similarity.getEventB(), similarity.getScore());
        }
    }

    private byte[] encode(EventSimilarityAvro similarity) {
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            BinaryEncoder encoder = EncoderFactory.get().binaryEncoder(output, null);
            new SpecificDatumWriter<EventSimilarityAvro>(EventSimilarityAvro.class).write(similarity, encoder);
            encoder.flush();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not encode event similarity", exception);
        }
    }
}
