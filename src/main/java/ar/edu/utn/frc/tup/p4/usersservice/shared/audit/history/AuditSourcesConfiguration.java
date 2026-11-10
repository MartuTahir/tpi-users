package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import ar.edu.utn.frc.tup.p4.usersservice.auth.entities.ServiceClient;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.EmailWhitelist;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.GitProviderLink;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.LegalSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.PlatformSettings;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.StaffInvitation;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.WhitelistRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * The kinds of entity the audit log covers, one {@link AuditSource} each. A new
 * kind needs its history table, its entity and its two column lists in
 * {@link AuditSnapshots}, its tables in {@link AuditSortedReader}, and a bean here.
 */
@Configuration(proxyBeanMethods = false)
@SuppressWarnings("PMD.CommentSize")
class AuditSourcesConfiguration {

    @Bean
    AuditSource<UserAudit, User> userAuditSource(UserAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.USER, history, User.class, current,
                AuditSnapshots.USER_HISTORY, AuditSnapshots.USER_CURRENT,
                true);
    }

    @Bean
    AuditSource<EmailWhitelistAudit, EmailWhitelist> whitelistEntryAuditSource(
            EmailWhitelistAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.WHITELIST_ENTRY, history, EmailWhitelist.class, current,
                AuditSnapshots.WHITELIST_ENTRY_HISTORY, AuditSnapshots.WHITELIST_ENTRY_CURRENT,
                true);
    }

    @Bean
    AuditSource<WhitelistRequestAudit, WhitelistRequest> whitelistRequestAuditSource(
            WhitelistRequestAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.WHITELIST_REQUEST, history, WhitelistRequest.class, current,
                AuditSnapshots.WHITELIST_REQUEST_HISTORY, AuditSnapshots.WHITELIST_REQUEST_CURRENT,
                true);
    }

    @Bean
    AuditSource<ServiceClientAudit, ServiceClient> serviceClientAuditSource(
            ServiceClientAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.SERVICE_CLIENT, history, ServiceClient.class, current,
                AuditSnapshots.SERVICE_CLIENT_HISTORY, AuditSnapshots.SERVICE_CLIENT_CURRENT,
                false);
    }

    @Bean
    AuditSource<GitProviderLinkAudit, GitProviderLink> gitProviderLinkAuditSource(
            GitProviderLinkAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.GIT_PROVIDER_LINK, history, GitProviderLink.class, current,
                AuditSnapshots.GIT_PROVIDER_LINK_HISTORY, AuditSnapshots.GIT_PROVIDER_LINK_CURRENT,
                true);
    }

    @Bean
    AuditSource<PlatformSettingsAudit, PlatformSettings> platformSettingsAuditSource(
            PlatformSettingsAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.PLATFORM_SETTINGS, history, PlatformSettings.class, current,
                AuditSnapshots.PLATFORM_SETTINGS_HISTORY, AuditSnapshots.PLATFORM_SETTINGS_CURRENT,
                false);
    }

    @Bean
    AuditSource<LegalSettingsAudit, LegalSettings> legalSettingsAuditSource(
            LegalSettingsAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.LEGAL_SETTINGS, history, LegalSettings.class, current,
                AuditSnapshots.LEGAL_SETTINGS_HISTORY, AuditSnapshots.LEGAL_SETTINGS_CURRENT,
                false);
    }

    @Bean
    AuditSource<StaffInvitationAudit, StaffInvitation> staffInvitationAuditSource(
            StaffInvitationAuditRepository history, CurrentStateReader current) {
        return new AuditSource<>(AuditEntityType.STAFF_INVITATION, history, StaffInvitation.class, current,
                AuditSnapshots.STAFF_INVITATION_HISTORY, AuditSnapshots.STAFF_INVITATION_CURRENT,
                true);
    }
}
