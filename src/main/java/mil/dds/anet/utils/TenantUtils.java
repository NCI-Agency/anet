package mil.dds.anet.utils;

import graphql.GraphQLContext;
import java.security.Principal;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import mil.dds.anet.beans.GenericRelatedObject;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithOwnerTenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.database.TenantDao;
import mil.dds.anet.views.AbstractAnetBean;
import mil.dds.anet.views.UuidFetcher;
import mil.dds.anet.ws.security.AccessTokenPrincipal;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * Resolves the acting tenant: the validated tenant on whose behalf a request creates records.
 *
 * <p>
 * The acting tenant is never taken from client input and never falls back to a default tenant:
 * <ul>
 * <li>an ANET administrator acts for the current tenant they selected, which must be active;</li>
 * <li>any other user acts for their membership tenant, which must be active;</li>
 * <li>an access token acts for its fixed tenant, which must be active;</li>
 * <li>services and imports must pass their explicitly configured tenant instead.</li>
 * </ul>
 */
public class TenantUtils {

  public static final String NO_ACTING_TENANT =
      "You are not a member of an active tenant, so you cannot create records";
  public static final String NO_ACTIVE_CURRENT_TENANT =
      "Your current tenant is not an active tenant, so you cannot create records";

  private TenantUtils() {}

  public static String getActingTenantUuid(GraphQLContext context) {
    return getActingTenantUuid(DaoUtils.getPrincipalFromContext(context));
  }

  public static String getActingTenantUuid(Principal principal) {
    if (principal instanceof Person user) {
      if (AuthUtils.isAdmin(user)) {
        return getActiveTenantUuid(user, user.getCurrentTenantUuid(), NO_ACTIVE_CURRENT_TENANT);
      }
      return getActiveTenantUuid(user, user.getTenantUuid(), NO_ACTING_TENANT);
    }
    if (principal instanceof AccessTokenPrincipal accessToken) {
      return getActiveTenantUuid(accessToken.accessToken().getTenantUuid(),
          "The tenant of this access token is not active");
    }
    throw new ResponseStatusException(HttpStatus.FORBIDDEN, NO_ACTING_TENANT);
  }

  /**
   * @return the acting tenant of the user, or null when they have none (no tenant, or not active)
   */
  public static String findActingTenantUuid(Person user) {
    try {
      return getActingTenantUuid(user);
    } catch (ResponseStatusException e) {
      return null;
    }
  }

  /**
   * The acting tenant is asked for with every record a request authorizes. The user of a request is
   * a copy made for that request, and remembers the tenant found active, so it is looked up only
   * once per request.
   */
  private static String getActiveTenantUuid(Person user, String tenantUuid, String errorMessage) {
    if (tenantUuid != null && tenantUuid.equals(user.getVerifiedActiveTenantUuid())) {
      return tenantUuid;
    }
    final String activeTenantUuid = getActiveTenantUuid(tenantUuid, errorMessage);
    user.setVerifiedActiveTenantUuid(activeTenantUuid);
    return activeTenantUuid;
  }

  /**
   * @return the UUID of the given tenant, after checking that it exists and is active
   */
  public static String getActiveTenantUuid(String tenantUuid, String errorMessage) {
    final Tenant tenant = tenantUuid == null ? null : tenantDao().getByUuid(tenantUuid);
    if (tenant == null || tenant.getStatus() != WithStatus.Status.ACTIVE) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, errorMessage);
    }
    return tenant.getUuid();
  }

  /**
   * @return the owning tenant of the given related object; a position derives its owner from its
   *         organization (D1)
   */
  public static String getOwnerTenantUuid(String relatedObjectType, String relatedObjectUuid) {
    final IdDataLoaderKey key = IdDataLoaderKey.valueOfTableName(relatedObjectType);
    if (key == null || relatedObjectUuid == null) {
      return null;
    }
    final GraphQLContext context = ApplicationContextProvider.getEngine().getContext();
    final AbstractAnetBean object =
        new UuidFetcher<AbstractAnetBean>().load(context, key, relatedObjectUuid).join();
    if (object instanceof WithOwnerTenant owned) {
      return owned.getOwnerTenantUuid();
    }
    if (object instanceof Position position) {
      return getOwnerTenantUuid(OrganizationDao.TABLE_NAME, position.getOrganizationUuid());
    }
    return null;
  }

  /**
   * Derive the owner of a new assessment: an instant assessment belongs to its report's tenant;
   * other assessments belong to the assessed entity's tenant at creation. The assessing user is the
   * author, not the ownership source.
   */
  public static String getOwnerTenantUuidForAssessment(List<GenericRelatedObject> relatedObjects) {
    if (relatedObjects != null) {
      final Optional<GenericRelatedObject> report = relatedObjects.stream()
          .filter(ro -> ReportDao.TABLE_NAME.equals(ro.getRelatedObjectType())).findFirst();
      final List<GenericRelatedObject> candidates =
          report.isPresent() ? List.of(report.get()) : relatedObjects;
      for (final GenericRelatedObject ro : candidates) {
        final String ownerTenantUuid =
            getOwnerTenantUuid(ro.getRelatedObjectType(), ro.getRelatedObjectUuid());
        if (ownerTenantUuid != null) {
          return ownerTenantUuid;
        }
      }
    }
    throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
        "Cannot determine the owning tenant of the assessed object");
  }

  private static TenantDao tenantDao() {
    return ApplicationContextProvider.getEngine().getTenantDao();
  }
}
