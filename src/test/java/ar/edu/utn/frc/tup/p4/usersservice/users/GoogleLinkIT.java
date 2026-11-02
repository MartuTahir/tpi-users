package ar.edu.utn.frc.tup.p4.usersservice.users;

import ar.edu.utn.frc.tup.p4.usersservice.AbstractIntegrationTest;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.OutboxRepository;
import ar.edu.utn.frc.tup.p4.usersservice.shared.events.entities.OutboxEvent;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ErrorTypes;
import ar.edu.utn.frc.tup.p4.usersservice.support.FakeGoogleVerifier;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.GoogleLinkResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.SecondaryEmailRequestResult;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.AccountStatus;
import ar.edu.utn.frc.tup.p4.usersservice.users.enums.Role;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.CredentialService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.GoogleLinkService;
import ar.edu.utn.frc.tup.p4.usersservice.users.services.SecondaryEmailService;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.URI;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Linking a Google account: the institutional code, the rules that stop a
 * request before any mail, the replacement and the unlink prompts of the backup
 * address, and the events.
 */
@Import(FakeGoogleVerifier.Config.class)
class GoogleLinkIT extends AbstractIntegrationTest {

    private static final String SUF = UUID.randomUUID().toString();
    private static final String LINK = "EMAIL_GOOGLE_LINK_CODE";
    private static final String CHANGE = "EMAIL_SECONDARY_EMAIL_CHANGE_CODE";
    private static final String PROOF = "EMAIL_SECONDARY_EMAIL_VERIFICATION";
    private static final String LINKED = "GOOGLE_ACCOUNT_LINKED";
    private static final String UNLINKED = "GOOGLE_ACCOUNT_UNLINKED";

    @Autowired GoogleLinkService google;
    @Autowired CredentialService credentials;
    @Autowired SecondaryEmailService secondary;
    @Autowired UserRepository users;
    @Autowired OutboxRepository outbox;
    @Autowired StringRedisTemplate redis;
    @Autowired JdbcTemplate jdbc;

    // ---- linking ---------------------------------------------------------------------------

    @Test
    void withoutABackupTheCorrectCodeStoresTheSubAndLeavesTheGmailVerifiedAsBackup() {
        User user = active("g-plain-" + SUF + "@utn.edu.ar");
        String gmail = gmail();
        String sub = sub();

        var response = google.request(user.getId(), credential(sub, gmail), false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
        JsonNode mail = payload(latest(user.getId(), LINK));
        assertThat(mail.get("to").asText()).isEqualTo(user.getEmail());
        assertThat(mail.get("variables").get("correo").asText()).isEqualTo(gmail);
        assertThat(mail.get("variables").get("code").asText()).hasSize(6);
        assertThat(fresh(user.getId()).getGoogleSub()).as("nothing is written before the code").isNull();

        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        User stored = fresh(user.getId());
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getGoogleEmail()).isEqualTo(gmail);
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(stored.isSecondaryEmailVerified()).isTrue();
        assertThat(count(user.getId(), PROOF)).as("Google already proved the mailbox").isZero();
        JsonNode event = payload(latest(user.getId(), LINKED));
        assertThat(event.get("google_sub").asText()).isEqualTo(sub);
        assertThat(event.get("email").asText()).isEqualTo(gmail);
        assertThat(event.path("replaced_secondary_email").isNull()
                || event.path("replaced_secondary_email").isMissingNode()).isTrue();
    }

    @Test
    void theMailCarriesTheGoogleAddressAndGoesOnlyToTheInstitutionalMailbox() {
        User user = active("g-mail-" + SUF + "@utn.edu.ar");
        String gmail = gmail();

        google.request(user.getId(), credential(sub(), gmail), false);

        List<OutboxEvent> mails = outbox.findAll().stream()
                .filter(event -> user.getId().equals(event.getAggregateId()))
                .filter(event -> event.getEventType().startsWith("EMAIL_"))
                .toList();
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).getEventType()).isEqualTo(LINK);
        assertThat(payload(mails.get(0)).get("to").asText()).isEqualTo(user.getEmail());
    }

    @Test
    void theSameGmailAlreadyStoredAsBackupIsNotDuplicatedAndStillNeedsTheCode() {
        String gmail = gmail();
        User user = verifiedBackup("g-same-" + SUF + "@utn.edu.ar", gmail);

        var response = google.request(user.getId(), credential(sub(), gmail), false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
        assertThat(count(user.getId(), LINK)).isEqualTo(1);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));
        User stored = fresh(user.getId());
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(stored.isGoogleLinked()).isTrue();
        JsonNode event = payload(latest(user.getId(), LINKED));
        assertThat(event.path("replaced_secondary_email").isNull()
                || event.path("replaced_secondary_email").isMissingNode()).isTrue();
    }

    @Test
    void anotherBackupWithoutAcceptingTheReplacementSendsNoCodeAndChangesNothing() {
        String previous = gmail();
        User user = verifiedBackup("g-norep-" + SUF + "@utn.edu.ar", previous);

        assertType(() -> google.request(user.getId(), credential(sub(), gmail()), false),
                ErrorTypes.REPLACEMENT_REQUIRED);

        assertThat(count(user.getId(), LINK)).isZero();
        assertThat(fresh(user.getId()).getSecondaryEmail()).isEqualTo(previous);
        assertThat(redis.opsForValue().get("google-link-intent:" + user.getId())).isNull();
    }

    @Test
    void acceptingTheReplacementAndTheRightCodeReleasesThePreviousAddress() {
        String previous = gmail();
        String gmail = gmail();
        User user = verifiedBackup("g-rep-" + SUF + "@utn.edu.ar", previous);

        google.request(user.getId(), credential(sub(), gmail), true);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        User stored = fresh(user.getId());
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(stored.getGoogleEmail()).isEqualTo(gmail);
        assertThat(stored.isSecondaryEmailVerified()).isTrue();
        assertThat(payload(latest(user.getId(), LINKED)).get("replaced_secondary_email").asText())
                .isEqualTo(previous);
    }

    @Test
    void aWrongCodeLinksNothingAndPublishesNoDomainEvent() {
        User user = active("g-wrong-" + SUF + "@utn.edu.ar");
        google.request(user.getId(), credential(sub(), gmail()), false);

        assertType(() -> google.confirm(user.getId(), "000000"), ErrorTypes.INVALID_CODE);

        assertThat(fresh(user.getId()).isGoogleLinked()).isFalse();
        assertThat(count(user.getId(), LINKED)).isZero();
    }

    @Test
    void aConfirmWithoutARequestAnswersInvalidCode() {
        User user = active("g-noreq-" + SUF + "@utn.edu.ar");

        assertType(() -> google.confirm(user.getId(), "123456"), ErrorTypes.INVALID_CODE);
        assertThat(fresh(user.getId()).isGoogleLinked()).isFalse();
    }

    @Test
    void aGoogleAccountOfAnotherActiveAccountIsRejected() {
        String sub = sub();
        User first = active("g-taken-a-" + SUF + "@utn.edu.ar");
        google.request(first.getId(), credential(sub, gmail()), false);
        google.confirm(first.getId(), codeOf(latest(first.getId(), LINK)));
        User second = active("g-taken-b-" + SUF + "@utn.edu.ar");

        assertType(() -> google.request(second.getId(), credential(sub, gmail()), false),
                ErrorTypes.GOOGLE_SUBJECT_TAKEN);
        assertThat(count(second.getId(), LINK)).isZero();
    }

    // ---- Google on the main e-mail ---------------------------------------------------------

    @Test
    void anAccountWhoseMainEmailIsGmailLinksThatSameGmailWithoutMakingItTheBackup() {
        String main = "main-" + SUF + "@gmail.com";
        User user = active(main);
        String sub = sub();

        var response = google.request(user.getId(), credential(sub, main), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getGoogleEmail()).isEqualTo(main);
        assertThat(stored.isGoogleOnMainEmail()).isTrue();
        assertThat(stored.getSecondaryEmail()).isNull();
        assertThat(payload(latest(user.getId(), LINK)).get("to").asText()).isEqualTo(main);
    }

    @Test
    void linkingTheMainGmailKeepsAnotherBackupAndAsksNoReplacement() {
        String main = "keep-" + SUF + "@gmail.com";
        String backup = gmail();
        User user = verifiedBackup(main, backup);

        google.request(user.getId(), credential(sub(), main), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.isGoogleOnMainEmail()).isTrue();
        assertThat(stored.getSecondaryEmail()).isEqualTo(backup);
        assertThat(stored.isSecondaryEmailVerified()).isTrue();
    }

    @Test
    void withGoogleOnTheMainGmailAnotherBackupIsStoredWithoutUnlinkingGoogleAndNeedsItsOwnProof() {
        String main = "indep-" + SUF + "@gmail.com";
        User user = active(main);
        google.request(user.getId(), credential(sub(), main), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));
        String backup = gmail();

        secondary.request(user.getId(), backup, false);
        secondary.confirm(user.getId(), backup, codeOf(latest(user.getId(), CHANGE)));

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.isGoogleLinked()).isTrue();
        assertThat(stored.getGoogleEmail()).isEqualTo(main);
        assertThat(stored.getSecondaryEmail()).isEqualTo(backup);
        assertThat(stored.isSecondaryEmailVerified()).isFalse();
        assertThat(count(user.getId(), UNLINKED)).isZero();
    }

    @Test
    void unlinkingGoogleFromTheMainGmailKeepsTheBackup() {
        String main = "unl-" + SUF + "@gmail.com";
        String backup = gmail();
        User user = verifiedBackup(main, backup);
        google.request(user.getId(), credential(sub(), main), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        google.unlink(user.getId());

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.isGoogleLinked()).isFalse();
        assertThat(stored.getSecondaryEmail()).isEqualTo(backup);
    }

    @Test
    void theDatabaseAcceptsAnIndependentBackupOnlyWhenGoogleIsTheMainEmail() {
        String main = "db-" + SUF + "@gmail.com";
        User onMain = active(main);
        User elsewhere = active("db-other-" + SUF + "@gmail.com");

        assertThat(jdbc.update(
                "update users set google_sub = ?, google_email = ?, secondary_email = ? where id = ?",
                sub(), main, gmail(), onMain.getId().toString())).isEqualTo(1);
        assertThatThrownBy(() -> jdbc.update(
                "update users set google_sub = ?, google_email = ?, secondary_email = ? where id = ?",
                sub(), gmail(), gmail(), elsewhere.getId().toString()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_users_google_mirror");
    }

    @Test
    void whenGoogleReportsAnotherAddressTheMainGmailAndTheBackupStayAsTheyAre() {
        String main = "follow-" + SUF + "@gmail.com";
        String backup = gmail();
        String sub = sub();
        User user = verifiedBackup(main, backup);
        google.request(user.getId(), credential(sub, main), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));

        credentials.followGoogleEmail(user.getId(), sub, gmail());

        User stored = users.findById(user.getId()).orElseThrow();
        assertThat(stored.getGoogleEmail()).isEqualTo(main);
        assertThat(stored.getSecondaryEmail()).isEqualTo(backup);
    }

    @Test
    void whenGoogleReportsTheMainAddressOfAnotherAccountNothingMoves() {
        String gmail = gmail();
        String sub = sub();
        User user = linked("follow-main-" + SUF + "@utn.edu.ar", sub, gmail);
        String colleague = active("follow-colleague-" + SUF + "@utn.edu.ar").getEmail();

        assertType(() -> credentials.followGoogleEmail(user.getId(), sub, colleague),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);

        User stored = fresh(user.getId());
        assertThat(stored.getGoogleEmail()).isEqualTo(gmail);
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
    }

    @Test
    void whenGoogleReportsAnotherAccountsBackupNothingMoves() {
        String gmail = gmail();
        String sub = sub();
        User user = linked("follow-backup-" + SUF + "@utn.edu.ar", sub, gmail);
        String foreign = gmail();
        verifiedBackup("follow-backup-owner-" + SUF + "@utn.edu.ar", foreign);

        assertType(() -> credentials.followGoogleEmail(user.getId(), sub, foreign),
                ErrorTypes.GOOGLE_EMAIL_UNUSABLE);

        assertThat(fresh(user.getId()).getGoogleEmail()).isEqualTo(gmail);
    }

    @Test
    void whenGoogleReportsAFreeInstitutionalAddressTheGoogleAndBackupAddressesFollowIt() {
        String sub = sub();
        User user = linked("follow-free-" + SUF + "@utn.edu.ar", sub, gmail());
        String next = "follow-free-next-" + SUF + "@frc.utn.edu.ar";

        credentials.followGoogleEmail(user.getId(), sub, next);

        User stored = fresh(user.getId());
        assertThat(stored.getGoogleEmail()).isEqualTo(next);
        assertThat(stored.getSecondaryEmail()).isEqualTo(next);
    }

    @Test
    void anInstitutionalAddressCanBeLinkedAsGoogle() {
        String main = "inst-" + SUF + "@utn.edu.ar";
        User user = active(main);

        var response = google.request(user.getId(), credential(sub(), main), false);

        assertThat(response.result()).isEqualTo(GoogleLinkResult.CODE_REQUIRED);
    }

    @Test
    void anotherAccountsBackupIsRejectedBeforeAnyMail() {
        User user = active("g-policy-" + SUF + "@utn.edu.ar");
        String foreign = gmail();
        verifiedBackup("g-policy-owner-" + SUF + "@utn.edu.ar", foreign);
        User pendingOwner = active("g-policy-pending-" + SUF + "@utn.edu.ar");
        String pending = gmail();
        secondary.request(pendingOwner.getId(), pending);
        secondary.confirm(pendingOwner.getId(), pending, codeOf(latest(pendingOwner.getId(), CHANGE)));
        long before = totalOutboxEvents();

        assertType(() -> google.request(user.getId(), credential(sub(), foreign), false),
                ErrorTypes.SECONDARY_EMAIL_TAKEN);
        assertType(() -> google.request(user.getId(), credential(sub(), pending), false),
                ErrorTypes.SECONDARY_EMAIL_TAKEN);
        assertThat(totalOutboxEvents()).isEqualTo(before);
    }

    @Test
    void aCredentialThatDoesNotVerifyIsRejected() {
        User user = active("g-bad-" + SUF + "@utn.edu.ar");

        assertType(() -> google.request(user.getId(), "not-a-google-token", false),
                ErrorTypes.INVALID_GOOGLE_CREDENTIAL);
        assertThat(count(user.getId(), LINK)).isZero();
    }

    @Test
    void anAccountThatCannotSignInYetGetsNoCode() {
        User user = active("g-pending-" + SUF + "@utn.edu.ar");
        user.forceStatusForTest(AccountStatus.PENDING_EMAIL);
        users.saveAndFlush(user);

        assertType(() -> google.request(user.getId(), credential(sub(), gmail()), false),
                ErrorTypes.PENDING_ACCOUNT);
        assertThat(count(user.getId(), LINK)).isZero();
    }

    @Test
    void anAccountThatAlreadyHasGoogleCannotLinkAnother() {
        User user = linked("g-twice-" + SUF + "@utn.edu.ar", sub(), gmail());
        long before = count(user.getId(), LINK);

        assertType(() -> google.request(user.getId(), credential(sub(), gmail()), false),
                ErrorTypes.GOOGLE_ALREADY_LINKED);
        assertThat(count(user.getId(), LINK)).isEqualTo(before);
    }

    @Test
    void whenAnotherAccountTakesTheSubBeforeTheCodeNothingIsSavedAndTheCodeCanBeReused() {
        String sub = sub();
        User first = active("g-race-a-" + SUF + "@utn.edu.ar");
        User second = active("g-race-b-" + SUF + "@utn.edu.ar");
        google.request(first.getId(), credential(sub, gmail()), false);
        String code = codeOf(latest(first.getId(), LINK));
        jdbc.update("update users set google_sub = ?, google_email = ? where id = ?",
                sub, gmail(), second.getId().toString());

        assertType(() -> google.confirm(first.getId(), code), ErrorTypes.GOOGLE_SUBJECT_TAKEN);
        assertThat(fresh(first.getId()).isGoogleLinked()).isFalse();

        jdbc.update("update users set google_sub = null, google_email = null where id = ?",
                second.getId().toString());
        google.confirm(first.getId(), code);
        assertThat(fresh(first.getId()).getGoogleSub()).isEqualTo(sub);
    }

    @Test
    void theGoogleLinkQuotaAnswersTooManyAttempts() {
        User user = active("g-quota-" + SUF + "@utn.edu.ar");
        for (int attempt = 0; attempt < 3; attempt++) {
            google.request(user.getId(), credential(sub(), gmail()), false);
        }

        assertType(() -> google.request(user.getId(), credential(sub(), gmail()), false),
                ErrorTypes.TOO_MANY_ATTEMPTS);
    }

    @Test
    void theLinkCodeAndTheBackupChangeCodeLiveSeparatelyAndDoNotOverwriteEachOther() {
        User user = active("g-codes-" + SUF + "@utn.edu.ar");
        secondary.request(user.getId(), gmail());
        String backupCode = redis.opsForValue().get("secondary-change:" + user.getId());

        google.request(user.getId(), credential(sub(), gmail()), false);

        assertThat(redis.opsForValue().get("secondary-change:" + user.getId())).isEqualTo(backupCode);
        assertThat(redis.opsForValue().get("google-link-code:" + user.getId())).isNotEqualTo(backupCode);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));
        assertThat(redis.opsForValue().get("secondary-change:" + user.getId()))
                .as("linking does not spend the backup code").isEqualTo(backupCode);
    }

    // ---- unlinking -------------------------------------------------------------------------

    @Test
    void unlinkingPublishesTheEventWithTheGmailThatLeavesAndKeepsTheBackup() {
        String gmail = gmail();
        String sub = sub();
        User user = linked("g-unlink-" + SUF + "@utn.edu.ar", sub, gmail);

        google.unlink(user.getId());

        User stored = fresh(user.getId());
        assertThat(stored.isGoogleLinked()).isFalse();
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(stored.isSecondaryEmailVerified()).isTrue();
        JsonNode event = payload(latest(user.getId(), UNLINKED));
        assertThat(event.get("google_sub").asText()).isEqualTo(sub);
        assertThat(event.get("email").asText()).isEqualTo(gmail);
    }

    @Test
    void unlinkingWithoutALinkAnswersNotFound() {
        User user = active("g-nolink-" + SUF + "@utn.edu.ar");

        assertThatThrownBy(() -> google.unlink(user.getId()))
                .isInstanceOf(ApiException.class)
                .satisfies(error -> {
                    assertThat(((ApiException) error).getType()).isEqualTo(ErrorTypes.GOOGLE_NOT_LINKED);
                    assertThat(((ApiException) error).getStatus().value()).isEqualTo(404);
                });
        assertThat(count(user.getId(), UNLINKED)).isZero();
    }

    @Test
    void afterUnlinkingTheBackupCanBeReplacedOrRemovedThroughTheNormalFlow() {
        String gmail = gmail();
        User user = linked("g-after-" + SUF + "@utn.edu.ar", sub(), gmail);
        google.unlink(user.getId());
        String other = gmail();

        var response = secondary.request(user.getId(), other);

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.CODE_REQUIRED);
        secondary.confirm(user.getId(), other, codeOf(latest(user.getId(), CHANGE)));
        assertThat(fresh(user.getId()).getSecondaryEmail()).isEqualTo(other);
        secondary.remove(user.getId());
        assertThat(fresh(user.getId()).getSecondaryEmail()).isNull();
    }

    // ---- the backup address while Google is linked -----------------------------------------

    @Test
    void removingTheBackupKeepsTheSubAndEmptiesTheBackup() {
        String sub = sub();
        User user = linked("g-remove-" + SUF + "@utn.edu.ar", sub, gmail());

        secondary.remove(user.getId());

        User stored = fresh(user.getId());
        assertThat(stored.getSecondaryEmail()).isNull();
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(count(user.getId(), UNLINKED)).isZero();
    }

    @Test
    void loadingTheSameGoogleAddressAgainVerifiesItWithoutUnlinkingOrAProofLink() {
        String gmail = gmail();
        String sub = sub();
        User user = linked("g-readd-" + SUF + "@utn.edu.ar", sub, gmail);
        secondary.remove(user.getId());
        long proofsBefore = count(user.getId(), PROOF);

        var response = secondary.request(user.getId(), gmail, true);

        assertThat(response.result()).isEqualTo(SecondaryEmailRequestResult.CODE_REQUIRED);
        secondary.confirm(user.getId(), gmail, codeOf(latest(user.getId(), CHANGE)));
        User stored = fresh(user.getId());
        assertThat(stored.getGoogleSub()).isEqualTo(sub);
        assertThat(stored.getSecondaryEmail()).isEqualTo(gmail);
        assertThat(stored.isSecondaryEmailVerified()).isTrue();
        assertThat(count(user.getId(), PROOF)).isEqualTo(proofsBefore);
        assertThat(count(user.getId(), UNLINKED)).isZero();
    }

    @Test
    void replacingTheBackupWithoutAcceptingTheUnlinkSendsNoCode() {
        User user = linked("g-nounlink-" + SUF + "@utn.edu.ar", sub(), gmail());
        long before = count(user.getId(), CHANGE);

        assertType(() -> secondary.request(user.getId(), gmail()), ErrorTypes.GOOGLE_UNLINK_REQUIRED);

        assertThat(count(user.getId(), CHANGE)).isEqualTo(before);
        assertThat(fresh(user.getId()).isGoogleLinked()).isTrue();
    }

    @Test
    void acceptingTheUnlinkAndTheRightCodeUnlinksGoogleAndLeavesTheNewAddressUnverified() {
        String oldGmail = gmail();
        String sub = sub();
        User user = linked("g-accept-" + SUF + "@utn.edu.ar", sub, oldGmail);
        String other = gmail();

        secondary.request(user.getId(), other, true);
        secondary.confirm(user.getId(), other, codeOf(latest(user.getId(), CHANGE)));

        User stored = fresh(user.getId());
        assertThat(stored.isGoogleLinked()).isFalse();
        assertThat(stored.getSecondaryEmail()).isEqualTo(other);
        assertThat(stored.isSecondaryEmailVerified()).isFalse();
        JsonNode event = payload(latest(user.getId(), UNLINKED));
        assertThat(event.get("google_sub").asText()).isEqualTo(sub);
        assertThat(event.get("email").asText()).isEqualTo(oldGmail);
        assertThat(payload(latest(user.getId(), PROOF)).get("to").asText()).isEqualTo(other);
    }

    @Test
    void aWrongCodeOrNotConfirmingKeepsGoogleLinked() {
        String sub = sub();
        User user = linked("g-keep-" + SUF + "@utn.edu.ar", sub, gmail());
        String other = gmail();
        secondary.request(user.getId(), other, true);

        assertType(() -> secondary.confirm(user.getId(), other, "000000"), ErrorTypes.INVALID_CODE);

        assertThat(fresh(user.getId()).getGoogleSub()).isEqualTo(sub);
        assertThat(count(user.getId(), UNLINKED)).isZero();
    }

    @Test
    void theUnlinkFlagIsOnlyTrueForAnAddressThatIsNotGoogles() {
        String gmail = gmail();
        User user = linked("g-flag-" + SUF + "@utn.edu.ar", sub(), gmail);
        secondary.remove(user.getId());
        secondary.request(user.getId(), gmail, true);

        assertThat(redis.opsForValue().get("secondary-intent:" + user.getId())).contains("\"unlinkGoogle\":false");
    }

    // ---- the database ----------------------------------------------------------------------

    @Test
    void theDatabaseRejectsAGoogleAddressThatIsNotTheBackupAddress() {
        User user = active("g-check-" + SUF + "@utn.edu.ar");

        assertThatThrownBy(() -> jdbc.update(
                "update users set google_sub = ?, google_email = ?, secondary_email = ? where id = ?",
                sub(), gmail(), gmail(), user.getId().toString()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_users_google_mirror");
        assertThatThrownBy(() -> jdbc.update("update users set google_sub = ? where id = ?",
                sub(), user.getId().toString()))
                .isInstanceOf(DataAccessException.class)
                .hasMessageContaining("chk_users_google_pair");
    }

    @Test
    void theSubIsUniqueAmongActiveAccountsAndIsReleasedWhenTheAccountIsDeactivated() {
        String sub = sub();
        User first = linked("g-uniq-a-" + SUF + "@utn.edu.ar", sub, gmail());
        User second = active("g-uniq-b-" + SUF + "@utn.edu.ar");

        assertThatThrownBy(() -> jdbc.update("update users set google_sub = ?, google_email = ? where id = ?",
                sub, gmail(), second.getId().toString()))
                .isInstanceOf(DataIntegrityViolationException.class);

        User toDeactivate = fresh(first.getId());
        toDeactivate.deactivate();
        users.saveAndFlush(toDeactivate);

        google.request(second.getId(), credential(sub, gmail()), false);
        google.confirm(second.getId(), codeOf(latest(second.getId(), LINK)));
        assertThat(fresh(second.getId()).getGoogleSub()).isEqualTo(sub);
    }

    // ---- helpers ---------------------------------------------------------------------------

    private User linked(String email, String sub, String gmail) {
        User user = active(email);
        google.request(user.getId(), credential(sub, gmail), false);
        google.confirm(user.getId(), codeOf(latest(user.getId(), LINK)));
        return fresh(user.getId());
    }

    private User verifiedBackup(String email, String address) {
        User user = active(email);
        user.replaceSecondaryEmail(address);
        user.markSecondaryEmailVerified();
        return users.saveAndFlush(user);
    }

    private User active(String email) {
        User user = User.create("Ana", "Perez", email, "hash", Role.STUDENT, "v1");
        user.forceStatusForTest(AccountStatus.ACTIVE);
        return users.saveAndFlush(user);
    }

    private User fresh(UUID id) {
        return users.findById(id).orElseThrow();
    }

    private static String gmail() {
        return "box-" + UUID.randomUUID() + "@gmail.com";
    }

    private static String sub() {
        return "sub-" + UUID.randomUUID();
    }

    private static String credential(String sub, String email) {
        return FakeGoogleVerifier.credential(sub, email);
    }

    private OutboxEvent latest(UUID userId, String eventType) {
        List<OutboxEvent> matches = outbox.findAll().stream()
                .filter(event -> userId.equals(event.getAggregateId()))
                .filter(event -> eventType.equals(event.getEventType()))
                .sorted(Comparator.comparing(OutboxEvent::getCreatedAt)
                        .thenComparing(OutboxEvent::getOutboxId))
                .toList();
        assertThat(matches).isNotEmpty();
        return matches.get(matches.size() - 1);
    }

    private long count(UUID userId, String eventType) {
        return outbox.findAll().stream()
                .filter(event -> userId.equals(event.getAggregateId()))
                .filter(event -> eventType.equals(event.getEventType()))
                .count();
    }

    private JsonNode payload(OutboxEvent event) {
        return outboxPayload(event);
    }

    private String codeOf(OutboxEvent event) {
        return payload(event).get("variables").get("code").asText();
    }

    private void assertType(Runnable call, URI type) {
        assertThatThrownBy(call::run)
                .isInstanceOf(ApiException.class)
                .extracting(error -> ((ApiException) error).getType())
                .isEqualTo(type);
    }
}
