package ar.edu.utn.frc.tup.p4.usersservice.shared.audit.history;

import java.util.List;

/**
 * A page of the audit log, in the order the search asked for.
 *
 * @param items the entries of the requested page
 * @param page  zero-based page index
 * @param size  requested page size
 * @param total number of entries matching the filters, across every page
 */
public record AuditPageResponse(List<AuditEntryResponse> items, int page, int size, long total) { }
