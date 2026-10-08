package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.BitbucketProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.GitProviderProperties;
import ar.edu.utn.frc.tup.p4.usersservice.config.KafkaTopicsProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.AccountEventPublisher;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.ProfileCompletedPayload;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitProviderLinkView;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GitAuthorResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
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
import java.util.Locale;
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
    /** Whether onboarding requires at least one active provider link. */
    private final boolean providerLinkRequired;
    /** DEC-52: whether a STUDENT's GitHub e-mail must match the account e-mail. */
    private final boolean requireEmailMatch;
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
     * @param bitbucketEnabled configured Bitbucket feature flag
     * @param requireEmailMatch whether the GitHub e-mail must match the account e-mail
     */
    public GitProviderLinkService(GitProviderLinkRepository linkRepository,
                                  UserRepository userRepository,
                                  GitProviderClientRegistry registry,
                                  AccountEventPublisher accountEventPublisher,
                                  KafkaTopicsProperties kafkaTopicsProperties,
                                  @Value("#{" + GitProviderProperties.ACTIVE_CONDITION + "}")
                                  boolean githubEnabled,
                                  @Value("#{" + BitbucketProviderProperties.ACTIVE_CONDITION + "}")
                                  boolean bitbucketEnabled,
                                  @Value("${users.git-providers.require-email-match:true}")
                                  boolean requireEmailMatch) {
        this.links = linkRepository;
        this.users = userRepository;
        this.events = accountEventPublisher;
        this.topics = kafkaTopicsProperties;
        this.requireEmailMatch = requireEmailMatch;
        // DEC-BB-12: a link is required only while some provider can actually
        // produce one. With both off, the tour alone closes onboarding.
        boolean githubLive = githubEnabled && registry.supports(GitProvider.GITHUB);
        boolean bitbucketLive = bitbucketEnabled && registry.supports(GitProvider.BITBUCKET);
        this.providerLinkRequired = githubLive || bitbucketLive;
    }

    /**
     * Creates an active provider link and updates onboarding state when applicable.
     * This operation is not idempotent: an existing provider link fails (DEC-GL-06).
     * A STUDENT's GitHub account must carry the account e-mail as its verified
     * primary address, or the link fails (DEC-52) and is not stored.
     *
     * @param userId user receiving the provider link
     * @param provider provider being linked
     * @param identity verified identity returned by the provider
     */
    @Transactional
    public void link(UUID userId, GitProvider provider, GitProviderIdentity identity) {
        User user = requireActiveUser(userId);

        // GitHub usernames follow GitHub's own rules and require captured
        // primary verified email. Bitbucket nicknames do not (DEC-BB-02), but
        // still need a uuid, display name and confirmed email (DEC-BB-13).
        if (provider == GitProvider.GITHUB) {
            if (!User.isValidGithubUsername(identity.username())) {
                throw ApiException.providerInvalidIdentity();
            }
            if (isBlank(identity.authorEmail())) {
                throw ApiException.githubEmailUnavailable();
            }
        } else if (isBlank(identity.externalUserId()) || isBlank(identity.username())
                || !GitProviderLink.usernameFits(identity.username())
                || isBlank(identity.authorEmail())) {
            throw ApiException.providerInvalidIdentity();
        }

        // DEC-20 rule 5: check-then-act under FOR UPDATE; UNIQUE keys are the second line.
        if (links.findByUserIdAndProviderAndDeletedAtIsNull(userId, provider).isPresent()) {
            throw ApiException.providerAlreadyLinked(provider);
        }
        if (links.findByProviderAndExternalUserIdAndDeletedAtIsNull(provider, identity.externalUserId())
                .isPresent()) {
            // Before the e-mail check: when the provider account already
            // belongs to someone else, "fix your GitHub e-mail" would mislead.
            throw ApiException.providerAccountTaken(provider);
        }
        assertEmailMatches(user, provider, identity);

        try {
            links.saveAndFlush(GitProviderLink.create(
                    userId, provider, identity.externalUserId(), identity.username(), identity.authorEmail()));
        } catch (DataIntegrityViolationException e) {
            // A concurrent callback slipped in between the checks above and
            // this insert. The UNIQUE keys caught it, but the generic handler
            // would answer `duplicate-email` on a git-link endpoint.
            throw duplicateLink(e, provider);
        }

        // DEC-BB-05: only a GitHub link writes users.github_username.
        if (provider == GitProvider.GITHUB) {
            user.mirrorGithubUsername(identity.username());
        }
        closeOnboardingIfReady(user);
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
        // DEC-BB-05: a Bitbucket unlink must not clear users.github_username.
        // Do NOT touch first_login or guided_tour_completed.
        if (provider == GitProvider.GITHUB) {
            user.clearGithubUsername();
            users.save(user);
        }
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
        boolean releasedGithub = false;
        for (GitProviderLink link : active) {
            if (link.getProvider() == GitProvider.GITHUB) {
                releasedGithub = true;
            }
            link.softDelete();
        }
        if (!active.isEmpty()) {
            links.saveAll(active);
            if (releasedGithub) {
                user.clearGithubUsername();
                users.save(user);
            }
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
     * Returns only the active GitHub author identity for an active account.
     *
     * @param userId owner of the requested GitHub author identity
     * @return author projection; fields are null when no active GitHub link exists
     */
    @Transactional(readOnly = true)
    public GitAuthorResponse gitAuthor(UUID userId) {
        requireActiveUser(userId);
        return links.findFirstByUserIdAndProviderAndDeletedAtIsNull(userId, GitProvider.GITHUB)
                .map(link -> new GitAuthorResponse(userId.toString(), link.getUsername(), link.getAuthorEmail()))
                .orElseGet(() -> new GitAuthorResponse(userId.toString(), null, null));
    }

    /**
     * DEC-BB-12. Called from link() and from completeOnboarding().
     * While any provider is actually available, first_login clears only when the
     * tour is done AND there is at least one active link, GitHub or Bitbucket.
     * With both providers off, the tour alone is enough.
     *
     * @param user account whose onboarding state may be closed
     */
    void closeOnboardingIfReady(User user) {
        // Already closed: unlink never reopens onboarding, so a re-link or a
        // repeated tour confirmation is not news.
        if (!user.isFirstLogin() || !user.isGuidedTourCompleted()) {
            return;
        }
        if (providerLinkRequired && !hasActiveLink(user.getId())) {
            return;
        }
        user.clearFirstLogin();
        events.publish(topics.usersEvents(), user.getId().toString(), "PROFILE_COMPLETED", 1,
                "user", user.getId(),
                new ProfileCompletedPayload(user.getId().toString(), Instant.now().toString()));
    }

    /**
     * DEC-52: a STUDENT's GitHub account must prove it belongs to the person
     * who is linking it, by carrying the platform account e-mail as its
     * primary verified address. Trim and case are normalized before the
     * comparison; anything else (aliases, dots, plus tags) stays literal.
     * Non-STUDENT accounts and existing links are out of scope, and the rule
     * is disabled with {@code users.git-providers.require-email-match=false}.
     *
     * @param user account performing the link
     * @param provider provider being linked
     * @param identity provider identity with its verified e-mail
     */
    private void assertEmailMatches(User user, GitProvider provider, GitProviderIdentity identity) {
        if (provider != GitProvider.GITHUB || !requireEmailMatch
                || user.getRole() != Role.STUDENT) {
            return;
        }
        if (!normalizeEmail(user.getEmail()).equals(normalizeEmail(identity.authorEmail()))) {
            throw ApiException.emailMismatch(provider, identity.username(),
                    identity.authorEmail(), user.getEmail());
        }
    }

    private static String normalizeEmail(String email) {
        return email == null ? "" : email.strip().toLowerCase(Locale.ROOT);
    }

    /**
     * Distinguishes the two DEC-GL-06 conflicts detected by a unique-index race.
     *
     * @param e persistence exception raised by the conflicting insert
     * @param provider provider whose link raced
     * @return API exception identifying the violated provider-link constraint
     */
    private ApiException duplicateLink(DataIntegrityViolationException e, GitProvider provider) {
        String cause = e.getMostSpecificCause().getMessage();
        return cause != null && cause.contains(PROVIDER_ACCOUNT_INDEX)
                ? ApiException.providerAccountTaken(provider)
                : ApiException.providerAlreadyLinked(provider);
    }

    private boolean hasActiveLink(UUID userId) {
        return !links.findByUserIdAndDeletedAtIsNull(userId).isEmpty();
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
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
