package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.database.UserDao;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.AnetBeanList_Attachment;
import mil.dds.anet.test.client.ApprovalStepInput;
import mil.dds.anet.test.client.ApprovalStepType;
import mil.dds.anet.test.client.Attachment;
import mil.dds.anet.test.client.AttachmentInput;
import mil.dds.anet.test.client.AttachmentSearchQueryInput;
import mil.dds.anet.test.client.AuthorizationGroup;
import mil.dds.anet.test.client.AuthorizationGroupInput;
import mil.dds.anet.test.client.EntityAvatarInput;
import mil.dds.anet.test.client.GenericRelatedObjectInput;
import mil.dds.anet.test.client.Location;
import mil.dds.anet.test.client.LocationInput;
import mil.dds.anet.test.client.MembershipMovePreview;
import mil.dds.anet.test.client.Note;
import mil.dds.anet.test.client.NoteInput;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.OrganizationInput;
import mil.dds.anet.test.client.OrganizationSearchQueryInput;
import mil.dds.anet.test.client.OrganizationTransferPreview;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonInput;
import mil.dds.anet.test.client.PersonSearchQueryInput;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionInput;
import mil.dds.anet.test.client.PositionRole;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.Report;
import mil.dds.anet.test.client.ReportInput;
import mil.dds.anet.test.client.ReportPerson;
import mil.dds.anet.test.client.ReportSensitiveInformationInput;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.client.TaskInput;
import mil.dds.anet.test.client.Tenant;
import mil.dds.anet.test.client.TenantInput;
import mil.dds.anet.test.client.User;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.assertj.core.api.InstanceOfAssertFactories;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.web.reactive.function.client.WebClientResponseException;

class TenantOwnershipTest extends AnetApplicationTest {

  @Autowired
  private OrganizationDao organizationDao;

  @Autowired
  private PositionDao positionDao;

  @Autowired
  private PersonDao personDao;

  @Autowired
  private UserDao userDao;

  private static final String INITIAL_TENANT = "Tenant #1";
  private static final String ACTIVE_TENANT = "Department Q";
  private static final String INACTIVE_TENANT = "Test Facility";
  // A base-data user that is otherwise not used by the server-side tests
  private static final String MOVING_USER = "dwight";
  // A platform administrator who is otherwise not used by these tests
  private static final String OTHER_ADMIN = "michael";

  private static final String TENANT_FIELDS =
      "{ uuid name status emailAddresses updatedAt defaultApprovalOrganization { uuid }"
          + " members { uuid familyName givenName } }";
  private static final String OWNED_FIELDS = "{ uuid ownerTenant { uuid name } }";
  private static final String SENSITIVE_FIELDS =
      "{ uuid intent state updatedAt allTenants reportSensitiveInformation { uuid text }"
          + " reportPeople { uuid primary author attendee interlocutor } }";
  private static final String TRANSFER_FIELDS = "{ blockers acknowledgement"
      + " transfers { attachmentUuid relatedObjectType relatedObjectUuid avatar }"
      + " detachments { attachmentUuid relatedObjectType relatedObjectUuid avatar } }";
  private static final String MOVE_FIELDS = "{ acknowledgement"
      + " transfers { attachmentUuid avatar } detachments { attachmentUuid avatar } }";
  private static final String ATTACHMENT_FIELDS =
      "{ uuid fileName mimeType classification caption description isPublic updatedAt }";
  private static final String ATTACHMENT_USAGE_FIELDS =
      "{ uuid attachments { uuid } entityAvatar { attachmentUuid } }";
  private static final String LOCATION_FIELDS =
      "{ uuid name status type lat lng updatedAt ownerTenant { uuid name } }";
  private static final String PERSON_POSITION_FIELDS =
      "{ uuid familyName givenName user position { uuid } ownerTenant { uuid name } }";
  private static final String POSITION_FIELDS = "{ uuid name type organization { uuid } }";
  private static final String PERSON_OWNED_FIELDS = "{ uuid user ownerTenant { uuid name } }";

  @Test
  void testNewRecordsAreOwnedByActingTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);

    final Location location = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(OWNED_FIELDS, TestData.createLocationInput("Owned location", 50.1, 5.1)));
    assertOwner(location.getOwnerTenant(), initialTenant);

    final Note note = withCredentials(jackUser, t -> mutationExecutor.createNote(OWNED_FIELDS,
        createNoteInput("Owned note", "locations", location.getUuid())));
    assertOwner(note.getOwnerTenant(), initialTenant);

    // Existing (backfilled) records belong to the initial tenant as well
    final Person jack = withCredentials(jackUser, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(jack.getOwnerTenant(), initialTenant);
  }

  @Test
  void testActingTenantFollowsMembership() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Tenant inactiveTenant = getTenant(INACTIVE_TENANT);
    final Person user = withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(user.getOwnerTenant(), initialTenant);
    // Moving to another tenant releases the primary position, so remember it
    final Position originalPosition =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition();
    assertThat(originalPosition).isNotNull();

    try {
      // Move the user: membership and person owner change together
      updateMembers(activeTenant, user, true);
      final Person moved = withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
      assertOwner(moved.getOwnerTenant(), activeTenant);

      // New records are owned by the new membership tenant
      final Note note = withCredentials(MOVING_USER, t -> mutationExecutor.createNote(OWNED_FIELDS,
          createNoteInput("Moved note", "people", user.getUuid())));
      assertOwner(note.getOwnerTenant(), activeTenant);

      // Without a membership the user is treated as unverified and cannot create records
      updateMembers(activeTenant, user, false);
      final Note unassignedNote = withCredentials(MOVING_USER, t -> mutationExecutor
          .createNote(OWNED_FIELDS, createNoteInput("Unassigned note", "people", user.getUuid())));
      assertThat(unassignedNote).isNull();
      // Nor with a membership of an inactive tenant
      updateMembers(inactiveTenant, user, true);
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.createNote(OWNED_FIELDS,
              createNoteInput("Inactive tenant note", "people", user.getUuid()))));
    } finally {
      // Restore the original membership and position
      updateMembers(initialTenant, user, true);
      putPersonInPosition(adminUser, originalPosition.getUuid(), user);
    }
    final Person restored =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(restored.getOwnerTenant(), initialTenant);
  }

  @Test
  void testAdministratorsActWithinTheirTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    final Person movingUser = withCredentials(MOVING_USER,
        t -> queryExecutor.me("{ uuid familyName givenName user ownerTenant { uuid } }"));

    // Records of the initial tenant
    final Location location1 = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(LOCATION_FIELDS, TestData.createLocationInput("Admin scope 1", 50.2, 5.2)));
    final Location location2 = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(LOCATION_FIELDS, TestData.createLocationInput("Admin scope 2", 50.3, 5.3)));
    // Shared with the user's tenant, as the client does
    final ReportInput reportInput = ReportInput.builder().withIntent("Admin scope draft report")
        .withReportPeople(getReportPeopleInput(List.of(personToReportAuthor(getJackJackson()))))
        .withTenants(List.of(getTenantInput(initialTenant))).build();
    final Report draft =
        withCredentials(jackUser, t -> mutationExecutor.createReport(OWNED_FIELDS, reportInput));
    final PersonInput movingUserInput = PersonInput.builder().withUuid(movingUser.getUuid())
        .withFamilyName(movingUser.getFamilyName()).withGivenName(movingUser.getGivenName())
        .withUser(true).build();
    final LocationInput location1Input = getLocationInput(location1);

    try {
      // Move the other administrator to Department Q; they now act for that tenant
      moveAdministrator(otherAdmin, activeTenant);

      // Being a platform administrator does not allow changing or merging the initial tenant's
      // records
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updateLocation("", true, location1Input)));
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.mergeLocations("", location2.getUuid(), location1Input)));
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updatePerson("", true, movingUserInput)));

      // Records of Department Q are out of reach of the initial tenant's administrator
      final Location location3 =
          withCredentials(OTHER_ADMIN, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
              TestData.createLocationInput("Admin scope 3", 50.4, 5.4)));
      assertOwner(location3.getOwnerTenant(), activeTenant);
      final LocationInput location3Input = getLocationInput(location3);
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.updateLocation("", true, location3Input)));
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.mergeLocations("", location3.getUuid(), location1Input)));
      final Integer nrUpdated = withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updateLocation("", true, location3Input));
      assertThat(nrUpdated).isOne();

      // The initial tenant's administrator can see its draft report
      final Report seen =
          withCredentials(adminUser, t -> queryExecutor.report(OWNED_FIELDS, draft.getUuid()));
      assertOwner(seen.getOwnerTenant(), initialTenant);
    } finally {
      // Restore the original membership
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
      withCredentials(adminUser, t -> mutationExecutor.deleteReport("", draft.getUuid()));
    }
    final Person restored =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    assertOwner(restored.getOwnerTenant(), initialTenant);
  }

  @Test
  void testPrimaryPositionFollowsMembership() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person user = withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    final Position originalPosition = user.getPosition();
    assertThat(originalPosition).isNotNull();

    try {
      // Joining another tenant releases the primary position of the previous tenant (TP-02)
      updateMembers(activeTenant, user, true);
      final Person moved =
          withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
      assertThat(moved.getPosition()).isNull();

      // and the user cannot get a primary position outside their tenant
      expectError(WebClientResponseException.BadRequest.class,
          () -> putPersonInPosition(adminUser, originalPosition.getUuid(), user));
    } finally {
      // Restore the original membership and position
      updateMembers(initialTenant, user, true);
      putPersonInPosition(adminUser, originalPosition.getUuid(), user);
    }
    final Person restored =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    assertThat(restored.getPosition().getUuid()).isEqualTo(originalPosition.getUuid());
  }

  @Test
  void testAuthorityBindingsStayWithinTheTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();

    try {
      // An administrator acting for Department Q sets up an organization with a position there
      moveAdministrator(otherAdmin, activeTenant);
      final OrganizationInput foreignOrganizationInput = OrganizationInput.builder()
          .withShortName("Department Q bindings").withStatus(Status.ACTIVE).build();
      final Organization foreignOrganization = withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.createOrganization(OWNED_FIELDS, foreignOrganizationInput));
      assertOwner(foreignOrganization.getOwnerTenant(), activeTenant);
      final PositionInput foreignPositionInput =
          PositionInput.builder().withName("Department Q bindings position")
              .withType(PositionType.REGULAR).withRole(PositionRole.MEMBER)
              .withStatus(Status.ACTIVE)
              .withOrganization(
                  OrganizationInput.builder().withUuid(foreignOrganization.getUuid()).build())
              .build();
      final Position foreignPosition = withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.createPosition(POSITION_FIELDS, foreignPositionInput));
      final PositionInput foreignPositionRef =
          PositionInput.builder().withUuid(foreignPosition.getUuid()).build();

      // The initial tenant cannot bind it as administrative or responsible position (TP-27)
      final AuthorizationGroupInput community = AuthorizationGroupInput.builder()
          .withName("Foreign administrators").withStatus(Status.ACTIVE)
          .withAdministrativePositions(List.of(foreignPositionRef)).build();
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.createAuthorizationGroup(OWNED_FIELDS, community)));
      final TaskInput task = TestData.createTaskInput("TB1", "Foreign responsible", "Test");
      task.setResponsiblePositions(List.of(foreignPositionRef));
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(adminUser, t -> mutationExecutor.createTask(OWNED_FIELDS, task)));
      final OrganizationInput organization = OrganizationInput.builder()
          .withShortName("Foreign administrating").withStatus(Status.ACTIVE)
          .withAdministratingPositions(List.of(foreignPositionRef)).build();
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.createOrganization(OWNED_FIELDS, organization)));

      // nor as approver (TP-16/TP-21)
      final LocationInput location = TestData.createLocationInput("Foreign approvers", 50.6, 5.6);
      location.setApprovalSteps(List.of(ApprovalStepInput.builder().withName("Foreign step")
          .withType(ApprovalStepType.REPORT_APPROVAL).withApprovers(List.of(foreignPositionRef))
          .build()));
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.createLocation(OWNED_FIELDS, location)));

      // and the position cannot be moved into an organization of the initial tenant
      final Person admin = withCredentials(adminUser, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
      final PositionInput moved = PositionInput.builder().withUuid(foreignPosition.getUuid())
          .withName(foreignPosition.getName()).withType(PositionType.REGULAR)
          .withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE)
          .withOrganization(OrganizationInput.builder()
              .withUuid(getPersonPositionOrganizationUuid(admin)).build())
          .build();
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updatePosition("", true, moved)));
    } finally {
      // Restore the original membership
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
    }
  }

  @Test
  void testMergesAndTransfersStayWithinTheTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    final Location location1 = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(LOCATION_FIELDS, TestData.createLocationInput("Merge scope 1", 50.7, 5.7)));
    final Location location2 = withCredentials(adminUser, t -> mutationExecutor
        .createLocation(LOCATION_FIELDS, TestData.createLocationInput("Merge scope 2", 50.8, 5.8)));
    final PersonInput contactInput = PersonInput.builder().withFamilyName("Merge scope contact")
        .withStatus(Status.ACTIVE).withUser(false).build();
    final Person contact = withCredentials(adminUser,
        t -> mutationExecutor.createPerson(PERSON_OWNED_FIELDS, contactInput));
    assertOwner(contact.getOwnerTenant(), initialTenant);

    try {
      moveAdministrator(otherAdmin, activeTenant);
      final String foreignPositionUuid =
          withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
              .getUuid();
      final Location foreignLocation =
          withCredentials(OTHER_ADMIN, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
              TestData.createLocationInput("Merge scope foreign", 50.9, 5.9)));

      // TP-39: records of different tenants cannot be merged, in either direction
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(adminUser, t -> mutationExecutor.mergeLocations("",
              foreignLocation.getUuid(), getLocationInput(location1))));
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(OTHER_ADMIN, t -> mutationExecutor.mergeLocations("",
              location1.getUuid(), getLocationInput(foreignLocation))));

      // A merge cannot bind another tenant's position as approver of the survivor (TP-16/TP-21)
      final LocationInput foreignApprover = getLocationInput(location1);
      foreignApprover.setApprovalSteps(List.of(ApprovalStepInput.builder().withName("Foreign step")
          .withType(ApprovalStepType.REPORT_APPROVAL)
          .withApprovers(List.of(PositionInput.builder().withUuid(foreignPositionUuid).build()))
          .build()));
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.mergeLocations("", location2.getUuid(), foreignApprover)));
      // while the same merge without it succeeds
      final Integer nrMerged = withCredentials(adminUser, t -> mutationExecutor.mergeLocations("",
          location2.getUuid(), getLocationInput(location1)));
      assertThat(nrMerged).isOne();

      // TP-38: making a contact a user of another tenant would transfer them
      final PersonInput toForeignUser = PersonInput.builder().withUuid(contact.getUuid())
          .withFamilyName("Merge scope contact").withStatus(Status.ACTIVE).withUser(true)
          .withTenant(getTenantInput(activeTenant)).build();
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.updatePerson("", true, toForeignUser)));
      final Person unchanged = withCredentials(adminUser,
          t -> queryExecutor.person(PERSON_OWNED_FIELDS, contact.getUuid()));
      assertThat(unchanged.getUser()).isNotEqualTo(Boolean.TRUE);
      assertOwner(unchanged.getOwnerTenant(), initialTenant);
    } finally {
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
    }
  }

  @Test
  void testMergeKeepsRecordsOfOtherTenants() {
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    final Organization survivor = createMergeOrganization(adminUser, "TP40-S", null);
    final Organization duplicate = createMergeOrganization(adminUser, "TP40-D", null);

    try {
      moveAdministrator(otherAdmin, activeTenant);
      // TP-26: another tenant's organization may have its parent in this tenant
      final Organization foreignChild =
          createMergeOrganization(OTHER_ADMIN, "TP40-F", duplicate.getUuid());
      assertOwner(foreignChild.getOwnerTenant(), activeTenant);

      // TP-40: merging the duplicate away would re-parent the other tenant's organization
      final OrganizationInput survivorInput = getOrganizationInput(survivor);
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.mergeOrganizations("", duplicate.getUuid(), survivorInput)));
      final Organization kept = withCredentials(adminUser,
          t -> queryExecutor.organization(OWNED_FIELDS, duplicate.getUuid()));
      assertThat(kept).isNotNull();

      // while merging the other way round leaves the other tenant's organization alone
      final OrganizationInput duplicateInput = getOrganizationInput(duplicate);
      final Integer nrMerged = withCredentials(adminUser,
          t -> mutationExecutor.mergeOrganizations("", survivor.getUuid(), duplicateInput));
      assertThat(nrMerged).isOne();
    } finally {
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
    }
  }

  private Organization createMergeOrganization(String user, String shortName,
      String parentOrgUuid) {
    final OrganizationInput input = OrganizationInput.builder().withShortName(shortName)
        .withLongName(shortName + " merge scope").withStatus(Status.ACTIVE)
        .withParentOrg(parentOrgUuid == null ? null
            : OrganizationInput.builder().withUuid(parentOrgUuid).build())
        .build();
    return withCredentials(user, t -> mutationExecutor.createOrganization(
        "{ uuid shortName longName status updatedAt" + " ownerTenant { uuid name } }", input));
  }

  @Test
  void testDefaultApprovalOrganizationIsOwnedByTheTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    assertThat(initialTenant.getDefaultApprovalOrganization()).isNotNull();

    // TP-24: another tenant's organization cannot be a tenant's default approval organization
    final TenantInput foreignDefault = getTenantInput(activeTenant);
    foreignDefault.setDefaultApprovalOrganization(OrganizationInput.builder()
        .withUuid(initialTenant.getDefaultApprovalOrganization().getUuid()).build());
    expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
        t -> mutationExecutor.updateTenant("", true, foreignDefault)));
    assertThat(getTenant(ACTIVE_TENANT).getDefaultApprovalOrganization()).isNull();
  }

  @Test
  void testReportAuthorsAndAdvisorBelongToTheReportTenant() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person jack = withCredentials(jackUser, t -> queryExecutor.me(PERSON_POSITION_FIELDS));

    // TP-14: a contact (no ANET user) cannot be designated as author
    final PersonInput contactInput = PersonInput.builder().withFamilyName("Report scope contact")
        .withStatus(Status.ACTIVE).withUser(false).build();
    final Person contact = withCredentials(adminUser,
        t -> mutationExecutor.createPerson(PERSON_POSITION_FIELDS, contactInput));
    final ReportInput contactAuthor = createReportInput("Report scope contact author",
        personToPrimaryReportAuthor(jack), personToReportAuthor(contact));
    expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(jackUser,
        t -> mutationExecutor.createReport(OWNED_FIELDS, contactAuthor)));

    // TP-19: being an administrator alone does not allow submitting someone else's report
    final ReportInput draftInput =
        createReportInput("Report scope draft", personToPrimaryReportAuthor(jack));
    final Report draft =
        withCredentials(jackUser, t -> mutationExecutor.createReport(OWNED_FIELDS, draftInput));
    expectError(WebClientResponseException.Forbidden.class,
        () -> withCredentials(adminUser, t -> mutationExecutor.submitReport("", draft.getUuid())));

    final Person movingUser =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    assertThat(movingUser.getPosition()).isNotNull();
    final ReportInput movingDraftInput =
        createReportInput("Report scope moving author", personToPrimaryReportAuthor(movingUser));
    final Report movingDraft = withCredentials(MOVING_USER,
        t -> mutationExecutor.createReport(OWNED_FIELDS, movingDraftInput));
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    try {
      // TP-14: an author who moves to another tenant keeps the attribution, not the permission
      updateMembers(activeTenant, movingUser, true);
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(MOVING_USER,
          t -> mutationExecutor.submitReport("", movingDraft.getUuid())));

      // TP-18: the primary advisor's report position must be in an organization of the tenant
      moveAdministrator(otherAdmin, activeTenant);
      final Person foreignAdvisor =
          withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
      final ReportInput foreignAdvisorInput = createReportInput("Report scope foreign advisor",
          personToReportAuthor(jack), personToPrimaryReportPerson(foreignAdvisor, false));
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(jackUser,
          t -> mutationExecutor.createReport(OWNED_FIELDS, foreignAdvisorInput)));
    } finally {
      // Restore the original memberships and positions
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
      updateMembers(initialTenant, movingUser, true);
      putPersonInPosition(adminUser, movingUser.getPosition().getUuid(), movingUser);
    }

    // Back in the report's tenant, the author is eligible again
    final Integer nrDeleted =
        withCredentials(MOVING_USER, t -> mutationExecutor.deleteReport("", movingDraft.getUuid()));
    assertThat(nrDeleted).isOne();
    final Integer nrDraftsDeleted =
        withCredentials(jackUser, t -> mutationExecutor.deleteReport("", draft.getUuid()));
    assertThat(nrDraftsDeleted).isOne();
  }

  private static ReportInput createReportInput(String intent, ReportPerson... reportPeople) {
    return ReportInput.builder().withIntent(intent).withAllTenants(true)
        .withReportPeople(getReportPeopleInput(List.of(reportPeople))).build();
  }

  @Test
  void testAttachmentVisibility() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    // A draft report, shared only with its own tenant, with an attachment
    final ReportInput reportInput = ReportInput.builder().withIntent("Attachment scope report")
        .withReportPeople(getReportPeopleInput(List.of(personToReportAuthor(getJackJackson()))))
        .withTenants(List.of(getTenantInput(initialTenant))).build();
    final Report report =
        withCredentials(jackUser, t -> mutationExecutor.createReport(OWNED_FIELDS, reportInput));
    final String reportAttachmentUuid = withCredentials(jackUser, t -> mutationExecutor
        .createAttachment("", createAttachmentInput("report.png", "reports", report.getUuid())));
    final AttachmentSearchQueryInput reportAttachmentQuery =
        AttachmentSearchQueryInput.builder().withRelatedObjectUuid(report.getUuid()).build();
    // A location, readable by all tenants, with an attachment that is also its avatar
    final Location location =
        withCredentials(adminUser, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
            TestData.createLocationInput("Attachment scope", 50.5, 5.5)));
    final String locationAttachmentUuid =
        withCredentials(adminUser, t -> mutationExecutor.createAttachment("",
            createAttachmentInput("location.png", "locations", location.getUuid())));
    final Integer nrAvatars = withCredentials(adminUser, t -> mutationExecutor
        .createOrUpdateEntityAvatar("", createAvatarInput(location, locationAttachmentUuid)));
    assertThat(nrAvatars).isOne();

    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    try {
      moveAdministrator(otherAdmin, activeTenant);

      // TP-20: another tenant cannot reach the attachment of a report it cannot read
      expectError(WebClientResponseException.NotFound.class, () -> withCredentials(OTHER_ADMIN,
          t -> queryExecutor.attachment("{ uuid }", reportAttachmentUuid)));
      final AnetBeanList_Attachment hidden = withCredentials(OTHER_ADMIN,
          t -> queryExecutor.attachmentList(getListFields("{ uuid }"), reportAttachmentQuery));
      assertThat(hidden.getTotalCount()).isZero();
      assertThat(getRestStatus(OTHER_ADMIN, "/api/attachment/view/" + reportAttachmentUuid))
          .isEqualTo(HttpStatus.NOT_FOUND);
      assertThat(getRestStatus(OTHER_ADMIN, "/api/attachment/download/" + reportAttachmentUuid))
          .isEqualTo(HttpStatus.NOT_FOUND);

      // Once made public, every tenant can see it
      final Attachment reportAttachment = withCredentials(jackUser,
          t -> queryExecutor.attachment(ATTACHMENT_FIELDS, reportAttachmentUuid));
      final AttachmentInput publicInput = getInput(reportAttachment, AttachmentInput.class);
      publicInput.setIsPublic(true);
      withCredentials(jackUser, t -> mutationExecutor.updateAttachment("", publicInput, false));
      final Attachment seen = withCredentials(OTHER_ADMIN,
          t -> queryExecutor.attachment(ATTACHMENT_FIELDS, reportAttachmentUuid));
      assertThat(seen.getIsPublic()).isTrue();
      final AnetBeanList_Attachment found = withCredentials(OTHER_ADMIN,
          t -> queryExecutor.attachmentList(getListFields("{ uuid }"), reportAttachmentQuery));
      assertThat(found.getTotalCount()).isOne();
      // but only its own tenant can change it
      final AttachmentInput privateInput = getInput(seen, AttachmentInput.class);
      privateInput.setIsPublic(false);
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.updateAttachment("", privateInput, false)));

      // Whoever can read the record an attachment is linked to can see the attachment
      final Location foreignView = withCredentials(OTHER_ADMIN,
          t -> queryExecutor.location(ATTACHMENT_USAGE_FIELDS, location.getUuid()));
      assertThat(foreignView.getAttachments()).extracting(Attachment::getUuid)
          .containsExactly(locationAttachmentUuid);
      assertThat(foreignView.getEntityAvatar()).isNotNull();
      final Attachment locationAttachment = withCredentials(OTHER_ADMIN,
          t -> queryExecutor.attachment(ATTACHMENT_FIELDS, locationAttachmentUuid));
      assertThat(locationAttachment.getIsPublic()).isFalse();

      // TP-11: but it cannot become the avatar of another tenant's record
      final Location foreignLocation =
          withCredentials(OTHER_ADMIN, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
              TestData.createLocationInput("Attachment scope Q", 50.6, 5.6)));
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(OTHER_ADMIN, t -> mutationExecutor.createOrUpdateEntityAvatar("",
              createAvatarInput(foreignLocation, locationAttachmentUuid))));
    } finally {
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
      withCredentials(jackUser, t -> mutationExecutor.deleteReport("", report.getUuid()));
    }
  }

  private AttachmentInput createAttachmentInput(String fileName, String relatedObjectType,
      String relatedObjectUuid) {
    return AttachmentInput.builder().withFileName(fileName).withMimeType("image/png")
        .withClassification(getFirstClassification())
        .withAttachmentRelatedObjects(
            List.of(GenericRelatedObjectInput.builder().withRelatedObjectType(relatedObjectType)
                .withRelatedObjectUuid(relatedObjectUuid).build()))
        .build();
  }

  private static EntityAvatarInput createAvatarInput(Location location, String attachmentUuid) {
    return EntityAvatarInput.builder().withApplyCrop(false).withAttachmentUuid(attachmentUuid)
        .withRelatedObjectType("locations").withRelatedObjectUuid(location.getUuid()).build();
  }

  @Test
  void testSensitiveInformationNeedToKnow() {
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person jack = getJackJackson();
    final Person elizabeth = getElizabethElizawell();
    // Jack and Elizabeth are both authors; Jack writes the sensitive information
    final ReportInput reportInput =
        ReportInput.builder().withIntent("Need to know").withAllTenants(true)
            .withReportPeople(getReportPeopleInput(
                List.of(personToPrimaryReportAuthor(jack), personToReportAuthor(elizabeth))))
            .withReportSensitiveInformation(
                ReportSensitiveInformationInput.builder().withText("<p>Jack's secret</p>").build())
            .build();
    final Report report = withCredentials(jackUser,
        t -> mutationExecutor.createReport(SENSITIVE_FIELDS, reportInput));

    // TP-33: the writer is recorded as author of the sensitive information and can read it
    assertThat(report.getReportSensitiveInformation()).isNotNull();
    final Report jackView =
        withCredentials(jackUser, t -> queryExecutor.report(SENSITIVE_FIELDS, report.getUuid()));
    assertThat(jackView.getReportSensitiveInformation()).isNotNull();
    // Being an author of the report does not suffice
    final Report elizabethView = withCredentials(getDomainUsername(elizabeth),
        t -> queryExecutor.report(SENSITIVE_FIELDS, report.getUuid()));
    assertThat(elizabethView.getReportSensitiveInformation()).isNull();
    // Nor does being an administrator
    final Report adminView =
        withCredentials(adminUser, t -> queryExecutor.report(SENSITIVE_FIELDS, report.getUuid()));
    assertThat(adminView.getReportSensitiveInformation()).isNull();

    // A person of the report's tenant can be authorized directly (AB#1049)
    final ReportInput personMember = getInput(jackView, ReportInput.class);
    personMember.setAuthorizedMembers(List.of(GenericRelatedObjectInput.builder()
        .withRelatedObjectType("people").withRelatedObjectUuid(elizabeth.getUuid()).build()));
    withCredentials(jackUser,
        t -> mutationExecutor.updateReport(SENSITIVE_FIELDS, false, personMember, true));
    final Report elizabethAuthorizedView = withCredentials(getDomainUsername(elizabeth),
        t -> queryExecutor.report(SENSITIVE_FIELDS, report.getUuid()));
    assertThat(elizabethAuthorizedView.getReportSensitiveInformation()).isNotNull();

    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_OWNED_FIELDS));
    final String otherAdminPositionUuid =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    try {
      // A community of another tenant cannot protect the report
      moveAdministrator(otherAdmin, activeTenant);
      final AuthorizationGroupInput foreignCommunityInput = AuthorizationGroupInput.builder()
          .withName("Need to know Q").withStatus(Status.ACTIVE).build();
      final AuthorizationGroup foreignCommunity = withCredentials(OTHER_ADMIN,
          t -> mutationExecutor.createAuthorizationGroup(OWNED_FIELDS, foreignCommunityInput));
      // The report as it is now, after the update above
      final Report currentView =
          withCredentials(jackUser, t -> queryExecutor.report(SENSITIVE_FIELDS, report.getUuid()));
      final ReportInput foreignMember = getInput(currentView, ReportInput.class);
      foreignMember.setAuthorizedMembers(
          List.of(GenericRelatedObjectInput.builder().withRelatedObjectType("authorizationGroups")
              .withRelatedObjectUuid(foreignCommunity.getUuid()).build()));
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(jackUser,
          t -> mutationExecutor.updateReport(SENSITIVE_FIELDS, false, foreignMember, true)));
    } finally {
      moveAdministratorBack(otherAdmin, otherAdminPositionUuid);
      withCredentials(jackUser, t -> mutationExecutor.deleteReport("", report.getUuid()));
    }
  }

  @Test
  void testOrganizationTransfer() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    // An organization with a vacant position, an attachment used only by it (also as avatar) and
    // an attachment it shares with a location
    final Organization organization = withCredentials(adminUser,
        t -> mutationExecutor.createOrganization(OWNED_FIELDS, OrganizationInput.builder()
            .withShortName("Transferable").withStatus(Status.ACTIVE).build()));
    assertOwner(organization.getOwnerTenant(), initialTenant);
    final PositionInput positionInput = PositionInput.builder().withName("Transferable position")
        .withType(PositionType.REGULAR).withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE)
        .withOrganization(OrganizationInput.builder().withUuid(organization.getUuid()).build())
        .build();
    final Position position = withCredentials(adminUser,
        t -> mutationExecutor.createPosition(POSITION_FIELDS, positionInput));
    final String attachmentUuid =
        withCredentials(adminUser, t -> mutationExecutor.createAttachment("",
            createAttachmentInput("org.png", "organizations", organization.getUuid())));
    final Integer nrAvatars = withCredentials(adminUser,
        t -> mutationExecutor.createOrUpdateEntityAvatar("",
            EntityAvatarInput.builder().withApplyCrop(false).withAttachmentUuid(attachmentUuid)
                .withRelatedObjectType("organizations")
                .withRelatedObjectUuid(organization.getUuid()).build()));
    assertThat(nrAvatars).isOne();
    final Location location =
        withCredentials(adminUser, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
            TestData.createLocationInput("Organization transfer", 52.5, 5.5)));
    final AttachmentInput sharedInput =
        createAttachmentInput("shared.png", "organizations", organization.getUuid());
    sharedInput.setAttachmentRelatedObjects(List
        .of(sharedInput.getAttachmentRelatedObjects().get(0), GenericRelatedObjectInput.builder()
            .withRelatedObjectType("locations").withRelatedObjectUuid(location.getUuid()).build()));
    final String sharedAttachmentUuid =
        withCredentials(adminUser, t -> mutationExecutor.createAttachment("", sharedInput));

    // TP-07: only platform administrators can transfer (a superuser here; the base data tenant
    // administrator has no login in the test realm)
    expectError(WebClientResponseException.Forbidden.class,
        () -> withCredentials("rebecca",
            t -> queryExecutor.organizationTransferPreview(TRANSFER_FIELDS, activeTenant.getUuid(),
                organization.getUuid())));

    // TP-11: the attachment used only by the organization moves along; the shared one is unlinked
    final OrganizationTransferPreview preview =
        withCredentials(adminUser, t -> queryExecutor.organizationTransferPreview(TRANSFER_FIELDS,
            activeTenant.getUuid(), organization.getUuid()));
    assertThat(preview.getBlockers()).isEmpty();
    assertThat(preview.getTransfers()).hasSize(2)
        .allMatch(u -> attachmentUuid.equals(u.getAttachmentUuid())
            && organization.getUuid().equals(u.getRelatedObjectUuid()));
    assertThat(preview.getDetachments()).singleElement()
        .matches(u -> sharedAttachmentUuid.equals(u.getAttachmentUuid()) && !u.getAvatar());

    // AC-06: an acknowledgement of other consequences is refused, and nothing changes
    expectError(WebClientResponseException.Conflict.class,
        () -> withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
            "outdated", activeTenant.getUuid(), organization.getUuid())));
    final Organization unchanged = withCredentials(adminUser,
        t -> queryExecutor.organization(OWNED_FIELDS, organization.getUuid()));
    assertOwner(unchanged.getOwnerTenant(), initialTenant);

    // The acknowledged transfer moves the organization, its position and its own attachment
    final OrganizationTransferPreview result =
        withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
            preview.getAcknowledgement(), activeTenant.getUuid(), organization.getUuid()));
    assertThat(result.getTransfers()).hasSize(2);
    assertThat(result.getDetachments()).hasSize(1);
    final Organization transferred = withCredentials(adminUser,
        t -> queryExecutor.organization(OWNED_FIELDS, organization.getUuid()));
    assertOwner(transferred.getOwnerTenant(), activeTenant);
    final Position movedPosition = withCredentials(adminUser,
        t -> queryExecutor.position(POSITION_FIELDS, position.getUuid()));
    assertThat(movedPosition.getOrganization().getUuid()).isEqualTo(organization.getUuid());
    final Organization usage = withCredentials(adminUser,
        t -> queryExecutor.organization(ATTACHMENT_USAGE_FIELDS, organization.getUuid()));
    assertThat(usage.getAttachments()).singleElement()
        .matches(a -> attachmentUuid.equals(a.getUuid()));
    assertThat(usage.getEntityAvatar().getAttachmentUuid()).isEqualTo(attachmentUuid);
    assertOwner(
        withCredentials(adminUser, t -> queryExecutor.attachment(OWNED_FIELDS, attachmentUuid))
            .getOwnerTenant(),
        activeTenant);
    // The shared attachment stays with its tenant and its other use
    assertOwner(
        withCredentials(adminUser,
            t -> queryExecutor.attachment(OWNED_FIELDS, sharedAttachmentUuid)).getOwnerTenant(),
        initialTenant);
    assertThat(withCredentials(adminUser,
        t -> queryExecutor.location(ATTACHMENT_USAGE_FIELDS, location.getUuid())).getAttachments())
        .singleElement().matches(a -> sharedAttachmentUuid.equals(a.getUuid()));
    // Transferring to the tenant it already belongs to is refused
    expectError(WebClientResponseException.BadRequest.class,
        () -> withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
            preview.getAcknowledgement(), activeTenant.getUuid(), organization.getUuid())));
  }

  @Test
  void testOrganizationTransferIsBlocked() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    // TP-05: EF 1.1 has (had) ANET users in its positions and is recorded as advisor organization
    final Organization ef11 = getOrganizationByShortName("EF 1.1");
    final OrganizationTransferPreview usersPreview = withCredentials(adminUser, t -> queryExecutor
        .organizationTransferPreview(TRANSFER_FIELDS, activeTenant.getUuid(), ef11.getUuid()));
    assertThat(usersPreview.getBlockers()).anyMatch(b -> b.contains("ANET user"))
        .anyMatch(b -> b.contains("primary advisor"));
    expectError(WebClientResponseException.BadRequest.class,
        () -> withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
            usersPreview.getAcknowledgement(), activeTenant.getUuid(), ef11.getUuid())));
    assertOwner(
        withCredentials(adminUser, t -> queryExecutor.organization(OWNED_FIELDS, ef11.getUuid()))
            .getOwnerTenant(),
        initialTenant);

    // TP-38: an administrating position that would end up in another tenant blocks the transfer
    final String jackPositionUuid =
        withCredentials(jackUser, t -> queryExecutor.me(PERSON_POSITION_FIELDS)).getPosition()
            .getUuid();
    final Organization bound =
        withCredentials(adminUser,
            t -> mutationExecutor.createOrganization(OWNED_FIELDS,
                OrganizationInput.builder().withShortName("Bound").withStatus(Status.ACTIVE)
                    .withAdministratingPositions(
                        List.of(PositionInput.builder().withUuid(jackPositionUuid).build()))
                    .build()));
    final OrganizationTransferPreview boundPreview = withCredentials(adminUser, t -> queryExecutor
        .organizationTransferPreview(TRANSFER_FIELDS, activeTenant.getUuid(), bound.getUuid()));
    assertThat(boundPreview.getBlockers()).singleElement(as(InstanceOfAssertFactories.STRING))
        .contains("administrated by position");
    expectError(WebClientResponseException.BadRequest.class,
        () -> withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
            boundPreview.getAcknowledgement(), activeTenant.getUuid(), bound.getUuid())));
  }

  private Organization getOrganizationByShortName(String shortName) {
    final OrganizationSearchQueryInput query =
        OrganizationSearchQueryInput.builder().withText(shortName).build();
    return withCredentials(adminUser,
        t -> queryExecutor.organizationList(getListFields("{ uuid shortName }"), query)).getList()
        .stream().filter(o -> shortName.equals(o.getShortName())).findFirst().orElseThrow();
  }

  @Test
  void testMembershipMoveOnRequest() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person user = withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    final String originalPositionUuid = user.getPosition().getUuid();
    // An attachment used only by the user, as attachment and as avatar
    final String ownAttachmentUuid = withCredentials(adminUser, t -> mutationExecutor
        .createAttachment("", createAttachmentInput("own.png", "people", user.getUuid())));
    final Integer nrAvatars = withCredentials(adminUser,
        t -> mutationExecutor.createOrUpdateEntityAvatar("",
            EntityAvatarInput.builder().withApplyCrop(false).withAttachmentUuid(ownAttachmentUuid)
                .withRelatedObjectType("people").withRelatedObjectUuid(user.getUuid()).build()));
    assertThat(nrAvatars).isOne();
    // An attachment also used by a location
    final Location location =
        withCredentials(adminUser, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
            TestData.createLocationInput("Membership move", 51.5, 5.5)));
    final AttachmentInput sharedInput =
        createAttachmentInput("shared.png", "people", user.getUuid());
    sharedInput.setAttachmentRelatedObjects(List
        .of(sharedInput.getAttachmentRelatedObjects().get(0), GenericRelatedObjectInput.builder()
            .withRelatedObjectType("locations").withRelatedObjectUuid(location.getUuid()).build()));
    final String sharedAttachmentUuid =
        withCredentials(adminUser, t -> mutationExecutor.createAttachment("", sharedInput));

    // TP-03: not even a platform administrator can take the user through the tenant form, nor
    // approve without their request (TP-50 is a separate move)
    final Tenant target = getTenant(ACTIVE_TENANT);
    final List<Person> members = new ArrayList<>(target.getMembers());
    members.add(user);
    target.setMembers(members);
    final TenantInput takeInput = getTenantInput(target);
    expectError(WebClientResponseException.Forbidden.class,
        () -> withCredentials(adminUser, t -> mutationExecutor.updateTenant("", true, takeInput)));
    expectError(WebClientResponseException.BadRequest.class,
        () -> withCredentials(adminUser, t -> queryExecutor.membershipMovePreview(MOVE_FIELDS,
            user.getUuid(), activeTenant.getUuid())));

    try {
      // The user requests to join; the request alone changes nothing
      requestAccess(MOVING_USER, activeTenant);
      assertOwner(
          withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS)).getOwnerTenant(),
          initialTenant);
      // Adding them through the tenant form is refused: the consequences need acknowledgement
      final TenantInput formInput = getTenantInput(withMember(getTenant(ACTIVE_TENANT), user));
      expectError(WebClientResponseException.Conflict.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.updateTenant("", true, formInput)));

      // TP-11: the own attachment moves along, the shared one is unlinked from the user
      final MembershipMovePreview preview = withCredentials(adminUser, t -> queryExecutor
          .membershipMovePreview(MOVE_FIELDS, user.getUuid(), activeTenant.getUuid()));
      assertThat(preview.getTransfers()).hasSize(2)
          .allMatch(u -> ownAttachmentUuid.equals(u.getAttachmentUuid()));
      assertThat(preview.getDetachments()).singleElement()
          .matches(u -> sharedAttachmentUuid.equals(u.getAttachmentUuid()) && !u.getAvatar());
      // AC-06 likewise: an outdated acknowledgement changes nothing
      expectError(WebClientResponseException.Conflict.class,
          () -> withCredentials(adminUser,
              t -> mutationExecutor.approveTenantAccessRequest(MOVE_FIELDS, "outdated",
                  user.getUuid(), activeTenant.getUuid())));
      assertOwner(
          withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS)).getOwnerTenant(),
          initialTenant);

      withCredentials(adminUser, t -> mutationExecutor.approveTenantAccessRequest(MOVE_FIELDS,
          preview.getAcknowledgement(), user.getUuid(), activeTenant.getUuid()));
      assertOwner(
          withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_OWNED_FIELDS)).getOwnerTenant(),
          activeTenant);
      final Person moved = withCredentials(MOVING_USER,
          t -> queryExecutor.person(ATTACHMENT_USAGE_FIELDS, user.getUuid()));
      assertThat(moved.getAttachments()).singleElement()
          .matches(a -> ownAttachmentUuid.equals(a.getUuid()));
      assertThat(moved.getEntityAvatar().getAttachmentUuid()).isEqualTo(ownAttachmentUuid);
      assertOwner(
          withCredentials(MOVING_USER,
              t -> queryExecutor.attachment(OWNED_FIELDS, ownAttachmentUuid)).getOwnerTenant(),
          activeTenant);
      // The shared attachment stays with its tenant and its other use
      assertOwner(
          withCredentials(adminUser,
              t -> queryExecutor.attachment(OWNED_FIELDS, sharedAttachmentUuid)).getOwnerTenant(),
          initialTenant);
      assertThat(withCredentials(adminUser,
          t -> queryExecutor.location(ATTACHMENT_USAGE_FIELDS, location.getUuid()))
          .getAttachments()).singleElement().matches(a -> sharedAttachmentUuid.equals(a.getUuid()));
    } finally {
      // Back to the initial tenant, again on request
      requestAccess(MOVING_USER, initialTenant);
      final MembershipMovePreview back = withCredentials(adminUser, t -> queryExecutor
          .membershipMovePreview(MOVE_FIELDS, user.getUuid(), initialTenant.getUuid()));
      withCredentials(adminUser, t -> mutationExecutor.approveTenantAccessRequest(MOVE_FIELDS,
          back.getAcknowledgement(), user.getUuid(), initialTenant.getUuid()));
      putPersonInPosition(adminUser, originalPositionUuid, user);
    }
  }

  /**
   * The user requests to join the tenant themselves.
   */
  @Test
  void testPlatformAdministratorMovesPersons() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Tenant inactiveTenant = getTenant(INACTIVE_TENANT);
    final String memberFields = "{ uuid user tenant { uuid } ownerTenant { uuid name }"
        + " tenantAccessRequest { uuid } position { uuid } }";
    final Person user = withCredentials(MOVING_USER, t -> queryExecutor.me(memberFields));
    final mil.dds.anet.beans.Position originalPosition =
        positionDao.getByUuid(user.getPosition().getUuid());
    // A contact, who is not an ANET user, with an attachment only they use
    final PersonInput contactInput = PersonInput.builder().withFamilyName("Moved contact")
        .withStatus(Status.ACTIVE).withUser(false).build();
    final Person contact = withCredentials(adminUser,
        t -> mutationExecutor.createPerson(PERSON_OWNED_FIELDS, contactInput));
    assertOwner(contact.getOwnerTenant(), initialTenant);
    final String contactAttachmentUuid = withCredentials(adminUser, t -> mutationExecutor
        .createAttachment("", createAttachmentInput("contact.png", "people", contact.getUuid())));

    try {
      // TP-50: an ANET administrator cannot move a person, not even out of their own tenant
      makeAdministrator(user, initialTenant);
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> queryExecutor.personMovePreview(MOVE_FIELDS,
              contact.getUuid(), activeTenant.getUuid())));
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.movePersonToTenant(MOVE_FIELDS,
              "", contact.getUuid(), activeTenant.getUuid())));
      putPersonInPosition(adminUser, originalPosition.getUuid(), user);
      setPositionType(originalPosition.getUuid(), originalPosition.getType(),
          originalPosition.getSuperuserType());

      // Only to an active tenant other than their own
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(adminUser, t -> queryExecutor.personMovePreview(MOVE_FIELDS,
              contact.getUuid(), inactiveTenant.getUuid())));
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(adminUser, t -> queryExecutor.personMovePreview(MOVE_FIELDS,
              contact.getUuid(), initialTenant.getUuid())));

      // A platform administrator moves the contact: only its owner changes, and the attachment
      // only it uses moves along (TP-11)
      final MembershipMovePreview contactPreview = withCredentials(adminUser, t -> queryExecutor
          .personMovePreview(MOVE_FIELDS, contact.getUuid(), activeTenant.getUuid()));
      assertThat(contactPreview.getTransfers()).singleElement()
          .matches(u -> contactAttachmentUuid.equals(u.getAttachmentUuid()));
      expectError(WebClientResponseException.Conflict.class,
          () -> withCredentials(adminUser, t -> mutationExecutor.movePersonToTenant(MOVE_FIELDS,
              "outdated", contact.getUuid(), activeTenant.getUuid())));
      withCredentials(adminUser, t -> mutationExecutor.movePersonToTenant(MOVE_FIELDS,
          contactPreview.getAcknowledgement(), contact.getUuid(), activeTenant.getUuid()));
      final Person movedContact = withCredentials(adminUser,
          t -> queryExecutor.person(PERSON_OWNED_FIELDS, contact.getUuid()));
      assertOwner(movedContact.getOwnerTenant(), activeTenant);
      assertThat(movedContact.getUser()).isNotEqualTo(Boolean.TRUE);
      assertOwner(
          withCredentials(adminUser,
              t -> queryExecutor.attachment(OWNED_FIELDS, contactAttachmentUuid)).getOwnerTenant(),
          activeTenant);

      // A user with an open request is moved without its approval; the request is cleared and
      // their primary position in the former tenant released
      requestAccess(MOVING_USER, activeTenant);
      final MembershipMovePreview userPreview = withCredentials(adminUser, t -> queryExecutor
          .personMovePreview(MOVE_FIELDS, user.getUuid(), activeTenant.getUuid()));
      withCredentials(adminUser, t -> mutationExecutor.movePersonToTenant(MOVE_FIELDS,
          userPreview.getAcknowledgement(), user.getUuid(), activeTenant.getUuid()));
      final Person movedUser = withCredentials(MOVING_USER, t -> queryExecutor.me(memberFields));
      assertThat(movedUser.getTenant().getUuid()).isEqualTo(activeTenant.getUuid());
      assertOwner(movedUser.getOwnerTenant(), activeTenant);
      assertThat(movedUser.getTenantAccessRequest()).isNull();
      assertThat(movedUser.getPosition()).isNull();
      // Moving them to where they already are is refused
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(adminUser, t -> queryExecutor.personMovePreview(MOVE_FIELDS,
              user.getUuid(), activeTenant.getUuid())));
    } finally {
      // Back to the initial tenant, and their original position
      final Person current = withCredentials(MOVING_USER, t -> queryExecutor.me(memberFields));
      if (!initialTenant.getUuid().equals(current.getTenant().getUuid())) {
        final MembershipMovePreview back = withCredentials(adminUser, t -> queryExecutor
            .personMovePreview(MOVE_FIELDS, user.getUuid(), initialTenant.getUuid()));
        withCredentials(adminUser, t -> mutationExecutor.movePersonToTenant(MOVE_FIELDS,
            back.getAcknowledgement(), user.getUuid(), initialTenant.getUuid()));
      }
      putPersonInPosition(adminUser, originalPosition.getUuid(), user);
      setPositionType(originalPosition.getUuid(), originalPosition.getType(),
          originalPosition.getSuperuserType());
    }
  }

  @Test
  void testApprovingPendingUsers() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Tenant inactiveTenant = getTenant(INACTIVE_TENANT);
    // Self-registered users asking to join either tenant
    final mil.dds.anet.beans.Person forActive = createPendingUser("Active");
    final mil.dds.anet.beans.Person forInitial = createPendingUser("Initial");
    final Person administrator =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    final mil.dds.anet.beans.Position originalPosition =
        positionDao.getByUuid(administrator.getPosition().getUuid());
    try {
      fileAccessRequest(Person.builder().withUuid(forActive.getUuid()).build(), activeTenant);
      fileAccessRequest(Person.builder().withUuid(forInitial.getUuid()).build(), initialTenant);

      // TP-03/TP-22: approving without a tenant, or into an inactive one, is refused and changes
      // nothing
      expectError(Exception.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.approvePerson("", null, forActive.getUuid())));
      expectError(WebClientResponseException.BadRequest.class,
          () -> withCredentials(adminUser, t -> mutationExecutor.approvePerson("",
              tenantInput(inactiveTenant), forActive.getUuid())));
      final Person stillPending = withCredentials(adminUser,
          t -> queryExecutor.person(
              "{ uuid pendingVerification tenant { uuid } ownerTenant { uuid } }",
              forActive.getUuid()));
      assertThat(stillPending.getPendingVerification()).isTrue();
      assertThat(stillPending.getTenant()).isNull();
      assertThat(stillPending.getOwnerTenant()).isNull();

      // An ANET administrator decides only on users asking to join the tenant they act for, and
      // admits them only to that tenant
      makeAdministrator(administrator, initialTenant);
      final List<Person> requests = withCredentials(MOVING_USER,
          t -> queryExecutor.personList(getListFields("{ uuid }"),
              PersonSearchQueryInput.builder().withPendingVerification(true)
                  .withRequestedTenantUuid(initialTenant.getUuid()).withPageSize(0).build()))
          .getList();
      assertThat(requests).anyMatch(p -> forInitial.getUuid().equals(p.getUuid()))
          .noneMatch(p -> forActive.getUuid().equals(p.getUuid()));
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.approvePerson("",
              tenantInput(initialTenant), forActive.getUuid())));
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(MOVING_USER,
          t -> mutationExecutor.deletePerson("", forActive.getUuid())));
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.approvePerson("",
              tenantInput(activeTenant), forInitial.getUuid())));

      // Declining removes only the request; the user stays pending
      final Integer nrDeclined = withCredentials(MOVING_USER,
          t -> mutationExecutor.deletePerson("", forInitial.getUuid()));
      assertThat(nrDeclined).isOne();
      final Person declined = withCredentials(adminUser,
          t -> queryExecutor.person("{ uuid pendingVerification tenantAccessRequest { uuid } }",
              forInitial.getUuid()));
      assertThat(declined.getPendingVerification()).isTrue();
      assertThat(declined.getTenantAccessRequest()).isNull();

      // Approved, the user joins the tenant, which owns their person record; the request is
      // settled
      fileAccessRequest(Person.builder().withUuid(forInitial.getUuid()).build(), initialTenant);
      final Integer nrApprovedByAdministrator = withCredentials(MOVING_USER, t -> mutationExecutor
          .approvePerson("", tenantInput(initialTenant), forInitial.getUuid()));
      assertThat(nrApprovedByAdministrator).isOne();
      assertApprovedInto(forInitial, initialTenant);

      // A platform administrator admits a user to any active tenant
      final Integer nrApprovedByPlatformAdministrator = withCredentials(adminUser,
          t -> mutationExecutor.approvePerson("", tenantInput(activeTenant), forActive.getUuid()));
      assertThat(nrApprovedByPlatformAdministrator).isOne();
      assertApprovedInto(forActive, activeTenant);
    } finally {
      // Moving back carries the ANET administrator type along; restore the original one
      putPersonInPosition(adminUser, originalPosition.getUuid(), administrator);
      setPositionType(originalPosition.getUuid(), originalPosition.getType(),
          originalPosition.getSuperuserType());
      for (final mil.dds.anet.beans.Person pending : List.of(forActive, forInitial)) {
        personDao.deletePersonTenantAccessRequest(pending.getUuid());
        personDao.deleteInternal(pending.getUuid());
      }
    }
  }

  private mil.dds.anet.beans.Person createPendingUser(String givenName, String domainUsername) {
    final mil.dds.anet.beans.Person pending = createPendingUser(givenName);
    final mil.dds.anet.beans.User user = new mil.dds.anet.beans.User();
    user.setDomainUsername(domainUsername);
    user.setPersonUuid(pending.getUuid());
    userDao.insert(user);
    return pending;
  }

  private mil.dds.anet.beans.Person createPendingUser(String givenName) {
    final mil.dds.anet.beans.Person pending = new mil.dds.anet.beans.Person();
    pending.setFamilyName("Pending");
    pending.setGivenName(givenName);
    pending.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
    pending.setUser(true);
    pending.setPendingVerification(true);
    return personDao.insert(pending);
  }

  @Test
  void testAutomaticOnboardingRequiresActiveTenant() {
    final String username = "bonny";
    final String fields = "{ uuid familyName givenName user users { uuid domainUsername }"
        + " pendingVerification updatedAt tenant { uuid } ownerTenant { uuid }"
        + " tenantAccessRequest { uuid } }";
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Tenant inactiveTenant = getTenant(INACTIVE_TENANT);
    final Person me = withCredentials(username, t -> queryExecutor.me(fields));
    assertThat(me.getUuid()).isNull();
    final PersonInput input = getPersonInput(me);
    input.setPendingVerification(false);
    try {
      // Missing or inactive requests must not create a verified, ownerless user.
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(username, t -> mutationExecutor.updateMe("", false, input)));
      input.setTenantAccessRequest(tenantInput(inactiveTenant));
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(username, t -> mutationExecutor.updateMe("", false, input)));
      assertThat(withCredentials(username, t -> queryExecutor.me(fields)).getUuid()).isNull();

      input.setTenantAccessRequest(tenantInput(activeTenant));
      assertThat(
          this.<Integer>withCredentials(username, t -> mutationExecutor.updateMe("", false, input)))
          .isOne();
      final Person admitted = withCredentials(username, t -> queryExecutor.me(fields));
      assertThat(admitted.getPendingVerification()).isFalse();
      assertThat(admitted.getTenant().getUuid()).isEqualTo(activeTenant.getUuid());
      assertOwner(admitted.getOwnerTenant(), activeTenant);
      assertThat(admitted.getTenantAccessRequest()).isNull();

      // Once verified, asking another tenant for access does not automatically transfer them.
      final Tenant initialTenant = getTenant(INITIAL_TENANT);
      final PersonInput request = getPersonInput(admitted);
      request.setTenantAccessRequest(tenantInput(initialTenant));
      assertThat(this.<Integer>withCredentials(username,
          t -> mutationExecutor.updateMe("", false, request))).isOne();
      final Person requesting = withCredentials(username, t -> queryExecutor.me(fields));
      assertThat(requesting.getTenant().getUuid()).isEqualTo(activeTenant.getUuid());
      assertOwner(requesting.getOwnerTenant(), activeTenant);
      assertThat(requesting.getTenantAccessRequest().getUuid()).isEqualTo(initialTenant.getUuid());
    } finally {
      final Person registered = withCredentials(username, t -> queryExecutor.me("{ uuid }"));
      if (registered.getUuid() != null) {
        personDao.deletePersonTenantAccessRequest(registered.getUuid());
        personDao.deleteInternal(registered.getUuid());
      }
    }
  }

  @Test
  void testAutomaticAdmissionOfPreviouslyPendingUser() {
    final String username = "bonny";
    final String fields = "{ uuid familyName givenName user users { uuid domainUsername }"
        + " pendingVerification updatedAt tenant { uuid } ownerTenant { uuid }"
        + " tenantAccessRequest { uuid } }";
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Map<String, Object> original = dict.getDictionary();
    final Map<String, Object> onboardingDictionary = new HashMap<>(original);
    String registeredUuid = null;
    try {
      onboardingDictionary.put("automaticallyAllowAllNewUsers", false);
      dict.setDictionary(onboardingDictionary);
      final Person me = withCredentials(username, t -> queryExecutor.me(fields));
      final PersonInput input = getPersonInput(me);
      input.setPendingVerification(false);
      input.setTenantAccessRequest(tenantInput(activeTenant));
      assertThat(
          this.<Integer>withCredentials(username, t -> mutationExecutor.updateMe("", false, input)))
          .isOne();
      final Person pending = withCredentials(username, t -> queryExecutor.me(fields));
      registeredUuid = pending.getUuid();
      assertThat(pending.getPendingVerification()).isTrue();
      assertThat(pending.getTenant()).isNull();
      assertThat(pending.getOwnerTenant()).isNull();
      assertThat(pending.getTenantAccessRequest().getUuid()).isEqualTo(activeTenant.getUuid());

      onboardingDictionary.put("automaticallyAllowAllNewUsers", true);
      dict.setDictionary(onboardingDictionary);
      final PersonInput admission = getPersonInput(pending);
      admission.setPendingVerification(false);
      admission.setTenantAccessRequest(tenantInput(activeTenant));
      assertThat(this.<Integer>withCredentials(username,
          t -> mutationExecutor.updateMe("", false, admission))).isOne();
      assertApprovedInto(mil.dds.anet.beans.Person.createWithUuid(registeredUuid), activeTenant);
    } finally {
      dict.setDictionary(original);
      if (registeredUuid != null) {
        personDao.deletePersonTenantAccessRequest(registeredUuid);
        personDao.deleteInternal(registeredUuid);
      }
    }
  }

  @Test
  void testPlatformAdministratorMergesUserWithoutTenant() {
    final String fields = "{ uuid familyName givenName status user pendingVerification updatedAt"
        + " users { uuid domainUsername } tenant { uuid } ownerTenant { uuid name } }";
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Tenant activeTenant = getTenant(ACTIVE_TENANT);
    final Person movingUser =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    final mil.dds.anet.beans.Position originalPosition =
        positionDao.getByUuid(movingUser.getPosition().getUuid());
    final Person otherAdmin =
        withCredentials(OTHER_ADMIN, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    final String oldUsername = "old." + UUID.randomUUID();
    final String newUsername = "new." + UUID.randomUUID();
    final mil.dds.anet.beans.Person member = createPendingUser("Member", oldUsername);
    personDao.approve(member);
    personDao.updateTenantForPerson(initialTenant.getUuid(), member.getUuid(), true);
    // The same person, who onboarded again with a new username
    final mil.dds.anet.beans.Person duplicate = createPendingUser("Duplicate", newUsername);
    final mil.dds.anet.beans.Person otherDuplicate =
        createPendingUser("Other", "other." + UUID.randomUUID());
    final mil.dds.anet.beans.Tenant requestedTenant = new mil.dds.anet.beans.Tenant();
    requestedTenant.setUuid(activeTenant.getUuid());
    personDao.upsertPersonTenantAccessRequest(requestedTenant, duplicate, Instant.now());

    try {
      final PersonInput memberInput = getPersonInput(
          withCredentials(adminUser, t -> queryExecutor.person(fields, member.getUuid())));
      final PersonInput duplicateInput = getPersonInput(
          withCredentials(adminUser, t -> queryExecutor.person(fields, duplicate.getUuid())));

      // TP-51: not by an ANET administrator
      makeAdministrator(movingUser, initialTenant);
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(MOVING_USER,
          t -> mutationExecutor.mergePeople("", duplicate.getUuid(), true, memberInput)));

      // The person who belongs to a tenant must be kept
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.mergePeople("", member.getUuid(), true, duplicateInput)));

      // Two people without a tenant: the survivor remains pending, whatever the input says
      duplicateInput.setPendingVerification(false);
      assertThat(this.<Integer>withCredentials(adminUser,
          t -> mutationExecutor.mergePeople("", otherDuplicate.getUuid(), true, duplicateInput)))
          .isOne();
      final Person stillPending =
          withCredentials(adminUser, t -> queryExecutor.person(fields, duplicate.getUuid()));
      assertThat(stillPending.getPendingVerification()).isTrue();
      assertThat(stillPending.getOwnerTenant()).isNull();
      assertThat(stillPending.getUsers()).hasSize(2);

      // A record of another tenant refers to the duplicate (TP-40)
      moveAdministrator(otherAdmin, activeTenant);
      final Note foreignNote =
          withCredentials(OTHER_ADMIN, t -> mutationExecutor.createNote(OWNED_FIELDS,
              createNoteInput("Foreign note", "people", duplicate.getUuid())));
      assertOwner(foreignNote.getOwnerTenant(), activeTenant);
      expectError(WebClientResponseException.BadRequest.class, () -> withCredentials(adminUser,
          t -> mutationExecutor.mergePeople("", duplicate.getUuid(), true, memberInput)));
      withCredentials(OTHER_ADMIN, t -> mutationExecutor.deleteNote("", foreignNote.getUuid()));

      // ... while a record of the member's own tenant is no obstacle
      withCredentials(adminUser, t -> mutationExecutor.createNote(OWNED_FIELDS,
          createNoteInput("Own note", "people", duplicate.getUuid())));

      // The member gets the new username; their tenant and verification don't change
      memberInput.setPendingVerification(true);
      assertThat(this.<Integer>withCredentials(adminUser,
          t -> mutationExecutor.mergePeople("", duplicate.getUuid(), true, memberInput))).isOne();
      final Person merged =
          withCredentials(adminUser, t -> queryExecutor.person(fields, member.getUuid()));
      assertThat(merged.getUser()).isTrue();
      assertThat(merged.getPendingVerification()).isFalse();
      assertThat(merged.getTenant().getUuid()).isEqualTo(initialTenant.getUuid());
      assertOwner(merged.getOwnerTenant(), initialTenant);
      assertThat(merged.getUsers()).hasSize(3).extracting(User::getDomainUsername)
          .contains(oldUsername, newUsername);
      // ... so the new username now logs in as the member
      assertThat(personDao.findByDomainUsername(newUsername, true)).singleElement()
          .matches(p -> member.getUuid().equals(p.getUuid()));
    } finally {
      moveAdministratorBack(otherAdmin, otherAdmin.getPosition().getUuid());
      putPersonInPosition(adminUser, originalPosition.getUuid(), movingUser);
      setPositionType(originalPosition.getUuid(), originalPosition.getType(),
          originalPosition.getSuperuserType());
      for (final mil.dds.anet.beans.Person p : List.of(duplicate, otherDuplicate, member)) {
        personDao.deletePersonTenantAccessRequest(p.getUuid());
        personDao.deleteInternal(p.getUuid());
      }
    }
  }

  private void assertApprovedInto(mil.dds.anet.beans.Person pending, Tenant tenant) {
    final Person approved = withCredentials(adminUser,
        t -> queryExecutor.person("{ uuid pendingVerification tenant { uuid }"
            + " ownerTenant { uuid } tenantAccessRequest { uuid } }", pending.getUuid()));
    assertThat(approved.getPendingVerification()).isFalse();
    assertThat(approved.getTenant().getUuid()).isEqualTo(tenant.getUuid());
    assertOwner(approved.getOwnerTenant(), tenant);
    assertThat(approved.getTenantAccessRequest()).isNull();
  }

  @Test
  void testAdministratorCannotManagePlatformAdministrator() {
    final Tenant initialTenant = getTenant(INITIAL_TENANT);
    final Person administrator =
        withCredentials(MOVING_USER, t -> queryExecutor.me(PERSON_POSITION_FIELDS));
    final mil.dds.anet.beans.Position originalPosition =
        positionDao.getByUuid(administrator.getPosition().getUuid());
    // The platform administrator's position is in an organization of the tenant
    final Person platformAdministrator = withCredentials(adminUser,
        t -> queryExecutor.me("{ uuid familyName givenName status updatedAt"
            + " position { uuid name type organization { uuid } } }"));
    final Position platformAdministratorPosition = platformAdministrator.getPosition();
    assertThat(platformAdministratorPosition.getType())
        .isEqualTo(PositionType.PLATFORM_ADMINISTRATOR);
    String promotedPositionUuid = null;
    try {
      makeAdministrator(administrator, initialTenant);
      final String administratorsOrganizationUuid =
          getPersonPositionOrganizationUuid(administrator);

      // An ANET administrator can make another ANET administrator position in their tenant
      final Position promoted =
          withCredentials(MOVING_USER,
              t -> mutationExecutor.createPosition(POSITION_FIELDS, PositionInput.builder()
                  .withName("Another ANET administrator").withType(PositionType.ADMINISTRATOR)
                  .withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE)
                  .withOrganization(
                      OrganizationInput.builder().withUuid(administratorsOrganizationUuid).build())
                  .build()));
      promotedPositionUuid = promoted.getUuid();
      assertThat(promoted.getType()).isEqualTo(PositionType.ADMINISTRATOR);

      // ... but no platform administrator position
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.createPosition(POSITION_FIELDS,
              PositionInput.builder().withName("A platform administrator")
                  .withType(PositionType.PLATFORM_ADMINISTRATOR).withRole(PositionRole.MEMBER)
                  .withStatus(Status.ACTIVE)
                  .withOrganization(
                      OrganizationInput.builder().withUuid(administratorsOrganizationUuid).build())
                  .build())));
      // ... nor change the type of the platform administrator's position
      final PositionInput demoted =
          PositionInput.builder().withUuid(platformAdministratorPosition.getUuid())
              .withName(platformAdministratorPosition.getName())
              .withType(PositionType.ADMINISTRATOR).withRole(PositionRole.MEMBER)
              .withStatus(Status.ACTIVE)
              .withOrganization(OrganizationInput.builder()
                  .withUuid(platformAdministratorPosition.getOrganization().getUuid()).build())
              .build();
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(MOVING_USER,
          t -> mutationExecutor.updatePosition("", true, demoted)));
      // ... nor remove the platform administrator from their position
      expectError(WebClientResponseException.Forbidden.class,
          () -> withCredentials(MOVING_USER, t -> mutationExecutor.deletePersonFromPosition("",
              platformAdministratorPosition.getUuid())));
      // ... nor put somebody else in it
      expectError(WebClientResponseException.Forbidden.class, () -> putPersonInPosition(MOVING_USER,
          platformAdministratorPosition.getUuid(), administrator));
      // ... nor move the platform administrator to another position
      final String targetPositionUuid = promotedPositionUuid;
      expectError(WebClientResponseException.Forbidden.class,
          () -> putPersonInPosition(MOVING_USER, targetPositionUuid, platformAdministrator));
      // ... nor edit (e.g. deactivate) the platform administrator
      final PersonInput deactivated =
          PersonInput.builder().withUuid(platformAdministrator.getUuid())
              .withFamilyName(platformAdministrator.getFamilyName())
              .withGivenName(platformAdministrator.getGivenName()).withStatus(Status.INACTIVE)
              .withUpdatedAt(platformAdministrator.getUpdatedAt()).build();
      expectError(WebClientResponseException.Forbidden.class, () -> withCredentials(MOVING_USER,
          t -> mutationExecutor.updatePerson("", true, deactivated)));

      // Nothing changed for the platform administrator
      final Person unchanged = withCredentials(adminUser,
          t -> queryExecutor.me("{ uuid status position { uuid type } }"));
      assertThat(unchanged.getStatus()).isEqualTo(Status.ACTIVE);
      assertThat(unchanged.getPosition().getUuid())
          .isEqualTo(platformAdministratorPosition.getUuid());
      assertThat(unchanged.getPosition().getType()).isEqualTo(PositionType.PLATFORM_ADMINISTRATOR);
    } finally {
      // Moving back carries the ANET administrator type along; restore the original one
      putPersonInPosition(adminUser, originalPosition.getUuid(), administrator);
      setPositionType(originalPosition.getUuid(), originalPosition.getType(),
          originalPosition.getSuperuserType());
      if (promotedPositionUuid != null) {
        positionDao.delete(promotedPositionUuid);
      }
    }
  }

  private static TenantInput tenantInput(Tenant tenant) {
    return TenantInput.builder().withUuid(tenant.getUuid()).build();
  }

  /**
   * Gives a user of the tenant an ANET administrator position there; the base data tenant
   * administrator has no login in the test realm.
   */
  private void makeAdministrator(Person person, Tenant tenant) {
    final mil.dds.anet.beans.Organization organization = new mil.dds.anet.beans.Organization();
    organization.setShortName("ANET administrators of " + tenant.getName());
    organization.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
    organization.setOwnerTenantUuid(tenant.getUuid());
    final String organizationUuid = organizationDao.insert(organization).getUuid();
    final mil.dds.anet.beans.Position position = new mil.dds.anet.beans.Position();
    position.setName("ANET administrator of " + tenant.getName());
    position.setType(mil.dds.anet.beans.Position.PositionType.ADMINISTRATOR);
    position.setRole(mil.dds.anet.beans.Position.PositionRole.MEMBER);
    position.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
    position.setOrganizationUuid(organizationUuid);
    final String positionUuid = positionDao.insert(position).getUuid();
    assertThat(putPersonInPosition(adminUser, positionUuid, person)).isOne();
    // A person keeps their privileges when moving to another primary position, so set the type
    setPositionType(positionUuid, mil.dds.anet.beans.Position.PositionType.ADMINISTRATOR, null);
    final Person me =
        withCredentials(MOVING_USER, t -> queryExecutor.me("{ uuid position { uuid type } }"));
    assertThat(me.getPosition().getUuid()).isEqualTo(positionUuid);
    assertThat(me.getPosition().getType()).isEqualTo(PositionType.ADMINISTRATOR);
  }

  private void setPositionType(String positionUuid, mil.dds.anet.beans.Position.PositionType type,
      mil.dds.anet.beans.Position.SuperuserType superuserType) {
    final mil.dds.anet.beans.Position position = positionDao.getByUuid(positionUuid);
    position.setType(type);
    position.setSuperuserType(superuserType);
    positionDao.update(position);
  }

  private void requestAccess(String username, Tenant tenant) {
    final Person me = withCredentials(username, t -> queryExecutor.me(PersonResourceTest.FIELDS));
    final PersonInput input = getPersonInput(me);
    input.setTenantAccessRequest(TenantInput.builder().withUuid(tenant.getUuid()).build());
    final Integer nrUpdated =
        withCredentials(username, t -> mutationExecutor.updateMe("", true, input));
    assertThat(nrUpdated).isOne();
  }

  private static Tenant withMember(Tenant tenant, Person person) {
    final List<Person> members = new ArrayList<>(tenant.getMembers());
    members.add(person);
    tenant.setMembers(members);
    return tenant;
  }

  private Tenant getTenant(String name) {
    return withCredentials(adminUser, t -> queryExecutor.tenantList(TENANT_FIELDS)).stream()
        .filter(tenant -> name.equals(tenant.getName())).findFirst().orElseThrow();
  }

  private void updateMembers(Tenant tenant, Person person, boolean add) {
    if (add) {
      // TP-03: join on their own request, acknowledging the consequences for their attachments
      final Person withTenant = withCredentials(adminUser,
          t -> queryExecutor.person("{ uuid tenant { uuid } }", person.getUuid()));
      if (withTenant.getTenant() == null
          || !tenant.getUuid().equals(withTenant.getTenant().getUuid())) {
        fileAccessRequest(person, tenant);
        final MembershipMovePreview preview = withCredentials(adminUser, t -> queryExecutor
            .membershipMovePreview(MOVE_FIELDS, person.getUuid(), tenant.getUuid()));
        withCredentials(adminUser, t -> mutationExecutor.approveTenantAccessRequest(MOVE_FIELDS,
            preview.getAcknowledgement(), person.getUuid(), tenant.getUuid()));
        return;
      }
    }
    final Tenant current = getTenant(tenant.getName());
    final List<Person> members = new ArrayList<>(current.getMembers());
    members.removeIf(p -> p.getUuid().equals(person.getUuid()));
    if (add) {
      members.add(person);
    }
    current.setMembers(members);
    final TenantInput input = getTenantInput(current);
    final Integer nrUpdated =
        withCredentials(adminUser, t -> mutationExecutor.updateTenant("", true, input));
    assertThat(nrUpdated).isOne();
  }

  /**
   * Files the person's request to join the tenant, as they would themselves.
   */
  private void fileAccessRequest(Person person, Tenant tenant) {
    final mil.dds.anet.beans.Person requester = new mil.dds.anet.beans.Person();
    requester.setUuid(person.getUuid());
    final mil.dds.anet.beans.Tenant requested = new mil.dds.anet.beans.Tenant();
    requested.setUuid(tenant.getUuid());
    personDao.upsertPersonTenantAccessRequest(requested, requester, Instant.now());
  }

  /**
   * Moves an administrator to another tenant. Joining that tenant releases their primary position,
   * so they get an administrator position in an organization of that tenant, set up directly
   * because no one acts for that tenant yet.
   */
  private void moveAdministrator(Person administrator, Tenant tenant) {
    updateMembers(tenant, administrator, true);
    final mil.dds.anet.beans.Organization organization = new mil.dds.anet.beans.Organization();
    organization.setShortName("Administrators of " + tenant.getName());
    organization.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
    organization.setOwnerTenantUuid(tenant.getUuid());
    final String organizationUuid = organizationDao.insert(organization).getUuid();
    final mil.dds.anet.beans.Position position = new mil.dds.anet.beans.Position();
    position.setName("Administrator of " + tenant.getName());
    position.setType(mil.dds.anet.beans.Position.PositionType.PLATFORM_ADMINISTRATOR);
    position.setRole(mil.dds.anet.beans.Position.PositionRole.MEMBER);
    position.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
    position.setOrganizationUuid(organizationUuid);
    final String positionUuid = positionDao.insert(position).getUuid();
    positionDao.setPersonInPosition(administrator.getUuid(), positionUuid, true, null,
        Instant.now());
  }

  /**
   * Moves an administrator back to the initial tenant, into the position they had before.
   */
  private void moveAdministratorBack(Person administrator, String originalPositionUuid) {
    updateMembers(getTenant(INITIAL_TENANT), administrator, true);
    putPersonInPosition(adminUser, originalPositionUuid, administrator);
  }

  private Integer putPersonInPosition(String actingUser, String positionUuid, Person person) {
    final PersonInput input = PersonInput.builder().withUuid(person.getUuid()).build();
    return withCredentials(actingUser,
        t -> mutationExecutor.putPersonInPosition("", input, null, true, positionUuid));
  }

  private String getPersonPositionOrganizationUuid(Person person) {
    final Person withOrganization = withCredentials(adminUser, t -> queryExecutor
        .person("{ uuid position { uuid organization { uuid } } }", person.getUuid()));
    return withOrganization.getPosition().getOrganization().getUuid();
  }

  private static NoteInput createNoteInput(String text, String relatedObjectType,
      String relatedObjectUuid) {
    return NoteInput.builder().withText(text)
        .withNoteRelatedObjects(
            List.of(GenericRelatedObjectInput.builder().withRelatedObjectType(relatedObjectType)
                .withRelatedObjectUuid(relatedObjectUuid).build()))
        .build();
  }

  private static void assertOwner(Tenant owner, Tenant expected) {
    assertThat(owner).isNotNull();
    assertThat(owner.getUuid()).isEqualTo(expected.getUuid());
  }

  private static void expectError(Class<? extends Throwable> expected, Supplier<?> action) {
    try {
      action.get();
      fail("Expected " + expected.getSimpleName());
    } catch (Exception e) {
      final Throwable rootCause = ExceptionUtils.getRootCause(e);
      if (!expected.isInstance(rootCause)) {
        fail("Expected " + expected.getSimpleName() + " but got " + rootCause, e);
      }
    }
  }
}
