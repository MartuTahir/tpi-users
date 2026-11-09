package ar.edu.utn.frc.tup.p4.usersservice.privacy.automation;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Closes the inactivity warnings whose notice period ended. */
@Component
public class InactivityExpiryJob {

    /** Inactivity. */
    private final InactivityService inactivity;

    /** @param service inactivity */
    public InactivityExpiryJob(InactivityService service) {
        this.inactivity = service;
    }

    /** Runs the expiry. */
    @Scheduled(initialDelayString = "${users.privacy.inactivity.initial-delay:PT20M}",
            fixedDelayString = "${users.privacy.inactivity.delay:PT1H}")
    public void run() {
        inactivity.expireDue();
    }
}
