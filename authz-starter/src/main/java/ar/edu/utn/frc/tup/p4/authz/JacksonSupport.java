package ar.edu.utn.frc.tup.p4.authz;

/** Jackson generation coordinates; the Boot 3 build overlays this class with Jackson 2 values. */
final class JacksonSupport {
    static final String MAPPER_CLASS = "tools.jackson.databind.json.JsonMapper";
    static final String PACKAGE = "tools.jackson";
    static final String REQUIRED_MESSAGE = "The HTTP permission source requires Jackson 3 JsonMapper";

    private JacksonSupport() { }
}
