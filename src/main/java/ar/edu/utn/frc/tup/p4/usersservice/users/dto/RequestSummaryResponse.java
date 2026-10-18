package ar.edu.utn.frc.tup.p4.usersservice.users.dto;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * @param totalElements total matching persisted requests
 * @param pending matching pending requests, including overdue ones
 * @param approved matching approved requests
 * @param rejected matching rejected requests
 * @param expired matching requests persisted as expired
 */
@SuppressWarnings("PMD.CommentSize")
public record RequestSummaryResponse(@JsonProperty("total_elements") long totalElements,
                                     long pending, long approved, long rejected, long expired) { }
