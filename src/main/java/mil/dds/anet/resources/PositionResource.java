package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Position.PositionType;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.PositionSearchQuery;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.EmailAddressDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.ResourceUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class PositionResource {

  private final AnetObjectEngine engine;
  private final AuditTrailDao auditTrailDao;
  private final PositionDao dao;
  private final EmailAddressDao emailAddressDao;
  private final PersonDao personDao;

  public PositionResource(AnetObjectEngine anetObjectEngine, AuditTrailDao auditTrailDao,
      PositionDao dao, EmailAddressDao emailAddressDao, PersonDao personDao) {
    this.auditTrailDao = auditTrailDao;
    this.dao = dao;
    this.engine = anetObjectEngine;
    this.emailAddressDao = emailAddressDao;
    this.personDao = personDao;
  }

  public static boolean hasPermission(final Person user, final String positionUuid) {
    return hasPermission(user,
        ApplicationContextProvider.getEngine().getPositionDao().getByUuid(positionUuid));
  }

  public static boolean hasPermission(final Person user, final Position position) {
    if (position.getType() == PositionType.PLATFORM_ADMINISTRATOR) {
      return AuthUtils.isPlatformAdmin(user);
    }
    if (position.getType() == PositionType.ADMINISTRATOR) {
      if (AuthUtils.isPlatformAdmin(user)) {
        return true;
      } else if (AuthUtils.isAdmin(user)) {
        // Only in organizations of the tenant they act for (TP-04)
        if (!AuthUtils.isInActingTenant(user,
            AuthUtils.getOrganizationOwnerTenantUuid(position.getOrganizationUuid()))) {
          return false;
        }
        if (position.getPersonUuid() == null) {
          return true;
        }
        final Person person = ApplicationContextProvider.getEngine().getPersonDao()
            .getByUuid(position.getPersonUuid());
        return AuthUtils.isFromNoOrSameTenant(user, person);
      }
      return false;
    }
    return AuthUtils.canAdministrateOrg(user, position.getOrganizationUuid());
  }

  /**
   * TP-02: a user's primary position must be in an organization of their membership tenant.
   */
  private static void assertPrimaryPositionInMembershipTenant(final Person person,
      final Position position) {
    if (person == null || !Boolean.TRUE.equals(person.getUser())) {
      return;
    }
    final String positionTenantUuid =
        AuthUtils.getOrganizationOwnerTenantUuid(position.getOrganizationUuid());
    if (!Objects.equals(positionTenantUuid,
        TenantUtils.getMembershipTenantUuid(person.getUuid()))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          TenantUtils.POSITION_OUTSIDE_MEMBERSHIP);
    }
  }

  public void assertPermission(final Person user, final Position position) {
    if (!hasPermission(user, position)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
    }
  }

  @GraphQLQuery(name = "position")
  public Position getByUuid(@GraphQLArgument(name = "uuid") String uuid) {
    Position p = dao.getByUuid(uuid);
    if (p == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found");
    }
    return p;
  }

  private void validatePosition(Person user, Position pos) {
    if (pos.getName() == null || pos.getName().trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Position name must not be null");
    }
    if (pos.getType() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Position type must be defined");
    }
    if (pos.getOrganizationUuid() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Position must belong to an organization");
    }
    // only admins can make superuser positions
    if (!AuthUtils.isAdmin(user) && (pos.getType() == PositionType.SUPERUSER)) {
      final Position existingPos = dao.getByUuid(pos.getUuid());
      if (existingPos.getType() != PositionType.SUPERUSER) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "You are not allowed to change the position type to SUPERUSER");
      }
    }
  }

  @GraphQLMutation(name = "createPosition")
  public Position createPosition(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "position") Position pos) {
    pos.checkAndFixCustomFields();
    pos.setDescription(
        Utils.isEmptyHtml(pos.getDescription()) ? null : Utils.sanitizeHtml(pos.getDescription()));
    final Person user = DaoUtils.getUserFromContext(context);
    assertPermission(user, pos);
    validatePosition(user, pos);

    final Position created = dao.insert(pos);

    emailAddressDao.updateEmailAddresses(PositionDao.TABLE_NAME, created.getUuid(),
        pos.getEmailAddresses());

    DaoUtils.saveCustomSensitiveInformation(user, PositionDao.TABLE_NAME, created.getUuid(),
        pos.customSensitiveInformationKey(), pos.getCustomSensitiveInformation());

    // Log the change
    auditTrailDao.logCreate(user, PositionDao.TABLE_NAME, created);
    return created;
  }

  @GraphQLMutation(name = "updateAssociatedPosition")
  public Integer updateAssociatedPosition(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "position") Position pos) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertCanAdministrateOrg(user, pos.getOrganizationUuid());

    final Position current = dao.getByUuid(pos.getUuid());
    if (current == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found");
    }

    // Run the diff and see if anything changed and update.
    if (pos.getAssociatedPositions() != null) {
      current.loadAssociatedPositions(engine.getContext()).join();
      Utils.addRemoveElementsByUuid(current.loadAssociatedPositions(engine.getContext()).join(),
          pos.getAssociatedPositions(), newPosition -> {
            dao.associatePosition(DaoUtils.getUuid(newPosition), DaoUtils.getUuid(pos));
          }, oldPosition -> {
            dao.deletePositionAssociation(DaoUtils.getUuid(pos), DaoUtils.getUuid(oldPosition));
          });
      // Log the change
      final Instant now = Instant.now();
      final String auditTrailUuid = auditTrailDao.logUpdate(user, now, PositionDao.TABLE_NAME, pos,
          "positions associations have been changed", Utils.getFromToDetails(PositionDao.TABLE_NAME,
              current.getAssociatedPositions(), pos.getAssociatedPositions()));
      // Update any subscriptions
      pos.setUpdatedAt(now);
      dao.updateSubscriptions(pos, auditTrailUuid, false);

      // GraphQL mutations *have* to return something
      return 1;
    }
    return 0;
  }

  @GraphQLMutation(name = "updatePosition")
  public Integer updatePosition(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "position") Position pos,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    pos.checkAndFixCustomFields();
    pos.setDescription(
        Utils.isEmptyHtml(pos.getDescription()) ? null : Utils.sanitizeHtml(pos.getDescription()));

    final Person user = DaoUtils.getUserFromContext(context);
    final Position existing = dao.getByUuid(pos.getUuid());
    assertPermission(user, pos);
    if (existing != null) {
      // Check the persisted state too, not only the proposed one
      assertPermission(user, existing);
      // A position derives its tenant from its organization; it cannot move to another tenant
      if (!Objects.equals(AuthUtils.getOrganizationOwnerTenantUuid(pos.getOrganizationUuid()),
          AuthUtils.getOrganizationOwnerTenantUuid(existing.getOrganizationUuid()))) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "A position cannot be moved to an organization of another tenant");
      }
    }
    DaoUtils.assertObjectIsFresh(pos, existing, force);
    // TP-27: the organizations a position administers belong to the position's tenant
    TenantUtils.assertSameTenant(
        AuthUtils.getOrganizationOwnerTenantUuid(pos.getOrganizationUuid()),
        OrganizationDao.TABLE_NAME, pos.getOrganizationsAdministrated(),
        TenantUtils.BINDING_OUTSIDE_TENANT);

    validatePosition(user, pos);

    final int numRows = dao.update(pos);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process position update");
    }

    if (AuthUtils.isPlatformAdmin(user) && pos.getOrganizationsAdministrated() != null
        && existing != null) {
      Utils.addRemoveElementsByUuid(
          existing.loadOrganizationsAdministrated(engine.getContext()).join(),
          pos.getOrganizationsAdministrated(), newOrg -> dao.addOrganizationToPosition(pos, newOrg),
          oldOrg -> dao.removeOrganizationFromPosition(DaoUtils.getUuid(oldOrg), pos));
    }

    emailAddressDao.updateEmailAddresses(PositionDao.TABLE_NAME, pos.getUuid(),
        pos.getEmailAddresses());

    DaoUtils.saveCustomSensitiveInformation(user, PositionDao.TABLE_NAME, pos.getUuid(),
        pos.customSensitiveInformationKey(), pos.getCustomSensitiveInformation());

    // Automatically remove people from a position if the position is inactive.
    if (WithStatus.Status.INACTIVE.equals(pos.getStatus()) && existing != null
        && existing.getPersonUuid() != null) {
      final Person existingPerson = existing.loadPerson(engine.getContext()).join();
      // Remove this person from this position.
      dao.removePersonFromPosition(existing);
      // Log the change
      final String auditTrailUuid = auditTrailDao.logUpdate(user, PositionDao.TABLE_NAME, existing,
          "person has been removed from this position because the position is now inactive",
          Utils.getUnlinkedFromDetails(PersonDao.TABLE_NAME, existingPerson.getUuid()));
      // Update any subscriptions
      dao.updateSubscriptions(existing, auditTrailUuid, false);
      existingPerson.setUpdatedAt(existing.getUpdatedAt());
      personDao.updateSubscriptions(existingPerson, auditTrailUuid, false);
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(user, PositionDao.TABLE_NAME, pos);
    // Update any subscriptions
    dao.updateSubscriptions(pos, auditTrailUuid, false);

    // GraphQL mutations *have* to return something, so we return the number of updated rows
    return numRows;
  }

  @GraphQLMutation(name = "updatePositionHistory")
  public int updatePositionHistory(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "position") Position pos) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Position existing = dao.getByUuid(pos.getUuid());
    // TODO: ANET admins should also be allowed?
    AuthUtils.assertPlatformAdministrator(user);
    if (existing == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found");
    }
    AuthUtils.assertAdministratorFor(user,
        AuthUtils.getOrganizationOwnerTenantUuid(existing.getOrganizationUuid()));

    ResourceUtils.validateHistoryInput(pos.getUuid(), pos.getPreviousPeople(), false,
        existing.getPersonUuid());

    existing.loadPreviousPeople(engine.getContext()).join();
    final int numRows = dao.updatePositionHistory(pos);

    // Log the change
    final Instant now = Instant.now();
    final String auditTrailUuid = auditTrailDao.logUpdate(user, now, PositionDao.TABLE_NAME,
        existing, "position history has been updated", Utils.getPreviousPositionsDetails(
            existing.getPreviousPeople(), pos.getPreviousPeople(), false));
    // Update any subscriptions
    pos.setUpdatedAt(now);
    dao.updateSubscriptions(pos, auditTrailUuid, false);

    return numRows;
  }

  @GraphQLMutation(name = "putPersonInPosition")
  public int putPersonInPosition(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String positionUuid,
      @GraphQLArgument(name = "person") Person person,
      @GraphQLArgument(name = "primary", defaultValue = "true") boolean primary,
      @GraphQLArgument(name = "previousPositionUuid") String previousPositionUuid) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Position pos = dao.getByUuid(positionUuid);
    if (pos == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found");
    }
    AuthUtils.assertCanAdministrateOrg(user, pos.getOrganizationUuid());
    // Filling a position may evict its current occupant, and a person moving to another primary
    // position takes their position type along: the user must be allowed to manage the target
    // position as well as the one the person leaves (so e.g. an ANET administrator can neither
    // fill nor vacate a platform administrator position)
    assertPermission(user, pos);
    final String personUuid = DaoUtils.getUuid(person);
    final Position leftPosition =
        primary ? dao.getPrimaryPositionForPerson(engine.getContext(), personUuid, null).join()
            : previousPositionUuid == null ? null : dao.getByUuid(previousPositionUuid);
    if (leftPosition != null) {
      assertPermission(user, leftPosition);
    }
    if (primary) {
      assertPrimaryPositionInMembershipTenant(
          person == null ? null : personDao.getByUuid(DaoUtils.getUuid(person)), pos);
    }

    final int numRows = dao.setPersonInPosition(DaoUtils.getUuid(person), positionUuid, primary,
        previousPositionUuid, Instant.now());

    // Log the change
    final Instant now = Instant.now();
    final String auditTrailUuid = auditTrailDao.logUpdate(user, now, PositionDao.TABLE_NAME, pos,
        String.format("person has been assigned this %s position",
            primary ? "primary" : "additional"),
        Utils.getLinkedToDetails(PersonDao.TABLE_NAME, person.getUuid()));
    // Update any subscriptions
    pos.setUpdatedAt(now);
    dao.updateSubscriptions(pos, auditTrailUuid, false);
    person.setUpdatedAt(now);
    personDao.updateSubscriptions(person, auditTrailUuid, false);

    return numRows;
  }

  @GraphQLMutation(name = "deletePersonFromPosition")
  public Integer deletePersonFromPosition(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String positionUuid) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Position pos = dao.getByUuid(positionUuid);
    if (pos == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found");
    }
    AuthUtils.assertCanAdministrateOrg(user, pos.getOrganizationUuid());
    // E.g. an ANET administrator cannot vacate a platform administrator position
    assertPermission(user, pos);

    final Person person = pos.loadPerson(engine.getContext()).join();
    final int numRows = dao.removePersonFromPosition(pos);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process delete person from position");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(user, PositionDao.TABLE_NAME, pos,
        "person has been removed from this position",
        Utils.getUnlinkedFromDetails(PersonDao.TABLE_NAME, pos.getPersonUuid()));
    // Update any subscriptions
    dao.updateSubscriptions(pos, auditTrailUuid, false);
    person.setUpdatedAt(pos.getUpdatedAt());
    personDao.updateSubscriptions(person, auditTrailUuid, false);

    return numRows;
  }

  @GraphQLQuery(name = "positionList")
  public CompletableFuture<AnetBeanList<Position>> search(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "query") PositionSearchQuery query) {
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    return dao.search(context, query);
  }

  @GraphQLMutation(name = "deletePosition")
  public Integer deletePosition(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String positionUuid) {
    final Person user = DaoUtils.getUserFromContext(context);
    final Position position = dao.getByUuid(positionUuid);
    if (position == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Position not found");
    }

    assertPermission(user, position);

    // if there is a person in this position, reject
    if (position.getPersonUuid() != null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Cannot delete a position that current has a person");
    }

    // if position is active, reject
    if (WithStatus.Status.ACTIVE.equals(position.getStatus())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cannot delete an active position");
    }

    // if this position has any history, we'll just delete it
    // if this position is in an approval chain, we just delete it
    // if this position is in an organization, just remove it
    // if this position has any associated positions, just remove them
    // if this position is administrating any tenants, just remove them
    final int numRows = dao.delete(positionUuid);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process position delete");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logDelete(user, PositionDao.TABLE_NAME, position);
    // Update any subscriptions
    dao.updateSubscriptions(position, auditTrailUuid, true);

    return numRows;
  }

  @GraphQLMutation(name = "mergePositions")
  public Integer mergePositions(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "winnerPosition") Position winnerPosition,
      @GraphQLArgument(name = "loserUuid") String loserUuid,
      @GraphQLArgument(name = "useWinnerPersonHistory",
          defaultValue = "true") boolean useWinnerPersonHistory)
      throws ResponseStatusException {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertAdministrator(user);

    final String winnerPositionUuid = DaoUtils.getUuid(winnerPosition);
    if (loserUuid.equals(winnerPositionUuid)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "You selected the same position twice");
    }

    final Position existingWinnerPosition = dao.getByUuid(winnerPosition.getUuid());
    if (existingWinnerPosition == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Winner not found");
    }
    final Position loserPosition = dao.getByUuid(loserUuid);
    if (loserPosition == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Loser not found");
    }
    // TP-39: only positions of the same tenant can be merged (a position belongs to the tenant of
    // its organization)
    TenantUtils.assertSameOwner(
        AuthUtils.getOrganizationOwnerTenantUuid(existingWinnerPosition.getOrganizationUuid()),
        AuthUtils.getOrganizationOwnerTenantUuid(loserPosition.getOrganizationUuid()));
    // TP-04: owned by the tenant the administrator acts for
    for (final Position position : List.of(existingWinnerPosition, loserPosition)) {
      AuthUtils.assertAdministratorFor(user,
          AuthUtils.getOrganizationOwnerTenantUuid(position.getOrganizationUuid()));
    }

    if (!AuthUtils.isPlatformAdmin(user)) {
      if (isPlatformAdminPosition(winnerPosition) || isPlatformAdminPosition(existingWinnerPosition)
          || isPlatformAdminPosition(loserPosition)) {
        // ANET admins can't merge administrator positions
        throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, AuthUtils.UNAUTH_MESSAGE);
      }

      if (winnerPosition.getPersonUuid() != null) {
        final Person winnerPerson = personDao.getByUuid(winnerPosition.getPersonUuid());
        if (!AuthUtils.isFromSameTenant(user, winnerPerson)) {
          // ANET admins can only merge occupied position if the person is in their own tenant
          throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, AuthUtils.UNAUTH_MESSAGE);
        }
      }
    }

    // Check that given two position can be merged
    arePositionsMergeable(existingWinnerPosition, loserPosition, winnerPosition);
    validatePosition(user, winnerPosition);
    // TP-02: whoever ends up in the merged position must be a member of its tenant
    final String winnerPersonUuid = winnerPosition.getPersonUuid();
    if (winnerPersonUuid != null) {
      assertPrimaryPositionInMembershipTenant(personDao.getByUuid(winnerPersonUuid),
          winnerPosition);
    }

    // Check position history from database
    if (useWinnerPersonHistory) {
      ResourceUtils.validateHistoryInput(winnerPosition.getUuid(),
          existingWinnerPosition.loadPreviousPeople(engine.getContext()).join(), false,
          winnerPersonUuid);
    } else {
      ResourceUtils.validateHistoryInput(winnerPosition.getUuid(),
          loserPosition.loadPreviousPeople(engine.getContext()).join(), false, winnerPersonUuid);
    }

    int numRows = dao.mergePositions(winnerPosition, loserPosition, useWinnerPersonHistory);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process merge operation, error occurred while updating merged position relation information.");
    }

    // Log the change
    final String auditTrailUuid =
        auditTrailDao.logUpdate(user, PositionDao.TABLE_NAME, winnerPosition,
            "a position has been merged into it", Utils.getElementDetails("merged position: ",
                PositionDao.TABLE_NAME, loserPosition.getUuid()));
    // Update any subscriptions
    dao.updateSubscriptions(winnerPosition, auditTrailUuid, false);

    return numRows;
  }

  private boolean isPlatformAdminPosition(Position position) {
    return PositionType.PLATFORM_ADMINISTRATOR.equals(position.getType());
  }

  private void arePositionsMergeable(Position existingWinnerPos, Position loserPos,
      Position winnerPos) {
    if (Objects.nonNull(loserPos.getPersonUuid())
        && Objects.nonNull(existingWinnerPos.getPersonUuid())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Cannot merge positions when both have assigned person.");
    }

    if (!loserPos.getOrganizationUuid().equals(existingWinnerPos.getOrganizationUuid())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Cannot merge positions from different organizations.");
    }

    if ((Objects.nonNull(loserPos.getPersonUuid())
        || Objects.nonNull(existingWinnerPos.getPersonUuid()))
        && Objects.isNull(winnerPos.getPersonUuid())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "If there is a person assigned to one of the positions, "
              + "this person must be in the merged position.");
    }
  }

}
