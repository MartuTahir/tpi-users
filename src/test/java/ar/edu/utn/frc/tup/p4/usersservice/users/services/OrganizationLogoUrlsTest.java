package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class OrganizationLogoUrlsTest {

    private static final String EXTERNAL = "https://cdn.example.edu/logo.png";

    private final OrganizationLogoUrls urls = new OrganizationLogoUrls("/api/users/public", "https://app.example.edu/");

    @Test
    void an_uploaded_logo_is_served_from_the_public_path_with_its_version() {
        Organization org = Organization.create("acme", "Acme");
        org.changeLogo("organizations/" + org.getId() + "/logo-6f1c0f4e-0000-4000-8000-000000000001.png");

        assertThat(urls.url(org)).isEqualTo("/api/users/public/organizations/acme/logo/6f1c0f4e-0000-4000-8000-000000000001");
        assertThat(urls.mailUrl(org)).isEqualTo(
                "https://app.example.edu/api/users/public/organizations/acme/logo/6f1c0f4e-0000-4000-8000-000000000001");
    }

    @Test
    void without_an_uploaded_logo_the_external_url_or_nothing_is_returned() {
        Organization org = Organization.create("acme", "Acme");
        assertThat(urls.url(org)).isNull();
        assertThat(urls.mailUrl(org)).isNull();

        org.updateBranding(null, EXTERNAL, null);
        assertThat(urls.url(org)).isEqualTo(EXTERNAL);
        assertThat(urls.mailUrl(org)).isEqualTo(EXTERNAL);
    }
}
