package ar.edu.utn.frc.tup.p4.usersservice.privacy.export;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * The plain-language cover page of an access export. It answers the six
 * points of the access right (art. 14-15 of Ley 25.326): whether the person
 * is in the database, their data, the sources, the purposes, the recipients
 * and the registration of the database. Built from the data catalog and the
 * privacy profile of the institution, in the language of the request.
 */
@SuppressWarnings({"PMD.CommentSize", "PMD.AvoidDuplicateLiterals", "PMD.ConsecutiveAppendsShouldReuse",
        "PMD.AppendCharacterWithChar"})
@Component
public class ExportCoverPage {

    /** Language used when the request names an unknown one. */
    private static final String DEFAULT_LOCALE = "es";

    /** Headings of the six points, per language. */
    private static final Map<String, List<String>> HEADINGS = Map.of(
            "es", List.of("1. Figurás en la base de datos", "2. Tus datos", "3. De dónde los obtuvimos",
                    "4. Para qué los usamos", "5. Quién los recibe", "6. Registro de la base"),
            "en", List.of("1. You are in the database", "2. Your data", "3. Where we got it",
                    "4. What we use it for", "5. Who receives it", "6. Registration of the database"),
            "pt", List.of("1. Você consta na base de dados", "2. Seus dados", "3. De onde os obtivemos",
                    "4. Para que os usamos", "5. Quem os recebe", "6. Registro da base"));

    /** Title per language. */
    private static final Map<String, String> TITLES = Map.of(
            "es", "Respuesta a tu derecho de acceso (Ley 25.326, art. 14)",
            "en", "Answer to your right of access (Law 25.326, art. 14)",
            "pt", "Resposta ao seu direito de acesso (Lei 25.326, art. 14)");

    /** Opening sentence of point 1, per language. */
    private static final Map<String, String> POINT_ONE = Map.of(
            "es", "Sí: este servicio tiene una cuenta a tu nombre.",
            "en", "Yes: this service holds an account in your name.",
            "pt", "Sim: este serviço tem uma conta em seu nome.");

    /** JDBC access. */
    private final JdbcTemplate jdbc;

    /** @param jdbcTemplate JDBC access */
    public ExportCoverPage(JdbcTemplate jdbcTemplate) {
        this.jdbc = jdbcTemplate;
    }

    /**
     * @param locale        es, en or pt
     * @param registration  the AAIP registration of the institution, or null while it is pending
     * @param requestNumber the request number
     * @return the cover page, plain text
     */
    public String render(String locale, String registration, String requestNumber) {
        String language = HEADINGS.containsKey(locale) ? locale : DEFAULT_LOCALE;
        List<String> headings = HEADINGS.get(language);
        String description = "description_" + language;
        List<Map<String, Object>> catalog = jdbc.queryForList("SELECT data_key, " + description
                + " AS description, purpose_code, source_code, recipients FROM privacy_data_catalog "
                + "ORDER BY data_key");
        StringBuilder text = new StringBuilder(TITLES.get(language)).append("\n").append(requestNumber)
                .append("\n\n");
        text.append(headings.get(0)).append("\n").append(POINT_ONE.get(language)).append("\n\n");
        List<String> columns = List.of("description", "source_code", "purpose_code", "recipients");
        for (int i = 0; i < columns.size(); i++) {
            text.append(headings.get(i + 1)).append("\n").append(lines(catalog, columns.get(i))).append('\n');
        }
        text.append(headings.get(columns.size() + 1)).append("\n").append(registrationLine(language, registration))
                .append('\n');
        return text.toString();
    }

    private static String registrationLine(String language, String registration) {
        boolean pending = registration == null || registration.isBlank();
        return switch (language) {
            case "en" -> pending ? "Database not registered with the AAIP (registration pending)"
                    : "Database registered with the AAIP: " + registration;
            case "pt" -> pending ? "Base n\u00e3o inscrita no Registro da AAIP (tr\u00e2mite pendente)"
                    : "Base inscrita no Registro da AAIP: " + registration;
            default -> pending ? "Base no inscripta en el Registro de la AAIP (tr\u00e1mite pendiente)"
                    : "Base inscripta en el Registro de la AAIP: " + registration;
        };
    }

    private static String lines(List<Map<String, Object>> catalog, String column) {
        StringBuilder out = new StringBuilder();
        for (Map<String, Object> row : catalog) {
            out.append("- ").append(row.get("data_key")).append(": ").append(row.get(column)).append('\n');
        }
        return out.toString();
    }
}
