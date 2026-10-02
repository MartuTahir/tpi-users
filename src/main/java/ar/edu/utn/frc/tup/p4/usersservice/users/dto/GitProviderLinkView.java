package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import ar.edu.utn.frc.tup.p4.usersservice.users.enums.GitProvider;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.time.Instant;

public record GitProviderLinkView(GitProvider provider, String username,
                                  @JsonProperty("linked_at") Instant linkedAt) { }
