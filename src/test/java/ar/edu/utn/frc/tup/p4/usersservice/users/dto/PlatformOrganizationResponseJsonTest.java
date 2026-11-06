package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PlatformOrganizationResponseJsonTest {

    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();

    private JsonNode json(PlatformOrganizationResponse response) throws Exception {
        return mapper.readTree(mapper.writeValueAsString(response));
    }

    private PlatformOrganizationResponse bare() {
        return PlatformOrganizationResponse.from(Organization.create("acme", "Acme"), null, null);
    }

    @Test
    void the_list_and_create_responses_do_not_carry_the_domains_field() throws Exception {
        assertThat(json(bare()).has("allowed_email_domains")).isFalse();
    }

    @Test
    void the_detail_carries_the_domains_under_their_snake_case_name() throws Exception {
        JsonNode node = json(bare().withAllowedEmailDomains(List.of("acme.edu", "acme.org")));

        assertThat(node.get("allowed_email_domains")).hasSize(2);
        assertThat(node.get("allowed_email_domains").get(0).asText()).isEqualTo("acme.edu");
    }

    @Test
    void an_empty_list_is_written_as_an_empty_array_not_left_out() throws Exception {
        JsonNode node = json(bare().withAllowedEmailDomains(List.of()));

        assertThat(node.has("allowed_email_domains")).isTrue();
        assertThat(node.get("allowed_email_domains").isArray()).isTrue();
        assertThat(node.get("allowed_email_domains")).isEmpty();
    }
}
