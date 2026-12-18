package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.MembershipMovePreview;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.TenantDao;
import mil.dds.anet.graphql.AllowUnverifiedUsers;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.MembershipUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class TenantResource {
  private final AnetObjectEngine engine;
  private final AuditTrailDao auditTrailDao;
  private final TenantDao tenantDao;
  private final PersonDao personDao;

  public TenantResource(AnetObjectEngine engine, AuditTrailDao auditTrailDao, TenantDao tenantDao,
      PersonDao personDao) {
    this.engine = engine;
    this.auditTrailDao = auditTrailDao;
    this.tenantDao = tenantDao;
    this.personDao = personDao;
  }

  @GraphQLQuery(name = "tenant")
  public Tenant getByUuid(@GraphQLArgument(name = "uuid") String uuid) {
    final Tenant tenant = tenantDao.getByUuid(uuid);
    if (tenant == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found");
    }
    return tenant;
  }

  @GraphQLQuery(name = "tenantList")
  @AllowUnverifiedUsers
  public List<Tenant> getTenantList() {
    return tenantDao.getAll();
  }

  @GraphQLMutation(name = "createTenant")
  public Tenant createTenant(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "tenant") Tenant t) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertPlatformAdministrator(user);
    assertDefaultApprovalOrganizationInTenant(t);
    final Tenant created = tenantDao.insert(t);

    // Log the change
    auditTrailDao.logCreate(user, TenantDao.TABLE_NAME, created);
    return created;
  }

  /**
   * TP-24: a tenant's default approval workflow must be one of its own organizations' workflows.
   */
  private static void assertDefaultApprovalOrganizationInTenant(Tenant t) {
    TenantUtils.assertSameTenant(t.getUuid(), OrganizationDao.TABLE_NAME,
        t.getDefaultApprovalOrganizationUuid(), TenantUtils.DEFAULT_APPROVAL_OUTSIDE_TENANT);
  }

  @GraphQLMutation(name = "updateTenant")
  public Integer updateTenant(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "tenant") Tenant t,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Tenant existing = tenantDao.getByUuid(t.getUuid());
    if (existing == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found");
    }

    assertCanAdministrateTenant(user, t.getUuid());
    DaoUtils.assertObjectIsFresh(t, existing, force);
    assertDefaultApprovalOrganizationInTenant(t);

    final int numRows = tenantDao.update(t);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process tenant update");
    }

    final Map<String, Person> accessRequestsPendingVerification = new HashMap<>();
    // Update access requests:
    if (t.getAccessRequests() != null) {
      final List<Person> existingAccessRequests =
          tenantDao.getAccessRequestsForTenant(engine.getContext(), t.getUuid()).join();
      Utils.addRemoveElementsByUuid(existingAccessRequests, t.getAccessRequests(), null,
          oldPerson -> {
            // ANET admins can only update access requests for their own tenant
            if (!AuthUtils.isPlatformAdmin(user)
                && !Objects.equals(DaoUtils.getUuid(user.getTenant()),
                    DaoUtils.getUuid(oldPerson.getTenantAccessRequest()))) {
              throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
            }

            tenantDao.removeAccessRequestFromTenant(oldPerson, t);
            auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, t,
                "access request for person has been removed from this tenant",
                Utils.getLinkedToDetails(PersonDao.TABLE_NAME, oldPerson.getUuid()));
            // If oldPerson was pending verification, add them for later processing
            final Person existingPerson = personDao.getByUuid(oldPerson.getUuid());
            if (Boolean.TRUE.equals(existingPerson.getPendingVerification())) {
              accessRequestsPendingVerification.put(existingPerson.getUuid(), existingPerson);
            }
          });
    }

    // Update members:
    if (t.getMembers() != null) {
      final List<Person> existingPeople =
          tenantDao.getMembersForTenant(engine.getContext(), t.getUuid()).join();
      Utils.addRemoveElementsByUuid(existingPeople, t.getMembers(), newPerson -> {
        final Person existingNewPerson = personDao.getByUuid(newPerson.getUuid());
        // TP-03: a member of another tenant is never added this way, not even by a platform
        // administrator, who moves them instead (TP-50). People without a tenant can be added.
        if (existingNewPerson.getTenantUuid() != null) {
          throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
        }
        // TP-11: consequences for their attachments must be acknowledged first
        if (Boolean.TRUE.equals(existingNewPerson.getUser()) && !tenantDao
            .getMembershipMovePreview(existingNewPerson.getUuid(), t.getUuid()).isEmpty()) {
          throw new ResponseStatusException(HttpStatus.CONFLICT,
              TenantUtils.MEMBERSHIP_MOVE_NEEDS_ACKNOWLEDGEMENT);
        }

        // If person was added directly, and they have a pending access request, remove it
        if (DaoUtils.getUuid(existingNewPerson.getTenantAccessRequest()) != null) {
          tenantDao.removeAccessRequestFromTenant(newPerson, t);
          auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, t,
              "access request for person has been removed from this tenant",
              Utils.getLinkedToDetails(PersonDao.TABLE_NAME, newPerson.getUuid()));
        }

        tenantDao.addMemberToTenant(newPerson, t);
        auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, t,
            "person has been added to this tenant",
            Utils.getLinkedToDetails(PersonDao.TABLE_NAME, newPerson.getUuid()));
        // Release their primary position in their previous tenant
        MembershipUtils.afterMembershipChange(user, newPerson);
        // If newPerson was previously pending verification, approve them
        if (accessRequestsPendingVerification.containsKey(newPerson.getUuid())) {
          personDao.approve(newPerson);
          auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME,
              accessRequestsPendingVerification.get(newPerson.getUuid()),
              "person has been allowed access");
          accessRequestsPendingVerification.remove(newPerson.getUuid());
        }
      }, oldPerson -> {
        tenantDao.removeMemberFromTenant(oldPerson, t);
        auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, t,
            "person has been removed from this tenant",
            Utils.getUnlinkedFromDetails(PersonDao.TABLE_NAME, oldPerson.getUuid()));
      });
    }

    // If a person pending verification had their access request to this tenant denied, and also
    // doesn't have a tenant, remove them
    accessRequestsPendingVerification.forEach((uuid, person) -> {
      final Tenant tenant = person.loadTenant(engine.getContext()).join();
      if (tenant == null) {
        personDao.delete(uuid);
        auditTrailDao.logDelete(user, PersonDao.TABLE_NAME, person,
            "person has been denied access");
      }
    });

    // Log the change
    auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, t);
    return numRows;
  }

  /**
   * TP-03, TP-11: what happens to the person's attachments when they join the tenant.
   */
  @GraphQLQuery(name = "membershipMovePreview")
  public MembershipMovePreview getMembershipMovePreview(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "personUuid") String personUuid,
      @GraphQLArgument(name = "tenantUuid") String tenantUuid) {
    final Person user = DaoUtils.getUserFromContext(context);
    assertCanAdministrateTenant(user, tenantUuid);
    getRequestingPerson(personUuid, tenantUuid);
    return tenantDao.getMembershipMovePreview(personUuid, tenantUuid);
  }

  /**
   * TP-03: the destination tenant's administrator accepts a person's request to join it. The
   * person's attachments follow TP-11, as acknowledged from the preview; when the consequences have
   * changed since, nothing changes. A person pending verification is approved as well.
   */
  @GraphQLMutation(name = "approveTenantAccessRequest")
  public MembershipMovePreview approveTenantAccessRequest(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "personUuid") String personUuid,
      @GraphQLArgument(name = "tenantUuid") String tenantUuid,
      @GraphQLArgument(name = "acknowledgement") String acknowledgement) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Tenant tenant = assertCanAdministrateTenant(user, tenantUuid);
    final Person person = getRequestingPerson(personUuid, tenantUuid);

    final MembershipMovePreview result = tenantDao.moveMember(person, tenantUuid, acknowledgement);
    auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, tenant,
        "person has been added to this tenant on their request",
        Utils.getLinkedToDetails(PersonDao.TABLE_NAME, personUuid));
    if (!result.isEmpty()) {
      auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, person,
          "attachments have been moved or unlinked because the person joined another tenant",
          Utils.getTextDetails(String.format("%d attachment(s) moved, %d unlinked",
              result.getTransfers().size(), result.getDetachments().size())));
    }
    // Release their primary position in their previous tenant
    MembershipUtils.afterMembershipChange(user, person);
    if (Boolean.TRUE.equals(person.getPendingVerification())) {
      personDao.approve(person);
      auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, person, "person has been allowed access");
    }
    return result;
  }

  /**
   * TP-50, TP-11: what happens to the person's attachments when a platform administrator moves them
   * to the tenant.
   */
  @GraphQLQuery(name = "personMovePreview")
  public MembershipMovePreview getPersonMovePreview(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "personUuid") String personUuid,
      @GraphQLArgument(name = "tenantUuid") String tenantUuid) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertPlatformAdministrator(user);
    getMovablePerson(personUuid, getActiveTenant(tenantUuid));
    return tenantDao.getMembershipMovePreview(personUuid, tenantUuid);
  }

  /**
   * TP-50: a platform administrator moves a person (an ANET user or not) to another active tenant,
   * without a request from the person and without approval by an ANET administrator. The move has
   * the effects of an approved request (TP-03, TP-11), clears any open access request of the person
   * and is recorded in the history only.
   */
  @GraphQLMutation(name = "movePersonToTenant")
  public MembershipMovePreview movePersonToTenant(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "personUuid") String personUuid,
      @GraphQLArgument(name = "tenantUuid") String tenantUuid,
      @GraphQLArgument(name = "acknowledgement") String acknowledgement) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertPlatformAdministrator(user);
    final Tenant tenant = getActiveTenant(tenantUuid);
    final Person person = getMovablePerson(personUuid, tenant);

    final MembershipMovePreview result =
        tenantDao.movePersonToTenant(person, tenantUuid, acknowledgement);
    auditTrailDao.logUpdate(user, TenantDao.TABLE_NAME, tenant,
        "person has been moved to this tenant by a platform administrator",
        Utils.getLinkedToDetails(PersonDao.TABLE_NAME, personUuid));
    auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, person,
        "person has been moved to another tenant by a platform administrator",
        Utils.getLinkedToDetails(TenantDao.TABLE_NAME, tenantUuid));
    if (!result.isEmpty()) {
      auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, person,
          "attachments have been moved or unlinked because the person moved to another tenant",
          Utils.getTextDetails(String.format("%d attachment(s) moved, %d unlinked",
              result.getTransfers().size(), result.getDetachments().size())));
    }
    // Release their primary position in their previous tenant
    MembershipUtils.afterPersonMove(user, person);
    return result;
  }

  private Tenant getActiveTenant(String tenantUuid) {
    final Tenant tenant = tenantDao.getByUuid(tenantUuid);
    if (tenant == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found");
    }
    if (tenant.getStatus() != WithStatus.Status.ACTIVE) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "A person can only be moved to an active tenant");
    }
    return tenant;
  }

  /**
   * @return the person, when they can be moved to the tenant: not pending verification (they are
   *         approved instead, TP-03) and not already in that tenant
   */
  private Person getMovablePerson(String personUuid, Tenant tenant) {
    final Person person = personDao.getByUuid(personUuid);
    if (person == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Person not found");
    }
    if (Boolean.TRUE.equals(person.getPendingVerification())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "This person is pending verification; approve them into a tenant instead");
    }
    final String currentTenantUuid = Boolean.TRUE.equals(person.getUser()) ? person.getTenantUuid()
        : person.getOwnerTenantUuid();
    if (tenant.getUuid().equals(currentTenantUuid)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "This person already belongs to this tenant");
    }
    return person;
  }

  /**
   * @return the tenant, if the user is a platform administrator or holds an administrative position
   *         of the tenant
   */
  private Tenant assertCanAdministrateTenant(Person user, String tenantUuid) {
    final Tenant tenant = tenantDao.getByUuid(tenantUuid);
    if (tenant == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Tenant not found");
    }
    if (!AuthUtils.isPlatformAdmin(user)) {
      final List<Position> administrativePositions =
          tenantDao.getAdministrativePositionsForTenant(engine.getContext(), tenantUuid).join();
      final Position userPosition = DaoUtils.getPosition(user);
      final boolean canUpdate = administrativePositions.stream()
          .anyMatch(p -> Objects.equals(DaoUtils.getUuid(p), DaoUtils.getUuid(userPosition)));
      if (!canUpdate) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
      }
    }
    return tenant;
  }

  /**
   * @return the person, if they have requested to join the tenant and don't belong to another one
   *         (TP-03)
   */
  private Person getRequestingPerson(String personUuid, String tenantUuid) {
    final Person person = personDao.getByUuid(personUuid);
    if (person == null || !tenantUuid
        .equals(DaoUtils.getUuid(person.loadTenantAccessRequest(engine.getContext()).join()))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, TenantUtils.NO_ACCESS_REQUEST);
    }
    if (person.getTenantUuid() != null && !tenantUuid.equals(person.getTenantUuid())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          TenantUtils.MEMBER_CANNOT_CHANGE_TENANT);
    }
    return person;
  }
}
