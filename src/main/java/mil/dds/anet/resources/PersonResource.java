package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLEnvironment;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLNonNull;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import io.leangen.graphql.execution.ResolutionEnvironment;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.EmailAddress;
import mil.dds.anet.beans.MembershipMovePreview;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.PersonPreference;
import mil.dds.anet.beans.PersonTenantProfile;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Position.PositionType;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.PersonSearchQuery;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.EmailAddressDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PersonPreferenceDao;
import mil.dds.anet.database.PersonTenantProfileDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.database.TenantDao;
import mil.dds.anet.database.UserDao;
import mil.dds.anet.emails.NewUserEmail;
import mil.dds.anet.emails.TenantAccessRequestEmail;
import mil.dds.anet.graphql.AllowUnverifiedUsers;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.MembershipUtils;
import mil.dds.anet.utils.ResourceUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class PersonResource {

  private final AnetDictionary dict;
  private final AnetObjectEngine engine;
  private final AuditTrailDao auditTrailDao;
  private final PersonDao dao;
  private final EmailAddressDao emailAddressDao;
  private final PersonPreferenceDao personPreferenceDao;
  private final PersonTenantProfileDao personTenantProfileDao;
  private final PositionDao positionDao;
  private final UserDao userDao;

  public PersonResource(AnetDictionary dict, AnetObjectEngine engine, AuditTrailDao auditTrailDao,
      PersonDao dao, EmailAddressDao emailAddressDao, PersonPreferenceDao personPreferenceDao,
      PersonTenantProfileDao personTenantProfileDao, PositionDao positionDao, UserDao userDao) {
    this.dict = dict;
    this.engine = engine;
    this.auditTrailDao = auditTrailDao;
    this.dao = dao;
    this.emailAddressDao = emailAddressDao;
    this.personPreferenceDao = personPreferenceDao;
    this.personTenantProfileDao = personTenantProfileDao;
    this.positionDao = positionDao;
    this.userDao = userDao;
  }

  public static boolean hasPermission(final Person user, final String personUuid) {
    return hasPermission(user,
        ApplicationContextProvider.getEngine().getPersonDao().getByUuid(personUuid));
  }

  public static boolean hasPermission(final Person user, final Person person) {
    return canCreateOrUpdatePerson(user, person, false);
  }

  /**
   * Returns a single person entry based on UUID.
   */
  @GraphQLQuery(name = "person")
  public Person getByUuid(@GraphQLArgument(name = "uuid") String uuid) {
    Person p = dao.getByUuid(uuid);
    if (p == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Person not found");
    }
    return p;
  }

  @GraphQLMutation(name = "createPerson")
  public Person createPerson(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "person") Person p) {
    p.checkAndFixCustomFields();
    final Person user = DaoUtils.getUserFromContext(context);
    if (!canCreateOrUpdatePerson(user, p, true)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,
          "You do not have permissions to create this person");
    }

    // Only admins can set user/domainUsername
    if (!AuthUtils.isAdmin(user)) {
      p.setUser(false);
      p.setUsers(null);
    }

    validateEmails(p);

    sanitizeBiographies(p);
    p.setOwnerTenantUuid(TenantUtils.getActingTenantUuid(context));
    final Person created = dao.insert(p);

    if (AuthUtils.isAdmin(user)) {
      userDao.updateUsers(p, p.getUsers());
      if (AuthUtils.isPlatformAdmin(user)) {
        // Only admin can set any tenant
        dao.updateTenantForPerson(p.getTenantUuid(), p.getUuid(), Boolean.TRUE.equals(p.getUser()));
      } else {
        // ANET admin can only create users in their own tenant
        dao.updateTenantForPerson(user.getTenantUuid(), p.getUuid(),
            Boolean.TRUE.equals(p.getUser()));
      }
    }

    emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, created.getUuid(),
        p.getEmailAddresses());
    personTenantProfileDao.save(created.getUuid(), p.getTenantProfile());

    DaoUtils.saveCustomSensitiveInformation(user, PersonDao.TABLE_NAME, created.getUuid(),
        p.customSensitiveInformationKey(), p.getCustomSensitiveInformation());

    // Log the change
    auditTrailDao.logCreate(user, PersonDao.TABLE_NAME, created);
    return created;
  }

  private static boolean canCreateOrUpdatePerson(Person editor, Person subject, boolean create) {
    if (editor == null || subject == null) {
      return false;
    }
    if (DaoUtils.isNewUser(editor)) {
      return DaoUtils.usersHaveMatchingDomainUsername(editor, subject);
    }
    if (editor.getUuid().equals(subject.getUuid())) {
      return true;
    }
    // TP-04: only people owned by the tenant the editor acts for; unassigned people (awaiting a
    // tenant) can be handled by administrators
    if (!create && (subject.getOwnerTenantUuid() == null ? !AuthUtils.isAdmin(editor)
        : !AuthUtils.isInActingTenant(editor, subject.getOwnerTenantUuid()))) {
      return false;
    }
    final Position editorPos = editor.getPosition();
    if (editorPos == null) {
      return false;
    }
    if (editorPos.getType() == PositionType.PLATFORM_ADMINISTRATOR) {
      return true;
    }
    if (editorPos.getType() != PositionType.ADMINISTRATOR
        && editorPos.getType() != PositionType.SUPERUSER) {
      return false;
    }
    // Only a platform administrator manages another platform administrator (e.g. making them
    // inactive would also vacate their position)
    if (!create && AuthUtils.isPlatformAdmin(subject)) {
      return false;
    }
    if (editorPos.getType() == PositionType.ADMINISTRATOR) {
      if (AuthUtils.isFromNoOrSameTenant(editor, subject)) {
        return true;
      }
    }
    if (editorPos.getType() == PositionType.SUPERUSER) {
      if (create) {
        // Superusers can create new people.
        return true;
      }
      // Ensure that the editor is the superuser for the subject's organization.
      final Position subjectPos = DaoUtils.getPosition(subject);
      if (subjectPos == null) {
        // Superusers can edit position-less people.
        return true;
      }
      return AuthUtils.canAdministrateOrg(editor, subjectPos.getOrganizationUuid());
    }
    return false;
  }

  @GraphQLMutation(name = "updatePerson")
  public Integer updatePerson(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "person") Person p,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    p.checkAndFixCustomFields();

    final Person user = DaoUtils.getUserFromContext(context);
    final Person existing = dao.getByUuid(p.getUuid());
    assertCanUpdatePerson(user, existing);
    DaoUtils.assertObjectIsFresh(p, existing, force);

    // Only admins can update user/domainUsername
    if (!AuthUtils.isAdmin(user)) {
      p.setUser(existing.getUser());
      p.setUsers(existing.getUsers());
    }

    validateEmails(p);

    assertMayRequestAccess(existing, p);
    // TP-50: a member only changes tenant through a move, which handles their attachments too
    if (AuthUtils.isPlatformAdmin(user) && Boolean.TRUE.equals(p.getUser())
        && existing.getTenantUuid() != null
        && !existing.getTenantUuid().equals(p.getTenantUuid())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, TenantUtils.MOVE_MEMBER_EXPLICITLY);
    }

    // If person changed to inactive, update the status
    if (WithStatus.Status.INACTIVE.equals(p.getStatus())
        && !WithStatus.Status.INACTIVE.equals(existing.getStatus())) {
      dao.updateAuthenticationDetails(p);
      // Log the change
      final String auditTrailUuid =
          auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, p, "person has been set to inactive");
      // Update any subscriptions
      dao.updateSubscriptions(p, auditTrailUuid, false);
    }

    // Automatically remove people from a position if they are inactive.
    if (WithStatus.Status.INACTIVE.equals(p.getStatus())) {
      // A user can reset 'themselves' if the account was incorrect ("This is not me")
      if (!user.getUuid().equals(p.getUuid())) {
        // Otherwise needs to be at least superuser
        AuthUtils.assertSuperuser(user);
      }
      final Position userPrimaryPosition = DaoUtils.getPosition(existing);
      final List<Position> allUserPositions =
          ResourceUtils.getAllUserPositions(engine.getContext(), existing, userPrimaryPosition);
      final Instant now = Instant.now();
      int numPositions =
          positionDao.removePersonFromPositions(p.getUuid(), userPrimaryPosition, now);
      if (numPositions > 0) {
        // Log the change
        final String auditTrailUuid = auditTrailDao.logUpdate(user, now, PersonDao.TABLE_NAME, p,
            String.format(
                "person has been removed from %s position(s) because they are now inactive",
                numPositions),
            Utils.getUnlinkedFromDetails("removed from: ", PositionDao.TABLE_NAME,
                allUserPositions));
        // Update any subscriptions
        allUserPositions
            .forEach(userPos -> positionDao.updateSubscriptions(userPos, auditTrailUuid, false));
        existing.setUpdatedAt(now);
        dao.updateSubscriptions(existing, auditTrailUuid, false);
      }
    }

    sanitizeBiographies(p);
    // TP-38: making a contact a user must not transfer them to another tenant
    if (AuthUtils.isAdmin(user) && !Boolean.TRUE.equals(existing.getUser())
        && Boolean.TRUE.equals(p.getUser()) && existing.getOwnerTenantUuid() != null) {
      final String newTenantUuid =
          AuthUtils.isPlatformAdmin(user) ? p.getTenantUuid() : user.getTenantUuid();
      if (newTenantUuid != null && !existing.getOwnerTenantUuid().equals(newTenantUuid)) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            TenantUtils.CONTACT_OF_OTHER_TENANT);
      }
    }

    final int numRows = dao.update(p);

    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process person update");
    }

    // Update Tenant access request:
    if (Boolean.TRUE.equals(p.getUser()) && DaoUtils.getUuid(p.getTenantAccessRequest()) != null) {
      final Instant now = Instant.now();
      dao.upsertPersonTenantAccessRequest(p.getTenantAccessRequest(), p, now);
      // Send email to the ANET administrators that a user requests access
      sendTenantAccessRequestEmail(p.getTenantAccessRequest(), p);
    } else {
      dao.deletePersonTenantAccessRequest(p.getUuid());
    }

    if (AuthUtils.isAdmin(user)) {
      userDao.updateUsers(p, p.getUsers());
      if (AuthUtils.isPlatformAdmin(user)) {
        // Only admin can update to any tenant
        dao.updateTenantForPerson(p.getTenantUuid(), p.getUuid(), Boolean.TRUE.equals(p.getUser()));
      } else {
        // ANET admin can only update users in their own tenant
        dao.updateTenantForPerson(user.getTenantUuid(), p.getUuid(),
            Boolean.TRUE.equals(p.getUser()));
      }
      if (!Objects.equals(existing.getTenantUuid(), dao.getByUuid(p.getUuid()).getTenantUuid())) {
        // Release their primary position in their previous tenant
        MembershipUtils.afterMembershipChange(user, p);
      }
    }

    emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, p.getUuid(), p.getEmailAddresses());
    personTenantProfileDao.save(p.getUuid(), p.getTenantProfile());

    DaoUtils.saveCustomSensitiveInformation(user, PersonDao.TABLE_NAME, p.getUuid(),
        p.customSensitiveInformationKey(), p.getCustomSensitiveInformation());

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, p);
    // Update any subscriptions
    dao.updateSubscriptions(p, auditTrailUuid, false);

    // GraphQL mutations *have* to return something, so we return the number of updated rows
    return numRows;
  }

  @GraphQLMutation(name = "updatePersonHistory")
  public int updatePersonHistory(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "person") Person p) {
    final Person user = DaoUtils.getUserFromContext(context);
    // TODO: ANET admins in the same tenant should also be allowed?
    AuthUtils.assertPlatformAdministrator(user);
    final Person existingPerson = dao.getByUuid(p.getUuid());
    if (existingPerson == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Person not found");
    }
    AuthUtils.assertAdministratorFor(user, existingPerson.getOwnerTenantUuid());

    final String existingPositionUuid = DaoUtils.getUuid(p.getPosition());
    ResourceUtils.validateHistoryInput(p.getUuid(), p.getPreviousPositions(), true,
        existingPositionUuid);

    final Person existing = dao.getByUuid(p.getUuid());
    existing.loadPreviousPositions(engine.getContext()).join();
    final int numRows = dao.updatePersonHistory(p);

    // Log the change
    final Instant now = Instant.now();
    final String auditTrailUuid = auditTrailDao.logUpdate(user, now, PersonDao.TABLE_NAME, p,
        "position history has been updated", Utils.getPreviousPositionsDetails(
            existing.getPreviousPositions(), p.getPreviousPositions(), true));
    // Update any subscriptions
    p.setUpdatedAt(now);
    dao.updateSubscriptions(p, auditTrailUuid, false);

    return numRows;
  }

  /**
   * TP-03: someone who belongs to a tenant cannot ask to join another one; only a platform
   * administrator moves them. A returning user, who is pending verification again, may ask to be
   * admitted to the tenant they still belong to.
   */
  private static void assertMayRequestAccess(final Person existing, final Person p) {
    final String requestedTenantUuid = DaoUtils.getUuid(p.getTenantAccessRequest());
    if (existing.getTenantUuid() != null && requestedTenantUuid != null
        && !(Boolean.TRUE.equals(existing.getPendingVerification())
            && existing.getTenantUuid().equals(requestedTenantUuid))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          TenantUtils.MEMBER_CANNOT_CHANGE_TENANT);
    }
  }

  private void assertCanUpdatePerson(final Person user, final Person existing) {
    if (!canCreateOrUpdatePerson(user, existing, false)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,
          "You do not have permissions to edit this person");
    }
  }

  @GraphQLMutation(name = "updatePersonPreferences")
  public Integer updatePersonPreferences(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "preferences") List<PersonPreference> preferences) {
    final Person user = DaoUtils.getUserFromContext(context);

    int totalRows = 0;
    for (PersonPreference preference : preferences) {
      final int numRows = personPreferenceDao.upsert(user, preference);
      if (numRows == 0) {
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
            "Couldn't upsert person preference: " + preference);
      }
      totalRows += numRows;
    }

    // Log the change
    auditTrailDao.logUpdate(user, Instant.now(), PersonDao.TABLE_NAME, user,
        "preferences have been updated");
    return totalRows;
  }

  @GraphQLQuery(name = "personList")
  public AnetBeanList<Person> search(@GraphQLRootContext GraphQLContext context,
      @GraphQLEnvironment ResolutionEnvironment env,
      @GraphQLArgument(name = "query") PersonSearchQuery query) {
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    return dao.search(Utils.getSubFields(env), query);
  }

  @GraphQLMutation(name = "approvePerson")
  public Integer approvePerson(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String personUuid,
      @GraphQLNonNull @GraphQLArgument(name = "tenant") Tenant tenant) {
    return approveOrDeletePerson(context, personUuid, tenant, true);
  }

  @GraphQLMutation(name = "deletePerson")
  public Integer deletePerson(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String personUuid) {
    return approveOrDeletePerson(context, personUuid, null, false);
  }

  public Integer approveOrDeletePerson(GraphQLContext context, String personUuid, Tenant tenant,
      boolean isApproved) {
    Person user = DaoUtils.getUserFromContext(context);
    final Person person = dao.getByUuid(personUuid);
    if (person == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Person not found");
    }

    AuthUtils.assertAdministrator(user);
    if (!Boolean.TRUE.equals(person.getPendingVerification())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Person is not pending verification");
    }
    // TP-03: an ANET administrator decides on pending users who asked to join the tenant they act
    // for, and only admits them to that tenant; platform administrators decide on all of them
    final String actingTenantUuid =
        AuthUtils.isPlatformAdmin(user) ? null : TenantUtils.getActingTenantUuid(context);
    if (actingTenantUuid != null) {
      final Tenant requested = person.loadTenantAccessRequest(engine.getContext()).join();
      if (requested == null || !actingTenantUuid.equals(requested.getUuid())
          || (isApproved && !actingTenantUuid.equals(DaoUtils.getUuid(tenant)))) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
      }
    }
    // TP-03/TP-22: an approved user joins an active tenant, which then owns their person record;
    // without one they could log in but see nothing, and nobody could manage them
    final Tenant joinedTenant =
        isApproved ? engine.getTenantDao().getByUuid(DaoUtils.getUuid(tenant)) : null;
    if (isApproved
        && (joinedTenant == null || joinedTenant.getStatus() != WithStatus.Status.ACTIVE)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Select an active tenant before allowing access");
    }

    if (!isApproved && actingTenantUuid != null) {
      // An ANET administrator declines the request to their tenant; deleting the pending person
      // is for platform administrators
      dao.deletePersonTenantAccessRequest(personUuid);
      auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, person,
          "request to join a tenant has been declined");
      return 1;
    }

    final int numRows = isApproved ? dao.approve(person) : dao.delete(personUuid);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
          "Couldn't " + (isApproved ? "approve" : "delete") + " person");
    }

    if (isApproved) {
      dao.updateTenantForPerson(joinedTenant.getUuid(), person.getUuid(),
          Boolean.TRUE.equals(person.getUser()));
      dao.deletePersonTenantAccessRequest(personUuid);
    }

    // Log the change
    final String auditTrailUuid;
    if (isApproved) {
      auditTrailUuid = auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, person,
          "person has been allowed access",
          Utils.getTextDetails(String.format("as a member of %s", joinedTenant.getName())));
      MembershipUtils.afterMembershipChange(user, person);
    } else {
      auditTrailUuid = auditTrailDao.logDelete(user, PersonDao.TABLE_NAME, person,
          "person has been denied access");
    }
    // Update any subscriptions
    dao.updateSubscriptions(person, auditTrailUuid, !isApproved);

    return numRows;
  }

  @GraphQLQuery(name = "me")
  @AllowUnverifiedUsers
  public Person getCurrentUser(@GraphQLRootContext GraphQLContext context) {
    final Person user = DaoUtils.getUserFromContext(context);
    if (DaoUtils.isNewUser(user)) {
      return user; // New user tries to onboard!
    }
    final Person currentUser = dao.getByUuid(DaoUtils.getUuid(user));
    // Set current tenant
    currentUser.setCurrentTenantUuid(user.getCurrentTenantUuid());
    return currentUser;
  }

  @GraphQLMutation(name = "updateMe")
  @AllowUnverifiedUsers
  public Integer updateCurrentUser(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "person") Person p,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    p.checkAndFixCustomFields();

    final Person user = DaoUtils.getUserFromContext(context);
    if (!Objects.equals(DaoUtils.getUuid(user), p.getUuid())) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You can only update yourself");
    }

    final Person existing;
    if (DaoUtils.isNewUser(user)) {
      existing = user; // New user tries to onboard!
    } else {
      existing = dao.getByUuid(p.getUuid());
      DaoUtils.assertObjectIsFresh(p, existing, force);
    }

    // Only admins can update user/domainUsername
    if (!AuthUtils.isAdmin(user)) {
      p.setUser(existing.getUser());
      p.setUsers(existing.getUsers());
    }

    validateEmails(p);

    assertMayRequestAccess(existing, p);

    final Boolean automaticallyAllowAllNewUsers =
        (Boolean) dict.getDictionaryEntry("automaticallyAllowAllNewUsers");
    if (Boolean.FALSE.equals(automaticallyAllowAllNewUsers)) {
      // Users can not verify their own account!
      p.setPendingVerification(existing.getPendingVerification());
    }

    // TP-03/TP-22: when no approval is required, a user without a tenant joins the active tenant
    // they ask for at once: while onboarding, and also when already verified. Validate before
    // inserting/updating anything.
    final boolean asksToJoin = Boolean.TRUE.equals(existing.getPendingVerification())
        ? Boolean.FALSE.equals(p.getPendingVerification())
        : existing.getTenantUuid() == null && DaoUtils.getUuid(p.getTenantAccessRequest()) != null;
    final boolean automaticallyAdmit = Boolean.TRUE.equals(automaticallyAllowAllNewUsers)
        && Boolean.TRUE.equals(p.getUser()) && asksToJoin;
    final String joinedTenantUuid = automaticallyAdmit
        ? TenantUtils.getActiveTenantUuid(DaoUtils.getUuid(p.getTenantAccessRequest()),
            "Select an active tenant before allowing access")
        : null;
    p.setOwnerTenantUuid(automaticallyAdmit ? joinedTenantUuid : existing.getOwnerTenantUuid());

    sanitizeBiographies(p);

    final int numRows;
    if (DaoUtils.isNewUser(user)) {
      dao.insert(p);
      numRows = 1;
    } else {
      numRows = dao.update(p);
      if (numRows == 0) {
        throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process person update");
      }
    }

    emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, p.getUuid(), p.getEmailAddresses());
    personTenantProfileDao.save(p.getUuid(), p.getTenantProfile());

    MembershipMovePreview attachmentChanges = null;
    if (automaticallyAdmit) {
      if (DaoUtils.isNewUser(user)) {
        dao.updateTenantForPerson(joinedTenantUuid, p.getUuid(), true);
      } else {
        // TP-11: a former member of another tenant may still have attachments there; these are
        // handled as in an approved request
        final TenantDao tenantDao = engine.getTenantDao();
        attachmentChanges = tenantDao.moveMember(p, tenantDao.getByUuid(joinedTenantUuid),
            tenantDao.getMembershipMovePreview(p.getUuid(), joinedTenantUuid).getAcknowledgement());
      }
      p.setTenantUuid(joinedTenantUuid);
      p.setTenantAccessRequests(null);
      MembershipUtils.afterMembershipChange(p, p);
    }

    if (DaoUtils.isNewUser(user)) {
      userDao.updateUsers(p, p.getUsers());
      if (Boolean.FALSE.equals(automaticallyAllowAllNewUsers)) {
        // Email admins that a new user has enrolled
        sendNewUserEmail(p);
      }

      // Log the change; creator is `p` because it has the uuid
      auditTrailDao.logCreate(p, PersonDao.TABLE_NAME, p);
    } else {
      // Log the change
      final String auditTrailUuid = auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, p);
      // Update any subscriptions
      dao.updateSubscriptions(p, auditTrailUuid, false);
    }
    if (automaticallyAdmit) {
      auditTrailDao.logUpdate(p, TenantDao.TABLE_NAME,
          engine.getTenantDao().getByUuid(joinedTenantUuid),
          "person has joined this tenant; no approval was required",
          Utils.getLinkedToDetails(PersonDao.TABLE_NAME, p.getUuid()));
    }
    if (attachmentChanges != null && !attachmentChanges.isEmpty()) {
      auditTrailDao.logUpdate(p, PersonDao.TABLE_NAME, p,
          "attachments have been moved or unlinked because the person joined another tenant",
          Utils.getTextDetails(String.format("%d attachment(s) moved, %d unlinked",
              attachmentChanges.getTransfers().size(), attachmentChanges.getDetachments().size())));
    }

    // Update Tenant access request:
    if (Boolean.TRUE.equals(p.getUser()) && DaoUtils.getUuid(p.getTenantAccessRequest()) != null) {
      final Instant now = Instant.now();
      dao.upsertPersonTenantAccessRequest(p.getTenantAccessRequest(), p, now);
      // Send email to the ANET administrators that a user requests access
      sendTenantAccessRequestEmail(p.getTenantAccessRequest(), p);
    } else {
      dao.deletePersonTenantAccessRequest(p.getUuid());
    }

    // GraphQL mutations *have* to return something, so we return the number of updated rows
    return numRows;
  }

  @GraphQLMutation(name = "mergePeople")
  public Integer mergePeople(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "loserUuid") String loserUuid,
      @GraphQLArgument(name = "winnerPerson") Person winner,
      @GraphQLArgument(name = "useWinnerPositionHistory",
          defaultValue = "true") boolean useWinnerPositionHistory) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertAdministrator(user);

    final String winnerUuid = DaoUtils.getUuid(winner);
    if (loserUuid.equals(winnerUuid)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "You selected the same person twice");
    }

    final Person existingWinner = dao.getByUuid(winnerUuid);
    if (existingWinner == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Winner not found");
    }

    final Person loser = dao.getByUuid(loserUuid);
    if (loser == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Loser not found");
    }

    if (!AuthUtils.isPlatformAdmin(user) && (!AuthUtils.isFromNoOrSameTenant(user, winner)
        || !AuthUtils.isFromNoOrSameTenant(user, existingWinner)
        || !AuthUtils.isFromNoOrSameTenant(user, loser))) {
      // ANET admins can't merge people from different tenants
      throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, AuthUtils.UNAUTH_MESSAGE);
    }
    if (loser.getOwnerTenantUuid() == null) {
      // TP-51: e.g. a user who onboarded again after their username changed
      AuthUtils.assertPlatformAdministrator(user);
      if (existingWinner.getOwnerTenantUuid() != null) {
        // TP-04: owned by the tenant the administrator acts for
        AuthUtils.assertAdministratorFor(user, existingWinner.getOwnerTenantUuid());
      }
      // Merging is no admission: the survivor is as much a (verified) user as they already were
      winner.setUser(existingWinner.getUser());
      winner.setPendingVerification(existingWinner.getPendingVerification());
    } else {
      if (existingWinner.getOwnerTenantUuid() == null) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            TenantUtils.MERGE_KEEPS_UNASSIGNED);
      }
      // TP-39: only people of the same tenant can be merged
      TenantUtils.assertSameOwner(existingWinner, loser);
      // TP-04: owned by the tenant the administrator acts for
      AuthUtils.assertAdministratorForAll(user, existingWinner, loser);
    }

    sanitizeBiographies(winner);
    int numRows = dao.mergePeople(winner, loser, useWinnerPositionHistory);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process merge operation, error occurred while updating merged person relation information.");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(user, PersonDao.TABLE_NAME, winner,
        "a person has been merged into it",
        Utils.getElementDetails("merged person: ", PersonDao.TABLE_NAME, loser.getUuid()));
    // Update any subscriptions
    dao.updateSubscriptions(winner, auditTrailUuid, false);

    // GraphQL mutations *have* to return something, so we return the number of updated rows
    return numRows;
  }

  private static void sanitizeBiographies(final Person p) {
    p.setBiography(sanitizeBiography(p.getBiography()));
    final PersonTenantProfile tenantProfile = p.getTenantProfile();
    if (tenantProfile != null) {
      tenantProfile.setBiography(sanitizeBiography(tenantProfile.getBiography()));
    }
  }

  private static String sanitizeBiography(final String biography) {
    return Utils.isEmptyHtml(biography) ? null : Utils.sanitizeHtml(biography);
  }

  private void validateEmails(final Person p) {
    if (!Boolean.TRUE.equals(p.getUser())) {
      return;
    }
    if (p.getEmailAddresses() != null) {
      validateEmail(p.getEmailAddresses());
    }
    final PersonTenantProfile tenantProfile = p.getTenantProfile();
    if (tenantProfile != null && tenantProfile.getEmailAddresses() != null) {
      validateEmail(tenantProfile.getEmailAddresses());
    }
  }

  private void validateEmail(final List<EmailAddress> emailAddresses) {
    for (final EmailAddress emailAddress : emailAddresses) {
      validateEmail(emailAddress.getAddress());
    }
  }

  private void validateEmail(String emailInput) {
    if (Utils.isEmptyOrNull(emailInput)) {
      return;
    }
    final String[] splittedEmail = emailInput.split("@");
    if (splittedEmail.length < 2 || splittedEmail[1].isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Please provide a valid email address");
    }

    @SuppressWarnings("unchecked")
    final List<String> allowedDomainNames = ((List<String>) dict.getDictionaryEntry("domainNames"))
        .stream().map(String::toLowerCase).toList();

    if (!Utils.isEmailAllowed(emailInput, allowedDomainNames)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, validateEmailErrorMessage());
    }
  }

  private String validateEmailErrorMessage() {
    final String supportEmailAddr = (String) dict.getDictionaryEntry("SUPPORT_EMAIL_ADDR");
    final String messageBody =
        "Only valid email domain names are allowed. If your email domain name is not in the list, please contact the support team";
    final String errorMessage = Utils.isEmptyOrNull(supportEmailAddr) ? messageBody
        : String.format("%s at %s", messageBody, supportEmailAddr);
    return errorMessage;
  }

  private void sendNewUserEmail(Person p) {
    final NewUserEmail action = new NewUserEmail();
    action.setPersonUuid(DaoUtils.getUuid(p));
    dao.sendEmailToPlatformAdmins(action, DaoUtils.getUuid(p.getTenantAccessRequest()));
  }

  private void sendTenantAccessRequestEmail(Tenant t, Person p) {
    final TenantAccessRequestEmail action = new TenantAccessRequestEmail();
    action.setTenantUuid(DaoUtils.getUuid(t));
    action.setPersonUuid(DaoUtils.getUuid(p));
    dao.sendEmailToAdministrators(t, action);
  }
}
