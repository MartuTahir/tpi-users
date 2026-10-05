package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Runs the login-history writes off the login thread (HU #4068): the user must
 * never wait for, or fail because of, a history insert.
 */
@Configuration
public class LoginHistoryExecutorConfig {

    /** Name to qualify the executor with. */
    public static final String LOGIN_HISTORY_EXECUTOR = "loginHistoryExecutor";

    /** Threads kept alive when idle. */
    private static final int CORE_THREADS = 1;
    /** Upper bound of threads once the queue fills. */
    private static final int MAX_THREADS = 2;

    /** Writes waiting beyond this are dropped (and logged), never queued without bound. */
    private static final int QUEUE_CAPACITY = 1000;

    /** How long a shutdown waits for queued writes. */
    private static final int SHUTDOWN_WAIT_SECONDS = 10;

    // The queue is bounded ON PURPOSE and a full queue drops the write (it is
    // logged by LoginHistoryService) instead of blocking. Do not "fix" that
    // by making it block: it would tie a login's latency, and its success,
    // to this pool, which is exactly what this class exists to prevent.
    /** @return a small bounded pool dedicated to history writes */
    @Bean(name = LOGIN_HISTORY_EXECUTOR)
    public ThreadPoolTaskExecutor loginHistoryExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setThreadNamePrefix("login-history-");
        executor.setCorePoolSize(CORE_THREADS);
        executor.setMaxPoolSize(MAX_THREADS);
        executor.setQueueCapacity(QUEUE_CAPACITY);
        // Let queued writes finish on a graceful shutdown instead of losing them.
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(SHUTDOWN_WAIT_SECONDS);
        return executor;
    }
}
