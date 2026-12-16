package mil.dds.anet.test.integration.db;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.ApprovalStep.ApprovalStepType;
import mil.dds.anet.beans.Location;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Report;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.ApprovalStepDao;
import mil.dds.anet.database.LocationDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.database.TaskDao;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.utils.DaoUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * TP-17/TP-24: a report's approval route is composed within its owning tenant (AC-08, AC-09).
 */
class ApprovalRouteTest extends AnetApplicationTest {

  @Autowired
  private OrganizationDao organizationDao;

  @Autowired
  private PositionDao positionDao;

  @Autowired
  private TaskDao taskDao;

  @Autowired
  private LocationDao locationDao;

  @Autowired
  private ApprovalStepDao approvalStepDao;

  private Tenant tenantA;
  private Tenant tenantB;
  private Position approverA;
  private Position approverB;

  @BeforeEach
  void setUp() {
    tenantA = tenantDao.getByName("Tenant #1").getFirst();
    tenantB = tenantDao.getByName("Department Q").getFirst();
    approverA = createPosition(createOrganization("Route approvers A", tenantA, null));
    approverB = createPosition(createOrganization("Route approvers B", tenantB, null));
  }

  /**
   * AC-08: the workflow of another tenant in the advisor organization's ancestry is ignored; the
   * walk continues with the parents, whichever tenant owns them. The report's tenant can have its
   * own workflow on an organization of another tenant. Without any workflow of its own on the way
   * up the tenant's default applies; objective workflows apply in any case.
   */
  @ParameterizedTest
  @EnumSource(ApprovalStepType.class)
  void testForeignWorkflowIsIgnored(ApprovalStepType kind) {
    final Organization grandparent = createOrganization("Route grandparent A", tenantA, null);
    final Organization parent = createOrganization("Route parent B", tenantB, grandparent);
    final ApprovalStep parentStep = createStep(kind, parent.getUuid(), approverB);
    final Organization advisorOrg = createOrganization("Route advisor org A", tenantA, parent);
    final Organization defaultOrg = createOrganization("Route default A", tenantA, null);
    final ApprovalStep defaultStep = createStep(kind, defaultOrg.getUuid(), approverA);

    final Task objective = createTask("Route objective A " + kind, tenantA);
    final ApprovalStep objectiveStep = createStep(kind, objective.getUuid(), approverA);
    final Report report = createReport(kind, advisorOrg, List.of(objective), null);

    final String originalDefaultUuid = tenantA.getDefaultApprovalOrganizationUuid();
    try {
      // No same-tenant organization workflow and no default: only the objective's workflow
      setDefaultApprovalOrganization(tenantA, null);
      assertThat(computeRoute(report)).extracting(DaoUtils::getUuid)
          .containsExactly(objectiveStep.getUuid());

      // Then the tenant's default applies, never the foreign parent's workflow
      setDefaultApprovalOrganization(tenantA, defaultOrg.getUuid());
      assertThat(computeRoute(report)).extracting(DaoUtils::getUuid)
          .containsExactly(defaultStep.getUuid(), objectiveStep.getUuid());

      // A same-tenant grandparent above the foreign parent provides the route
      final Organization grandparent2 =
          createOrganization("Route grandparent A with workflow", tenantA, null);
      final ApprovalStep grandparentStep = createStep(kind, grandparent2.getUuid(), approverA);
      final Organization parent2 = createOrganization("Route parent B 2", tenantB, grandparent2);
      final ApprovalStep parent2Step = createStep(kind, parent2.getUuid(), approverB);
      final Organization advisorOrg2 =
          createOrganization("Route advisor org A 2", tenantA, parent2);
      final Report report2 = createReport(kind, advisorOrg2, List.of(objective), null);
      assertThat(computeRoute(report2)).extracting(DaoUtils::getUuid)
          .containsExactly(grandparentStep.getUuid(), objectiveStep.getUuid())
          .doesNotContain(parent2Step.getUuid());

      // The report tenant's own workflow on the foreign parent comes before the grandparent's
      final ApprovalStep ownParentStep = createStep(kind, parent2.getUuid(), approverA);
      assertThat(computeRoute(report2)).extracting(DaoUtils::getUuid)
          .containsExactly(ownParentStep.getUuid(), objectiveStep.getUuid());
      // while the parent's owner keeps its own workflow there, for its own reports
      final Organization advisorOrgB = createOrganization("Route advisor org B", tenantB, parent2);
      final Report reportB = createReport(kind, advisorOrgB, List.of(objective), null);
      reportB.setOwnerTenantUuid(tenantB.getUuid());
      assertThat(computeRoute(reportB)).extracting(DaoUtils::getUuid)
          .containsExactly(parent2Step.getUuid());
    } finally {
      setDefaultApprovalOrganization(tenantA, originalDefaultUuid);
    }
  }

  /**
   * AC-09: the organization route, then the objectives by UUID, then the location; another tenant's
   * workflow contributes nothing, but the report tenant's own workflow on another tenant's
   * objective or location does; a repeated step appears once, and distinct steps with the same
   * approver remain distinct.
   */
  @ParameterizedTest
  @EnumSource(ApprovalStepType.class)
  void testRouteComposition(ApprovalStepType kind) {
    final Organization advisorOrg = createOrganization("Route composition A", tenantA, null);
    final ApprovalStep orgStep = createStep(kind, advisorOrg.getUuid(), approverA);
    final Task objective1 = createTask("Route objective A1 " + kind, tenantA);
    final ApprovalStep objective1Step = createStep(kind, objective1.getUuid(), approverA);
    final Task objective2 = createTask("Route objective A2 " + kind, tenantA);
    final ApprovalStep objective2Step = createStep(kind, objective2.getUuid(), approverA);
    final Task foreignObjective = createTask("Route objective B " + kind, tenantB);
    createStep(kind, foreignObjective.getUuid(), approverB);
    final Location location = createLocation("Route location A", tenantA);
    final ApprovalStep locationStep = createStep(kind, location.getUuid(), approverA);

    // An objective of the other tenant on which both tenants have a workflow
    final Task sharedObjective = createTask("Route objective B shared " + kind, tenantB);
    createStep(kind, sharedObjective.getUuid(), approverB);
    final ApprovalStep sharedObjectiveStep = createStep(kind, sharedObjective.getUuid(), approverA);

    // The first objective is linked twice, and the objectives in descending UUID order
    final List<Task> objectives =
        Stream.of(objective1, objective2, foreignObjective, sharedObjective, objective1)
            .sorted(Comparator.comparing(Task::getUuid).reversed()).toList();
    final Report report = createReport(kind, advisorOrg, objectives, location);

    final List<String> objectiveSteps =
        Stream.of(objective1Step, objective2Step, sharedObjectiveStep)
            .sorted(Comparator.comparing(ApprovalStep::getRelatedObjectUuid)).map(DaoUtils::getUuid)
            .toList();
    assertThat(computeRoute(report)).extracting(DaoUtils::getUuid).containsExactly(
        orgStep.getUuid(), objectiveSteps.get(0), objectiveSteps.get(1), objectiveSteps.get(2),
        locationStep.getUuid());

    // The other tenant's workflow on its location contributes nothing
    final Location foreignLocation = createLocation("Route location B", tenantB);
    createStep(kind, foreignLocation.getUuid(), approverB);
    final Report foreignLocationReport = createReport(kind, advisorOrg, List.of(), foreignLocation);
    assertThat(computeRoute(foreignLocationReport)).extracting(DaoUtils::getUuid)
        .containsExactly(orgStep.getUuid());
    // but the report tenant's own workflow on that location does
    final ApprovalStep ownLocationStep = createStep(kind, foreignLocation.getUuid(), approverA);
    assertThat(computeRoute(foreignLocationReport)).extracting(DaoUtils::getUuid)
        .containsExactly(orgStep.getUuid(), ownLocationStep.getUuid());
  }

  private List<ApprovalStep> computeRoute(Report report) {
    final AnetObjectEngine engine = ApplicationContextProvider.getEngine();
    return report.computeApprovalSteps(engine.getContext(), engine).join();
  }

  private Report createReport(ApprovalStepType kind, Organization advisorOrg, List<Task> tasks,
      Location location) {
    final Report report = new Report();
    report.setOwnerTenantUuid(tenantA.getUuid());
    report.setAdvisorOrgUuid(advisorOrg.getUuid());
    report.setTasks(tasks);
    report.setLocationUuid(location == null ? null : location.getUuid());
    // Planning approval applies to future engagements, report approval to past ones
    report.setEngagementDate(
        kind == ApprovalStepType.PLANNING_APPROVAL ? Instant.now().plus(Duration.ofDays(7))
            : Instant.now().minus(Duration.ofDays(7)));
    return report;
  }

  private void setDefaultApprovalOrganization(Tenant tenant, String organizationUuid) {
    tenant.setDefaultApprovalOrganizationUuid(organizationUuid);
    assertThat(tenantDao.update(tenant)).isOne();
  }

  private Organization createOrganization(String name, Tenant owner, Organization parent) {
    final Organization organization = new Organization();
    organization.setShortName(name);
    organization.setStatus(WithStatus.Status.ACTIVE);
    organization.setOwnerTenantUuid(owner.getUuid());
    organization.setParentOrg(parent);
    return organizationDao.insert(organization);
  }

  private Position createPosition(Organization organization) {
    final Position position = new Position();
    position.setName("Approver of " + organization.getShortName());
    position.setType(Position.PositionType.REGULAR);
    position.setRole(Position.PositionRole.MEMBER);
    position.setStatus(WithStatus.Status.ACTIVE);
    position.setOrganizationUuid(organization.getUuid());
    return positionDao.insert(position);
  }

  private Task createTask(String name, Tenant owner) {
    final Task task = new Task();
    task.setShortName(name);
    task.setStatus(WithStatus.Status.ACTIVE);
    task.setOwnerTenantUuid(owner.getUuid());
    return taskDao.insert(task);
  }

  private Location createLocation(String name, Tenant owner) {
    final Location location = new Location();
    location.setName(name);
    location.setStatus(WithStatus.Status.ACTIVE);
    location.setType(Location.LocationType.POINT_LOCATION);
    location.setOwnerTenantUuid(owner.getUuid());
    return locationDao.insert(location);
  }

  /** A step in a workflow of the approver's tenant. */
  private ApprovalStep createStep(ApprovalStepType kind, String relatedObjectUuid,
      Position approver) {
    final ApprovalStep step = new ApprovalStep();
    step.setName("Route step");
    step.setType(kind);
    step.setRelatedObjectUuid(relatedObjectUuid);
    step.setOwnerTenantUuid(
        organizationDao.getByUuid(approver.getOrganizationUuid()).getOwnerTenantUuid());
    step.setApprovers(List.of(approver));
    return approvalStepDao.insertAtEnd(step);
  }
}
