package ar.edu.utn.frc.tup.p4.usersservice.users.invitations;

/** Identifies the invitation purpose implemented by a flow handler. */
public interface InvitationPurposeHandler {
    /** @return the purpose owned by this handler */
    InvitationPurpose purpose();
}
