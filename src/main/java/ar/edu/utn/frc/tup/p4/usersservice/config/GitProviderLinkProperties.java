package ar.edu.utn.frc.tup.p4.usersservice.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.Name;

/**
 * Git-link policy that is not specific to one provider. Whether a provider can
 * actually produce a link is read from {@code GitProviderClientRegistry}: its
 * adapters register under the same enabled + client-id condition the old
 * constructor flags evaluated.
 *
 * @param requireEmailMatch whether a STUDENT's GitHub email must match the account email (DEC-54)
 */
@ConfigurationProperties(prefix = "users.git-providers")
// The record javadoc exceeds the 6-line CommentSize cap on purpose: it explains DEC-54.
@SuppressWarnings("PMD.CommentSize")
public record GitProviderLinkProperties(@Name("require-email-match") boolean requireEmailMatch) { }
