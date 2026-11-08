package ar.edu.utn.frc.tup.p4.usersservice.shared.locks;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;

/** Leases of the privacy jobs, built here so {@code privacy/} never touches Redis. */
@Configuration
public class PrivacyLeases {

    /** Lease of the deadline scan. */
    private static final String DEADLINE_KEY = "users:privacy:deadline-scan:lock";

    /** Crash-recovery duration of the deadline scan lease. */
    private static final Duration DEADLINE_TTL = Duration.ofMinutes(5);

    /**
     * @param redis existing Redis client
     * @return the lease that keeps the deadline scan on one instance
     */
    @Bean
    public JobLease privacyDeadlineLease(StringRedisTemplate redis) {
        return new JobLease(redis, DEADLINE_KEY, DEADLINE_TTL);
    }
}
