package mil.dds.anet.test.integration.mart;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import microsoft.exchange.webservices.data.core.exception.service.local.ServiceLocalException;
import microsoft.exchange.webservices.data.core.service.item.EmailMessage;
import microsoft.exchange.webservices.data.core.service.item.Item;
import microsoft.exchange.webservices.data.property.complex.Attachment;
import microsoft.exchange.webservices.data.property.complex.AttachmentCollection;
import microsoft.exchange.webservices.data.property.complex.FileAttachment;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.mart.MartImportedReport;
import mil.dds.anet.beans.mart.ReportDto;
import mil.dds.anet.beans.search.MartImportedReportSearchQuery;
import mil.dds.anet.config.AnetConfig;
import mil.dds.anet.config.AnetConfig.MartSubmissionMode;
import mil.dds.anet.config.AnetConfig.TenantProperties;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.database.EmailAddressDao;
import mil.dds.anet.database.JobHistoryDao;
import mil.dds.anet.database.MartImportedReportDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.database.mappers.MapperUtils;
import mil.dds.anet.services.IMailReceiver;
import mil.dds.anet.services.IMartReportImporterService;
import mil.dds.anet.services.IMartTransmissionLogImporterService;
import mil.dds.anet.test.AnetApplicationTest;
import mil.dds.anet.test.TestData;
import mil.dds.anet.test.client.AnetBeanList_Person;
import mil.dds.anet.test.client.Atmosphere;
import mil.dds.anet.test.client.Person;
import mil.dds.anet.test.client.PersonSearchQueryInput;
import mil.dds.anet.test.client.Report;
import mil.dds.anet.test.client.ReportState;
import mil.dds.anet.test.client.Tenant;
import mil.dds.anet.test.integration.config.AnetTestConfiguration;
import mil.dds.anet.test.resources.PersonResourceTest;
import mil.dds.anet.test.resources.ReportResourceTest;
import mil.dds.anet.threads.mart.MartImporterWorker;
import org.apache.commons.io.IOUtils;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.StringNode;

class MartReportImporterWorkerTest extends AnetApplicationTest {
  private static final String ATTACHMENT_NAME = "default_avatar.png";
  private static final String MART_TENANT = "Tenant #1";
  private static final String OTHER_TENANT = "Department Q";

  private final ObjectMapper ignoringMapper = MapperUtils.getDefaultMapper().rebuild()
      .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
      .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
  private static final ObjectMapper mapper = MapperUtils.getDefaultMapper();

  @Autowired
  protected AnetConfig config;
  @Autowired
  protected AnetDictionary dict;
  @Autowired
  private JobHistoryDao jobHistoryDao;
  @Autowired
  private MartImportedReportDao martImportedReportDao;
  @Autowired
  private IMartReportImporterService martReportImporterService;
  @Autowired
  private IMartTransmissionLogImporterService martTransmissionLogImporterService;

  @Autowired
  private PersonDao personDao;
  @Autowired
  private EmailAddressDao emailAddressDao;

  @Autowired
  private mil.dds.anet.AnetObjectEngine engine;

  @Autowired
  private mil.dds.anet.database.PositionDao positionDao;
  @Autowired
  private OrganizationDao organizationDao;
  @Autowired
  private ReportDao reportDao;

  private MartImporterWorker martReportImporterWorker = null;
  private String martTenantUuid;
  private String originalMailboxTenantUuid;
  private Set<Long> existingSequences = Set.of();

  private final String missingReportUuid1 = "00000000-0000-4000-8000-000000000002";
  private final String missingReportUuid2 = "00000000-0000-4000-8000-000000000003";

  @BeforeAll
  void setUp() throws Exception {
    final boolean executeMartReportImporterTests = Boolean.parseBoolean(
        AnetTestConfiguration.getConfiguration().get("martReportImporterTestsExecute").toString());
    assumeTrue(executeMartReportImporterTests, "Mart importer tests configured to be skipped.");

    // TP-42: the mailbox identifies its receiving tenant by UUID, which differs per database
    martTenantUuid = tenantDao.getByName(MART_TENANT).getFirst().getUuid();
    final TenantProperties martMailbox = config.getMart().getTenants().get("mart");
    originalMailboxTenantUuid = martMailbox.getTenantUuid();
    martMailbox.setTenantUuid(martTenantUuid);

    existingSequences = martImportedReportDao.search(new MartImportedReportSearchQuery()).getList()
        .stream().map(MartImportedReport::getSequence).collect(Collectors.toSet());
    long sequence = getMaxExistingSequence();

    // Good report, comes with country trigram
    final EmailMessage reportMessage1 =
        createReportMockEmail(TestData.createGoodMartReport(++sequence), true);
    // Retransmit of good report
    final EmailMessage reportMessage1dup =
        createReportMockEmail(TestData.createGoodMartReport(sequence), true);
    // Good report with another user, comes with country name
    final EmailMessage reportMessage2 =
        createReportMockEmail(TestData.createGoodOldMartReportWithDifferentUser(++sequence), true);
    // Good report with another user that has two positions
    final EmailMessage reportMessage3 = createReportMockEmail(
        TestData.createGoodMartReportForExistingUserWithTwoPositions(++sequence), false);

    // Several reports with errors
    final EmailMessage reportMessage4 = createReportMockEmail(
        TestData.createGoodMartReportWithDifferentUserAndWrongCountry(++sequence), true);
    final EmailMessage reportMessage5 =
        createReportMockEmail(TestData.createMartReportWrongOrganization(++sequence), false);
    final EmailMessage reportMessage6 =
        createReportMockEmail(TestData.createMartReportWrongLocation(++sequence), false);
    final EmailMessage reportMessage7 =
        createReportMockEmail(TestData.createMartReportCompletelyWrong(++sequence), false);
    final EmailMessage reportMessage8 = createReportMockEmail(
        TestData.createGoodMartReportWithUnknownTaskAndMissingSecurityMarking(++sequence), true);
    final EmailMessage reportMessage9 = createReportMockEmail(
        TestData.createMartReportWithSecurityMarkingNotInDictionary(++sequence), false);
    final EmailMessage reportMessage10 = createReportMockEmail(
        TestData.createGoodMartReportForUserWithoutPosition(++sequence), false);

    // Transmission log
    final EmailMessage transmissionLogMessage = createTransmissionLogMockEmail(sequence);
    // Send a new report
    final EmailMessage reportMessage11 = createReportMockEmail(
        TestData.createRetryOfMissingReport(sequence + 2, missingReportUuid2), true);

    // Mock the mail exchange server
    final IMailReceiver mailReceiverMock = Mockito.mock();
    when(mailReceiverMock.downloadEmails(Mockito
        .argThat(tenantProperties -> martTenantUuid.equals(tenantProperties.getTenantUuid()))))
        .thenReturn(
            // reports and a transmission log (for 10 reports)
            List.of(reportMessage1, reportMessage1dup, reportMessage2, reportMessage3,
                reportMessage4, reportMessage5, reportMessage6, reportMessage7, reportMessage8,
                reportMessage9, reportMessage10, transmissionLogMessage),
            // 11th report
            List.of(reportMessage11));

    martReportImporterWorker = new MartImporterWorker(config, dict, jobHistoryDao, mailReceiverMock,
        martReportImporterService, martTransmissionLogImporterService, tenantDao);
  }

  @AfterAll
  void restoreMailbox() {
    final TenantProperties martMailbox = config.getMart().getTenants().get("mart");
    if (martMailbox != null) {
      martMailbox.setTenantUuid(originalMailboxTenantUuid);
    }
  }

  @BeforeEach
  @AfterEach
  void cleanImportLog() {
    martImportedReportDao.search(new MartImportedReportSearchQuery()).getList().forEach(r -> {
      if (!existingSequences.contains(r.getSequence())) {
        martImportedReportDao.delete(r);
      }
    });
  }

  private Long getMaxExistingSequence() {
    return existingSequences.stream().max(Long::compareTo).orElse(0L);
  }

  /**
   * Test the worker
   *
   */
  @Test
  void testWorker() {
    martReportImporterWorker.run();
    ReportDto goodReport = TestData.createGoodMartReport(1);
    ReportDto goodOldReportWithDifferentUser = TestData.createGoodOldMartReportWithDifferentUser(2);
    ReportDto goodReportWithTwoPositionsUser =
        TestData.createGoodMartReportForExistingUserWithTwoPositions(3);
    ReportDto reportWithWarnings =
        TestData.createGoodMartReportWithUnknownTaskAndMissingSecurityMarking(4);

    // Validate persons created
    // The OF-6, came with country trigram = ESP
    final Person person1 = getImportedPerson(goodReport, "OF-6", "mart-user@kfor.nato.int");
    assertThat(person1.getPosition().getName()).isEqualTo(goodReport.getPositionName());
    assertThat(person1.getCountry()).isNotNull();
    assertThat(person1.getCountry().getName()).isEqualTo("Spain");
    assertTenant(person1.getOwnerTenant());
    // TP-43: imported people are not ANET users
    assertThat(person1.getUser()).isFalse();
    // The OF-5, came with country name = Spain
    final Person person2 = getImportedPerson(goodReport, "OF-5", "mart-user-2@kfor.nato.int");
    assertThat(person2.getCountry()).isNotNull();
    assertThat(person2.getCountry().getName()).isEqualTo("Spain");
    assertTenant(person2.getOwnerTenant());
    // The OF-4, missing country
    final Person person3 = getImportedPerson(goodReport, "OF-4", "mart-user-3@kfor.nato.int");
    assertThat(person3.getCountry()).isNull();
    assertTenant(person3.getOwnerTenant());
    // The author of the completely wrong report was not created (it was quarantined), but the
    // author of the later report with the same email address was, with their position
    final Person person4 = getImportedPerson(goodReport, "OF-6", "mart-user-4@kfor.nato.int");
    assertThat(person4.getPosition().getName()).isEqualTo(goodReport.getPositionName());
    assertTenant(person4.getOwnerTenant());

    // We imported goodReport and everything was fine
    final mil.dds.anet.test.client.Report createdGoodReport = withCredentials("arthur",
        t -> queryExecutor.report(ReportResourceTest.FIELDS, goodReport.getUuid()));
    assertThat(createdGoodReport).isNotNull();
    assertThat(createdGoodReport.getUuid()).isEqualTo(goodReport.getUuid());
    assertThat(createdGoodReport.getIntent()).isEqualTo(goodReport.getIntent());
    assertThat(createdGoodReport.getAtmosphere()).isEqualTo(Atmosphere.POSITIVE);
    assertThat(createdGoodReport.getLocation().getUuid()).isEqualTo(goodReport.getLocationUuid());
    assertThat(createdGoodReport.getAdvisorOrg().getUuid())
        .isEqualTo(goodReport.getOrganizationUuid());
    assertThat(createdGoodReport.getAuthors()).hasSize(1);
    assertThat(createdGoodReport.getAuthors().getFirst().getFamilyName())
        .isEqualTo(person1.getFamilyName());
    assertThat(createdGoodReport.getTasks()).hasSize(1);
    assertThat(createdGoodReport.getAttachments()).hasSize(1);
    assertThat(createdGoodReport.getAttachments().getFirst().getFileName())
        .isEqualTo(ATTACHMENT_NAME);
    assertThat(createdGoodReport.getTasks().getFirst().getLongName()).isEqualTo("Intelligence");
    assertThat(createdGoodReport.getClassification()).isEqualTo("NU");
    assertThat(createdGoodReport.getState()).isEqualTo(ReportState.PENDING_APPROVAL);
    assertReportType(createdGoodReport);
    assertTenant(createdGoodReport.getTenants().getFirst());
    // Now we will edit and approve goodReport, we should not lose the advisorOrg of the report
    // Edit the report
    createdGoodReport.setAtmosphereDetails("Everybody was super nice! Again!");
    final Report editedGoodReportEdited = withCredentials("arthur", t -> mutationExecutor
        .updateReport(ReportResourceTest.FIELDS, false, getReportInput(createdGoodReport), true));
    assertThat(editedGoodReportEdited.getAtmosphereDetails())
        .isEqualTo(createdGoodReport.getAtmosphereDetails());
    // AdvisorOrg should not have changed!
    assertThat(editedGoodReportEdited.getAdvisorOrg().getUuid())
        .isEqualTo(goodReport.getOrganizationUuid());
    // Approve the report
    int numRows = withCredentials("arthur",
        t -> mutationExecutor.approveReport("", null, createdGoodReport.getUuid()));
    assertThat(numRows).isOne();
    // Get the report again
    final mil.dds.anet.test.client.Report approvedReport = withCredentials("arthur",
        t -> queryExecutor.report(ReportResourceTest.FIELDS, editedGoodReportEdited.getUuid()));
    assertThat(approvedReport.getState()).isEqualTo(ReportState.APPROVED);
    assertThat(approvedReport.getAdvisorOrg().getUuid())
        .isEqualTo(goodReport.getOrganizationUuid());

    // Now edit goodOldReportWithDifferentUser, we should not lose the advisorOrg neither
    final mil.dds.anet.test.client.Report createdGoodOldReportWithDifferentUser =
        withCredentials("arthur", t -> queryExecutor.report(ReportResourceTest.FIELDS,
            goodOldReportWithDifferentUser.getUuid()));
    createdGoodOldReportWithDifferentUser.setAtmosphereDetails("Everybody was super nice! Again!");
    assertReportType(createdGoodOldReportWithDifferentUser);
    final Report editedGoodOldReportWithDifferentUser =
        withCredentials("arthur", t -> mutationExecutor.updateReport(ReportResourceTest.FIELDS,
            false, getReportInput(createdGoodOldReportWithDifferentUser), true));
    // AdvisorOrg should not have changed!
    assertThat(editedGoodOldReportWithDifferentUser.getAdvisorOrg().getUuid())
        .isEqualTo(goodOldReportWithDifferentUser.getOrganizationUuid());

    // Validate comments in report submitted with warnings
    final mil.dds.anet.test.client.Report createdReportWithWarnings = withCredentials("arthur",
        t -> queryExecutor.report(ReportResourceTest.FIELDS, reportWithWarnings.getUuid()));
    assertThat(createdReportWithWarnings.getComments().size()).isOne();
    assertThat(createdReportWithWarnings.getComments().getFirst().getText()).isEqualTo(
        "While importing report 34faac7c-8c85-4dec-8e9f-57d9254b5ae2:<ul><li>Security marking is missing</li><li>Can not find task: 'does not exist' with uuid: "
            + TestData.NON_EXISTENT_UUID + "</li></ul>");
    assertReportType(createdReportWithWarnings);

    // New records in MartImportedReports, verify them
    AnetBeanList<MartImportedReport> martImportedReportsList =
        martImportedReportDao.search(new MartImportedReportSearchQuery());
    assertThat(martImportedReportsList.getTotalCount()).isEqualTo(13);

    List<MartImportedReport> martImportedReports = martImportedReportsList.getList();
    long sequence = getMaxExistingSequence();

    assertReportSubmittedOK(martImportedReports, ++sequence, goodReport.getUuid(),
        person1.getUuid());

    assertReportSubmittedOK(martImportedReports, ++sequence,
        goodOldReportWithDifferentUser.getUuid(), person2.getUuid());

    // Check report submitted by Creed which has two positions
    assertReportSubmittedOK(martImportedReports, ++sequence,
        goodReportWithTwoPositionsUser.getUuid(), "31cba227-f6c6-49e9-9483-fce441bea624");

    assertReportSubmittedWithWarnings(martImportedReports, ++sequence,
        "While importing report f35ea806-acac-467c-96a7-75d809cd6705:"
            + "<ul><li>Can not find submitter country: 'Bogus'</li></ul>");

    // TP-44: an unknown organization quarantines the import
    assertReportQuarantined(martImportedReports, ++sequence,
        "While importing report fb875171-2501-46c9-9246-60dafabb656d:"
            + "<ul><li>Can not find submitter organization coming from MART: 'does not exist' with uuid: "
            + TestData.NON_EXISTENT_UUID + "</li></ul>");

    assertReportSubmittedWithWarnings(martImportedReports, ++sequence,
        "While importing report 2d6c7a19-d878-4792-bdaf-7a73dc3bfc83:"
            + "<ul><li>Can not find report location: 'does not exist' with uuid: "
            + TestData.NON_EXISTENT_UUID + "</li></ul>");

    assertReportQuarantined(martImportedReports, ++sequence,
        "While importing report 68077002-b766-4a79-bcf2-40b7dbffe6e6:"
            + "<ul><li>Can not find submitter organization coming from MART: 'does not exist' with uuid: "
            + TestData.NON_EXISTENT_UUID + "</li></ul>");

    assertReportSubmittedWithWarnings(martImportedReports, ++sequence,
        "While importing report 34faac7c-8c85-4dec-8e9f-57d9254b5ae2:"
            + "<ul><li>Security marking is missing</li>"
            + "<li>Can not find task: 'does not exist' with uuid: " + TestData.NON_EXISTENT_UUID
            + "</li></ul>");

    assertReportSubmittedWithWarnings(martImportedReports, ++sequence,
        "While importing report 58e0ff9b-4908-4f2d-8cab-8d64aefff929:"
            + "<ul><li>Can not find report security marking: 'random'</li></ul>");

    assertReportSubmittedOK(martImportedReports, ++sequence,
        TestData.createGoodMartReportForUserWithoutPosition(0).getUuid(), person4.getUuid());

    // The transmission log has also been processed resulting in two MART imported reports added
    // only once
    assertReportWithUuidAndNotReceived(martImportedReports, ++sequence, missingReportUuid1,
        String.format(
            "MART was unable to send this report: %s due to this error: SMTP error sending email in MART",
            missingReportUuid1));

    assertReportWithUuidAndNotReceived(martImportedReports, ++sequence, missingReportUuid2,
        String.format("This report was lost in transmission: %s", missingReportUuid2));

    // Now we will run again and will pick up the report with the same sequence that has been marked
    // as lost when processing the transmission log, but finally came
    martReportImporterWorker.run();
    martImportedReportsList = martImportedReportDao.search(new MartImportedReportSearchQuery());
    assertThat(martImportedReportsList.getTotalCount()).isEqualTo(13);
    martImportedReports = martImportedReportsList.getList();
    assertReportSubmittedOK(martImportedReports, sequence, missingReportUuid2, person1.getUuid());
    // Test history of missingReportUuid2
    MartImportedReportSearchQuery martImportedReportSearchQuery =
        new MartImportedReportSearchQuery();
    martImportedReportSearchQuery.setReportUuid(missingReportUuid2);
    martImportedReportsList = martImportedReportDao.search(martImportedReportSearchQuery);
    assertThat(martImportedReportsList.getTotalCount()).isEqualTo(1);

    // Test filters
    martImportedReportSearchQuery = new MartImportedReportSearchQuery();
    martImportedReportSearchQuery.setReportUuid(missingReportUuid1);
    martImportedReportSearchQuery.setState(MartImportedReport.State.NOT_RECEIVED);
    martImportedReportsList = martImportedReportDao.search(martImportedReportSearchQuery);
    assertThat(martImportedReportsList.getTotalCount()).isEqualTo(1);
  }

  @Test
  void testTenantScopedImports() throws Exception {
    final mil.dds.anet.beans.Tenant martTenant = tenantDao.getByUuid(martTenantUuid);
    final mil.dds.anet.beans.Tenant otherTenant = tenantDao.getByName(OTHER_TENANT).getFirst();
    long sequence = getMaxExistingSequence() + 100;
    final List<String> createdPersonUuids = new java.util.ArrayList<>();
    final List<String> createdReportUuids = new java.util.ArrayList<>();
    try {

      // AC-23: the author's email address is only known for a person of another tenant
      final String foreignEmail = "mart-foreign@kfor.nato.int";
      final mil.dds.anet.beans.Person foreignPerson = createPerson(otherTenant, foreignEmail);
      createdPersonUuids.add(foreignPerson.getUuid());
      final ReportDto foreignEmailReport = createMartReport(++sequence, foreignEmail);
      importReport(martTenant, MartSubmissionMode.DRAFT, foreignEmailReport);
      final MartImportedReport draftImport = getImports(martTenant, foreignEmailReport).getFirst();
      createdReportUuids.add(foreignEmailReport.getUuid());
      createdPersonUuids.add(draftImport.getPersonUuid());
      // TP-45: in draft mode the report is imported as a valid draft
      assertThat(draftImport.getState()).isEqualTo(MartImportedReport.State.IMPORTED_AS_DRAFT);
      final mil.dds.anet.beans.Report draft =
          reportDao.getByUuid(foreignEmailReport.getUuid(), mil.dds.anet.beans.Person.SYSTEM_USER);
      assertThat(draft.getState()).isEqualTo(mil.dds.anet.beans.Report.ReportState.DRAFT);
      assertThat(draft.getOwnerTenantUuid()).isEqualTo(martTenantUuid);
      // TP-43: by a new person-only record of the receiving tenant; the other person is untouched
      final mil.dds.anet.beans.Person author = personDao.getByUuid(draftImport.getPersonUuid());
      assertThat(author.getUuid()).isNotEqualTo(foreignPerson.getUuid());
      assertThat(author.getOwnerTenantUuid()).isEqualTo(martTenantUuid);
      assertThat(author.getUser()).isFalse();
      assertThat(personDao.getByUuid(foreignPerson.getUuid()).getOwnerTenantUuid())
          .isEqualTo(otherTenant.getUuid());

      // TP-46: importing it again creates nothing new
      importReport(martTenant, MartSubmissionMode.DRAFT, foreignEmailReport);
      assertThat(getImports(martTenant, foreignEmailReport)).hasSize(1);
      assertThat(personDao.findByEmailAddress(foreignEmail)).hasSize(2);

      // TP-43: two people of the tenant with the email address quarantine the import
      final String duplicateEmail = "mart-duplicate@kfor.nato.int";
      createdPersonUuids.add(createPerson(martTenant, duplicateEmail).getUuid());
      createdPersonUuids.add(createPerson(martTenant, duplicateEmail).getUuid());
      final ReportDto ambiguousReport = createMartReport(++sequence, duplicateEmail);
      importReport(martTenant, MartSubmissionMode.SUBMIT, ambiguousReport);
      assertQuarantined(martTenant, ambiguousReport, "More than one ANET person of tenant");

      // TP-44: so does an organization of another tenant, without creating the author
      final mil.dds.anet.beans.Organization foreignOrganization =
          new mil.dds.anet.beans.Organization();
      foreignOrganization.setShortName("MART foreign organization");
      foreignOrganization.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
      foreignOrganization.setOwnerTenantUuid(otherTenant.getUuid());
      organizationDao.insert(foreignOrganization);
      final String foreignOrganizationEmail = "mart-foreign-organization@kfor.nato.int";
      final ReportDto foreignOrganizationReport =
          createMartReport(++sequence, foreignOrganizationEmail);
      foreignOrganizationReport.setOrganizationUuid(foreignOrganization.getUuid());
      importReport(martTenant, MartSubmissionMode.SUBMIT, foreignOrganizationReport);
      assertQuarantined(martTenant, foreignOrganizationReport, "does not belong to tenant");
      assertThat(personDao.findByEmailAddress(foreignOrganizationEmail)).isEmpty();

      // TP-46: and a report UUID that is already in use; the existing report is untouched
      final ReportDto reusedUuidReport = createMartReport(++sequence, foreignEmail);
      reusedUuidReport.setUuid(foreignEmailReport.getUuid());
      reusedUuidReport.setIntent("Overwrite attempt");
      importReport(otherTenant, MartSubmissionMode.SUBMIT, reusedUuidReport);
      assertQuarantined(otherTenant, reusedUuidReport, "already exists");
      // TP-46: the receiving tenant's own import of that UUID stays listed on its own
      assertThat(getImports(martTenant, foreignEmailReport)).singleElement().satisfies(i -> {
        assertThat(i.getState()).isEqualTo(MartImportedReport.State.IMPORTED_AS_DRAFT);
        assertThat(i.getHistoryCount()).isEqualTo(1);
      });
      assertThat(
          reportDao.getByUuid(foreignEmailReport.getUuid(), mil.dds.anet.beans.Person.SYSTEM_USER)
              .getIntent())
          .isEqualTo(foreignEmailReport.getIntent());
    } finally {
      // Leave no people with email addresses behind for other tests
      cleanImportLog();
      createdReportUuids.forEach(reportDao::deleteInternal);
      createdPersonUuids.stream().filter(java.util.Objects::nonNull).forEach(this::deletePerson);
    }
  }

  private void deletePerson(String personUuid) {
    final mil.dds.anet.beans.Person person = personDao.getByUuid(personUuid);
    if (person == null) {
      return;
    }
    final mil.dds.anet.beans.Position position =
        positionDao.getPrimaryPositionForPerson(engine.getContext(), personUuid, null).join();
    if (position != null) {
      positionDao.deleteInternal(position.getUuid());
    }
    emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, personUuid, List.of());
    personDao.deleteInternal(personUuid);
  }

  @Test
  void testMailboxWithoutValidConfigurationIsHeld() {
    final TenantProperties mailbox = config.getMart().getTenants().get("mart2");
    final String originalTenantUuid = mailbox.getTenantUuid();
    final String originalSubmissionMode = mailbox.getSubmissionMode();
    final IMailReceiver mailReceiverMock = Mockito.mock();
    final MartImporterWorker worker = new MartImporterWorker(config, dict, jobHistoryDao,
        mailReceiverMock, martReportImporterService, martTransmissionLogImporterService, tenantDao);
    try {
      // TP-45: without a valid submission mode, the mailbox is not read
      mailbox.setTenantUuid(tenantDao.getByName(OTHER_TENANT).getFirst().getUuid());
      mailbox.setSubmissionMode("sometimes");
      worker.run();
      Mockito.verify(mailReceiverMock, Mockito.never()).downloadEmails(mailbox);
      // TP-42: nor for an inactive receiving tenant
      mailbox.setTenantUuid(tenantDao.getByName("Test Facility").getFirst().getUuid());
      mailbox.setSubmissionMode("DRAFT");
      worker.run();
      Mockito.verify(mailReceiverMock, Mockito.never()).downloadEmails(mailbox);
      // Once configured properly, it is
      mailbox.setTenantUuid(tenantDao.getByName(OTHER_TENANT).getFirst().getUuid());
      worker.run();
      Mockito.verify(mailReceiverMock).downloadEmails(mailbox);
    } finally {
      mailbox.setTenantUuid(originalTenantUuid);
      mailbox.setSubmissionMode(originalSubmissionMode);
    }
  }

  private static ReportDto createMartReport(long sequence, String email) {
    final ReportDto reportDto = TestData.createGoodMartReport(sequence);
    reportDto.setUuid(UUID.randomUUID().toString());
    reportDto.setEmail(email);
    return reportDto;
  }

  private mil.dds.anet.beans.Person createPerson(mil.dds.anet.beans.Tenant tenant, String email) {
    final mil.dds.anet.beans.Person person = new mil.dds.anet.beans.Person();
    person.setFamilyName("MART");
    person.setGivenName(email);
    person.setStatus(mil.dds.anet.beans.WithStatus.Status.ACTIVE);
    person.setOwnerTenantUuid(tenant.getUuid());
    personDao.insert(person);
    emailAddressDao.updateEmailAddresses(PersonDao.TABLE_NAME, person.getUuid(),
        List.of(new mil.dds.anet.beans.EmailAddress("Internet", email)));
    return person;
  }

  private void importReport(mil.dds.anet.beans.Tenant tenant, MartSubmissionMode submissionMode,
      ReportDto reportDto) {
    final FileAttachment reportJson = Mockito.mock(FileAttachment.class);
    when(reportJson.getOwner()).thenReturn(Mockito.mock(Item.class));
    when(reportJson.getContent())
        .thenReturn(ignoringMapper.writeValueAsString(reportDto).getBytes(StandardCharsets.UTF_8));
    when(reportJson.getName()).thenReturn(MartImporterWorker.REPORT_JSON_ATTACHMENT);
    martReportImporterService.processMartReport(tenant, submissionMode, List.of(reportJson));
  }

  private List<MartImportedReport> getImports(mil.dds.anet.beans.Tenant tenant,
      ReportDto reportDto) {
    final MartImportedReportSearchQuery query = new MartImportedReportSearchQuery();
    query.setTenantUuid(tenant.getUuid());
    query.setReportUuid(reportDto.getUuid());
    return martImportedReportDao.search(query).getList();
  }

  private void assertQuarantined(mil.dds.anet.beans.Tenant tenant, ReportDto reportDto,
      String expectedError) {
    final List<MartImportedReport> imports = getImports(tenant, reportDto);
    assertThat(imports).singleElement().satisfies(i -> {
      assertThat(i.getState()).isEqualTo(MartImportedReport.State.QUARANTINED);
      assertThat(i.getPersonUuid()).isNull();
      assertThat(i.getErrors()).contains(expectedError);
    });
  }

  private static void assertReportSubmittedOK(List<MartImportedReport> martImportedReports,
      long sequence, String reportUuid, String personUuid) {
    final List<MartImportedReport> reportList = martImportedReports.stream().filter(
        martImportedReport -> martImportedReport.getState() == MartImportedReport.State.SUBMITTED_OK
            && martImportedReport.getSequence().equals(sequence)
            && martImportedReport.getReportUuid().equals(reportUuid)
            && martImportedReport.getPersonUuid().equals(personUuid)
            && martImportedReport.getErrors() == null)
        .toList();
    assertThat(reportList).hasSize(1);
  }

  private void assertReportSubmittedWithWarnings(List<MartImportedReport> martImportedReports,
      long sequence, String errors) {
    final List<MartImportedReport> reportList = martImportedReports.stream()
        .filter(martImportedReport -> martImportedReport
            .getState() == MartImportedReport.State.SUBMITTED_WARNINGS
            && martImportedReport.getSequence().equals(sequence)
            && martImportedReport.getErrors() != null
            && martImportedReport.getErrors().equals(errors))
        .toList();
    assertThat(reportList).hasSize(1);
  }

  private void assertReportQuarantined(List<MartImportedReport> martImportedReports, long sequence,
      String errors) {
    final List<MartImportedReport> reportList = martImportedReports.stream().filter(
        martImportedReport -> martImportedReport.getState() == MartImportedReport.State.QUARANTINED
            && martImportedReport.getSequence().equals(sequence)
            && martImportedReport.getReportUuid() != null
            && martImportedReport.getPersonUuid() == null
            && errors.equals(martImportedReport.getErrors()))
        .toList();
    assertThat(reportList).hasSize(1);
    // TP-46: no ANET report has been created
    assertThat(reportDao.getByUuid(reportList.getFirst().getReportUuid(),
        mil.dds.anet.beans.Person.SYSTEM_USER)).isNull();
  }

  private Person getImportedPerson(ReportDto reportDto, String rank, String email) {
    final PersonSearchQueryInput queryPerson =
        PersonSearchQueryInput.builder().withOrgUuid(List.of(reportDto.getOrganizationUuid()))
            .withEmailNetwork("Internet").withHasBiography(false).withRank(rank).build();
    final AnetBeanList_Person searchResults = withCredentials("arthur",
        t -> queryExecutor.personList(getListFields(PersonResourceTest.FIELDS), queryPerson));
    final List<Person> matches = searchResults.getList().stream().filter(p -> p.getTenantProfile()
        .getEmailAddresses().stream().anyMatch(e -> email.equals(e.getAddress()))).toList();
    assertThat(matches).hasSize(1);
    return matches.getFirst();
  }

  private void assertReportWithUuidAndNotReceived(List<MartImportedReport> martImportedReports,
      long sequence, String reportUuid, String errors) {
    final List<MartImportedReport> reportList = martImportedReports.stream().filter(
        martImportedReport -> martImportedReport.getState() == MartImportedReport.State.NOT_RECEIVED
            && martImportedReport.getSequence().equals(sequence)
            && martImportedReport.getReportUuid().equals(reportUuid)
            && martImportedReport.getErrors() != null
            && martImportedReport.getErrors().equals(errors))
        .toList();
    assertThat(reportList).hasSize(1);
  }

  private EmailMessage createReportMockEmail(ReportDto reportDto, boolean withAttachment)
      throws ServiceLocalException, IOException {
    final AttachmentCollection attachmentCollection = Mockito.mock(AttachmentCollection.class);
    final EmailMessage emailMessageMock = Mockito.mock();

    FileAttachment mockAttachmentJson = Mockito.mock(FileAttachment.class);
    when(mockAttachmentJson.getOwner()).thenReturn(Mockito.mock(Item.class));
    when(mockAttachmentJson.getContent())
        .thenReturn(ignoringMapper.writeValueAsString(reportDto).getBytes(StandardCharsets.UTF_8));
    when(mockAttachmentJson.getName()).thenReturn(MartImporterWorker.REPORT_JSON_ATTACHMENT);

    List<Attachment> attachmentList = new ArrayList<>();
    attachmentList.add(mockAttachmentJson);
    if (withAttachment) {
      FileAttachment mockAttachmentImage = Mockito.mock(FileAttachment.class);
      when(mockAttachmentImage.getOwner()).thenReturn(Mockito.mock(Item.class));
      when(mockAttachmentImage.getContent()).thenReturn(IOUtils.toByteArray(Objects.requireNonNull(
          this.getClass().getClassLoader().getResourceAsStream("assets/default_avatar.png"))));
      when(mockAttachmentImage.getName()).thenReturn(ATTACHMENT_NAME);
      when(mockAttachmentImage.getContentType()).thenReturn("image/png");
      attachmentList.add(mockAttachmentImage);
    }

    when(attachmentCollection.iterator()).thenReturn(attachmentList.iterator());
    when(emailMessageMock.getAttachments()).thenReturn(attachmentCollection, attachmentCollection);

    return emailMessageMock;
  }

  private EmailMessage createTransmissionLogMockEmail(long maxSequence)
      throws ServiceLocalException {
    final AttachmentCollection attachmentCollection = Mockito.mock(AttachmentCollection.class);
    final EmailMessage emailMessageMock = Mockito.mock();

    FileAttachment mockAttachmentJson = Mockito.mock(FileAttachment.class);
    when(mockAttachmentJson.getOwner()).thenReturn(Mockito.mock(Item.class));
    when(mockAttachmentJson.getContent()).thenReturn(ignoringMapper
        .writeValueAsString(
            TestData.createTransmissionLog(maxSequence, missingReportUuid1, missingReportUuid2))
        .getBytes(StandardCharsets.UTF_8));
    when(mockAttachmentJson.getName()).thenReturn(MartImporterWorker.TRANSMISSION_LOG_ATTACHMENT);

    List<Attachment> attachmentList = new ArrayList<>();
    attachmentList.add(mockAttachmentJson);

    when(attachmentCollection.iterator()).thenReturn(attachmentList.iterator());

    when(emailMessageMock.getAttachments()).thenReturn(attachmentCollection, attachmentCollection);
    return emailMessageMock;
  }

  private void assertReportType(Report anetReport) {
    final ObjectNode jsonTree = mapper.readTree(anetReport.getCustomFields()).asObject();
    final JsonNode reportType = jsonTree.get("reportType");
    assertThat(reportType).isInstanceOf(StringNode.class);
    assertThat(reportType.stringValue()).isEqualTo("lmt");
  }

  private void assertTenant(Tenant tenant) {
    assertThat(tenant.getName()).isEqualTo(MART_TENANT);
  }
}
