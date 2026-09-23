package ar.edu.utn.frc.tup.p4.usersservice.users.controllers;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/** DEC-31 - public with NO token: it has to be readable BEFORE having an account. */
@Tag(name = "Legal", description = "Current terms and conditions.")
@RestController
@RequestMapping("${app.api.public-path}/legal")
public class LegalController {

    /** Terms version currently in force, from configuration. */
    private final String version;

    /**
     * Creates the controller with the current terms version.
     *
     * @param termsVersion the version of the terms currently in force
     */
    public LegalController(@Value("${users.legal.terms-version}") String termsVersion) {
        this.version = termsVersion;
    }

    /**
     * Returns the current terms, both the version and the Markdown text.
     *
     * @return the terms version and content
     * @throws IOException when the terms resource cannot be read
     */
    @Operation(summary = "Current terms and conditions",
               description = """
                        Deliberately public and available WITHOUT a token: it must be readable
                        BEFORE creating an account. Requiring a token to read what must be accepted
                        to create an account would be circular.

                        The `version` field is sent as `termsVersion` during registration.""")
    @ApiResponse(responseCode = "200",
                  description = "`version` (the current version) and `texto` (the Markdown content).")
    @GetMapping("/terms")
    public Map<String, String> terms() throws IOException {
        String content = new String(new ClassPathResource("legal/terms-" + version + ".md")
                .getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        return Map.of("version", version, "texto", content);
    }
}
