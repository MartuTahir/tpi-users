package ar.edu.utn.frc.tup.p4.usersservice;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.client.discovery.EnableDiscoveryClient;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Spring Boot entry point for the users-service.
 */
@SpringBootApplication
@EnableDiscoveryClient
@EnableScheduling          // needed by OutboxPoller (task 6)
@ConfigurationPropertiesScan
public class UsersServiceApplication {

    /**
     * Boots the Spring application context.
     *
     * @param args command-line arguments forwarded to Spring Boot
     */
    public static void main(String[] args) {
        SpringApplication.run(UsersServiceApplication.class, args);
    }
}
