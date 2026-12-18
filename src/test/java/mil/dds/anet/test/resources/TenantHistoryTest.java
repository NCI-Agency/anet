package mil.dds.anet.test.resources;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import mil.dds.anet.beans.AccessToken;
import mil.dds.anet.beans.AnetEmail;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.database.AccessTokenDao;
import mil.dds.anet.database.AttachmentDao;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.EmailDao;
import mil.dds.anet.database.JobHistoryDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.TenantDao;
import mil.dds.anet.emails.TenantAccessRequestEmail;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.AnetBeanList_AnetEmail;
import mil.dds.anet.test.client.AnetBeanList_AuditTrail;
import mil.dds.anet.test.client.AnetBeanList_Report;
import mil.dds.anet.test.client.AuditTrailSearchQueryInput;
import mil.dds.anet.test.client.Organization;
import mil.dds.anet.test.client.OrganizationInput;
import mil.dds.anet.test.client.OrganizationTransferPreview;
import mil.dds.anet.test.client.ReportSearchQueryInput;
import mil.dds.anet.test.client.Status;
import mil.dds.anet.threads.AnetEmailWorker;
import org.apache.commons.lang3.exception.ExceptionUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/**
 * Tenant scope of historical and operational records: audit trail entries, queued emails and access
 * token activity.
 */
class TenantHistoryTest extends AnetApplicationTest {

  private static final String INITIAL_TENANT = "Tenant #1";
  private static final String OTHER_TENANT = "Department Q";
  // The ANET administrator of the other tenant
  private static final String OTHER_TENANT_ADMIN = "quinn";
  // A superuser of the initial tenant
  private static final String TENANT_USER = "rebecca";
  private static final String TRANSFER_FIELDS = "{ blockers acknowledgement }";

  @Autowired
  private AuditTrailDao auditTrailDao;

  @Autowired
  private TenantDao tenantDao;

  @Autowired
  private PersonDao personDao;

  @Autowired
  private EmailDao emailDao;

  @Autowired
  private JobHistoryDao jobHistoryDao;

  @Autowired
  private AttachmentDao attachmentDao;

  @Autowired
  private AccessTokenDao accessTokenDao;

  private AnetEmailWorker emailWorker;

  @BeforeAll
  void setUpEmailWorker() {
    emailWorker = new AnetEmailWorker(config, dict, jobHistoryDao, emailDao, attachmentDao);
    // Flush the emails of earlier tests
    emailWorker.run();
  }

  @AfterAll
  void tearDownEmailWorker() {
    emailWorker.run();
    emailWorker = null;
    AnetEmailWorker.setInstance(null);
  }

  @Test
  void testHistoryStaysWithTheTenantItWasRecordedFor() {
    final String initialTenantUuid = getTenantUuid(INITIAL_TENANT);
    final String otherTenantUuid = getTenantUuid(OTHER_TENANT);
    final Organization organization = withCredentials(adminUser,
        t -> mutationExecutor.createOrganization("{ uuid }", OrganizationInput.builder()
            .withShortName("History").withStatus(Status.ACTIVE).build()));

    // Created while the initial tenant owned it, by an administrator acting for that tenant
    final List<AuditTrail> beforeTransfer = getHistory(adminUser, organization.getUuid());
    assertThat(beforeTransfer).singleElement().satisfies(a -> {
      assertThat(a.getOwnerTenantUuid()).isEqualTo(initialTenantUuid);
      assertThat(a.getActingTenantUuid()).isEqualTo(initialTenantUuid);
    });

    // After a move, later history belongs to the new owner; the earlier entry stays where it was
    final OrganizationTransferPreview preview = withCredentials(adminUser, t -> queryExecutor
        .organizationTransferPreview(TRANSFER_FIELDS, otherTenantUuid, organization.getUuid()));
    withCredentials(adminUser, t -> mutationExecutor.transferOrganization(TRANSFER_FIELDS,
        preview.getAcknowledgement(), otherTenantUuid, organization.getUuid()));
    final List<AuditTrail> afterTransfer = getHistory(adminUser, organization.getUuid());
    assertThat(afterTransfer).hasSize(2)
        .anySatisfy(a -> assertThat(a.getOwnerTenantUuid()).isEqualTo(otherTenantUuid))
        .anySatisfy(a -> assertThat(a.getUuid()).isEqualTo(beforeTransfer.getFirst().getUuid()));
    assertThat(auditTrailDao.getByUuid(beforeTransfer.getFirst().getUuid()).getOwnerTenantUuid())
        .isEqualTo(initialTenantUuid);

    // A user of the initial tenant sees only the history recorded for that tenant
    assertThat(getHistory(TENANT_USER, organization.getUuid())).singleElement()
        .satisfies(a -> assertThat(a.getUuid()).isEqualTo(beforeTransfer.getFirst().getUuid()));
  }

  @Test
  void testEveryQueuedEmailHasItsTenant() {
    // An email about a report belongs to the report's tenant
    final AnetBeanList_Report reports = withCredentials(anetAdminUser,
        t -> queryExecutor.reportList(getListFields("{ uuid }"), ReportSearchQueryInput.builder()
            .withAuthorPositionUuid(admin.getPosition().getUuid()).build()));
    final String reportUuid = reports.getList().getFirst().getUuid();
    final int nrQueued = emailDao.getAll().size();
    withCredentials(anetAdminUser,
        t -> mutationExecutor.emailReport("", TestData.createAnetEmailInput(), reportUuid));
    final List<AnetEmail> queued = emailDao.getAll();
    assertThat(queued).hasSize(nrQueued + 1);
    assertThat(queued.getLast().getTenantUuid()).isEqualTo(getTenantUuid(INITIAL_TENANT));

    // An access request email belongs to the requested tenant
    final mil.dds.anet.beans.Tenant otherTenant = tenantDao.getByName(OTHER_TENANT).getFirst();
    personDao.sendEmailToAdministrators(otherTenant, new TenantAccessRequestEmail());
    final List<AnetEmail> requested = emailDao.getAll();
    assertThat(requested).hasSize(nrQueued + 2);
    assertThat(requested.getLast().getTenantUuid()).isEqualTo(otherTenant.getUuid());

    // ANET administrators see only the part of the queue of the tenant they act for, and users
    // who are no administrators see nothing
    final List<Integer> initialTenantEmails = getPendingEmailIds(anetAdminUser);
    final List<Integer> otherTenantEmails = getPendingEmailIds(OTHER_TENANT_ADMIN);
    assertThat(initialTenantEmails).contains(queued.getLast().getId())
        .doesNotContain(requested.getLast().getId());
    assertThat(otherTenantEmails).contains(requested.getLast().getId())
        .doesNotContain(queued.getLast().getId());
    assertThatThrownBy(() -> withCredentials(TENANT_USER,
        t -> queryExecutor.pendingEmails(getListFields("{ id }"), 0, 0)))
        .satisfies(e -> assertThat(ExceptionUtils.getRootCause(e))
            .isInstanceOf(WebClientResponseException.Forbidden.class));
  }

  @Test
  void testAccessTokenKeepsItsTenant() {
    final String initialTenantUuid = getTenantUuid(INITIAL_TENANT);
    final AccessToken accessToken = new AccessToken();
    accessToken.setName("History token");
    accessToken.setTokenHash("history-token-hash");
    accessToken.setScope(AccessToken.TokenScope.GRAPHQL);
    accessToken.setExpiresAt(java.time.Instant.now().plus(1, java.time.temporal.ChronoUnit.DAYS));
    accessToken.setOwnerTenantUuid(initialTenantUuid);
    final AccessToken created = accessTokenDao.insert(accessToken);
    try {
      // An update cannot move the token, nor its activity, to another tenant
      created.setOwnerTenantUuid(getTenantUuid(OTHER_TENANT));
      accessTokenDao.update(created);
      assertThat(accessTokenDao.getByUuid(created.getUuid()).getOwnerTenantUuid())
          .isEqualTo(initialTenantUuid);
      // Changes to it are history of its tenant
      final String auditTrailUuid =
          auditTrailDao.logUpdate(null, AccessTokenDao.TABLE_NAME, created);
      assertThat(auditTrailDao.getByUuid(auditTrailUuid).getOwnerTenantUuid())
          .isEqualTo(initialTenantUuid);
    } finally {
      accessTokenDao.delete(created.getUuid());
    }
  }

  private List<AuditTrail> getHistory(String username, String relatedObjectUuid) {
    final AnetBeanList_AuditTrail history = withCredentials(username,
        t -> queryExecutor.auditTrailList(getListFields("{ uuid }"), AuditTrailSearchQueryInput
            .builder().withRelatedObjectUuid(relatedObjectUuid).withPageSize(0).build()));
    return history.getList().stream().map(a -> auditTrailDao.getByUuid(a.getUuid())).toList();
  }

  private List<Integer> getPendingEmailIds(String username) {
    final AnetBeanList_AnetEmail emails =
        withCredentials(username, t -> queryExecutor.pendingEmails(getListFields("{ id }"), 0, 0));
    return emails.getList().stream().map(mil.dds.anet.test.client.AnetEmail::getId).toList();
  }

  private String getTenantUuid(String name) {
    return tenantDao.getByName(name).getFirst().getUuid();
  }
}
