package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.GitProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProfileCompletedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitProviderLinkView;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderClientRegistry;
import ar.edu.utn.frc.tup.p4.usersservice.users.providers.GitProviderIdentity;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.GitProviderLinkRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Manages provider-link lifecycle, uniqueness, and onboarding side effects.
 */
@Service
// The constructor needs one @param per dependency; that exceeds PMD's
// 6-line CommentSize cap.
@SuppressWarnings("PMD.CommentSize")
public class GitProviderLinkService {

    /** The unique index of V42 that guards one provider account per person. */
    private static final String PROVIDER_ACCOUNT_INDEX = "uq_git_link_active_provider_account";

    /** Stores active and soft-deleted provider links. */
    private final GitProviderLinkRepository links;
    /** Loads and updates the account owning each provider link. */
    private final UserRepository users;
    /** Whether onboarding requires an active GitHub link. */
    private final boolean githubLinkRequired;
    /** Writes domain events to the transactional outbox. */
    private final AccountEventPublisher events;
    /** Kafka topic names. */
    private final KafkaTopicsProperties topics;

    /**
     * Creates the service and determines whether GitHub linking can be required.
     *
     * @param linkRepository provider-link repository
     * @param userRepository user repository
     * @param registry available provider-client registry
     * @param accountEventPublisher writes domain events to the outbox
     * @param kafkaTopicsProperties Kafka topic names
     * @param githubEnabled configured GitHub feature flag
     */
    public GitProviderLinkService(GitProviderLinkRepository linkRepository,
                                  UserRepository userRepository,
                                  GitProviderClientRegistry registry,
                                  AccountEventPublisher accountEventPublisher,
                                  KafkaTopicsProperties kafkaTopicsProperties,
                                  @Value("#{" + GitProviderProperties.ACTIVE_CONDITION + "}")
                                  boolean githubEnabled) {
        this.links = linkRepository;
        this.users = userRepository;
        this.events = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
        // Requiring a link is only safe while an adapter can actually produce
        // one. Reading the flag alone used to lock every user out of the app
        // when it was on without credentials.
        this.githubLinkRequired = githubEnabled && registry.supports(GitProvider.GITHUB);
    }

    /**
     * Creates an active provider link and updates onboarding state when applicable.
     * This operation is not idempotent: an existing provider link fails (DEC-GL-06).
     *
     * @param userId user receiving the provider link
     * @param provider provider being linked
     * @param identity verified identity returned by the provider
     */
    @Transactional
    public void link(UUID userId, GitProvider provider, GitProviderIdentity identity) {
        User user = requireActiveUser(userId);

        // Checked before any write: a malformed username from the provider must
        // not leave a GitProviderLink row behind with nothing on the user side.
        if (!User.isValidGithubUsername(identity.username())) {
            throw ApiException.providerInvalidIdentity();
        }

        // DEC-20 rule 5: check-then-act under FOR UPDATE; UNIQUE keys are the second line.
        if (links.findByUserIdAndProviderAndDeletedAtIsNull(userId, provider).isPresent()) {
            throw ApiException.providerAlreadyLinked();
        }
        if (links.findByProviderAndExternalUserIdAndDeletedAtIsNull(provider, identity.externalUserId())
                .isPresent()) {
            throw ApiException.providerAccountTaken();
        }

        try {
            links.saveAndFlush(GitProviderLink.create(
                    userId, provider, identity.externalUserId(), identity.username()));
        } catch (DataIntegrityViolationException e) {
            // A concurrent callback slipped in between the checks above and
            // this insert. The UNIQUE keys caught it, but the generic handler
            // would answer `duplicate-email` on a git-link endpoint.
            throw duplicateLink(e);
        }

        // DEC-GL-11: mirror the provider login onto users.github_username.
        user.mirrorGithubUsername(identity.username());
        closeOnboardingIfReady(user); // DEC-GL-14
        users.save(user);
    }

    /**
     * Soft-deletes an active provider link so the provider can be linked again.
     *
     * @param userId owner of the provider link
     * @param provider provider to unlink
     */
    @Transactional
    public void unlink(UUID userId, GitProvider provider) {
        User user = requireActiveUser(userId);
        GitProviderLink link = links.findByUserIdAndProviderAndDeletedAtIsNull(userId, provider)
                .orElseThrow(ApiException::providerNotLinked);
        link.softDelete();
        links.save(link);
        // DEC-GL-13 / DEC-GL-15: clear the mirror so GET /me does not lie.
        user.clearGithubUsername();
        // Do NOT touch first_login or guided_tour_completed.
        users.save(user);
    }

    /**
     * Releases every active link in the account-deactivation transaction (DEC-GL-17).
     * This accepts other live states and does not reopen onboarding.
     *
     * @param userId account whose active links are released
     */
    @Transactional
    public void unlinkAllActive(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::accessDenied);
        List<GitProviderLink> active = links.findByUserIdAndDeletedAtIsNull(userId);
        for (GitProviderLink link : active) {
            link.softDelete();
        }
        if (!active.isEmpty()) {
            links.saveAll(active);
            user.clearGithubUsername();
            users.save(user);
        }
    }

    /**
     * Returns the active provider links owned by an active user.
     * Subclasses overriding this query must preserve the active-account check and
     * exclude soft-deleted links.
     *
     * @param userId owner of the requested provider links
     * @return active provider-link views
     */
    @Transactional(readOnly = true)
    public List<GitProviderLinkView> listActive(UUID userId) {
        requireActiveUser(userId);
        return links.findByUserIdAndDeletedAtIsNull(userId).stream()
                .map(l -> new GitProviderLinkView(l.getProvider(), l.getUsername(), l.getCreatedAt()))
                .toList();
    }

    /**
     * DEC-GL-14. Called from link() and from completeOnboarding().
     * With GitHub linking live, first_login clears only when the tour is done AND
     * there is an active link. With it off, the tour alone is enough (DEC-GL-05).
     *
     * @param user account whose onboarding state may be closed
     */
    void closeOnboardingIfReady(User user) {
        // Already closed: unlink never reopens onboarding (DEC-GL-14), so a
        // re-link or a repeated tour confirmation is not news.
        if (!user.isFirstLogin() || !user.isGuidedTourCompleted()) {
            return;
        }
        if (githubLinkRequired && !hasActiveGitHubLink(user.getId())) {
            return;
        }
        user.clearFirstLogin();
        events.publish(topics.usersEvents(), user.getId().toString(), "PROFILE_COMPLETED", 1,
                "user", user.getId(),
                new ProfileCompletedPayload(user.getId().toString(), Instant.now().toString()));
    }

    /**
     * Distinguishes the two DEC-GL-06 conflicts detected by a unique-index race.
     *
     * @param e persistence exception raised by the conflicting insert
     * @return API exception identifying the violated provider-link constraint
     */
    private ApiException duplicateLink(DataIntegrityViolationException e) {
        String cause = e.getMostSpecificCause().getMessage();
        return cause != null && cause.contains(PROVIDER_ACCOUNT_INDEX)
                ? ApiException.providerAccountTaken()
                : ApiException.providerAlreadyLinked();
    }

    private boolean hasActiveGitHubLink(UUID userId) {
        return links.existsByUserIdAndProviderAndDeletedAtIsNull(userId, GitProvider.GITHUB);
    }

    private User requireActiveUser(UUID userId) {
        User user = users.findByIdAndDeletedAtIsNull(userId)
                .orElseThrow(ApiException::accessDenied);
        if (user.getAccountStatus() != AccountStatus.ACTIVE) {
            throw ApiException.accessDenied();
        }
        return user;
    }
}
