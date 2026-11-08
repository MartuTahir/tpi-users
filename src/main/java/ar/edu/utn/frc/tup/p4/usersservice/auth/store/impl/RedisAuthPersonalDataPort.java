package ar.edu.utn.frc.tup.p4.usersservice.auth.store.impl;

import ar.edu.utn.frc.tup.p4.usersservice.auth.services.TotpService;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.AuthPersonalDataPort;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TokenStore;
import ar.edu.utn.frc.tup.p4.usersservice.auth.store.TrustedDeviceStore;
import org.springframework.stereotype.Component;

import java.util.UUID;

/** {@link AuthPersonalDataPort} backed by the existing Redis stores. */
@Component
public final class RedisAuthPersonalDataPort implements AuthPersonalDataPort {

    /** Session store. */
    private final TokenStore tokenStore;

    /** Second-factor state. */
    private final TotpService totp;

    /** Trusted-device store. */
    private final TrustedDeviceStore trustedDeviceStore;

    /**
     * @param sessions session store
     * @param devices trusted-device store
     * @param totpService second-factor state
     */
    public RedisAuthPersonalDataPort(TokenStore sessions, TrustedDeviceStore devices,
                                     TotpService totpService) {
        this.totp = totpService;
        this.tokenStore = sessions;
        this.trustedDeviceStore = devices;
    }

    @Override
    public int eraseEphemeralData(UUID userId) {
        var sessions = tokenStore.findSessions(userId);
        sessions.forEach(session -> tokenStore.revokeSessionAndFamily(userId, session.sid()));
        tokenStore.deleteSession(userId);
        int devices = trustedDeviceStore.revokeAll(userId).size();
        return sessions.size() + devices;
    }

    @Override
    public int countEphemeralData(UUID userId) {
        return tokenStore.findSessions(userId).size() + trustedDeviceStore.list(userId).size();
    }

    @Override
    public boolean isTotpActive(UUID userId) {
        return totp.isActive(userId);
    }
}
