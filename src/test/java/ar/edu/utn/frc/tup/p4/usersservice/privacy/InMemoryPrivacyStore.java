package ar.edu.utn.frc.tup.p4.usersservice.privacy;

import ar.edu.utn.frc.tup.p4.usersservice.privacy.storage.PrivacyObjectStore;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** The privacy object store in memory, for the integration tests. */
@TestConfiguration
public class InMemoryPrivacyStore {

    /** @return the store; it replaces the S3 one */
    @Bean
    @Primary
    public Memory privacyObjectStoreInMemory() {
        return new Memory();
    }

    /** The in-memory store, with a way to look inside. */
    public static class Memory implements PrivacyObjectStore {

        private final Map<String, byte[]> objects = new ConcurrentHashMap<>();

        @Override
        public void put(String bucket, String key, byte[] content, String contentType) {
            objects.put(bucket + "/" + key, content);
        }

        @Override
        public Optional<byte[]> get(String bucket, String key) {
            return Optional.ofNullable(objects.get(bucket + "/" + key));
        }

        @Override
        public void delete(String bucket, String key) {
            objects.remove(bucket + "/" + key);
        }

        @Override
        public List<String> list(String bucket, String prefix) {
            String start = bucket + "/" + prefix;
            return objects.keySet().stream().filter(k -> k.startsWith(start))
                    .map(k -> k.substring(bucket.length() + 1)).sorted().toList();
        }

        /**
         * @param bucket bucket name
         * @param key    object key
         * @return whether the object exists
         */
        public boolean has(String bucket, String key) {
            return objects.containsKey(bucket + "/" + key);
        }
    }
}
