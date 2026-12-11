package mil.dds.anet.utils;

import java.util.Objects;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PositionDao;

/**
 * Consequences of a change in a user's tenant.
 */
public class MembershipUtils {

  private MembershipUtils() {}

  /**
   * To be called after a person's tenant has changed. Their person record has already moved along
   * with it (see the tenant update in {@link PersonDao}); in addition, a user who joins another
   * tenant is released from their primary position when that is in an organization of another
   * tenant (TP-02). Additional positions are kept. The release is recorded in the audit trail.
   */
  public static void afterMembershipChange(Person actor, Person person) {
    final Person current =
        ApplicationContextProvider.getEngine().getPersonDao().getByUuid(DaoUtils.getUuid(person));
    if (current == null || !Boolean.TRUE.equals(current.getUser())
        || current.getTenantUuid() == null) {
      // Not a user, or only left a tenant: positions are released when joining the next one
      return;
    }
    releaseForeignPrimaryPosition(actor, current, current.getTenantUuid(),
        "person has been removed from this position because they joined another tenant");
  }

  /**
   * To be called after a platform administrator has moved a person to another tenant (TP-50): the
   * person, an ANET user or not, is released from their primary position when that is in an
   * organization of another tenant than the one they now belong to.
   */
  public static void afterPersonMove(Person actor, Person person) {
    final Person current =
        ApplicationContextProvider.getEngine().getPersonDao().getByUuid(DaoUtils.getUuid(person));
    if (current == null) {
      return;
    }
    final String tenantUuid = Boolean.TRUE.equals(current.getUser()) ? current.getTenantUuid()
        : current.getOwnerTenantUuid();
    if (tenantUuid != null) {
      releaseForeignPrimaryPosition(actor, current, tenantUuid,
          "person has been removed from this position because they moved to another tenant");
    }
  }

  private static void releaseForeignPrimaryPosition(Person actor, Person current, String tenantUuid,
      String reason) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    final PersonDao personDao = engine.getPersonDao();
    final String personUuid = DaoUtils.getUuid(current);
    final PositionDao positionDao = engine.getPositionDao();
    final Position primaryPosition =
        positionDao.getPrimaryPositionForPerson(engine.getContext(), personUuid, null).join();
    if (primaryPosition == null || Objects.equals(tenantUuid,
        AuthUtils.getOrganizationOwnerTenantUuid(primaryPosition.getOrganizationUuid()))) {
      return;
    }
    positionDao.removePersonFromPosition(primaryPosition);
    final String auditTrailUuid = engine.getAuditTrailDao().logUpdate(actor, PositionDao.TABLE_NAME,
        primaryPosition, reason, Utils.getUnlinkedFromDetails(PersonDao.TABLE_NAME, personUuid));
    positionDao.updateSubscriptions(primaryPosition, auditTrailUuid, false);
    personDao.updateSubscriptions(current, auditTrailUuid, false);
  }
}
