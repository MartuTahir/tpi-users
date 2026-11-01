package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.MediaRejection;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.UsersErrorCode;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.AvatarUploadResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.Organization;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.OrganizationRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.io.ByteArrayInputStream;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class OrganizationLogoServiceTest {

    private static final UUID ACTOR = UUID.randomUUID();
    private static final UUID ORG = UUID.randomUUID();
    private static final String PENDING = "pending/organizations/" + ACTOR + "/" + UUID.randomUUID() + ".png";
    private static final String VERSION = "6f1c0f4e-0000-4000-8000-000000000001";

    private final ProfileImageStorage storage = mock(ProfileImageStorage.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final OrganizationLogoService service = new OrganizationLogoService(storage, organizations,
            new OrganizationLogoUrls("/api/users/public", "https://app.example.edu"));

    @AfterEach
    void clearSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    @Test
    void an_upload_url_is_a_pending_key_of_the_actor_with_the_requested_type_and_size() {
        AvatarUploadResponse signed = new AvatarUploadResponse("https://storage/up", "k", Instant.now());
        when(storage.presign(anyString(), eq("image/webp"), eq(1234L))).thenReturn(signed);

        assertThat(service.requestUpload(ACTOR, " Image/WebP ", 1234)).isSameAs(signed);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(storage).requireConfigured();
        verify(storage).presign(key.capture(), eq("image/webp"), eq(1234L));
        assertThat(key.getValue()).matches("pending/organizations/" + ACTOR + "/[0-9a-f-]{36}\\.webp");
    }

    @Test
    void an_upload_over_two_mebibytes_or_of_another_type_never_reaches_the_storage() {
        assertThatThrownBy(() -> service.requestUpload(ACTOR, "image/png", LogoRules.MAX_BYTES + 1))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_LOGO));
        assertThatThrownBy(() -> service.requestUpload(ACTOR, "image/svg+xml", 10))
                .isInstanceOfSatisfying(ApiException.class,
                        e -> assertThat(e.getCode()).isEqualTo(UsersErrorCode.USERS_INVALID_LOGO));
        verify(storage, never()).presign(anyString(), anyString(), anyLong());
    }

    @Test
    void promote_refuses_a_key_that_is_not_the_actors_before_touching_the_storage() {
        String foreign = "pending/organizations/" + UUID.randomUUID() + "/" + UUID.randomUUID() + ".png";

        assertThatThrownBy(() -> service.promote(ACTOR, foreign, ORG)).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(403));
        verify(storage, never()).verifyUploaded(anyString(), anyLong(), any());
        verify(storage, never()).promote(anyString(), anyString());
    }

    @Test
    void promote_verifies_with_the_logo_ceiling_copies_and_checks_the_copy_without_registering_anything() {
        when(storage.verifyUploaded(eq(PENDING), eq(LogoRules.MAX_BYTES), any()))
                .thenReturn(new ProfileImageStorage.Verified("png", 99));

        String key = service.promote(ACTOR, PENDING, ORG);

        assertThat(key).matches("organizations/" + ORG + "/logo-[0-9a-f-]{36}\\.png");
        var order = inOrder(storage);
        order.verify(storage).requireConfigured();
        order.verify(storage).verifyUploaded(eq(PENDING), eq(LogoRules.MAX_BYTES), any());
        order.verify(storage).promote(PENDING, key);
        order.verify(storage).requireSignature(eq(PENDING), eq(key), eq("png"), eq(99L), any());
        verify(storage, never()).deleteAfterCommit(anyString());
    }

    @Test
    void promoting_inside_a_transaction_defers_the_pending_delete() {
        when(storage.verifyUploaded(eq(PENDING), eq(LogoRules.MAX_BYTES), any()))
                .thenReturn(new ProfileImageStorage.Verified("png", 99));

        service.promoteInTransaction(ACTOR, PENDING, ORG);

        verify(storage).deleteAfterCommit(PENDING);
    }

    @Test
    void a_promoted_logo_is_deleted_if_the_surrounding_transaction_rolls_back() {
        when(storage.verifyUploaded(anyString(), anyLong(), any()))
                .thenReturn(new ProfileImageStorage.Verified("png", 99));
        TransactionSynchronizationManager.initSynchronization();

        String key = service.promoteInTransaction(ACTOR, PENDING, ORG);

        verify(storage, never()).deleteQuietly(key);
        TransactionSynchronizationManager.getSynchronizations()
                .forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));
        verify(storage).deleteQuietly(key);
    }

    @Test
    void the_logo_errors_are_worded_for_a_logo() {
        when(storage.verifyUploaded(anyString(), anyLong(), any()))
                .thenReturn(new ProfileImageStorage.Verified("png", 1));
        service.promote(ACTOR, PENDING, ORG);
        ArgumentCaptor<ProfileImageStorage.Errors> captor = ArgumentCaptor.forClass(ProfileImageStorage.Errors.class);
        verify(storage).verifyUploaded(anyString(), anyLong(), captor.capture());

        assertThat(captor.getValue().notUploaded().getType()).isEqualTo(ErrorTypes.LOGO_NOT_UPLOADED);
        assertThat(captor.getValue().invalid("x", MediaRejection.sizeOutOfRange(1)).getType())
                .isEqualTo(ErrorTypes.INVALID_LOGO);
    }

    @Test
    void the_public_read_serves_only_the_current_version_of_an_active_organization() {
        Organization org = Organization.create("acme", "Acme");
        String ref = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        org.changeLogo(ref);
        when(organizations.findBySlugAndStatus("acme", Organization.Status.ACTIVE)).thenReturn(Optional.of(org));
        when(storage.stat(ref)).thenReturn(Optional.of(new ProfileImageStorage.Stored("image/png", 8, null)));
        when(storage.open(ref)).thenReturn(
                Optional.of(new ProfileImageStorage.Stored("image/png", 8, new ByteArrayInputStream(new byte[8]))));

        assertThat(service.stat("acme", VERSION).contentType()).isEqualTo("image/png");
        assertThat(service.stat("acme", VERSION).version()).isEqualTo(VERSION);
        assertThat(service.open("acme", VERSION).body()).isNotNull();

        for (String wrong : new String[] {"6f1c0f4e-0000-4000-8000-000000000002", "x"}) {
            assertNotFound(() -> service.stat("acme", wrong));
            assertNotFound(() -> service.open("acme", wrong));
        }
    }

    @Test
    void the_public_read_is_not_found_without_an_active_organization_a_logo_or_an_object() {
        assertNotFound(() -> service.stat("ghost", VERSION));

        Organization bare = Organization.create("bare", "Bare");
        when(organizations.findBySlugAndStatus("bare", Organization.Status.ACTIVE)).thenReturn(Optional.of(bare));
        assertNotFound(() -> service.open("bare", VERSION));

        Organization org = Organization.create("acme", "Acme");
        org.changeLogo("organizations/" + org.getId() + "/logo-" + VERSION + ".png");
        when(organizations.findBySlugAndStatus("acme", Organization.Status.ACTIVE)).thenReturn(Optional.of(org));
        when(storage.open(anyString())).thenReturn(Optional.empty());
        assertNotFound(() -> service.open("acme", VERSION));
    }

    @Test
    void a_stored_object_without_a_servable_type_or_size_is_not_found_and_its_stream_is_closed() {
        Organization org = Organization.create("acme", "Acme");
        String ref = "organizations/" + org.getId() + "/logo-" + VERSION + ".png";
        org.changeLogo(ref);
        when(organizations.findBySlugAndStatus("acme", Organization.Status.ACTIVE)).thenReturn(Optional.of(org));

        Object[][] broken = {{null, 8L}, {"", 8L}, {"not a media type", 8L}, {"text/html", 8L},
            {"image/png", -1L}, {"image/png", 0L}};
        for (Object[] stored : broken) {
            boolean[] closed = {false};
            ByteArrayInputStream stream = new ByteArrayInputStream(new byte[8]) {
                @Override
                public void close() {
                    closed[0] = true;
                }
            };
            when(storage.open(ref)).thenReturn(Optional.of(
                    new ProfileImageStorage.Stored((String) stored[0], (Long) stored[1], stream)));
            when(storage.stat(ref)).thenReturn(Optional.of(
                    new ProfileImageStorage.Stored((String) stored[0], (Long) stored[1], null)));

            assertNotFound(() -> service.open("acme", VERSION));
            assertThat(closed[0]).as("stream closed for %s", java.util.Arrays.toString(stored)).isTrue();
            assertNotFound(() -> service.stat("acme", VERSION));
        }
    }

    private static void assertNotFound(org.assertj.core.api.ThrowableAssert.ThrowingCallable call) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class,
                e -> assertThat(e.getStatus().value()).isEqualTo(404));
    }
}
