package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

/** Who resolves a request; fixed when the request is created. */
public enum ResolutionTier {
    /** The organization's qualified admins that hold the resolve permission. */
    ORGANIZATION,
    /** Platform super admins. */
    PLATFORM,
    /** Another super admin (the requester is a super admin); one approval is enough. */
    PLATFORM_PEER
}
