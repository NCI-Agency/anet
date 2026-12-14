package mil.dds.anet.services;

import static mil.dds.anet.resources.AttachmentResource.IMAGE_SVG_XML;

import com.google.json.JsonSanitizer;
import io.github.borewit.sanitize.SVGSanitizer;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import microsoft.exchange.webservices.data.property.complex.FileAttachment;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.Comment;
import mil.dds.anet.beans.EmailAddress;
import mil.dds.anet.beans.GenericRelatedObject;
import mil.dds.anet.beans.Location;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.PersonTenantProfile;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Report;
import mil.dds.anet.beans.ReportPerson;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.mart.MartImportedReport;
import mil.dds.anet.beans.mart.ReportDto;
import mil.dds.anet.beans.search.LocationSearchQuery;
import mil.dds.anet.beans.search.MartImportedReportSearchQuery;
import mil.dds.anet.config.AnetConfig.MartSubmissionMode;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.database.AttachmentDao;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.CommentDao;
import mil.dds.anet.database.LocationDao;
import mil.dds.anet.database.MartImportedReportDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PersonTenantProfileDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.database.TaskDao;
import mil.dds.anet.database.mappers.MapperUtils;
import mil.dds.anet.resources.AttachmentResource;
import mil.dds.anet.utils.ResourceUtils;
import mil.dds.anet.utils.Utils;
import org.apache.tika.Tika;
import org.apache.tika.io.TikaInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanUtils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.node.ObjectNode;

@Component
public class MartReportImporterService implements IMartReportImporterService {
  protected final Logger logger = LoggerFactory.getLogger(this.getClass());

  public static final String REPORT_JSON_ATTACHMENT = "mart_report.json";

  private final ObjectMapper ignoringMapper = MapperUtils.getDefaultMapper().rebuild()
      .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
      .disable(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS).build();
  private static final ObjectMapper mapper = MapperUtils.getDefaultMapper();

  private final OrganizationDao organizationDao;
  private final ReportDao reportDao;
  private final TaskDao taskDao;
  private final PersonDao personDao;
  private final PositionDao positionDao;
  private final LocationDao locationDao;
  private final MartImportedReportDao martImportedReportDao;
  private final AttachmentDao attachmentDao;
  private final PersonTenantProfileDao personTenantProfileDao;
  private final CommentDao commentDao;
  private final AuditTrailDao auditTrailDao;

  private final int martNewPositionDaysInThePast;
  private final Map<String, Object> martImportCustomFields;

  @SuppressWarnings("unchecked")
  public MartReportImporterService(AnetDictionary dict, ReportDao reportDao, PersonDao personDao,
      PositionDao positionDao, TaskDao taskDao, OrganizationDao organizationDao,
      LocationDao locationDao, MartImportedReportDao martImportedReportDao,
      AttachmentDao attachmentDao, PersonTenantProfileDao personTenantProfileDao,
      CommentDao commentDao, AuditTrailDao auditTrailDao) {
    this.reportDao = reportDao;
    this.personDao = personDao;
    this.positionDao = positionDao;
    this.taskDao = taskDao;
    this.organizationDao = organizationDao;
    this.locationDao = locationDao;
    this.martImportedReportDao = martImportedReportDao;
    this.attachmentDao = attachmentDao;
    this.personTenantProfileDao = personTenantProfileDao;
    this.commentDao = commentDao;
    this.auditTrailDao = auditTrailDao;

    this.martNewPositionDaysInThePast =
        (int) dict.getDictionaryEntry("martNewPositionDaysInThePast");
    this.martImportCustomFields =
        (Map<String, Object>) dict.getDictionaryEntry("martReportImport.customFields");
  }

  @Override
  public void processMartReport(Tenant tenant, MartSubmissionMode submissionMode,
      List<FileAttachment> attachments) {
    final Optional<FileAttachment> martReportAttachmentOpt = attachments.stream()
        .filter(attachment -> attachment.getName().equalsIgnoreCase(REPORT_JSON_ATTACHMENT))
        .findFirst();

    // Do we have a MART report in this email?
    if (martReportAttachmentOpt.isEmpty()) {
      return;
    }

    // Get the report JSON from the attachment
    try {
      final FileAttachment martReportAttachment = martReportAttachmentOpt.get();
      martReportAttachment.load();
      final ReportDto reportDto =
          getReportInfo(new String(martReportAttachment.getContent(), StandardCharsets.UTF_8));

      final MartImportedReport newMartImportedReport = new MartImportedReport();
      newMartImportedReport.setSequence(reportDto.getSequence());
      newMartImportedReport.setReportUuid(reportDto.getUuid());
      newMartImportedReport.setSubmittedAt(reportDto.getSubmittedAt());
      newMartImportedReport.setReceivedAt(Instant.now());
      newMartImportedReport.setTenant(tenant);

      // TP-46: imports are idempotent on the receiving tenant plus the source's report UUID
      final MartImportedReportSearchQuery query = new MartImportedReportSearchQuery();
      query.setTenantUuid(tenant.getUuid());
      query.setReportUuid(reportDto.getUuid());
      final List<MartImportedReport> existingEntries =
          martImportedReportDao.search(query).getList();
      final MartImportedReport firstMartImportedReportEntry =
          existingEntries.isEmpty() ? null : existingEntries.getFirst();
      if (firstMartImportedReportEntry == null) {
        // New report, import
        logger.info("Report with UUID={} will be imported to tenant={}", reportDto.getUuid(),
            tenant.getName());
        importReport(tenant, submissionMode, reportDto, newMartImportedReport, attachments);
        martImportedReportDao.insert(newMartImportedReport);
      } else if (firstMartImportedReportEntry.getState() == MartImportedReport.State.NOT_RECEIVED
          || firstMartImportedReportEntry.getState() == MartImportedReport.State.QUARANTINED) {
        // This report was missing or held back earlier, import it (again)
        logger.info("Report with UUID={} will be imported to tenant={}", reportDto.getUuid(),
            tenant.getName());
        importReport(tenant, submissionMode, reportDto, newMartImportedReport, attachments);
        if (Objects.equals(firstMartImportedReportEntry.getSequence(),
            newMartImportedReport.getSequence())) {
          // Replace existing import record
          martImportedReportDao.delete(firstMartImportedReportEntry);
        }
        martImportedReportDao.insert(newMartImportedReport);
      } else {
        // It was successfully imported, so it is a duplicate, do not import again
        logger.info("Report with UUID={} has already been imported", reportDto.getUuid());
      }
    } catch (Exception e) {
      logger.error("Error loading MartImportedReport from {}", REPORT_JSON_ATTACHMENT, e);
    }
  }

  /**
   * Imports the report, unless the organization or the author cannot be established beyond doubt
   * within the receiving tenant: then nothing is created and the import is quarantined with the
   * reasons (TP-42, TP-43, TP-44, TP-46).
   */
  private void importReport(Tenant tenant, MartSubmissionMode submissionMode, ReportDto martReport,
      MartImportedReport martImportedReport, List<FileAttachment> attachments) {
    final List<String> problems = new ArrayList<>();
    final ResolvedAuthor resolvedAuthor = resolveAuthor(tenant, martReport, problems);
    if (!problems.isEmpty()) {
      martImportedReport.setState(MartImportedReport.State.QUARANTINED);
      martImportedReport.setErrors(formatErrors(martReport, problems));
      logger.warn("Report with UUID={} for tenant={} has been quarantined: {}",
          martReport.getUuid(), tenant.getName(), problems);
      return;
    }
    processReportInfo(tenant, submissionMode, martReport, resolvedAuthor, martImportedReport,
        attachments);
  }

  /**
   * The organization and the existing person (if any) the report is imported for.
   */
  private record ResolvedAuthor(Organization organization, Person person) {
  }

  /**
   * Resolves the author and their organization within the receiving tenant only, without changing
   * anything; problems are added to the list.
   */
  private ResolvedAuthor resolveAuthor(Tenant tenant, ReportDto martReport, List<String> problems) {
    // TP-46: the source's report UUID must not belong to an existing record
    if (reportDao.getByUuid(martReport.getUuid(), Person.SYSTEM_USER) != null) {
      problems.add(String.format("A report with UUID %s already exists", martReport.getUuid()));
    }
    // TP-44: the declared organization must belong to the receiving tenant
    final Organization organization = organizationDao.getByUuid(martReport.getOrganizationUuid());
    if (organization == null) {
      problems.add(
          String.format("Can not find submitter organization coming from MART: '%s' with uuid: %s",
              martReport.getOrganizationName(), martReport.getOrganizationUuid()));
    } else if (!tenant.getUuid().equals(organization.getOwnerTenantUuid())) {
      problems.add(String.format("Submitter organization '%s' does not belong to tenant %s",
          martReport.getOrganizationName(), tenant.getName()));
    }
    // TP-43: only people of the receiving tenant are considered
    final String email = Utils.trimStringReturnNull(martReport.getEmail());
    if (!isValidEmail(email)) {
      problems.add(String.format("Invalid email address: '%s'", martReport.getEmail()));
      return new ResolvedAuthor(organization, null);
    }
    final List<Person> localMatches = personDao.findByEmailAddress(email).stream()
        .filter(p -> tenant.getUuid().equals(p.getOwnerTenantUuid())).toList();
    if (localMatches.size() > 1) {
      problems
          .add(String.format("More than one ANET person of tenant %s has this email address: '%s'",
              tenant.getName(), email));
      return new ResolvedAuthor(organization, null);
    }
    final Person person = localMatches.isEmpty() ? null : localMatches.getFirst();
    if (person != null) {
      final Position position = person.getPosition();
      if (position != null && position.getOrganizationUuid() != null) {
        if (organization != null
            && !position.getOrganizationUuid().equals(organization.getUuid())) {
          problems.add(String.format(
              "Organization for this person in ANET is different than in MART: '%s'", email));
        }
      } else if (Boolean.TRUE.equals(person.getUser())) {
        // TP-44: the source does not assign an ANET user a role
        problems.add(String.format(
            "Existing ANET user has no position and cannot be assigned the MART position: '%s'",
            email));
      }
    }
    return new ResolvedAuthor(organization, person);
  }

  private static boolean isValidEmail(String email) {
    if (email == null) {
      return false;
    }
    final String[] parts = email.split("@");
    return parts.length == 2 && !parts[0].isEmpty() && !parts[1].isEmpty();
  }

  private static String formatErrors(ReportDto martReport, List<String> errors) {
    return String.format("While importing report %s:<ul><li>%s</li></ul>", martReport.getUuid(),
        String.join("</li><li>", errors));
  }

  private void processAttachments(List<FileAttachment> attachments, Report anetReport,
      List<String> errors) {
    for (final FileAttachment fileAttachment : attachments) {
      try {
        fileAttachment.load();
        processAttachment(errors, anetReport.getUuid(), anetReport.getOwnerTenantUuid(),
            anetReport.getReportPeople().getFirst(), fileAttachment);
      } catch (Exception e) {
        logger.error("Could not process report attachment from email", e);
        errors.add(
            String.format("Could not process report attachment due to error: %s", e.getMessage()));
      }
    }
  }

  private void processAttachment(List<String> errors, String reportUuid,
      String reportOwnerTenantUuid, Person reportAuthor, FileAttachment fileAttachment) {
    try (final TikaInputStream tikaInputStream = TikaInputStream.get(fileAttachment.getContent())) {
      final String detectedMimeType = new Tika().detect(tikaInputStream, fileAttachment.getName());

      if (!detectedMimeType.equalsIgnoreCase(fileAttachment.getContentType())) {
        errors.add(String.format(
            "Attachment with name %s found in e-mail has a different mime type: %s than specified: %s",
            fileAttachment.getName(), detectedMimeType, fileAttachment.getContentType()));
      } else if (!assertAllowedMimeType(detectedMimeType)) {
        errors.add(
            String.format("Attachment with name %s found in e-mail is a not allowed mime type: %s",
                fileAttachment.getName(), fileAttachment.getContentType()));
      } else {
        saveAttachment(errors, reportUuid, reportOwnerTenantUuid, reportAuthor, fileAttachment,
            detectedMimeType, tikaInputStream);
      }
    } catch (IOException e) {
      logger.error("Saving attachment content failed", e);
      errors.add(String.format("Saving attachment content failed: %s", e.getMessage()));
    }
  }

  private void saveAttachment(List<String> errors, String reportUuid, String reportOwnerTenantUuid,
      Person reportAuthor, FileAttachment fileAttachment, String detectedMimeType,
      InputStream inputStream) {
    // Create attachment
    final GenericRelatedObject genericRelatedObject = new GenericRelatedObject();
    genericRelatedObject.setRelatedObjectType(ReportDao.TABLE_NAME);
    genericRelatedObject.setRelatedObjectUuid(reportUuid);
    Attachment anetAttachment = new Attachment();
    // An attachment of an imported report belongs to the report's tenant
    anetAttachment.setOwnerTenantUuid(reportOwnerTenantUuid);
    anetAttachment.setAttachmentRelatedObjects(List.of(genericRelatedObject));
    anetAttachment.setCaption(fileAttachment.getName());
    anetAttachment.setFileName(fileAttachment.getName());
    anetAttachment.setMimeType(detectedMimeType);
    anetAttachment.setContentLength((long) fileAttachment.getContent().length);
    anetAttachment.setAuthor(reportAuthor);
    anetAttachment = attachmentDao.insert(anetAttachment);

    // Save attachment content
    if (IMAGE_SVG_XML.equals(detectedMimeType)) {
      try {
        logger.debug("Detected SVG attachment, sanitizing!");
        attachmentDao.saveContentBlob(anetAttachment.getUuid(), SVGSanitizer.sanitize(inputStream));
      } catch (Exception e) {
        logger.error("Error while sanitizing SVG", e);
        errors.add(String.format("Error while sanitizing SVG: %s", e.getMessage()));
      }
    } else {
      attachmentDao.saveContentBlob(anetAttachment.getUuid(), inputStream);
    }
  }

  private List<Task> getTasks(Map<String, String> martTasks, List<String> errors) {
    final List<Task> tasks = new ArrayList<>();
    martTasks.forEach((key, value) -> {
      final Task task = taskDao.getByUuid(key);
      if (task != null) {
        tasks.add(task);
      } else {
        errors.add(String.format("Can not find task: '%s' with uuid: %s", value, key));
      }
    });
    return tasks;
  }

  private boolean assertAllowedMimeType(final String mimeType) {
    return AttachmentResource.getAllowedMimeTypes().contains(mimeType);
  }

  private ReportDto getReportInfo(String reportJson) throws JacksonException {
    try {
      final ReportDto report =
          ignoringMapper.readValue(JsonSanitizer.sanitize(reportJson), ReportDto.class);
      if (report.getSubmittedAt() == null) {
        logger.warn("Submitted time not provided in report");
      } else {
        final Duration transportDelay = Duration.between(report.getSubmittedAt(), Instant.now());
        logger.info("Time between report send and reception: {} ms", transportDelay.toMillis());
      }
      logger.debug("Found report with UUID={}", report.getUuid());
      return report;
    } catch (JacksonException e) {
      logger.error("Invalid JSON format", e);
      throw e;
    }
  }

  private void processReportInfo(Tenant tenant, MartSubmissionMode submissionMode,
      ReportDto martReport, ResolvedAuthor resolvedAuthor, MartImportedReport martImportedReport,
      List<FileAttachment> attachments) {
    final List<String> errors = new ArrayList<>();

    Report anetReport = new Report();
    // TP-42: records created by this import are owned by the receiving tenant
    anetReport.setOwnerTenantUuid(tenant.getUuid());

    // Handle report people
    final String personOutcome =
        handleReportPeople(tenant, anetReport, martReport, resolvedAuthor, errors);

    // Handle report location
    final Location location = locationDao.getByUuid(martReport.getLocationUuid());
    if (location == null) {
      errors.add(String.format("Can not find report location: '%s' with uuid: %s",
          martReport.getLocationName(), martReport.getLocationUuid()));
    }
    anetReport.setLocation(location);

    // Handle report generic details
    anetReport.setUuid(martReport.getUuid());
    anetReport.setCreatedAt(martReport.getCreatedAt());
    anetReport.setIntent(martReport.getIntent());
    if (martReport.getAtmosphere() != null) {
      anetReport.setAtmosphere(Report.Atmosphere.valueOf(martReport.getAtmosphere().toUpperCase()));
    }
    anetReport.setEngagementDate(martReport.getEngagementDate());
    anetReport.setReportText(martReport.getReportText());

    // Get classification from securityMarking property
    anetReport.setClassification(getClassificationFromReport(martReport, errors));

    // Report tasks
    final List<Task> tasks = getTasks(martReport.getTasks(), errors);
    anetReport.setTasks(tasks);

    // Custom fields
    anetReport.setCustomFields(martReport.getCustomFields());

    // Set report to DRAFT
    anetReport.setState(Report.ReportState.DRAFT);

    // Sanitize!
    anetReport.checkAndFixCustomFields();
    anetReport.setReportText(Utils.isEmptyHtml(anetReport.getReportText()) ? null
        : Utils.sanitizeHtml(anetReport.getReportText()));

    // Add dictionary-defined customFields
    addDictionaryCustomFields(anetReport, martImportCustomFields);

    // Insert report
    try {
      anetReport = reportDao.insertWithExistingUuid(anetReport);
    } catch (Exception e) {
      logger.info("Error persisting report with UUID={} ", martReport.getUuid());
      errors.add(String.format("Error persisting report with UUID: %s error: %s ",
          martReport.getUuid(), e.getMessage()));
    }

    // Process attachments
    processAttachments(attachments.stream()
        .filter(attachment -> !attachment.getName().equalsIgnoreCase(REPORT_JSON_ATTACHMENT))
        .toList(), anetReport, errors);

    // Complete the MART imported report record
    final ReportPerson reportPerson = anetReport.getReportPeople().getFirst();
    martImportedReport.setReport(anetReport);
    martImportedReport.setPerson(reportPerson);

    if (!errors.isEmpty()) {
      final String errorMsg = formatErrors(martReport, errors);
      martImportedReport.setErrors(errorMsg);
      // Also add a comment to the report with the errors
      Comment comment = new Comment();
      comment.setText(errorMsg);
      comment.setAuthor(reportPerson);
      comment.setReportUuid(anetReport.getUuid());
      commentDao.insert(comment);
    }

    // TP-45: as configured for the receiving tenant
    if (submissionMode == MartSubmissionMode.DRAFT) {
      martImportedReport.setState(MartImportedReport.State.IMPORTED_AS_DRAFT);
    } else {
      submitOnBehalfOfAuthor(anetReport, reportPerson, martReport, martImportedReport, errors);
    }

    // TP-46: record the service, receiving tenant, represented author, created or reused records,
    // role provenance, submission mode and outcome
    auditTrailDao.logServiceCreate(tenant.getUuid(), ReportDao.TABLE_NAME, anetReport,
        "report has been imported from MART",
        Utils.getTextDetails(String.format(
            "by the MART importer service for tenant %s (%s); source sequence %s;"
                + " represented author %s (%s); declared organization %s, position '%s',"
                + " engagement date %s; submission mode %s; outcome %s",
            tenant.getName(), tenant.getUuid(), martReport.getSequence(), reportPerson.getUuid(),
            personOutcome, martReport.getOrganizationUuid(), martReport.getPositionName(),
            martReport.getEngagementDate(), submissionMode, martImportedReport.getState())));
  }

  /**
   * TP-19, TP-45: submits the report on behalf of its imported author, through the same approval
   * routing as an interactive submission. When it cannot be submitted, it stays a valid draft and
   * the reason is recorded.
   */
  private void submitOnBehalfOfAuthor(Report anetReport, ReportPerson reportPerson,
      ReportDto martReport, MartImportedReport martImportedReport, List<String> errors) {
    try {
      if (anetReport.getEngagementDate() == null) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing engagement date");
      }
      reportDao.submit(anetReport, reportPerson);
      martImportedReport.setState(errors.isEmpty() ? MartImportedReport.State.SUBMITTED_OK
          : MartImportedReport.State.SUBMITTED_WARNINGS);
    } catch (ResponseStatusException e) {
      logger.info("Report with UUID={} could not be submitted: {}", anetReport.getUuid(),
          e.getReason());
      errors.add(String.format("The report has been kept as a draft; it could not be submitted: %s",
          e.getReason()));
      martImportedReport.setErrors(formatErrors(martReport, errors));
      martImportedReport.setState(MartImportedReport.State.NOT_SUBMITTED);
    }
  }

  public static void addDictionaryCustomFields(Report anetReport,
      Map<String, Object> dictionaryCustomFields) {
    if (anetReport == null || dictionaryCustomFields == null) {
      return;
    }
    final String customFields = anetReport.getCustomFields();
    final String safeCustomFields =
        Utils.isEmptyOrNull(Utils.trimStringReturnNull(customFields)) ? "{}" : customFields;
    final ObjectNode customFieldsJson = mapper.readTree(safeCustomFields).asObject();
    dictionaryCustomFields.forEach((k, v) -> {
      if (!customFieldsJson.has(k)) {
        customFieldsJson.putPOJO(k, v);
      }
    });
    anetReport.setCustomFields(mapper.writeValueAsString(customFieldsJson));
  }

  private String getClassificationFromReport(ReportDto martReport, List<String> errors) {
    final String martReportClassification = martReport.getSecurityMarking();
    if (martReportClassification == null) {
      errors.add("Security marking is missing");
    } else {
      if (ResourceUtils.getAllowedClassifications().contains(martReportClassification)) {
        return martReportClassification;
      } else {
        errors.add(
            String.format("Can not find report security marking: '%s'", martReportClassification));
      }
    }

    return null;
  }

  /**
   * Sets the report's author and advisor organization, as resolved; creates the author (TP-43) and
   * their position (TP-44) when needed.
   *
   * @return what was done with the author, for the audit trail
   */
  private String handleReportPeople(Tenant tenant, Report anetReport, ReportDto martReport,
      ResolvedAuthor resolvedAuthor, List<String> errors) {
    final Organization organizationForReport = resolvedAuthor.organization();
    Person personForReport = resolvedAuthor.person();
    final String personOutcome;
    if (personForReport == null) {
      // This is a new person -> CREATE from MART report information
      personForReport = createNewPerson(tenant, martReport, errors);
      createPositionForPerson(organizationForReport, martReport.getPositionName(), personForReport,
          martReport);
      personOutcome = "created, with a new position";
    } else if (personForReport.getPosition() == null) {
      // An existing person (not an ANET user) without position
      createPositionForPerson(organizationForReport, martReport.getPositionName(), personForReport,
          martReport);
      errors.add(String.format("Existing ANET person was assigned to MART position: '%s'",
          martReport.getPositionName()));
      personOutcome = "reused, with a new position";
    } else {
      personOutcome = "reused, with their current position";
    }
    // Reload, so a new position is included
    final String authorUuid = personForReport.getUuid();
    final Person author =
        personDao.findByEmailAddress(Utils.trimStringReturnNull(martReport.getEmail())).stream()
            .filter(p -> p.getUuid().equals(authorUuid)).findFirst().orElse(personForReport);
    // Assign report people with the MART author
    anetReport.setReportPeople(List.of(createReportPerson(author)));
    // Set advisor organization
    anetReport.setAdvisorOrg(organizationForReport);
    // Share it with the receiving tenant
    anetReport.setTenants(List.of(tenant));
    return personOutcome;
  }

  private Person createNewPerson(Tenant tenant, ReportDto martReport, List<String> errors) {
    // TP-43: a person-only record of the receiving tenant, even when another tenant has a person
    // with this email address; not an ANET user
    Person person = new Person();
    person.setOwnerTenantUuid(tenant.getUuid());
    person.setFamilyName(martReport.getLastName());
    person.setGivenName(martReport.getFirstName());
    person.setRank(martReport.getRank());
    person.setStatus(WithStatus.Status.ACTIVE);
    getPersonCountry(person, martReport, errors);

    person = personDao.insert(person);

    // Update email address; TP-52: contact details start restricted to the receiving tenant
    final PersonTenantProfile tenantProfile = new PersonTenantProfile();
    tenantProfile.setEmailAddresses(
        List.of(new EmailAddress("Internet", Utils.trimStringReturnNull(martReport.getEmail()))));
    personTenantProfileDao.save(person.getUuid(), tenantProfile);

    return person;
  }

  private void createPositionForPerson(Organization organization, String positionName,
      Person person, ReportDto martReport) {
    if (organization != null) {
      // Create person position if organization from MART exists
      Position position = new Position();
      position.setName(positionName);
      position.setType(Position.PositionType.REGULAR);
      position.setStatus(WithStatus.Status.ACTIVE);
      position.setRole(Position.PositionRole.MEMBER);
      position.setOrganization(organization);
      position = positionDao.insert(position);

      final Instant now = Instant.now();
      final Instant dayBeforeEngagementDate =
          Objects.requireNonNullElse(martReport.getEngagementDate(), now).minus(1, ChronoUnit.DAYS);
      final Instant cutoffDate = now.minus(martNewPositionDaysInThePast, ChronoUnit.DAYS);
      final Instant earliestDate =
          dayBeforeEngagementDate.isBefore(cutoffDate) ? dayBeforeEngagementDate : cutoffDate;

      positionDao.setPersonInPosition(person.getUuid(), position.getUuid(), true, null,
          earliestDate);
    }
  }

  private void getPersonCountry(Person person, ReportDto martReport, List<String> errors) {
    final LocationSearchQuery searchQuery = new LocationSearchQuery();
    searchQuery.setType(Location.LocationType.COUNTRY);
    searchQuery.setStatus(WithStatus.Status.ACTIVE);
    if (isValidAlpha3Format(martReport.getCountry())) {
      searchQuery.setTrigram(martReport.getCountry());
    } else {
      searchQuery.setName(martReport.getCountry());
    }
    List<Location> countries = locationDao.search(searchQuery).getList();
    if (countries.isEmpty()) {
      errors.add(String.format("Can not find submitter country: '%s'", martReport.getCountry()));
    } else {
      person.setCountry(countries.getFirst());
    }
  }

  private ReportPerson createReportPerson(Person person) {
    final ReportPerson rp = new ReportPerson();
    rp.setAuthor(true);
    rp.setUser(true);
    rp.setAttendee(true);
    rp.setPrimary(true);
    rp.setInterlocutor(false);
    rp.setReportPosition(person.getPosition());
    BeanUtils.copyProperties(person, rp);
    return rp;
  }

  private static boolean isValidAlpha3Format(String code) {
    return code != null && code.matches("^[A-Z]{3}$");
  }
}
