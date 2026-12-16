package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.function.Function;
import mil.dds.anet.database.LocationDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.TaskDao;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.ApprovalStep;
import mil.dds.anet.test.client.ApprovalStepInput;
import mil.dds.anet.test.client.AuditTrail;
import mil.dds.anet.test.client.AuditTrailSearchQueryInput;
import mil.dds.anet.test.client.Location;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.OrganizationInput;
import mil.dds.anet.test.client.OrganizationTransferPreview;
import mil.dds.anet.test.client.Position;
import mil.dds.anet.test.client.PositionInput;
import mil.dds.anet.test.client.PositionRole;
import mil.dds.anet.test.client.PositionType;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.test.client.Task;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * TP-16: each tenant has its own approval rules on an organization, objective or location,
 * whichever tenant owns it (AC-32). How these rules make up a report's route is covered by
 * ApprovalRouteTest.
 */
class TenantApprovalRulesTest extends AnetApplicationTest {

  // ANET administrator of the initial tenant, here the tenant that does not own the records
  private static final String ADMIN = "mads";
  // ANET administrator of Department Q, the owner of the records
  private static final String OWNER_ADMIN = "quinn";
  // A superuser of the initial tenant
  private static final String SUPERUSER = "rebecca";

  private static final String STEPS = " planningApprovalSteps { uuid name approvers { uuid } }"
      + " approvalSteps { uuid name nextStepUuid approvers { uuid } } ";
  private static final String ORGANIZATION_FIELDS =
      "{ uuid shortName longName status updatedAt ownerTenant { uuid name }" + STEPS + "}";
  private static final String TASK_FIELDS = "{ uuid shortName" + STEPS + "}";
  private static final String LOCATION_FIELDS =
      "{ uuid name status type lat lng updatedAt" + STEPS + "}";
  private static final String TRANSFER_FIELDS = "{ blockers acknowledgement }";

  private PositionInput approver;
  private PositionInput ownerApprover;

  @BeforeAll
  void setUpApprovers() {
    approver = createApprover(ADMIN, createOrganization(ADMIN, "Rules approvers 1").getUuid());
    ownerApprover =
        createApprover(OWNER_ADMIN, createOrganization(OWNER_ADMIN, "Rules approvers Q").getUuid());
  }

  @Test
  void testEachTenantHasItsOwnRules() {
    final Organization organization = createOrganization(OWNER_ADMIN, "Rules shared");
    assertOwnRules(OrganizationDao.TABLE_NAME, organization.getUuid(),
        user -> getOrganization(user, organization.getUuid()).getApprovalSteps());

    final Task task = withCredentials(OWNER_ADMIN, t -> mutationExecutor.createTask(TASK_FIELDS,
        TestData.createTaskInput("TP16", "Rules shared", "Test")));
    assertOwnRules(TaskDao.TABLE_NAME, task.getUuid(),
        user -> withCredentials(user, t -> queryExecutor.task(TASK_FIELDS, task.getUuid()))
            .getApprovalSteps());

    final Location location = createLocation("Rules shared");
    assertOwnRules(LocationDao.TABLE_NAME, location.getUuid(), user -> withCredentials(user,
        t -> queryExecutor.location(LOCATION_FIELDS, location.getUuid())).getApprovalSteps());
  }

  private void assertOwnRules(String type, String uuid,
      Function<String, List<ApprovalStep>> getSteps) {
    setRules(OWNER_ADMIN, type, uuid, List.of(step("Owner's step", ownerApprover)));
    setRules(ADMIN, type, uuid, List.of(step("First step", approver), step("Second", approver)));

    // Each tenant sees its own rules only
    assertThat(getSteps.apply(OWNER_ADMIN)).extracting(ApprovalStep::getName)
        .containsExactly("Owner's step");
    final List<ApprovalStep> steps = getSteps.apply(ADMIN);
    assertThat(steps).extracting(ApprovalStep::getName).containsExactly("First step", "Second");
    assertThat(getSteps.apply(SUPERUSER)).extracting(ApprovalStep::getName)
        .containsExactly("First step", "Second");

    // Changing and removing them leaves those of the other tenant alone
    setRules(ADMIN, type, uuid, List.of(ApprovalStepInput.builder().withUuid(steps.get(1).getUuid())
        .withName("Only").withApprovers(List.of(approver)).build()));
    assertThat(getSteps.apply(ADMIN)).singleElement()
        .matches(s -> "Only".equals(s.getName()) && steps.get(1).getUuid().equals(s.getUuid()));
    setRules(OWNER_ADMIN, type, uuid, List.of());
    assertThat(getSteps.apply(OWNER_ADMIN)).isEmpty();
    assertThat(getSteps.apply(ADMIN)).hasSize(1);

    // Approvers must belong to the tenant of the rules, not to the tenant of the record
    assertRefused(WebClientResponseException.BadRequest.class,
        () -> setRules(ADMIN, type, uuid, List.of(step("Foreign", ownerApprover))));
    // and only administrators can set rules on another tenant's record
    assertRefused(WebClientResponseException.Forbidden.class,
        () -> setRules(SUPERUSER, type, uuid, List.of(step("Superuser's step", approver))));
    assertThat(getSteps.apply(ADMIN)).extracting(ApprovalStep::getName).containsExactly("Only");

    // The changes are in the history of the tenant whose rules they are
    assertThat(getHistory(ADMIN, uuid)).filteredOn(d -> d != null && d.contains("approval rules"))
        .hasSize(2);
    assertThat(getHistory(OWNER_ADMIN, uuid))
        .filteredOn(d -> d != null && d.contains("approval rules")).hasSize(2);
  }

  @Test
  void testOtherChangesAreRefused() {
    final Organization organization = createOrganization(OWNER_ADMIN, "Rules only");
    final OrganizationInput input =
        OrganizationInput.builder().withUuid(organization.getUuid()).withShortName("Renamed")
            .withStatus(Status.ACTIVE).withApprovalSteps(List.of(step("Sneaky", approver))).build();
    assertRefused(WebClientResponseException.Forbidden.class,
        () -> withCredentials(ADMIN, t -> mutationExecutor.updateOrganization("", true, input)));
    assertThat(getOrganization(ADMIN, organization.getUuid()).getApprovalSteps()).isEmpty();

    // Only organizations, objectives and locations have approval rules
    assertRefused(WebClientResponseException.BadRequest.class,
        () -> setRules(ADMIN, "reports", organization.getUuid(), List.of()));
    assertRefused(WebClientResponseException.NotFound.class, () -> setRules(ADMIN,
        LocationDao.TABLE_NAME, organization.getUuid(), List.of(step("No location", approver))));
  }

  @Test
  void testUpdateOfTheRecordKeepsRulesOfOtherTenants() {
    final Organization organization = createOrganization(OWNER_ADMIN, "Rules update");
    setRules(ADMIN, OrganizationDao.TABLE_NAME, organization.getUuid(),
        List.of(step("Kept", approver)));
    final OrganizationInput input = OrganizationInput.builder().withUuid(organization.getUuid())
        .withShortName("Rules updated").withStatus(Status.ACTIVE)
        .withPlanningApprovalSteps(List.of()).withApprovalSteps(List.of()).build();
    final Integer nrUpdated =
        withCredentials(OWNER_ADMIN, t -> mutationExecutor.updateOrganization("", true, input));
    assertThat(nrUpdated).isOne();
    assertThat(getOrganization(ADMIN, organization.getUuid()).getApprovalSteps())
        .extracting(ApprovalStep::getName).containsExactly("Kept");
  }

  @Test
  void testTransferKeepsTheRules() {
    // AC-32: the rules of both tenants stay theirs when the organization changes owner
    final Organization organization = createOrganization(ADMIN, "Rules transfer");
    setRules(ADMIN, OrganizationDao.TABLE_NAME, organization.getUuid(),
        List.of(step("Previous owner", approver)));
    setRules(OWNER_ADMIN, OrganizationDao.TABLE_NAME, organization.getUuid(),
        List.of(step("New owner", ownerApprover)));
    final String newTenantUuid =
        getOrganization(OWNER_ADMIN, createOrganization(OWNER_ADMIN, "Rules Q").getUuid())
            .getOwnerTenant().getUuid();
    final OrganizationTransferPreview preview = preview(organization, newTenantUuid);
    assertThat(preview.getBlockers()).isEmpty();
    withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
        preview.getAcknowledgement(), newTenantUuid, organization.getUuid()));
    assertThat(getOrganization(ADMIN, organization.getUuid()).getApprovalSteps())
        .extracting(ApprovalStep::getName).containsExactly("Previous owner");
    assertThat(getOrganization(OWNER_ADMIN, organization.getUuid()).getApprovalSteps())
        .extracting(ApprovalStep::getName).containsExactly("New owner");

    // TP-38: an approver position in the organization itself would leave the tenant of the rules
    final Organization selfApproving = createOrganization(ADMIN, "Rules transfer blocked");
    setRules(ADMIN, OrganizationDao.TABLE_NAME, selfApproving.getUuid(),
        List.of(step("Own approver", createApprover(ADMIN, selfApproving.getUuid()))));
    assertThat(preview(selfApproving, newTenantUuid).getBlockers()).singleElement().asString()
        .contains("Own approver").contains("Tenant #1");
  }

  @Test
  void testMergeMovesRulesOfOtherTenants() {
    final Organization winner = createOrganization(OWNER_ADMIN, "Rules winner");
    final Organization loser = createOrganization(OWNER_ADMIN, "Rules loser");
    setRules(ADMIN, OrganizationDao.TABLE_NAME, winner.getUuid(),
        List.of(step("On winner", approver)));
    setRules(ADMIN, OrganizationDao.TABLE_NAME, loser.getUuid(),
        List.of(step("On loser", approver)));
    final OrganizationInput winnerInput = OrganizationInput.builder().withUuid(winner.getUuid())
        .withShortName("Rules winner").withStatus(Status.ACTIVE).withApprovalSteps(List.of())
        .withPlanningApprovalSteps(List.of()).build();

    // TP-40: refused when the other tenant has rules of the same kind on both, changing nothing
    assertRefused(WebClientResponseException.BadRequest.class, () -> withCredentials(OWNER_ADMIN,
        t -> mutationExecutor.mergeOrganizations("", loser.getUuid(), winnerInput)));
    assertThat(getOrganization(ADMIN, loser.getUuid()).getApprovalSteps()).hasSize(1);

    // Otherwise they move along
    setRules(ADMIN, OrganizationDao.TABLE_NAME, winner.getUuid(), List.of());
    final Integer nrMerged = withCredentials(OWNER_ADMIN,
        t -> mutationExecutor.mergeOrganizations("", loser.getUuid(), winnerInput));
    assertThat(nrMerged).isOne();
    assertThat(getOrganization(ADMIN, winner.getUuid()).getApprovalSteps())
        .extracting(ApprovalStep::getName).containsExactly("On loser");
    assertThat(getHistory(ADMIN, winner.getUuid())).anyMatch(d -> d != null && d.contains("merge"));

    // The same goes for locations
    final Location winnerLocation = createLocation("Rules winner");
    final Location loserLocation = createLocation("Rules loser");
    setRules(ADMIN, LocationDao.TABLE_NAME, loserLocation.getUuid(),
        List.of(step("On loser", approver)));
    final Integer nrMergedLocations = withCredentials(OWNER_ADMIN, t -> mutationExecutor
        .mergeLocations("", loserLocation.getUuid(), getLocationInput(winnerLocation)));
    assertThat(nrMergedLocations).isOne();
    assertThat(withCredentials(ADMIN,
        t -> queryExecutor.location(LOCATION_FIELDS, winnerLocation.getUuid())).getApprovalSteps())
        .extracting(ApprovalStep::getName).containsExactly("On loser");
  }

  private Integer setRules(String user, String type, String uuid, List<ApprovalStepInput> steps) {
    return withCredentials(user,
        t -> mutationExecutor.updateApprovalSteps("", steps, null, type, uuid));
  }

  private static ApprovalStepInput step(String name, PositionInput approver) {
    return ApprovalStepInput.builder().withName(name).withApprovers(List.of(approver)).build();
  }

  private Organization createOrganization(String user, String name) {
    final OrganizationInput input =
        OrganizationInput.builder().withShortName(name).withStatus(Status.ACTIVE).build();
    return withCredentials(user,
        t -> mutationExecutor.createOrganization(ORGANIZATION_FIELDS, input));
  }

  private Location createLocation(String name) {
    return withCredentials(OWNER_ADMIN, t -> mutationExecutor.createLocation(LOCATION_FIELDS,
        TestData.createLocationInput(name, 51.6, 6.6)));
  }

  private PositionInput createApprover(String user, String organizationUuid) {
    final PositionInput input = PositionInput.builder().withName("Rules approver")
        .withType(PositionType.REGULAR).withRole(PositionRole.MEMBER).withStatus(Status.ACTIVE)
        .withOrganization(OrganizationInput.builder().withUuid(organizationUuid).build()).build();
    final Position position =
        withCredentials(user, t -> mutationExecutor.createPosition("{ uuid }", input));
    return PositionInput.builder().withUuid(position.getUuid()).build();
  }

  private Organization getOrganization(String user, String uuid) {
    return withCredentials(user, t -> queryExecutor.organization(ORGANIZATION_FIELDS, uuid));
  }

  private OrganizationTransferPreview preview(Organization organization, String tenantUuid) {
    return withCredentials(adminUser, t -> queryExecutor
        .organizationTransferPreview(TRANSFER_FIELDS, tenantUuid, organization.getUuid()));
  }

  private List<String> getHistory(String user, String uuid) {
    return withCredentials(user, t -> queryExecutor.auditTrailList(
        getListFields("{ uuid updateDescription }"),
        AuditTrailSearchQueryInput.builder().withRelatedObjectUuid(uuid).withPageSize(0).build()))
        .getList().stream().map(AuditTrail::getUpdateDescription).toList();
  }

  private static void assertRefused(Class<? extends Throwable> expected, Runnable action) {
    assertThatThrownBy(action::run).satisfies(
        e -> assertThat(ExceptionUtils.getThrowableList(e)).hasAtLeastOneElementOfType(expected));
  }
}
