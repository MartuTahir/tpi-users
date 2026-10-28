package ar.edu.utn.frc.tup.p4.usersservice.users.notes;

import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.NotesAuthorRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class NotesServiceTest {
    private final UserRepository users = mock(UserRepository.class);
    private final NotesAuthorRepository authors = mock(NotesAuthorRepository.class);
    private final NoteStore store = mock(NoteStore.class);
    private final NoteMembershipClient memberships = mock(NoteMembershipClient.class);
    private final UUID owner = UUID.randomUUID();
    private final UUID peer = UUID.randomUUID();
    private final UUID cohort = UUID.randomUUID();
    private final UUID organization = UUID.randomUUID();
    private final Instant now = Instant.parse("2026-10-21T12:00:00Z");
    private final NotesService service = new NotesService(users, authors, store, memberships,
            Clock.fixed(now, ZoneOffset.UTC));

    @BeforeEach
    void activeOwner() {
        User active = account(owner);
        when(users.findByIdAndDeletedAtIsNull(owner)).thenReturn(Optional.of(active));
        when(store.read(any())).thenReturn(List.of());
    }

    @Test
    void replacementHasFreshIdAndTwentyFourHourLifetime() {
        Note first = service.publish(owner, "first");
        Note second = service.publish(owner, "second");
        assertThat(second.id()).isNotEqualTo(first.id());
        assertThat(second.authorId()).isEqualTo(owner);
        assertThat(Duration.between(second.createdAt(), second.expiresAt())).isEqualTo(Duration.ofHours(24));
        verify(store).save(first);
        verify(store).save(second);
    }

    @Test
    void staleDeleteIsConditionalAndNeverAcceptsAnAuthorFromTheClient() {
        UUID stale = UUID.randomUUID();
        service.delete(owner, stale);
        verify(store).delete(owner, stale);
    }

    @Test
    void forgedPeerIsNotReadFromRedisEvenWhenRequesterIsAMember() {
        User candidate = account(peer);
        when(memberships.check(organization, cohort, owner)).thenReturn(NoteMembershipClient.Access.ALLOWED);
        when(memberships.check(organization, cohort, peer)).thenReturn(NoteMembershipClient.Access.DENIED);
        when(users.findByIdInAndDeletedAtIsNull(List.of(peer))).thenReturn(List.of(candidate));
        assertThat(service.feed(owner, cohort, List.of(peer)).notes()).isEmpty();
        verify(store).read(List.of(owner));
    }

    @Test
    void verifiesRequesterBeforeCheckingAnyPeer() {
        when(memberships.check(organization, cohort, owner)).thenReturn(NoteMembershipClient.Access.DENIED);
        service.feed(owner, cohort, List.of(peer));
        verify(memberships, never()).check(organization, cohort, peer);
        verify(store).read(List.of(owner));
    }

    @Test
    void upstreamFailureReturnsOnlyOwnNoteAndMarksVisibilityPartial() {
        when(memberships.check(organization, cohort, owner)).thenReturn(NoteMembershipClient.Access.UNAVAILABLE);
        assertThat(service.feed(owner, cohort, List.of(peer)).visibilityPartial()).isTrue();
        verify(store).read(List.of(owner));
    }

    @Test
    void eligiblePeerMustAlsoHaveAnActiveLocalAccount() {
        when(memberships.check(organization, cohort, owner)).thenReturn(NoteMembershipClient.Access.ALLOWED);
        when(users.findByIdInAndDeletedAtIsNull(List.of(peer))).thenReturn(List.of());
        service.feed(owner, cohort, List.of(peer));
        verify(memberships, never()).check(organization, cohort, peer);
        verify(store).read(List.of(owner));
    }

    @Test
    void expiredNotesAreRemovedAtReadTimeAndOwnNoteSortsFirst() {
        User candidate = account(peer);
        when(memberships.check(organization, cohort, owner)).thenReturn(NoteMembershipClient.Access.ALLOWED);
        when(memberships.check(organization, cohort, peer)).thenReturn(NoteMembershipClient.Access.ALLOWED);
        when(users.findByIdInAndDeletedAtIsNull(List.of(peer))).thenReturn(List.of(candidate));
        Note own = new Note(UUID.randomUUID(), owner, "own", now.minusSeconds(1), now.plusSeconds(10));
        Note expired = new Note(UUID.randomUUID(), peer, "expired", now.minusSeconds(86400), now);
        when(store.read(List.of(owner, peer))).thenReturn(List.of(expired, own));
        assertThat(service.feed(owner, cohort, List.of(peer)).notes()).containsExactly(own);
    }

    @Test
    void noteExpiringDuringRedisReadIsNotReturnedAndServerTimeAnchorsTheCompletedRead() {
        Clock advancing = mock(Clock.class);
        when(advancing.instant()).thenReturn(now);
        NotesService timed = new NotesService(users, authors, store, memberships, advancing);
        Note expiring = new Note(UUID.randomUUID(), owner, "ending", now.minusSeconds(86399), now.plusSeconds(1));
        when(store.read(List.of(owner))).thenAnswer(invocation -> {
            when(advancing.instant()).thenReturn(now.plusSeconds(2));
            return List.of(expiring);
        });
        NotesService.Feed feed = timed.feed(owner, null, List.of());
        assertThat(feed.notes()).isEmpty();
        assertThat(feed.serverTime()).isEqualTo(now.plusSeconds(2));
    }

    @Test
    void revokedPeerIsRecheckedOnEveryRequestRatherThanCached() {
        User candidate = account(peer);
        when(users.findByIdInAndDeletedAtIsNull(List.of(peer))).thenReturn(List.of(candidate));
        when(memberships.check(organization, cohort, owner)).thenReturn(NoteMembershipClient.Access.ALLOWED);
        when(memberships.check(organization, cohort, peer)).thenReturn(NoteMembershipClient.Access.ALLOWED,
                NoteMembershipClient.Access.DENIED);
        service.feed(owner, cohort, List.of(peer));
        service.feed(owner, cohort, List.of(peer));
        verify(store).read(List.of(owner, peer));
        verify(store).read(List.of(owner));
    }

    @Test
    void inactiveOwnerCannotReadWriteOrDelete() {
        User inactive = account(owner);
        when(inactive.getAccountStatus()).thenReturn(AccountStatus.PENDING_COURSE);
        when(users.findByIdAndDeletedAtIsNull(owner)).thenReturn(Optional.of(inactive));
        assertThatThrownBy(() -> service.feed(owner, null, List.of())).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.publish(owner, "hello")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> service.delete(owner, UUID.randomUUID())).isInstanceOf(ApiException.class);
        verify(store, never()).save(any());
    }

    @Test
    void rejectsOversizedCandidateListsBeforeAcademicCalls() {
        assertThatThrownBy(() -> service.feed(owner, cohort,
                java.util.stream.Stream.generate(UUID::randomUUID).limit(21).toList())).isInstanceOf(ApiException.class);
        verify(memberships, never()).check(any(), any(), any());
    }

    private User account(UUID id) {
        User user = mock(User.class);
        when(user.getId()).thenReturn(id);
        when(user.getOrganizationId()).thenReturn(organization);
        when(user.getAccountStatus()).thenReturn(AccountStatus.ACTIVE);
        when(user.getRole()).thenReturn(Role.STUDENT);
        return user;
    }
}
