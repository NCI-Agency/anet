package mil.dds.anet.utils;

import graphql.GraphQLContext;
import java.lang.invoke.MethodHandles;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import mil.dds.anet.beans.AccessToken;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Position.PositionType;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithOwnerTenant;
import mil.dds.anet.beans.search.OrganizationSearchQuery;
import mil.dds.anet.beans.search.TaskSearchQuery;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.TaskDao;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public class AuthUtils {

  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  public static final String UNAUTH_MESSAGE = "You do not have permissions to do this";
  public static final String UNAUTH_ORG_MESSAGE = "You must be a superuser of the %s";
  public static final String MISSING_ORG_MESSAGE = "You must fill in the %s";

  private AuthUtils() {}

  public static void assertPlatformAdministrator(Person user) {
    logger.debug("Asserting admin status for {}", user);
    if (isPlatformAdmin(user)) {
      return;
    }
    throw new ResponseStatusException(HttpStatus.FORBIDDEN, UNAUTH_MESSAGE);
  }

  public static void assertAdministrator(Person user) {
    logger.debug("Asserting ANET admin status for {}", user);
    if (isAdmin(user)) {
      return;
    }
    throw new ResponseStatusException(HttpStatus.FORBIDDEN, UNAUTH_MESSAGE);
  }

  /**
   * @return whether the record owner is the tenant the user acts for; administrative authority
   *         never extends to records of another tenant, even when they are visible or shared
   *         (TP-04, TP-23)
   */
  public static boolean isInActingTenant(Person user, String ownerTenantUuid) {
    if (ownerTenantUuid == null) {
      return false;
    }
    if (Person.isSystemUser(user)) {
      return true;
    }
    return ownerTenantUuid.equals(TenantUtils.findActingTenantUuid(user));
  }

  /**
   * @return whether the user is a platform administrator acting for the tenant that owns a record
   */
  public static boolean isPlatformAdminFor(Person user, String ownerTenantUuid) {
    return isPlatformAdmin(user) && isInActingTenant(user, ownerTenantUuid);
  }

  /**
   * @return whether the user is an administrator acting for the tenant that owns a record
   */
  public static boolean isAdminFor(Person user, String ownerTenantUuid) {
    return isAdmin(user) && isInActingTenant(user, ownerTenantUuid);
  }

  public static void assertAdministratorFor(Person user, String ownerTenantUuid) {
    logger.debug("Asserting ANET admin status for {} in tenant {}", user, ownerTenantUuid);
    if (!isAdminFor(user, ownerTenantUuid)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, UNAUTH_MESSAGE);
    }
  }

  /**
   * Assert that the user is an administrator acting for the owning tenant of every given record
   * (e.g. both sides of a merge); a missing record or owner is refused.
   */
  public static void assertAdministratorForAll(Person user, WithOwnerTenant... records) {
    for (final WithOwnerTenant owned : records) {
      assertAdministratorFor(user, owned == null ? null : owned.getOwnerTenantUuid());
    }
  }

  public static String getOrganizationOwnerTenantUuid(String organizationUuid) {
    return TenantUtils.getOwnerTenantUuid(OrganizationDao.TABLE_NAME, organizationUuid);
  }

  public static boolean canAdministrateOrg(final Person user, final String organizationUuid) {
    return canAdministrateOrg(user, organizationUuid,
        () -> getOrganizationOwnerTenantUuid(organizationUuid));
  }

  /**
   * @param ownerTenantUuid gives the owner of the organization; only asked for when the user's
   *        position could administrate it
   */
  public static boolean canAdministrateOrg(final Person user, final String organizationUuid,
      final Supplier<String> ownerTenantUuid) {
    if (organizationUuid == null) {
      logger.debug("Organization {} is null or has a null UUID in canAdministrateOrg check for {}",
          organizationUuid, user);
      return false;
    }
    Position position = DaoUtils.getPosition(user);
    if (position == null) {
      logger.debug("User {} has no position, hence no permissions", user);
      return false;
    }
    if (!isPrivileged(position)) {
      return false;
    }
    if (!isInActingTenant(user, ownerTenantUuid.get())) {
      logger.debug("Organization {} is not owned by the acting tenant of {}", organizationUuid,
          user);
      return false;
    }
    if (position.getType() == PositionType.PLATFORM_ADMINISTRATOR) {
      logger.debug("User {} is an administrator, can automatically administrate org", user);
      return true;
    }
    if (position.getType() == PositionType.ADMINISTRATOR) {
      logger.debug("User {} is an ANET administrator, can automatically administrate org", user);
      return true;
    }
    logger.debug("Position for user {} is {}", user, position);
    if (position.getType() != PositionType.SUPERUSER) {
      return false;
    }
    // Enhanced superuser can deal with any organization
    if (position
        .getSuperuserType() == Position.SuperuserType.CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK) {
      logger.debug("User {} is a fully enhanced superuser, can automatically administrate org",
          user);
      return true;
    }

    // Check the responsible organizations.
    final GraphQLContext context = ApplicationContextProvider.getEngine().getContext();
    final List<Organization> administratedOrgs =
        position.loadOrganizationsAdministrated(context).join();
    if (administratedOrgs.stream().anyMatch(o -> o.getUuid().equals(organizationUuid))) {
      return true;
    }

    // As a final resort, check the descendant orgs of the position's responsible orgs.
    final OrganizationSearchQuery osQuery = new OrganizationSearchQuery();
    osQuery.setPageSize(0);
    for (final Organization administratedOrg : administratedOrgs) {
      if (administratedOrg.loadDescendantOrgs(context, osQuery).join().stream()
          .anyMatch(o -> o.getUuid().equals(organizationUuid))) {
        return true;
      }
    }
    return false;
  }

  /**
   * Only these positions can administrate organizations or be responsible for tasks; checking this
   * first saves looking up the owner of the record for everyone else.
   */
  private static boolean isPrivileged(final Position position) {
    return position.getType() == PositionType.PLATFORM_ADMINISTRATOR
        || position.getType() == PositionType.ADMINISTRATOR
        || position.getType() == PositionType.SUPERUSER;
  }

  /**
   * @return the organizations this superuser position administers, including their descendants
   */
  public static Set<String> getAdministratedOrgUuids(final Position position) {
    final GraphQLContext context = ApplicationContextProvider.getEngine().getContext();
    final OrganizationSearchQuery osQuery = new OrganizationSearchQuery();
    osQuery.setPageSize(0);
    final Set<String> orgUuids = new HashSet<>();
    for (final Organization administratedOrg : position.loadOrganizationsAdministrated(context)
        .join()) {
      orgUuids.add(administratedOrg.getUuid());
      administratedOrg.loadDescendantOrgs(context, osQuery).join()
          .forEach(o -> orgUuids.add(o.getUuid()));
    }
    return orgUuids;
  }

  public static void assertCanAdministrateOrg(Person user, String organizationUuid) {
    // log injection possibility here?
    logger.debug("Asserting canAdministrateOrg status for {} in {}", user, organizationUuid);
    if (canAdministrateOrg(user, organizationUuid)) {
      return;
    }
    throw new ResponseStatusException(HttpStatus.FORBIDDEN, UNAUTH_MESSAGE);
  }

  public static boolean canCreateSubOrg(final Person user, final String parentOrganizationUuid) {
    // Admins can create any organization
    if (AuthUtils.isAdmin(user)) {
      return true;
    }

    if (parentOrganizationUuid == null) {
      // Enhanced superusers can create top level organizations
      return AuthUtils.isEnhancedSuperuser(user);
    }

    // A sub organization is being created -> check permissions on parentOrg
    return canAdministrateOrg(user, parentOrganizationUuid);
  }

  public static boolean isResponsibleForTask(final Person user, final String taskUuid) {
    if (taskUuid == null) {
      logger.debug("Task {} is null or has a null UUID in isResponsibleForTask check for {}",
          taskUuid, user);
      return false;
    }
    Position position = DaoUtils.getPosition(user);
    if (position == null) {
      logger.debug("User {} has no position, hence no permissions", user);
      return false;
    }
    if (!isPrivileged(position)) {
      return false;
    }
    if (!isInActingTenant(user, TenantUtils.getOwnerTenantUuid(TaskDao.TABLE_NAME, taskUuid))) {
      logger.debug("Task {} is not owned by the acting tenant of {}", taskUuid, user);
      return false;
    }
    if (position.getType() == PositionType.PLATFORM_ADMINISTRATOR) {
      logger.debug("User {} is an administrator, is automatically responsible for task", user);
      return true;
    }
    if (position.getType() == PositionType.ADMINISTRATOR) {
      logger.debug("User {} is an ANET administrator, is automatically responsible for task", user);
      return true;
    }
    logger.debug("Position for user {} is {}", user, position);
    if (position.getType() != PositionType.SUPERUSER) {
      return false;
    }
    // Enhanced superuser can deal with any task
    if (position
        .getSuperuserType() == Position.SuperuserType.CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK) {
      logger.debug("User {} is a fully enhanced superuser, is automatically responsible for task",
          user);
      return true;
    }

    // Check the responsible tasks.
    final GraphQLContext context = ApplicationContextProvider.getEngine().getContext();
    final List<Task> responsibleTasks = position.loadResponsibleTasks(context, null).join();
    if (responsibleTasks.stream().anyMatch(t -> t.getUuid().equals(taskUuid))) {
      return true;
    }

    // As a final resort, check the descendant tasks of the position's responsible tasks.
    final TaskSearchQuery tsQuery = new TaskSearchQuery();
    tsQuery.setPageSize(0);
    for (final Task responsibleTask : responsibleTasks) {
      if (responsibleTask.loadDescendantTasks(context, tsQuery).join().stream()
          .anyMatch(t -> t.getUuid().equals(taskUuid))) {
        return true;
      }
    }
    return false;
  }

  public static boolean canCreateSubTask(final Person user, final String parentTaskUuid) {
    // Admins can create any task
    if (AuthUtils.isAdmin(user)) {
      return true;
    }

    if (parentTaskUuid == null) {
      // Enhanced superusers can create top level tasks
      return AuthUtils.isEnhancedSuperuser(user);
    }

    // A sub task is being created -> check permissions on parentTask
    return isResponsibleForTask(user, parentTaskUuid);
  }

  public static void assertSuperuser(Person user) {
    logger.debug("Asserting superuser position for {}", user);
    if (!isSuperuser(user)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, UNAUTH_MESSAGE);
    }
  }

  public static boolean isSuperuser(Person user) {
    Position position = DaoUtils.getPosition(user);
    return position != null && (position.getType() == PositionType.SUPERUSER
        || position.getType() == PositionType.ADMINISTRATOR
        || position.getType() == PositionType.PLATFORM_ADMINISTRATOR);
  }

  public static boolean isEnhancedSuperuser(Person user) {
    Position position = DaoUtils.getPosition(user);
    return position != null && (position.getType() == PositionType.SUPERUSER
        && position.getSuperuserType() != Position.SuperuserType.REGULAR);
  }

  public static boolean isAdmin(Person user) {
    Position position = DaoUtils.getPosition(user);
    return (position != null) && (position.getType() == PositionType.ADMINISTRATOR
        || position.getType() == PositionType.PLATFORM_ADMINISTRATOR);
  }

  public static boolean isPlatformAdmin(Person user) {
    Position position = DaoUtils.getPosition(user);
    return (position != null) && (position.getType() == PositionType.PLATFORM_ADMINISTRATOR);
  }

  public static boolean isSuperUserThatCanEditAllOrganizationsOrTasks(Person user) {
    Position position = DaoUtils.getPosition(user);
    return (position != null) && (position.getType() == PositionType.SUPERUSER && position
        .getSuperuserType() == Position.SuperuserType.CAN_CREATE_OR_EDIT_ANY_ORGANIZATION_OR_TASK);
  }

  public static boolean isFromSameTenant(Person user, Tenant t) {
    return Objects.equals(user.getCurrentTenantUuid(), t.getUuid());
  }

  public static boolean isFromSameTenant(Person user, Person p) {
    return Objects.equals(user.getCurrentTenantUuid(), p.getTenantUuid());
  }

  public static boolean isFromNoOrSameTenant(Person user, Person p) {
    return p.getTenantUuid() == null || isFromSameTenant(user, p);
  }

  public static boolean isFromSameTenant(Person user, AccessToken at) {
    return Objects.equals(user.getCurrentTenantUuid(), at.getTenantUuid());
  }
}
