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
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Tenant;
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
    AuthUtils.assertAdministrator(user);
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

    final List<Position> existingAdministrativePositions = tenantDao
        .getAdministrativePositionsForTenant(engine.getContext(), DaoUtils.getUuid(t)).join();
    // User has to be admin or must hold an administrative position for the tenant
    if (!AuthUtils.isAdmin(user)) {
      final Position userPosition = DaoUtils.getPosition(user);
      final boolean canUpdate = existingAdministrativePositions.stream()
          .anyMatch(p -> Objects.equals(DaoUtils.getUuid(p), DaoUtils.getUuid(userPosition)));
      if (!canUpdate) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
      }
    }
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
            // Tenant admins can only update access requests for their own tenant
            if (!AuthUtils.isAdmin(user) && !Objects.equals(DaoUtils.getUuid(user.getTenant()),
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
        final Tenant existingTenantAccessRequest =
            existingNewPerson.loadTenantAccessRequest(engine.getContext()).join();
        // Tenant admins can only add people without tenant or with access request to their tenant
        if (!AuthUtils.isAdmin(user) && existingNewPerson.getTenantUuid() != null
            && !t.getUuid().equals(DaoUtils.getUuid(existingTenantAccessRequest))) {
          throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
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
}
