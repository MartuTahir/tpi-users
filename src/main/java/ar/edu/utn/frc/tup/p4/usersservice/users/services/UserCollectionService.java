package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.DirectoryQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.util.UUID;

/** Database-paged counterpart of the legacy user directory. */
@Service
public class UserCollectionService {
    /** Account repository. */
    private final UserRepository users;
    /** Validated additive collection settings. */
    private final PaginationProperties pagination;
    /** Opaque reference of an account, for public URLs. */
    private final PublicRefCodec publicRefs;
    /** Presigns the avatar read URL. */
    private final ProfileImageStorage images;

    /**
     * @param repository account repository
     * @param properties collection settings
     * @param publicRefCodec opaque reference of an account
     * @param imageStorage profile image storage
     */
    public UserCollectionService(UserRepository repository, PaginationProperties properties,
                                 PublicRefCodec publicRefCodec, ProfileImageStorage imageStorage) {
        this.users = repository;
        this.pagination = properties;
        this.publicRefs = publicRefCodec;
        this.images = imageStorage;
    }

    /**
     * Pages the visible directory. Overrides must retain role authorization.
     * @param actor caller identifier
     * @param parameters reviewed query input
     * @return existing public directory projection in a page envelope
     */
    @Transactional(readOnly = true)
    public CollectionPageResponse<UserListItemResponse> list(UUID actor, MultiValueMap<String, String> parameters) {
        User caller = users.findByIdAndDeletedAtIsNull(actor).orElseThrow(ApiException::accessDenied);
        DirectoryQuery query = DirectoryQuery.from(parameters, caller.getRole(), pagination.sizes());
        QueryPaging.preflight(query.page(), () -> users.count(query.predicate()));
        return CollectionPageResponse.from(users.findAll(query.predicate(), query.page()).map(this::project));
    }

    private UserListItemResponse project(User row) {
        return new UserListItemResponse(row.getId().toString(), publicRefs.encode(row.getId()),
                row.getFirstNames(), row.getLastNames(), row.getLegajo(),
                row.getEmail(), row.getRole(), row.getAccountStatus(), row.getCreatedAt(),
                images.readUrl(row.getAvatarRef()));
    }
}
