package ar.edu.utn.frc.tup.p4.usersservice.privacy.requests;

/** On whose behalf the request is made. */
public enum RequesterType {
    /** The data subject. */
    SELF,
    /** Legal representative of the data subject. */
    LEGAL_REPRESENTATIVE,
    /** Attorney-in-fact. */
    ATTORNEY,
    /** Universal successor; only allowed for {@link DataRequestType#ACCESS}. */
    HEIR;

    /**
     * @param type the request type
     * @return whether this kind of requester may file that type of request
     */
    public boolean mayRequest(DataRequestType type) {
        return this != HEIR || type == DataRequestType.ACCESS;
    }
}
