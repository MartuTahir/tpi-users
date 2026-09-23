package ar.edu.utn.frc.tup.p4.usersservice.shared.notifications;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import java.util.Locale;
import java.util.Map;

/**
 * Renders email subjects and HTML bodies from Thymeleaf templates.
 */
@Service
public class EmailTemplateService {

    /** Locale used for all outbound email copy. */
    private static final Locale ES_AR = Locale.forLanguageTag("es-AR");

    /** Thymeleaf engine that processes the HTML templates. */
    private final TemplateEngine engine;

    /** Message source that resolves localized subject lines. */
    private final MessageSource messages;

    /**
     * Subject and HTML body ready to send.
     *
     * @param subject the localized subject line
     * @param html the rendered HTML body
     */
    public record RenderedEmail(String subject, String html) {
    }

    /**
     * Creates the template service.
     *
     * @param templateEngine Thymeleaf engine for HTML templates
     * @param messageSource message source for localized subjects
     */
    public EmailTemplateService(TemplateEngine templateEngine, MessageSource messageSource) {
        this.engine = templateEngine;
        this.messages = messageSource;
    }

    /**
     * Renders subject and HTML; keep {@code ES_AR} as the locale.
     * @param type email template to render
     * @param variables Thymeleaf template variables
     * @return rendered subject and HTML body
     */
    public RenderedEmail render(EmailType type, Map<String, Object> variables) {
        Context context = new Context(ES_AR);
        context.setVariables(variables);
        String html = engine.process(type.template(), context);
        String subject = messages.getMessage(type.subjectKey(), null, ES_AR);
        return new RenderedEmail(subject, html);
    }
}
