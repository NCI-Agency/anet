package mil.dds.anet.database;

import static org.jdbi.v3.sqlobject.customizer.BindList.EmptyHandling.NULL_STRING;

import com.google.common.collect.ObjectArrays;
import graphql.GraphQLContext;
import java.lang.invoke.MethodHandles;
import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.ApprovalStep.ApprovalStepType;
import mil.dds.anet.beans.AuthorizationGroup;
import mil.dds.anet.beans.EngagementInformation;
import mil.dds.anet.beans.GenericRelatedObject;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Report;
import mil.dds.anet.beans.Report.ReportState;
import mil.dds.anet.beans.ReportAction;
import mil.dds.anet.beans.ReportAction.ActionType;
import mil.dds.anet.beans.ReportPerson;
import mil.dds.anet.beans.ReportSensitiveInformation;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.ReportSearchQuery;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.mappers.AuthorizationGroupMapper;
import mil.dds.anet.database.mappers.EngagementInformationMapper;
import mil.dds.anet.database.mappers.GenericRelatedObjectMapper;
import mil.dds.anet.database.mappers.ReportMapper;
import mil.dds.anet.database.mappers.ReportPersonMapper;
import mil.dds.anet.database.mappers.TaskMapper;
import mil.dds.anet.emails.AnetEmailAction;
import mil.dds.anet.emails.ApprovalNeededEmail;
import mil.dds.anet.emails.ReportEmail;
import mil.dds.anet.emails.ReportPublishedEmail;
import mil.dds.anet.search.pg.PostgresqlReportSearcher;
import mil.dds.anet.threads.AnetEmailWorker;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.FkDataLoaderKey;
import mil.dds.anet.utils.SqDataLoaderKey;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.ForeignKeyFetcher;
import mil.dds.anet.views.SearchQueryFetcher;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.dataloader.BatchLoaderEnvironment;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.customizer.BindBean;
import org.jdbi.v3.sqlobject.customizer.BindList;
import org.jdbi.v3.sqlobject.statement.SqlBatch;
import org.jdbi.v3.sqlobject.statement.SqlUpdate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ReportDao extends AnetSubscribableObjectDao<Report, ReportSearchQuery> {

  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());

  // Must always retrieve these e.g. for ORDER BY or search post-processing
  public static final String[] minimalFields =
      {"uuid", "approvalStepUuid", "advisorOrganizationUuid", "createdAt", "updatedAt",
          "engagementDate", "releasedAt", "state", "classification", "ownerTenantUuid"};
  public static final String[] additionalFields = {"duration", "intent", "exsum", "locationUuid",
      "interlocutorOrganizationUuid", "atmosphere", "cancelledReason", "atmosphereDetails", "text",
      "keyOutcomes", "nextSteps", "customFields", "eventUuid", "allTenants"};
  public static final String[] allFields =
      ObjectArrays.concat(minimalFields, additionalFields, String.class);
  public static final String TABLE_NAME = "reports";
  public static final String REPORT_FIELDS =
      DaoUtils.buildFieldAliases(TABLE_NAME, allFields, true);

  private final PersonDao personDao;

  public ReportDao(DatabaseHandler databaseHandler, PersonDao personDao) {
    super(databaseHandler);
    this.personDao = personDao;
  }

  @Transactional
  public Report insert(Report r, Person user) {
    DaoUtils.setInsertFields(r);
    return insertInternal(r, user);
  }

  @Override
  public Report insertInternal(Report r) {
    // Create a report without sensitive information
    return insertInternal(r, null);
  }

  @Transactional
  public Report insertWithExistingUuid(Report r) {
    final var existingUuid = r.getUuid();
    DaoUtils.setInsertFields(r);
    r.setUuid(existingUuid);
    return insertInternal(r);
  }

  public Report insertInternal(Report r, Person user) {
    final Handle handle = getDbHandle();
    try {
      final String sql = "/* insertReport */ INSERT INTO reports "
          + "(uuid, \"ownerTenantUuid\", state, \"createdAt\", \"updatedAt\", \"locationUuid\", intent, exsum, text, "
          + "\"keyOutcomes\", \"nextSteps\", \"engagementDate\", \"releasedAt\", duration, "
          + "atmosphere, \"cancelledReason\", \"atmosphereDetails\", \"advisorOrganizationUuid\", "
          + "\"interlocutorOrganizationUuid\", \"customFields\", \"classification\", "
          + "\"eventUuid\", \"allTenants\") VALUES "
          + "(:uuid, :ownerTenantUuid, :state, :createdAt, :updatedAt, :locationUuid, :intent, :exsum, :reportText, "
          + ":keyOutcomes, :nextSteps, :engagementDate, :releasedAt, :duration, "
          + ":atmosphere, :cancelledReason, :atmosphereDetails, :advisorOrgUuid, "
          + ":interlocutorOrgUuid, :customFields, :classification, :eventUuid, :allTenants)";

      handle.createUpdate(sql).bindBean(r)
          .bind("createdAt", DaoUtils.asLocalDateTime(r.getCreatedAt()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(r.getUpdatedAt()))
          .bind("engagementDate", DaoUtils.asLocalDateTime(r.getEngagementDate()))
          .bind("releasedAt", DaoUtils.asLocalDateTime(r.getReleasedAt()))
          .bind("state", DaoUtils.getEnumId(r.getState()))
          .bind("atmosphere", DaoUtils.getEnumId(r.getAtmosphere()))
          .bind("cancelledReason", DaoUtils.getEnumId(r.getCancelledReason())).execute();

      // Write sensitive information (if allowed)
      final ReportSensitiveInformation rsi = r.getReportSensitiveInformation();
      if (rsi != null) {
        rsi.setText(Utils.sanitizeHtml(rsi.getText()));
      }
      final ReportSensitiveInformation newRsi =
          engine().getReportSensitiveInformationDao().insert(rsi, user, r);
      r.setReportSensitiveInformation(newRsi);

      final ReportBatch rb = handle.attach(ReportBatch.class);
      if (r.getReportPeople() != null) {
        // Setify based on uuid to prevent violations of unique key constraint.
        Map<String, ReportPerson> reportPeopleMap = new HashMap<>();
        r.getReportPeople().forEach(rp -> reportPeopleMap.put(rp.getUuid(), rp));
        rb.insertReportPeople(r.getUuid(), new ArrayList<>(reportPeopleMap.values()));
      }

      insertReportAuthorizedMembers(DaoUtils.getUuid(r), r.getAuthorizedMembers());

      if (r.getTasks() != null) {
        rb.insertReportTasks(r.getUuid(), r.getTasks());
      }

      if (r.getReportCommunities() != null) {
        rb.insertReportCommunities(r.getUuid(), r.getReportCommunities());
      }

      if (!Boolean.TRUE.equals(r.getAllTenants()) && r.getTenants() != null) {
        rb.insertTenants(r.getUuid(), r.getTenants());
      }

      return r;
    } finally {
      closeDbHandle(handle);
    }
  }

  public interface ReportBatch {
    @SqlBatch("INSERT INTO \"reportPeople\""
        + " (\"reportUuid\", \"personUuid\", \"isPrimary\", \"isAuthor\", \"isAttendee\", \"isInterlocutor\", \"reportPositionUuid\")"
        + " VALUES (:reportUuid, :uuid, :primary, :author, :attendee, :interlocutor, :reportPositionUuid)")
    void insertReportPeople(@Bind("reportUuid") String reportUuid,
        @BindBean List<ReportPerson> reportPeople);

    @SqlBatch("INSERT INTO \"reportAuthorizedMembers\""
        + " (\"reportUuid\", \"relatedObjectType\", \"relatedObjectUuid\")"
        + "VALUES (:reportUuid, :relatedObjectType, :relatedObjectUuid)")
    void insertReportAuthorizedMembers(@Bind("reportUuid") String reportUuid,
        @BindBean List<GenericRelatedObject> attachmentRelatedObjects);

    @SqlUpdate("DELETE FROM \"reportAuthorizedMembers\" WHERE \"reportUuid\" = :reportUuid"
        + " AND \"relatedObjectUuid\" IN ( <relatedObjectUuids> )")
    void deleteReportAuthorizedMembers(@Bind("reportUuid") String reportUuid,
        @BindList(value = "relatedObjectUuids",
            onEmpty = NULL_STRING) List<String> relatedObjectUuids);

    @SqlBatch("INSERT INTO \"reportTasks\" (\"reportUuid\", \"taskUuid\") VALUES (:reportUuid, :uuid)")
    void insertReportTasks(@Bind("reportUuid") String reportUuid, @BindBean List<Task> tasks);

    @SqlBatch("INSERT INTO \"reportCommunities\" (\"reportUuid\", \"authorizationGroupUuid\") VALUES (:reportUuid, :uuid)")
    void insertReportCommunities(@Bind("reportUuid") String reportUuid,
        @BindBean List<AuthorizationGroup> authorizationGroups);

    @SqlBatch("INSERT INTO \"reportTenants\" (\"reportUuid\", \"tenantUuid\") VALUES (:reportUuid, :uuid)")
    void insertTenants(@Bind("reportUuid") String reportUuid, @BindBean List<Tenant> tenants);
  }

  @Override
  public Report getByUuid(String uuid) {
    throw new UnsupportedOperationException();
  }

  @Transactional
  public Report getByUuid(String uuid, Principal principal) {
    return getByIds(Arrays.asList(uuid), principal).getFirst();
  }

  @Transactional
  public int update(Report r, Person user) {
    DaoUtils.setUpdateFields(r);
    return updateInternal(r, user);
  }

  @Override
  public int updateInternal(Report r) {
    // Update the report without sensitive information
    return updateInternal(r, null);
  }

  public int updateInternal(Report r, Person user) {
    final Handle handle = getDbHandle();
    try {
      // Write sensitive information (if allowed)
      final ReportSensitiveInformation rsi = r.getReportSensitiveInformation();
      if (rsi != null) {
        rsi.setText(Utils.sanitizeHtml(rsi.getText()));
      }
      final Object o = engine().getReportSensitiveInformationDao().insertOrUpdate(rsi, user, r);
      if (o instanceof ReportSensitiveInformation newRsi) {
        r.setReportSensitiveInformation(newRsi);
      } else {
        r.setReportSensitiveInformation(rsi);
      }

      DaoUtils.setUpdateFields(r);

      final String sql = "/* updateReport */ UPDATE reports SET "
          + "state = :state, \"updatedAt\" = :updatedAt, \"locationUuid\" = :locationUuid, "
          + "intent = :intent, exsum = :exsum, text = :reportText, \"keyOutcomes\" = :keyOutcomes, "
          + "\"nextSteps\" = :nextSteps, \"approvalStepUuid\" = :approvalStepUuid, "
          + "\"engagementDate\" = :engagementDate, \"releasedAt\" = :releasedAt, "
          + "duration = :duration, atmosphere = :atmosphere, "
          + "\"atmosphereDetails\" = :atmosphereDetails, "
          + "\"cancelledReason\" = :cancelledReason, "
          + "\"interlocutorOrganizationUuid\" = :interlocutorOrgUuid, "
          + "\"advisorOrganizationUuid\" = :advisorOrgUuid, " + "\"customFields\" = :customFields, "
          + "\"classification\" = :classification, \"eventUuid\" = :eventUuid, "
          + "\"allTenants\" = :allTenants WHERE uuid = :uuid";

      return handle.createUpdate(sql).bindBean(r)
          .bind("updatedAt", DaoUtils.asLocalDateTime(r.getUpdatedAt()))
          .bind("engagementDate", DaoUtils.asLocalDateTime(r.getEngagementDate()))
          .bind("releasedAt", DaoUtils.asLocalDateTime(r.getReleasedAt()))
          .bind("state", DaoUtils.getEnumId(r.getState()))
          .bind("atmosphere", DaoUtils.getEnumId(r.getAtmosphere()))
          .bind("cancelledReason", DaoUtils.getEnumId(r.getCancelledReason())).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int updateToDraftState(Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createUpdate("/* UpdateFutureEngagementToDraft */ UPDATE reports SET state = :state, "
              + "\"releasedAt\" = NULL, \"approvalStepUuid\" = NULL WHERE uuid = :reportUuid")
          .bind("state", DaoUtils.getEnumId(ReportState.DRAFT)).bind("reportUuid", r.getUuid())
          .execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int addPersonToReport(ReportPerson rp, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate("/* addReportPerson */ INSERT INTO \"reportPeople\" "
          + "(\"personUuid\", \"reportUuid\", \"isPrimary\", \"isAuthor\", \"isAttendee\", \"isInterlocutor\", \"reportPositionUuid\")"
          + " VALUES (:personUuid, :reportUuid, :primary, :author, :attendee, :interlocutor, :reportPositionUuid)")
          .bind("personUuid", rp.getUuid()).bind("reportUuid", r.getUuid()).bindBean(rp).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int removePersonFromReport(Person p, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createUpdate("/* deleteReportPerson */ DELETE FROM \"reportPeople\" "
              + "WHERE \"reportUuid\" = :reportUuid AND \"personUuid\" = :personUuid")
          .bind("reportUuid", r.getUuid()).bind("personUuid", p.getUuid()).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int updatePersonOnReport(ReportPerson rp, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate("/* updatePersonOnReport*/ UPDATE \"reportPeople\" "
          + "SET \"isPrimary\" = :primary, \"isAuthor\" = :author, \"isAttendee\" = :attendee, \"isInterlocutor\" = :interlocutor, \"reportPositionUuid\" = :reportPositionUuid"
          + " WHERE \"reportUuid\" = :reportUuid AND \"personUuid\" = :personUuid")
          .bind("reportUuid", r.getUuid()).bind("personUuid", rp.getUuid()).bindBean(rp).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int addTaskToReport(Task p, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createUpdate(
              "/* addTaskToReport */ INSERT INTO \"reportTasks\" (\"taskUuid\", \"reportUuid\") "
                  + "VALUES (:taskUuid, :reportUuid)")
          .bind("reportUuid", r.getUuid()).bind("taskUuid", p.getUuid()).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int removeTaskFromReport(String taskUuid, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createUpdate("/* removeTaskFromReport*/ DELETE FROM \"reportTasks\" "
              + "WHERE \"reportUuid\" = :reportUuid AND \"taskUuid\" = :taskUuid")
          .bind("reportUuid", r.getUuid()).bind("taskUuid", taskUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<ReportPerson>> getPeopleForReport(GraphQLContext context,
      String reportUuid) {
    return new ForeignKeyFetcher<ReportPerson>().load(context, FkDataLoaderKey.REPORT_PEOPLE,
        reportUuid);
  }

  class ReportAuthorizedMembersBatcher extends ForeignKeyBatcher<GenericRelatedObject> {
    private static final String SQL =
        "/* batch.getReportAuthorizedMembers */ SELECT * FROM \"reportAuthorizedMembers\" "
            + "WHERE \"reportUuid\" IN ( <foreignKeys> ) "
            + "ORDER BY \"relatedObjectType\", \"relatedObjectUuid\" ASC";

    public ReportAuthorizedMembersBatcher() {
      super(ReportDao.this.databaseHandler, SQL, "foreignKeys",
          new GenericRelatedObjectMapper("reportUuid"), "reportUuid");
    }
  }

  public List<List<GenericRelatedObject>> getReportAuthorizedMembers(List<String> foreignKeys) {
    return new ReportDao.ReportAuthorizedMembersBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<GenericRelatedObject>> getAuthorizedMembers(GraphQLContext context,
      Report report) {
    return new ForeignKeyFetcher<GenericRelatedObject>().load(context,
        FkDataLoaderKey.REPORT_REPORT_AUTHORIZED_MEMBERS, report.getUuid());
  }


  public void insertReportAuthorizedMembers(String uuid,
      List<GenericRelatedObject> reportAuthorizedMembers) {
    final Handle handle = getDbHandle();
    try {
      if (!Utils.isEmptyOrNull(reportAuthorizedMembers)) {
        final ReportDao.ReportBatch ab = handle.attach(ReportDao.ReportBatch.class);
        ab.insertReportAuthorizedMembers(uuid, reportAuthorizedMembers);
      }
    } finally {
      closeDbHandle(handle);
    }
  }

  public void deleteReportAuthorizedMembers(String uuid,
      List<GenericRelatedObject> reportAuthorizedMembers) {
    final Handle handle = getDbHandle();
    try {
      if (!Utils.isEmptyOrNull(reportAuthorizedMembers)) {
        final ReportDao.ReportBatch ab = handle.attach(ReportDao.ReportBatch.class);
        ab.deleteReportAuthorizedMembers(uuid, reportAuthorizedMembers.stream()
            .map(GenericRelatedObject::getRelatedObjectUuid).toList());
      }
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public Set<String> getReportsWhenAuthorized(Person user, Report report) {
    final Handle handle = getDbHandle();
    try {
      final String reportUuidParam = "reportUuid";
      final String relatedObjectParam = "userUuid";
      return handle
          .createQuery("/* getReportsWhenAuthorized */ SELECT uuid FROM reports WHERE uuid = :"
              + reportUuidParam + " AND " + DaoUtils.getReportsWhenAuthorized(relatedObjectParam))
          .bind(reportUuidParam, DaoUtils.getUuid(report))
          .bind(relatedObjectParam, DaoUtils.getUuid(user)).mapTo(String.class).set();
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<Task>> getTasksForReport(GraphQLContext context,
      String reportUuid) {
    return new ForeignKeyFetcher<Task>().load(context, FkDataLoaderKey.REPORT_TASKS, reportUuid);
  }

  @Override
  public AnetBeanList<Report> search(ReportSearchQuery query) {
    return search(engine().getContext(), query).join();
  }

  public CompletableFuture<AnetBeanList<Report>> search(GraphQLContext context,
      ReportSearchQuery query) {
    return search(context, null, query);
  }

  public CompletableFuture<AnetBeanList<Report>> search(GraphQLContext context,
      Set<String> subFields, ReportSearchQuery query) {
    return new PostgresqlReportSearcher(databaseHandler).runSearch(context, subFields, query);
  }

  /*
   * Deletes a given report from the database. Ensures consistency by removing all references to a
   * report before deleting a report.
   */
  @Override
  public int deleteInternal(String reportUuid) {
    final Handle handle = getDbHandle();
    try {
      // Delete reportCommunities
      handle.execute(
          "/* deleteReport.reportCommunities */ DELETE FROM \"reportCommunities\" where \"reportUuid\" = ?",
          reportUuid);

      // Delete tasks
      handle.execute(
          "/* deleteReport.tasks */ DELETE FROM \"reportTasks\" where \"reportUuid\" = ?",
          reportUuid);

      // Delete reportPeople
      handle.execute(
          "/* deleteReport.reportPeople */ DELETE FROM \"reportPeople\" where \"reportUuid\" = ?",
          reportUuid);

      // Delete comments
      handle.execute("/* deleteReport.comments */ DELETE FROM comments where \"reportUuid\" = ?",
          reportUuid);

      // Delete reportActions
      handle.execute(
          "/* deleteReport.actions */ DELETE FROM \"reportActions\" where \"reportUuid\" = ?",
          reportUuid);

      // Delete relation to authorized members
      handle.execute(
          "/* deleteReport.\"authorizedMembers\" */ DELETE FROM \"reportAuthorizedMembers\" where \"reportUuid\" = ?",
          reportUuid);

      final AnetObjectEngine instance = engine();
      // Delete customSensitiveInformation
      instance.getCustomSensitiveInformationDao().deleteFor(reportUuid);

      final AssessmentDao assessmentDao = instance.getAssessmentDao();
      // Delete assessments
      assessmentDao.deleteAssessments(TABLE_NAME, reportUuid);
      // Delete other assessmentRelatedObjects
      assessmentDao.deleteAssessmentRelatedObjects(TABLE_NAME, reportUuid);
      // Delete orphan assessments
      assessmentDao.deleteOrphanAssessments();

      final NoteDao noteDao = instance.getNoteDao();
      // Delete noteRelatedObjects
      noteDao.deleteNoteRelatedObjects(TABLE_NAME, reportUuid);
      // Delete orphan notes
      noteDao.deleteOrphanNotes();

      final AttachmentDao attachmentDao = instance.getAttachmentDao();
      // Delete attachments
      attachmentDao.deleteAttachments(TABLE_NAME, reportUuid);

      // Delete report
      // GraphQL mutations *have* to return something, so we return the number of deleted report
      // rows
      return handle
          .createUpdate("/* deleteReport.report */ DELETE FROM reports where uuid = :reportUuid")
          .bind("reportUuid", reportUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public List<EngagementInformation> getEngagementsBetweenCommunities(Principal principal,
      String advisorAuthorizationGroupUuid, String interlocutorAuthorizationGroupUuid,
      boolean plannedEngagements) {
    final Handle handle = getDbHandle();
    try {
      final Map<String, Object> sqlArgs = new HashMap<>(Map.of( // -
          "advisorAuthorizationGroupUuid", advisorAuthorizationGroupUuid, // -
          "interlocutorAuthorizationGroupUuid", interlocutorAuthorizationGroupUuid, // -
          "approvedState", DaoUtils.getEnumId(ReportState.APPROVED), // -
          "publishedState", DaoUtils.getEnumId(ReportState.PUBLISHED) // -
      ));

      final StringBuilder sql = new StringBuilder();

      sql.append("/* getEngagementsBetweenCommunities */ SELECT DISTINCT ON (");
      sql.append(
          "agroa.\"relatedObjectType\", agroa.\"relatedObjectUuid\", agroi.\"relatedObjectType\", agroi.\"relatedObjectUuid\"");
      sql.append(") r.uuid AS \"reportUuid\", ");
      sql.append(" r.\"engagementDate\" AS \"engagementDate\", ");
      sql.append(" agroa.\"relatedObjectType\" AS \"advisorRelatedObjectType\", ");
      sql.append(" agroa.\"relatedObjectUuid\" AS \"advisorRelatedObjectUuid\", ");
      sql.append(" agroi.\"relatedObjectType\" AS \"interlocutorRelatedObjectType\", ");
      sql.append(" agroi.\"relatedObjectUuid\" AS \"interlocutorRelatedObjectUuid\" ");
      sql.append("FROM reports r ");

      sql.append(
          "LEFT JOIN \"reportPeople\" rpa ON rpa.\"reportUuid\" = r.uuid AND rpa.\"isInterlocutor\" IS NOT TRUE ");
      sql.append(
          "INNER JOIN \"authorizationGroupRelatedObjects\" agroa ON agroa.\"authorizationGroupUuid\" = :advisorAuthorizationGroupUuid AND ( ");
      sql.append(
          " (agroa.\"relatedObjectType\" = 'organizations' AND agroa.\"relatedObjectUuid\" = r.\"advisorOrganizationUuid\") ");
      sql.append(
          " OR (agroa.\"relatedObjectType\" = 'people' AND agroa.\"relatedObjectUuid\" = rpa.\"personUuid\") ");
      sql.append(
          " OR (agroa.\"relatedObjectType\" = 'positions' AND agroa.\"relatedObjectUuid\" = rpa.\"reportPositionUuid\") ");
      sql.append(") ");

      sql.append(
          "LEFT JOIN \"reportPeople\" rpi ON rpi.\"reportUuid\" = r.uuid AND rpi.\"isInterlocutor\" IS TRUE ");
      sql.append(
          "INNER JOIN \"authorizationGroupRelatedObjects\" agroi ON agroi.\"authorizationGroupUuid\" = :interlocutorAuthorizationGroupUuid AND ( ");
      sql.append(
          " (agroi.\"relatedObjectType\" = 'organizations' AND agroi.\"relatedObjectUuid\" = r.\"interlocutorOrganizationUuid\") ");
      sql.append(
          " OR (agroi.\"relatedObjectType\" = 'people' AND agroi.\"relatedObjectUuid\" = rpi.\"personUuid\") ");
      sql.append(
          " OR (agroi.\"relatedObjectType\" = 'positions' AND agroi.\"relatedObjectUuid\" = rpi.\"reportPositionUuid\") ");
      sql.append(") ");

      sql.append("WHERE r.state in (:approvedState, :publishedState) ");
      sql.append("AND r.\"engagementDate\" ");
      if (plannedEngagements) {
        sql.append(">");
      } else {
        sql.append("<");
      }
      sql.append(" CURRENT_TIMESTAMP ");

      applyReportsFilter(principal, "r", sql, sqlArgs);

      sql.append(
          "ORDER BY agroa.\"relatedObjectType\", agroa.\"relatedObjectUuid\", agroi.\"relatedObjectType\", agroi.\"relatedObjectUuid\", r.\"engagementDate\" ");
      if (plannedEngagements) {
        sql.append("ASC");
      } else {
        sql.append("DESC");
      }

      return handle.createQuery(sql.toString()).bindMap(sqlArgs)
          .map(new EngagementInformationMapper()).list();
    } finally {
      closeDbHandle(handle);
    }
  }

  class SelfIdBatcher extends IdBatcher<Report> {
    public SelfIdBatcher(String sql, Map<String, Object> paramsMap) {
      super(ReportDao.this.databaseHandler, sql, "uuids", paramsMap, new ReportMapper());
    }
  }

  @Override
  public List<Report> getByIds(List<String> uuids) {
    throw new UnsupportedOperationException();
  }

  public List<Report> getByIds(List<String> uuids, BatchLoaderEnvironment context) {
    final Map<Object, Object> keyContexts = context.getKeyContexts();
    // GraphQLContext is the same for all keys
    final GraphQLContext gqlContext = (GraphQLContext) keyContexts.get(uuids.getFirst());
    return getByIds(uuids, DaoUtils.getPrincipalFromContext(gqlContext));
  }

  private List<Report> getByIds(List<String> uuids, Principal principal) {
    final Map<String, Object> params = new HashMap<>();
    final String sql = getSql(principal, params);
    return new SelfIdBatcher(sql, params).getByIds(uuids);
  }

  private String getSql(final Principal principal, Map<String, Object> params) {
    final String selectClause = "/* getReportByUuid */ SELECT " + REPORT_FIELDS;
    final StringBuilder fromClause = new StringBuilder("FROM reports");
    final StringBuilder whereClause = new StringBuilder("WHERE reports.uuid IN ( <uuids> )");
    applyReportsFilter(principal, "reports", whereClause, params);
    return "%s %s %s".formatted(selectClause, fromClause, whereClause);
  }

  private void applyReportsFilter(Principal principal, String tableName, StringBuilder sql,
      Map<String, Object> sqlArgs) {
    // Apply a filter to restrict access to reports if necessary.
    if (principal == null || DaoUtils.isAccessToken(principal)
        || principal instanceof Person user && !Person.isSystemUser(user)) {
      sql.append(" AND ");
      sql.append(DaoUtils.getReportsWhereClause(principal, tableName));
      sqlArgs.putAll(DaoUtils.getReportsParamsMap(principal));
    }
  }

  class ReportPeopleBatcher extends ForeignKeyBatcher<ReportPerson> {
    private static final String SQL = "/* batch.getPeopleForReport */ SELECT "
        + PersonDao.PERSON_FIELDS
        + ", \"reportPeople\".\"reportUuid\", \"reportPeople\".\"isPrimary\""
        + ", \"reportPeople\".\"isAuthor\", \"reportPeople\".\"isAttendee\""
        + ", \"reportPeople\".\"isInterlocutor\", \"reportPeople\".\"reportPositionUuid\" FROM \"reportPeople\" "
        + "LEFT JOIN people ON \"reportPeople\".\"personUuid\" = people.uuid "
        + "WHERE \"reportPeople\".\"reportUuid\" IN ( <foreignKeys> ) "
        + "ORDER BY people.\"familyName\", people.\"givenName\", people.uuid";

    public ReportPeopleBatcher() {
      super(ReportDao.this.databaseHandler, SQL, "foreignKeys", new ReportPersonMapper(),
          "reportUuid");
    }
  }

  public List<List<ReportPerson>> getReportPeople(List<String> foreignKeys) {
    return new ReportPeopleBatcher().getByForeignKeys(foreignKeys);
  }

  class TasksBatcher extends ForeignKeyBatcher<Task> {
    private static final String SQL = "/* batch.getTasksForReport */ SELECT " + TaskDao.TASK_FIELDS
        + ", \"reportTasks\".\"reportUuid\" FROM tasks, \"reportTasks\" "
        + "WHERE \"reportTasks\".\"reportUuid\" IN ( <foreignKeys> ) "
        + "AND \"reportTasks\".\"taskUuid\" = tasks.uuid ORDER BY uuid";

    public TasksBatcher() {
      super(ReportDao.this.databaseHandler, SQL, "foreignKeys", new TaskMapper(), "reportUuid");
    }
  }

  public List<List<Task>> getTasks(List<String> foreignKeys) {
    return new TasksBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<AuthorizationGroup>> getCommunitiesForReport(GraphQLContext context,
      String reportUuid) {
    return new ForeignKeyFetcher<AuthorizationGroup>().load(context,
        FkDataLoaderKey.REPORT_REPORT_COMMUNITIES, reportUuid);
  }

  class ReportCommunitiesBatcher extends ForeignKeyBatcher<AuthorizationGroup> {
    private static final String SQL = "/* batch.getCommunitiesForReport */ SELECT "
        + AuthorizationGroupDao.AUTHORIZATION_GROUP_FIELDS
        + ", \"reportCommunities\".\"reportUuid\" FROM \"reportCommunities\" "
        + "LEFT JOIN \"authorizationGroups\" "
        + "ON \"reportCommunities\".\"authorizationGroupUuid\" = \"authorizationGroups\".uuid "
        + "WHERE \"reportCommunities\".\"reportUuid\" IN ( <foreignKeys> ) "
        + "ORDER BY \"authorizationGroups\".name, \"authorizationGroups\".uuid";

    public ReportCommunitiesBatcher() {
      super(ReportDao.this.databaseHandler, SQL, "foreignKeys", new AuthorizationGroupMapper(),
          "reportUuid");
    }
  }

  public List<List<AuthorizationGroup>> getReportCommunities(List<String> foreignKeys) {
    return new ReportCommunitiesBatcher().getByForeignKeys(foreignKeys);
  }

  @Transactional
  public int addCommunityToReport(AuthorizationGroup ag, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate(
          "/* addCommunityToReport */ INSERT INTO \"reportCommunities\" (\"authorizationGroupUuid\", \"reportUuid\") "
              + "VALUES (:authorizationGroupUuid, :reportUuid)")
          .bind("reportUuid", r.getUuid()).bind("authorizationGroupUuid", ag.getUuid()).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int removeCommunityFromReport(String authorizationGroupUuid, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate("/* removeCommunityFromReport*/ DELETE FROM \"reportCommunities\" "
          + "WHERE \"reportUuid\" = :reportUuid AND \"authorizationGroupUuid\" = :authorizationGroupUuid")
          .bind("reportUuid", r.getUuid()).bind("authorizationGroupUuid", authorizationGroupUuid)
          .execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int addTenantToReport(Tenant t, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate(
          "/* addTenantToReport */ INSERT INTO \"reportTenants\" (\"tenantUuid\", \"reportUuid\") "
              + "VALUES (:tenantUuid, :reportUuid)")
          .bind("reportUuid", r.getUuid()).bind("tenantUuid", t.getUuid()).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int removeTenantFromReport(String tenantUuid, Report r) {
    final Handle handle = getDbHandle();
    try {
      return handle
          .createUpdate("/* removeTenantFromReport */ DELETE FROM \"reportTenants\" "
              + "WHERE \"reportUuid\" = :reportUuid AND \"tenantUuid\" = :tenantUuid")
          .bind("reportUuid", r.getUuid()).bind("tenantUuid", tenantUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  static class ReportSearchBatcher extends SearchQueryBatcher<Report, ReportSearchQuery> {
    public ReportSearchBatcher() {
      super(ApplicationContextProvider.getEngine().getReportDao());
    }
  }

  public List<List<Report>> getReportsBySearch(
      List<ImmutablePair<String, ReportSearchQuery>> foreignKeys) {
    return new ReportSearchBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<Report>> getReportsBySearch(GraphQLContext context, String uuid,
      ReportSearchQuery query) {
    return new SearchQueryFetcher<Report, ReportSearchQuery>().load(context,
        SqDataLoaderKey.REPORTS_SEARCH, new ImmutablePair<>(uuid, query));
  }

  public void sendApprovalNeededEmail(Person user, Report r, ApprovalStep approvalStep) {
    final AnetObjectEngine engine = engine();
    final List<ReportPerson> authors = r.loadAuthors(engine.getContext()).join();
    final List<String> authorUuids = authors.stream().map(ReportPerson::getUuid).toList();
    final List<Position> approverPositions = approvalStep.loadApprovers(engine.getContext()).join();
    final List<String> approverUuids = approverPositions.stream().map(Position::getPersonUuid)
        .filter(Objects::nonNull).filter(p -> !authorUuids.contains(p)).toList();
    final ApprovalNeededEmail action = new ApprovalNeededEmail();
    action.setReport(r);
    if (!approverUuids.isEmpty()) {
      final List<Person> approvers = personDao.getByIds(approverUuids);
      sendEmailToReportPeople(user, action, approvers);
    }
  }

  public void sendReportPublishedEmail(Person user, Report r) {
    final ReportPublishedEmail action = new ReportPublishedEmail();
    action.setReport(r);
    sendEmailToReportAuthors(user, action, r);
  }

  public void sendEmailToReportAuthors(Person user, AnetEmailAction action, Report report) {
    final List<ReportPerson> authors =
        report.loadAuthors(ApplicationContextProvider.getEngine().getContext()).join();
    if (!authors.isEmpty()) {
      sendEmailToReportPeople(user, action, authors);
    }
  }

  public void sendEmailToReportPeople(Person user, AnetEmailAction action,
      List<? extends Person> people) {
    people.forEach(person -> {
      final List<String> emailAddresses =
          getEmailAddressesBasedOnPreference(List.of(person.getUuid()),
              PreferenceDao.PREFERENCE_REPORTS, PreferenceDao.CATEGORY_EMAILING);
      AnetEmailWorker.sendEmailAsync(action, emailAddresses,
          user == null || Person.isSystemUser(user) ? person.getTenantUuid()
              : user.getCurrentTenantUuid());
    });
  }

  public void sendReportToArchive(Report r) {
    final Boolean emailArchiveEnables = (Boolean) dict().getDictionaryEntry("emailArchive.enabled");
    if (Boolean.TRUE.equals(emailArchiveEnables)) {
      @SuppressWarnings("unchecked")
      final List<String> emailArchiveAddresses =
          (List<String>) dict().getDictionaryEntry("emailArchive.addresses");
      final ReportEmail action = new ReportEmail();
      action.setReport(r);
      // TODO: set tenantUuid
      AnetEmailWorker.sendEmailAsync(action, emailArchiveAddresses, null);
      // TODO: send email to tenant archive
    }
  }

  @Transactional
  public int submit(final Report r, final Person user) {
    final AnetObjectEngine engine = engine();
    // Get all the approval steps for this report
    final GraphQLContext context = engine.getContext();
    final List<ApprovalStep> steps = r.computeApprovalSteps(context, engine).join();
    // Someone must be able to approve every step of the primary route, or the report would wait
    // until reportWorkflow.nbOfHoursApprovalTimeout expires
    assertPrimaryStepsHaveApprovers(context, r.computePrimaryApprovalSteps(context, engine).join(),
        steps, "Nobody can approve this report");

    // Write the submission action
    final boolean futureEngagement = r.isFutureEngagement();
    final ReportAction action = new ReportAction();
    action.setReportUuid(r.getUuid());
    action.setPersonUuid(user.getUuid());
    action.setType(ActionType.SUBMIT);
    action.setPlanned(futureEngagement);
    engine.getReportActionDao().insert(action);

    if (Utils.isEmptyOrNull(steps)) {
      if (r.isApprovalOptional()) {
        // Approval is optional, approve directly by writing the approval action
        final ReportAction approval = new ReportAction();
        approval.setReportUuid(r.getUuid());
        approval.setPersonUuid(user.getUuid());
        approval.setType(ActionType.APPROVE);
        approval.setPlanned(futureEngagement); // so the FutureEngagementWorker can find this
        engine.getReportActionDao().insert(approval);
        r.setState(ReportState.APPROVED);
      } else {
        // No approval workflow has been defined, and approval is not optional!
        final Tenant tenant = engine.getTenantDao().getByUuid(r.getOwnerTenantUuid());
        final String defaultOrgUuid =
            tenant == null ? null : tenant.getDefaultApprovalOrganizationUuid();
        final String msg;
        if (defaultOrgUuid == null) {
          msg = "Neither the organization of the primary advisor (or one of its parents within"
              + " tenant " + (tenant == null ? "?" : tenant.getName())
              + ") nor a default approval organization of the tenant has an approval workflow";
        } else {
          final Organization defaultOrg = engine.getOrganizationDao().getByUuid(defaultOrgUuid);
          msg = "The default approval organization " + defaultOrg + " of tenant " + tenant.getName()
              + " is missing an approval workflow";
        }
        throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
            msg + "; please contact your administrator!");
      }
    } else {
      // Push the report into the first step of this workflow
      r.setApprovalStep(steps.get(0));
      r.setState(ReportState.PENDING_APPROVAL);
    }
    // Clear release date
    r.setReleasedAt(null);
    final int numRows = update(r, user);
    if (numRows != 0 && !Utils.isEmptyOrNull(steps)) {
      sendApprovalNeededEmail(user, r, steps.get(0));
      logger.info("Putting report {} into step {}", r.getUuid(), steps.get(0).getUuid());
    }
    return numRows;
  }

  @Transactional
  public int approve(Report r, Person user, ApprovalStep step) {
    final ApprovalStep nextStep = getNextStep(r, step);
    if (user != null && nextStep != null) {
      // TP-24: validate again before moving on; approvers may have left since the submission
      final GraphQLContext context = engine().getContext();
      final List<ApprovalStep> nextPrimarySteps = r.computePrimaryApprovalSteps(context, engine())
          .join().stream()
          .filter(s -> Objects.equals(DaoUtils.getUuid(s), DaoUtils.getUuid(nextStep))).toList();
      assertPrimaryStepsHaveApprovers(context, nextPrimarySteps, List.of(nextStep),
          "This report cannot be approved, nobody could approve it next");
    }

    // Write the approval action
    final ReportAction action = new ReportAction();
    action.setReportUuid(r.getUuid());
    action.setStepUuid(step.getUuid());
    // User could be null when the approval action is being done automatically by a worker
    action.setPersonUuid(DaoUtils.getUuid(user));
    action.setType(ActionType.APPROVE);
    action.setPlanned(ApprovalStep.isPlanningStep(step));
    engine().getReportActionDao().insert(action);

    // Update the report
    r.setApprovalStepUuid(DaoUtils.getUuid(nextStep));
    // Clear release date
    r.setReleasedAt(null);
    if (nextStep == null) {
      if (r.getCancelledReason() != null) {
        // Done with cancel, move to CANCELLED and set release date
        r.setState(ReportState.CANCELLED);
        r.setReleasedAt(Instant.now());
      } else {
        // Done with approvals, move to APPROVED
        r.setState(ReportState.APPROVED);
      }
    }
    final Optional<ReportPerson> firstAuthor =
        r.loadAuthors(engine().getContext()).join().stream().findFirst();
    final int numRows = update(r, firstAuthor.orElse(null));
    if (numRows != 0 && nextStep != null) {
      sendApprovalNeededEmail(user, r, nextStep);
    }
    return numRows;
  }

  /**
   * Every step of the primary (organization or tenant default) route must have an eligible
   * approver: a position of the step's tenant held by a member of that tenant (TP-21); vacant
   * positions do not count. Objective and location steps are secondary and not checked.
   */
  private void assertPrimaryStepsHaveApprovers(GraphQLContext context,
      List<ApprovalStep> primarySteps, List<ApprovalStep> steps, String reason) {
    for (final ApprovalStep primaryStep : primarySteps) {
      // The step as it ends up in the route (restricted steps have their approvers filtered)
      final ApprovalStep routeStep = steps.stream()
          .filter(s -> Objects.equals(DaoUtils.getUuid(s), DaoUtils.getUuid(primaryStep)))
          .findFirst().orElse(null);
      final List<Position> approvers =
          routeStep == null ? List.of() : routeStep.loadApprovers(context).join();
      if (approvers.stream()
          .noneMatch(p -> TenantUtils.isEligibleApprover(context, primaryStep, p).join())) {
        final Organization organization =
            engine().getOrganizationDao().getByUuid(primaryStep.getRelatedObjectUuid());
        final String stepName =
            primaryStep.getName() == null ? "" : "'" + primaryStep.getName() + "' ";
        final String organizationName =
            organization == null ? primaryStep.getRelatedObjectUuid() : organization.getShortName();
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            reason + ": approval step " + stepName + "of organization " + organizationName
                + " has no approver position that is held by a member of its tenant;"
                + " please contact your administrator!");
      }
    }
  }

  private ApprovalStep getNextStep(Report report, ApprovalStep step) {
    final AnetObjectEngine engine = engine();
    final String currentStepUuid = step.getUuid();
    // Find out if there's a next approval chain
    final List<ApprovalStep> reportApprovalSteps =
        report.computeApprovalSteps(engine.getContext(), engine).join();
    for (final Iterator<ApprovalStep> iterator = reportApprovalSteps.iterator(); iterator
        .hasNext();) {
      final ApprovalStep reportApprovalStep = iterator.next();
      if (Objects.equals(DaoUtils.getUuid(reportApprovalStep), currentStepUuid)) {
        // Found the current step, update the next step
        if (iterator.hasNext()) {
          return iterator.next();
        }
        break;
      }
    }
    return null;
  }

  @Transactional
  public int publish(Report r, Person user) {
    // Write the publication action
    final ReportAction action = new ReportAction();
    action.setReportUuid(r.getUuid());
    // User could be null when the publication action is being done automatically by a worker
    action.setPersonUuid(DaoUtils.getUuid(user));
    action.setType(ActionType.PUBLISH);
    final List<ReportAction> workflow = r.loadWorkflow(engine().getContext()).join();
    if (!workflow.isEmpty()) {
      final ReportAction lastAction = workflow.get(workflow.size() - 1);
      // Keep 'planned' from previous (possibly automatic) APPROVE action,
      // so the FutureEngagementWorker will pick it up if it was indeed planned
      action.setPlanned(lastAction.isPlanned());
    }
    engine().getReportActionDao().insert(action);

    // Move the report to PUBLISHED state and set release date
    r.setState(ReportState.PUBLISHED);
    r.setReleasedAt(Instant.now());
    final Optional<ReportPerson> firstAuthor =
        r.loadAuthors(engine().getContext()).join().stream().findFirst();
    final int numRows = update(r, firstAuthor.orElse(null));
    if (numRows != 0) {
      sendReportPublishedEmail(user, r);
      // Also send the report to the archive
      sendReportToArchive(r);
    }
    return numRows;
  }

  /*
   * Retrieves the reports which used to be for upcoming engagements and for which the engagements
   * have just become past engagements. These reports need to get the draft state as they need to go
   * through the report approval chain before being published.
   */
  @Transactional
  public List<Report> getFutureToPastReports(Instant end) {
    final Handle handle = getDbHandle();
    try {
      final Map<String, Object> sqlArgs = new HashMap<>();
      StringBuilder sql = new StringBuilder();

      sql.append("/* getFutureToPastReports */");
      sql.append(" SELECT r.uuid AS reports_uuid");
      sql.append(" FROM reports r");
      // Get the last report action
      sql.append(" LEFT JOIN LATERAL (SELECT");
      sql.append("   ra.\"approvalStepUuid\", ra.planned");
      sql.append("   FROM \"reportActions\" ra");
      sql.append("   WHERE ra.\"reportUuid\" = r.uuid");
      sql.append("   ORDER BY ra.\"createdAt\" DESC");
      sql.append(" LIMIT 1) ra ON TRUE");
      // We are not interested in draft reports, as they will remain draft.
      // We are not interested in cancelled reports, as they will remain cancelled.
      sql.append(" WHERE r.state IN (");
      sql.append("   :reportApproved, :reportRejected, :reportPendingApproval, :reportPublished");
      sql.append(" )");
      // Get past reports relative to the endDate argument
      sql.append(" AND r.\"engagementDate\" <= :endDate");
      // Get reports for engagements which just became past engagements during or
      // after the planning approval process, but which are not in the report approval process yet
      sql.append(" AND ra.planned = :planned");
      DaoUtils.addInstantAsLocalDateTime(sqlArgs, "endDate", end);
      sqlArgs.put("reportApproved", DaoUtils.getEnumId(ReportState.APPROVED));
      sqlArgs.put("reportRejected", DaoUtils.getEnumId(ReportState.REJECTED));
      sqlArgs.put("reportPendingApproval", DaoUtils.getEnumId(ReportState.PENDING_APPROVAL));
      sqlArgs.put("reportPublished", DaoUtils.getEnumId(ReportState.PUBLISHED));
      sqlArgs.put("planned", true);
      sqlArgs.put("planningApprovalStepType",
          DaoUtils.getEnumId(ApprovalStepType.PLANNING_APPROVAL));
      return handle.createQuery(sql.toString()).bindMap(sqlArgs).map(new ReportMapper()).list();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Override
  public SubscriptionUpdateGroup getSubscriptionUpdate(Report obj, String auditTrailUuid,
      boolean isDelete) {
    final boolean isParam = (obj != null);
    if (isParam && !Set.of(ReportState.APPROVED, ReportState.PUBLISHED, ReportState.CANCELLED)
        .contains(obj.getState())) {
      return null;
    }

    // update report; this also adds the param
    final SubscriptionUpdateGroup update =
        getCommonSubscriptionUpdate(obj, TABLE_NAME, auditTrailUuid, "reports.uuid", isDelete);
    // update reportPeople
    update.getStmts()
        .add(new SubscriptionUpdateStatement("people",
            "SELECT \"personUuid\" FROM \"reportPeople\" WHERE \"reportUuid\" = "
                + paramOrJoin("reports.uuid", isParam),
            // param is already added above
            Collections.emptyMap()));
    // update reportPeople's primary positions at engagementDate
    update.getStmts()
        .add(new SubscriptionUpdateStatement("positions",
            "SELECT pp.\"positionUuid\" FROM \"peoplePositions\" pp"
                + " JOIN \"reportPeople\" rp ON rp.\"personUuid\" = pp.\"personUuid\""
                + " JOIN reports r ON r.uuid = rp.\"reportUuid\"" // -
                + " WHERE r.uuid = " + paramOrJoin("reports.uuid", isParam)
                + " AND rp.\"reportPositionUuid\" = pp.\"positionUuid\"",
            // param is already added above
            Collections.emptyMap()));
    // update organizations
    // TODO: is this correct?
    update.getStmts()
        .add(getCommonSubscriptionUpdateStatement(isParam, isParam ? obj.getAdvisorOrgUuid() : null,
            "organizations", "reports.advisorOrganizationUuid"));
    update.getStmts()
        .add(getCommonSubscriptionUpdateStatement(isParam,
            isParam ? obj.getInterlocutorOrgUuid() : null, "organizations",
            "reports.interlocutorOrganizationUuid"));
    // update tasks
    update.getStmts()
        .add(new SubscriptionUpdateStatement("tasks",
            "SELECT \"taskUuid\" FROM \"reportTasks\" WHERE \"reportUuid\" = "
                + paramOrJoin("reports.uuid", isParam),
            // param is already added above
            Collections.emptyMap()));
    // update location
    update.getStmts().add(getCommonSubscriptionUpdateStatement(isParam,
        isParam ? obj.getLocationUuid() : null, "locations", "reports.locationUuid"));
    // update event
    update.getStmts().add(getCommonSubscriptionUpdateStatement(isParam,
        isParam ? obj.getEventUuid() : null, "events", "reports.eventUuid"));

    // update reportCommunities
    update.getStmts()
        .add(new SubscriptionUpdateStatement("authorizationGroups",
            "SELECT \"authorizationGroupUuid\" FROM \"reportCommunities\" WHERE \"reportUuid\" = "
                + paramOrJoin("reports.uuid", isParam),
            // param is already added above
            Collections.emptyMap()));

    return update;
  }

}
