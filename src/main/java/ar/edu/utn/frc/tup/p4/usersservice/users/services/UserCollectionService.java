package ar.edu.utn.frc.tup.p4.usersservice.users.services;

import ar.edu.utn.frc.tup.p4.usersservice.config.PaginationProperties;
import ar.edu.utn.frc.tup.p4.usersservice.shared.web.ApiException;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.CollectionPageResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.dto.UserListItemResponse;
import ar.edu.utn.frc.tup.p4.usersservice.users.entities.User;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.ActorPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.EffectivePermissionService;
import ar.edu.utn.frc.tup.p4.usersservice.users.permissions.UsersPermissions;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.DirectoryQuery;
import ar.edu.utn.frc.tup.p4.usersservice.users.queries.QueryPaging;
import ar.edu.utn.frc.tup.p4.usersservice.users.repositories.UserRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.MultiValueMap;

import java.util.UUID;
import java.util.Objects;

/** Database-paged counterpart of the legacy user directory. */
@Service
@SuppressWarnings("PMD.CommentSize")
public class UserCollectionService {
    /** Account repository. */
    private final UserRepository users;
    /** Validated additive collection settings. */
    private final PaginationProperties pagination;
    /** Effective permission source used by endpoint authorization and role visibility. */
    private final ActorPermissions permissions;
    /** Opaque reference of an account, for public URLs. */
    private final PublicRefCodec publicRefs;
    /** Presigns the avatar read URL. */
    private final ProfileImageStorage images;

    /**
     * @param repository account repository
     * @param properties collection settings
     * @param actorPermissions effective account permissions
     * @param publicRefCodec opaque reference of an account
     * @param imageStorage profile image storage
     */
    public UserCollectionService(UserRepository repository, PaginationProperties properties,
                                 ActorPermissions actorPermissions, PublicRefCodec publicRefCodec,
                                 ProfileImageStorage imageStorage) {
        this.users = repository;
        this.pagination = properties;
        this.permissions = actorPermissions;
        this.publicRefs = publicRefCodec;
        this.images = imageStorage;
    }

    /**
     * Pages the directory using the actor's persisted organization.
     * @param actor caller identifier
     * @param parameters reviewed query input
     * @return existing public directory projection in a page envelope
     */
    @Transactional(readOnly = true)
    public CollectionPageResponse<UserListItemResponse> list(UUID actor,
                                                              MultiValueMap<String, String> parameters) {
        var effective = permissions.requireAnySnapshot(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ);
        return list(effective.organizationId(), parameters, effective);
    }

    /**
     * Pages the directory in the trusted gateway organization scope.
     * @param actor caller identifier
     * @param organizationId trusted gateway organization scope
     * @param parameters reviewed query input
     * @return existing public directory projection in a page envelope
     */
    @Transactional(readOnly = true)
    public CollectionPageResponse<UserListItemResponse> list(UUID actor, UUID organizationId,
                                                              MultiValueMap<String, String> parameters) {
        var effective = permissions.requireAnySnapshot(actor, UsersPermissions.USERS_READ,
                UsersPermissions.DIRECTORY_READ);
        return list(organizationId, parameters, effective);
    }

    private CollectionPageResponse<UserListItemResponse> list(UUID organizationId,
                                                               MultiValueMap<String, String> parameters,
                                                               EffectivePermissionService.Snapshot effective) {
        if (!Objects.equals(effective.organizationId(), organizationId)) {
            throw ApiException.routeNotFound();
        }
        DirectoryQuery query = DirectoryQuery.from(parameters, organizationId,
                readsEveryRole(effective), pagination.sizes());
        QueryPaging.preflight(query.page(), () -> users.count(query.predicate()));
        return CollectionPageResponse.from(users.findAll(query.predicate(), query.page()).map(this::project));
    }

    /**
     * Only the full account reader that also manages every role sees every role; the others see the staff.
     * @param effective permissions currently granted to the caller
     * @return {@code true} when the caller can see every role
     */
    private static boolean readsEveryRole(EffectivePermissionService.Snapshot effective) {
        return effective.permissions().contains(UsersPermissions.USERS_READ)
                && effective.permissions().contains(UsersPermissions.USERS_CREATE);
    }

    // PMD 7.7 does not see the method-reference usage (this::x / X::x).
    @SuppressWarnings("PMD.UnusedPrivateMethod")
    private UserListItemResponse project(User row) {
        return UserListRows.of(row, publicRefs, images);
    }
}
