package ar.edu.utn.frc.tup.p4.authz;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("authz")
public class AuthzProperties {
    public enum Mode { OFF, SHADOW, ON }

    private Mode mode = Mode.OFF;
    private final Cache cache = new Cache();
    private final Headers headers = new Headers();
    private final Kafka kafka = new Kafka();
    private final ServiceToken serviceToken = new ServiceToken();
    private String usersBaseUrl;
    private String catalogPath;
    private Duration connectTimeout = Duration.ofMillis(500);
    private Duration readTimeout = Duration.ofSeconds(2);

    public Mode getMode() { return mode; }
    public void setMode(Mode mode) { this.mode = java.util.Objects.requireNonNull(mode); }
    public Cache getCache() { return cache; }
    public Headers getHeaders() { return headers; }
    public Kafka getKafka() { return kafka; }
    public ServiceToken getServiceToken() { return serviceToken; }
    public String getCatalogPath() { return catalogPath; }
    public void setCatalogPath(String path) { catalogPath = path; }
    public String getUsersBaseUrl() { return usersBaseUrl; }
    public void setUsersBaseUrl(String url) { usersBaseUrl = url; }
    public Duration getConnectTimeout() { return connectTimeout; }
    public void setConnectTimeout(Duration value) { connectTimeout = positive(value); }
    public Duration getReadTimeout() { return readTimeout; }
    public void setReadTimeout(Duration value) { readTimeout = positive(value); }

    private static Duration positive(Duration value) {
        if (value == null || value.isNegative() || value.isZero()) {
            throw new IllegalArgumentException("Duration must be positive");
        }
        return value;
    }

    public static class Cache {
        private Duration ttl = Duration.ofSeconds(60);
        private Duration staleGrace = Duration.ofMinutes(5);
        private int maxEntries = 10_000;
        public Duration getTtl() { return ttl; }
        public void setTtl(Duration value) { ttl = positive(value); }
        public Duration getStaleGrace() { return staleGrace; }
        public void setStaleGrace(Duration value) {
            if (value == null || value.isNegative()) {
                throw new IllegalArgumentException("Stale grace cannot be negative");
            }
            staleGrace = value;
        }
        public int getMaxEntries() { return maxEntries; }
        public void setMaxEntries(int value) {
            if (value < 1) { throw new IllegalArgumentException("Cache capacity must be positive"); }
            maxEntries = value;
        }
    }

    public static class Headers {
        private String userId = "X-User-Id";
        private String organizationId = "X-Organization-Id";
        private String roles = "X-User-Roles";
        private String principalType = "X-Principal-Type";
        private String serviceScopes = "X-Service-Scopes";
        private String delegatedUser = "X-Delegated-User";
        private String attemptId = "X-Attempt-Id";
        private String requestId = "X-Request-Id";
        private String traceparent = "traceparent";
        public String getUserId() { return userId; }
        public void setUserId(String value) { userId = value; }
        public String getOrganizationId() { return organizationId; }
        public void setOrganizationId(String value) { organizationId = value; }
        public String getRoles() { return roles; }
        public void setRoles(String value) { roles = value; }
        public String getPrincipalType() { return principalType; }
        public void setPrincipalType(String value) { principalType = value; }
        public String getServiceScopes() { return serviceScopes; }
        public void setServiceScopes(String value) { serviceScopes = value; }
        public String getDelegatedUser() { return delegatedUser; }
        public void setDelegatedUser(String value) { delegatedUser = value; }
        public String getAttemptId() { return attemptId; }
        public void setAttemptId(String value) { attemptId = value; }
        public String getRequestId() { return requestId; }
        public void setRequestId(String value) { requestId = value; }
        public String getTraceparent() { return traceparent; }
        public void setTraceparent(String value) { traceparent = value; }
    }

    public static class ServiceToken {
        private String url;
        private String clientId;
        private String clientSecret;
        private int cacheMaxEntries = 1_000;

        public String getUrl() { return url; }
        public void setUrl(String value) { url = value; }
        public String getClientId() { return clientId; }
        public void setClientId(String value) { clientId = value; }
        public String getClientSecret() { return clientSecret; }
        public void setClientSecret(String value) { clientSecret = value; }
        public int getCacheMaxEntries() { return cacheMaxEntries; }
        public void setCacheMaxEntries(int value) {
            if (value < 1) { throw new IllegalArgumentException("Service token cache capacity must be positive"); }
            cacheMaxEntries = value;
        }
    }

    public static class Kafka {
        private boolean enabled;
        private boolean autoStartup = true;
        private String topic = "users.events";
        private String groupId;
        public boolean isAutoStartup() { return autoStartup; }
        public void setAutoStartup(boolean value) { autoStartup = value; }
        public boolean isEnabled() { return enabled; }
        public void setEnabled(boolean value) { enabled = value; }
        public String getTopic() { return topic; }
        public void setTopic(String value) { topic = value; }
        public String getGroupId() { return groupId; }
        public void setGroupId(String value) { groupId = value; }
    }
}
