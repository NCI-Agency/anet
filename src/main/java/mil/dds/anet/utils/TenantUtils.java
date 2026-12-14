package mil.dds.anet.utils;

import graphql.GraphQLContext;
import java.security.Principal;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.beans.GenericRelatedObject;
import mil.dds.anet.beans.Location;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithOwnerTenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PositionDao;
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
 * <li>a platform administrator acts for the current tenant they selected, which must be
 * active;</li>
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

  public static final String APPROVER_OUTSIDE_TENANT =
      "Approver positions must belong to the tenant of the approval workflow";
  public static final String BINDING_OUTSIDE_TENANT =
      "Administrative and responsible positions must belong to the tenant of the object they"
          + " administer";
  public static final String ADMIN_ORG_OUTSIDE_TENANT =
      "The administrative organization must belong to the tenant of the event (series)";
  public static final String DEFAULT_APPROVAL_OUTSIDE_TENANT =
      "The default approval organization must be an organization of the tenant";
  public static final String ADVISOR_OUTSIDE_TENANT =
      "The primary advisor's position for this report must be in an organization of the report's"
          + " tenant";
  public static final String ATTACHMENT_OUTSIDE_TENANT =
      "An attachment can only be linked to, or be the avatar of, records of its own tenant";
  public static final String MEMBER_CANNOT_CHANGE_TENANT =
      "This user already belongs to a tenant; only a platform administrator can move them to"
          + " another tenant";
  public static final String MOVE_MEMBER_EXPLICITLY =
      "This user already belongs to a tenant; use \"Move to another tenant\" instead";
  public static final String NO_ACCESS_REQUEST =
      "This person has not requested to join this tenant";
  public static final String MEMBERSHIP_MOVE_NEEDS_ACKNOWLEDGEMENT =
      "Joining this tenant moves or unlinks attachments of this person;"
          + " approve their access request to review and acknowledge this";
  public static final String AUTHORIZED_MEMBER_OUTSIDE_TENANT =
      "Sensitive information can only be shared with communities, people, positions and"
          + " organizations of the report's tenant";
  public static final String MERGE_ACROSS_TENANTS =
      "Only records owned by the same tenant can be merged";
  public static final String MERGE_KEEPS_UNASSIGNED =
      "One of these people doesn't belong to a tenant yet; keep the person who does";
  public static final String CONTACT_OF_OTHER_TENANT =
      "A contact can only become a user of the tenant that owns them";
  public static final String POSITION_OUTSIDE_MEMBERSHIP =
      "A user's primary position must be in an organization of the tenant they are a member of";

  private TenantUtils() {}

  public static String getActingTenantUuid(GraphQLContext context) {
    return getActingTenantUuid(DaoUtils.getPrincipalFromContext(context));
  }

  public static String getActingTenantUuid(Principal principal) {
    if (principal instanceof Person user) {
      if (AuthUtils.isPlatformAdmin(user)) {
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
  public static String findActingTenantUuid(Principal principal) {
    try {
      return getActingTenantUuid(principal);
    } catch (ResponseStatusException e) {
      return null;
    }
  }

  /**
   * TP-20: an attachment is accessible to its owning tenant; to every tenant when it is public; and
   * to whoever can read a record it is linked to. Other permission checks still apply.
   *
   * @return whether the principal can see the attachment and its content
   */
  public static boolean canAccessAttachment(Principal principal, Attachment attachment) {
    if (attachment == null) {
      return false;
    }
    if (principal instanceof Person user && Person.isSystemUser(user)
        || Boolean.TRUE.equals(attachment.getIsPublic())) {
      return true;
    }
    final String actingTenantUuid = findActingTenantUuid(principal);
    if (actingTenantUuid != null && actingTenantUuid.equals(attachment.getOwnerTenantUuid())) {
      return true;
    }
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    return attachment.loadAttachmentRelatedObjects(engine.getContext()).join().stream()
        .anyMatch(aro -> canReadRelatedObject(principal, aro));
  }

  private static boolean canReadRelatedObject(Principal principal,
      GenericRelatedObject relatedObject) {
    // Of the records attachments can be linked to, only reports restrict who can read them
    if (ReportDao.TABLE_NAME.equals(relatedObject.getRelatedObjectType())) {
      return ApplicationContextProvider.getEngine().getReportDao()
          .getByUuid(relatedObject.getRelatedObjectUuid(), principal) != null;
    }
    return true;
  }

  /**
   * TP-11: an attachment and every record it is linked to, or is the avatar of, have the same
   * owner.
   */
  public static void assertAttachmentInTenant(String attachmentOwnerTenantUuid,
      String relatedObjectType, String relatedObjectUuid) {
    if (attachmentOwnerTenantUuid == null || !attachmentOwnerTenantUuid
        .equals(getOwnerTenantUuid(relatedObjectType, relatedObjectUuid))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, ATTACHMENT_OUTSIDE_TENANT);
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
   * History is visible to platform administrators, and otherwise only when it was recorded for the
   * tenant the user acts for or for an ownerless entity.
   *
   * @return whether the user may read the audit trail entry
   */
  public static boolean canReadHistory(Person user, AuditTrail auditTrail) {
    if (auditTrail == null || AuthUtils.isPlatformAdmin(user)
        || auditTrail.getOwnerTenantUuid() == null) {
      return true;
    }
    return auditTrail.getOwnerTenantUuid().equals(findActingTenantUuid(user));
  }

  /**
   * @return the tenant the person is a member of (active or not), or null when they have none
   */
  public static String getMembershipTenantUuid(String personUuid) {
    if (personUuid == null) {
      return null;
    }
    final Person person =
        ApplicationContextProvider.getEngine().getPersonDao().getByUuid(personUuid);
    return person == null ? null : person.getTenantUuid();
  }

  /**
   * Authority-bearing bindings (administrative, responsible and approver positions, administrative
   * organizations) must stay within the tenant of the object they are bound to (TP-16, TP-21,
   * TP-27, TP-30).
   *
   * @throws ResponseStatusException (400) when one of the related objects belongs to another tenant
   */
  public static void assertSameTenant(String ownerTenantUuid, String relatedObjectType,
      Collection<? extends AbstractAnetBean> relatedObjects, String message) {
    if (relatedObjects == null) {
      return;
    }
    for (final AbstractAnetBean relatedObject : relatedObjects) {
      assertSameTenant(ownerTenantUuid, relatedObjectType, DaoUtils.getUuid(relatedObject),
          message);
    }
  }

  public static void assertSameTenant(String ownerTenantUuid, String relatedObjectType,
      String relatedObjectUuid, String message) {
    if (relatedObjectUuid != null && !Objects.equals(ownerTenantUuid,
        getOwnerTenantUuid(relatedObjectType, relatedObjectUuid))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
  }

  /**
   * TP-39: only records with the same persisted owner can be merged; callers pass the records as
   * stored, never the merge input.
   *
   * @throws ResponseStatusException (400) when the owners differ
   */
  public static void assertSameOwner(WithOwnerTenant winner, WithOwnerTenant loser) {
    if (winner != null && loser != null) {
      assertSameOwner(winner.getOwnerTenantUuid(), loser.getOwnerTenantUuid());
    }
  }

  public static void assertSameOwner(String winnerOwnerTenantUuid, String loserOwnerTenantUuid) {
    if (!Objects.equals(winnerOwnerTenantUuid, loserOwnerTenantUuid)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, MERGE_ACROSS_TENANTS);
    }
  }

  /**
   * Every approver position of an approval workflow must belong to the workflow's tenant, which is
   * the tenant of the organization, objective or location the workflow is bound to (TP-16, TP-21).
   */
  public static void assertApproversInTenant(String ownerTenantUuid, List<ApprovalStep> steps) {
    if (steps == null) {
      return;
    }
    for (final ApprovalStep step : steps) {
      assertSameTenant(ownerTenantUuid, PositionDao.TABLE_NAME, step.getApprovers(),
          APPROVER_OUTSIDE_TENANT);
    }
  }

  /**
   * @return the tenant of the organization, objective or location an approval step belongs to, or
   *         null when it cannot be determined; read directly, not through the data loaders, so it
   *         can be used within an asynchronous approval check
   */
  public static String getApprovalStepOwnerTenantUuid(ApprovalStep step) {
    final String relatedObjectUuid = step == null ? null : step.getRelatedObjectUuid();
    if (relatedObjectUuid == null) {
      return null;
    }
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    final Organization organization = engine.getOrganizationDao().getByUuid(relatedObjectUuid);
    if (organization != null) {
      return organization.getOwnerTenantUuid();
    }
    final Task task = engine.getTaskDao().getByUuid(relatedObjectUuid);
    if (task != null) {
      return task.getOwnerTenantUuid();
    }
    final Location location = engine.getLocationDao().getByUuid(relatedObjectUuid);
    return location == null ? null : location.getOwnerTenantUuid();
  }

  /**
   * TP-21: an approver position is eligible for a step when someone holds it, it belongs to the
   * step's tenant (through its organization), and its holder is a member of that tenant. Positions
   * and people may have changed since the workflow was configured or the report was submitted. The
   * organization and the holder are loaded through the context, so that checking the steps of many
   * reports costs no query per report.
   */
  public static CompletableFuture<Boolean> isEligibleApprover(GraphQLContext context,
      ApprovalStep step, Position approverPosition) {
    final String stepTenantUuid = getApprovalStepOwnerTenantUuid(step);
    if (stepTenantUuid == null || approverPosition == null
        || approverPosition.getPersonUuid() == null
        || approverPosition.getOrganizationUuid() == null) {
      return CompletableFuture.completedFuture(false);
    }
    return approverPosition.loadOrganization(context).thenCompose(organization -> {
      if (organization == null || !stepTenantUuid.equals(organization.getOwnerTenantUuid())) {
        return CompletableFuture.completedFuture(false);
      }
      return approverPosition.loadPerson(context)
          .thenApply(person -> person != null && stepTenantUuid.equals(person.getTenantUuid()));
    });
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
