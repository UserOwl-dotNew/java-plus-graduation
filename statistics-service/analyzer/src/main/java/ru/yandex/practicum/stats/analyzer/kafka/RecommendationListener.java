package ru.yandex.practicum.stats.analyzer.kafka;

import org.apache.avro.io.DecoderFactory;
import org.apache.avro.specific.SpecificDatumReader;
import org.apache.avro.specific.SpecificRecord;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import ru.practicum.ewm.stats.avro.EventSimilarityAvro;
import ru.practicum.ewm.stats.avro.UserActionAvro;
import ru.yandex.practicum.stats.analyzer.repository.RecommendationRepository;

import java.io.IOException;
import java.nio.ByteBuffer;

@Component
public class RecommendationListener {
    private static final String SOURCE_OFFSET_HEADER = "ewm-user-action-offset";

    private final RecommendationRepository repository;

    public RecommendationListener(RecommendationRepository repository) {
        this.repository = repository;
    }

    @KafkaListener(topics = "${recommendations.kafka.topics.user-actions}")
    public void onAction(ConsumerRecord<byte[], byte[]> record) {
        if (record.value() == null) {
            return;
        }
        UserActionAvro action = decode(record.value(), UserActionAvro.class);
        if (action.getUserId() <= 0 || action.getEventId() <= 0 || action.getTimestamp() == null) {
            throw new IllegalArgumentException("Invalid user action");
        }
        repository.saveAction(action);
    }

    @KafkaListener(topics = "${recommendations.kafka.topics.events-similarity}")
    public void onSimilarity(ConsumerRecord<byte[], byte[]> record) {
        if (record.value() == null) {
            return;
        }
        EventSimilarityAvro similarity = decode(record.value(), EventSimilarityAvro.class);
        double score = similarity.getScore();
        if (similarity.getEventA() <= 0 || similarity.getEventB() <= similarity.getEventA()
                || !Double.isFinite(score) || score < 0 || score > 1 || similarity.getTimestamp() == null) {
            throw new IllegalArgumentException("Invalid event similarity");
        }
        repository.saveSimilarity(similarity, sourceOffset(record), record.offset());
    }

    private Long sourceOffset(ConsumerRecord<byte[], byte[]> record) {
        Header header = record.headers().lastHeader(SOURCE_OFFSET_HEADER);
        if (header == null) {
            return null;
        }
        byte[] value = header.value();
        if (value == null || value.length != Long.BYTES) {
            throw new IllegalArgumentException("Invalid user action offset header");
        }
        long offset = ByteBuffer.wrap(value).getLong();
        if (offset < 0) {
            throw new IllegalArgumentException("Negative user action offset");
        }
        return offset;
    }

    private <T extends SpecificRecord> T decode(byte[] payload, Class<T> type) {
        try {
            return new SpecificDatumReader<>(type).read(null, DecoderFactory.get().binaryDecoder(payload, null));
        } catch (IOException | RuntimeException exception) {
            throw new IllegalArgumentException("Could not decode " + type.getSimpleName(), exception);
        }
    }
}
