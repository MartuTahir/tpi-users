package ar.edu.utn.frc.tup.p4.usersservice.privacy.holds;

import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Expires the hold requests nobody decided. */
@Component
public class HoldRequestExpiryJob {

    /** Hold requests. */
    private final HoldRequestService requests;

    /** @param requestService hold requests */
    public HoldRequestExpiryJob(HoldRequestService requestService) {
        this.requests = requestService;
    }

    /** Runs the expiry. */
    @Scheduled(initialDelayString = "${users.privacy.hold-requests.initial-delay:PT10M}",
            fixedDelayString = "${users.privacy.hold-requests.delay:PT1H}")
    public void run() {
        requests.expireDue();
    }
}
