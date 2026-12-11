package mil.dds.anet.resources;

import static mil.dds.anet.utils.AuthUtils.UNAUTH_MESSAGE;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLEnvironment;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import io.leangen.graphql.execution.ResolutionEnvironment;
import java.lang.invoke.MethodHandles;
import java.security.Principal;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.AnetEmail;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.Assessment;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.beans.AuthorizationGroup;
import mil.dds.anet.beans.Comment;
import mil.dds.anet.beans.EngagementInformation;
import mil.dds.anet.beans.GenericRelatedObject;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.PersonPositionHistory;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.Report;
import mil.dds.anet.beans.Report.ReportState;
import mil.dds.anet.beans.ReportAction;
import mil.dds.anet.beans.ReportAction.ActionType;
import mil.dds.anet.beans.ReportPerson;
import mil.dds.anet.beans.Task;
import mil.dds.anet.beans.Tenant;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.EngagementsBetweenCommunitiesSearchQuery;
import mil.dds.anet.beans.search.ReportSearchQuery;
import mil.dds.anet.config.AnetDictionary;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AssessmentDao;
import mil.dds.anet.database.AssessmentDao.UpdateType;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.AuthorizationGroupDao;
import mil.dds.anet.database.CommentDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.PersonDao;
import mil.dds.anet.database.PositionDao;
import mil.dds.anet.database.ReportActionDao;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.database.TaskDao;
import mil.dds.anet.database.TenantDao;
import mil.dds.anet.emails.NewReportCommentEmail;
import mil.dds.anet.emails.ReportEditedEmail;
import mil.dds.anet.emails.ReportEmail;
import mil.dds.anet.emails.ReportRejectionEmail;
import mil.dds.anet.threads.AnetEmailWorker;
import mil.dds.anet.utils.AnetAuditLogger;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.JsonUtils;
import mil.dds.anet.utils.ResourceUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.AbstractCustomizableAnetBean;
import mil.dds.anet.ws.security.AccessTokenPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ReportResource {

  private static final Logger logger =
      LoggerFactory.getLogger(MethodHandles.lookup().lookupClass());
  private static final Set<String> AUTHORIZED_MEMBER_TYPES =
      Set.of(AuthorizationGroupDao.TABLE_NAME, PersonDao.TABLE_NAME, PositionDao.TABLE_NAME,
          OrganizationDao.TABLE_NAME);

  private final AnetDictionary dict;
  private final AnetObjectEngine engine;
  private final AuditTrailDao auditTrailDao;
  private final CommentDao commentDao;
  private final AssessmentDao assessmentDao;
  private final OrganizationDao organizationDao;
  private final ReportDao reportDao;
  private final ReportActionDao reportActionDao;
  private final PositionDao positionDao;
  private final TenantDao tenantDao;

  public ReportResource(AnetDictionary dict, AnetObjectEngine anetObjectEngine,
      AuditTrailDao auditTrailDao, CommentDao commentDao, AssessmentDao assessmentDao,
      OrganizationDao organizationDao, ReportDao reportDao, ReportActionDao reportActionDao,
      PositionDao positionDao, TenantDao tenantDao) {
    this.dict = dict;
    this.engine = anetObjectEngine;
    this.auditTrailDao = auditTrailDao;
    this.commentDao = commentDao;
    this.assessmentDao = assessmentDao;
    this.organizationDao = organizationDao;
    this.reportDao = reportDao;
    this.reportActionDao = reportActionDao;
    this.positionDao = positionDao;
    this.tenantDao = tenantDao;
  }

  public static boolean hasPermission(final Person user, final String reportUuid) {
    final AnetObjectEngine anetObjectEngine = ApplicationContextProvider.getEngine();
    final ReportDao reportDao = anetObjectEngine.getReportDao();
    final Report report = reportDao.getByUuid(reportUuid, user);
    if (report == null) {
      return false;
    }

    if (hasAdminPrivilegesForReport(user, report)) {
      // Admins can do *anything*
      return true;
    }
    final boolean isAuthor = isEligibleAuthor(report, user);
    return switch (report.getState()) {
      case DRAFT, REJECTED, APPROVED, CANCELLED ->
        // Must be an author
        isAuthor;
      case PENDING_APPROVAL ->
        // Must be an author or an approver
        isAuthor || anetObjectEngine.canUserApproveStep(anetObjectEngine.getContext(),
            user.getUuid(), report.getApprovalStepUuid(), report.getAdvisorOrgUuid()).join();
      case PUBLISHED ->
        // Must be admin
        false;
      default -> false;
    };
  }

  @GraphQLQuery(name = "report")
  public Report getByUuid(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String uuid) {
    final Principal principal = DaoUtils.getPrincipalFromContext(context);
    final Report r = switch (principal) {
      case AccessTokenPrincipal accessToken -> reportDao.getByUuid(uuid, accessToken);
      case Person user -> reportDao.getByUuid(uuid, user);
      case null, default -> null;
    };
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    return r;
  }

  @GraphQLMutation(name = "createReport")
  public Report createReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "report") Report r) {
    r.checkAndFixCustomFields();
    final Person author = DaoUtils.getUserFromContext(context);
    if (r.getState() == null) {
      r.setState(ReportState.DRAFT);
    }
    if (r.getReportPeople() == null
        || r.getReportPeople().stream().noneMatch(ReportPerson::isAuthor)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Report must have at least one author");
    }

    // FIXME: Eventually, also admins should no longer be allowed to create non-draft reports
    if (r.getState() != ReportState.DRAFT && !AuthUtils.isPlatformAdmin(author)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Can only create Draft reports");
    }
    if (r.getState() != ReportState.PUBLISHED && r.getState() != ReportState.CANCELLED) {
      // Clear release date
      r.setReleasedAt(null);
    } else if (r.getReleasedAt() == null) {
      // Set release date
      r.setReleasedAt(Instant.now());
    } // else keep the release date passed in by the admin

    ResourceUtils.assertAllowedClassification(r.getClassification());

    r.setOwnerTenantUuid(TenantUtils.getActingTenantUuid(context));
    // TP-14: authors must be ANET users of the report's tenant
    assertNewAuthorsEligible(r, List.of());
    // TP-33: sensitive information is shared only within the report's tenant
    assertAuthorizedMembersInTenant(r.getOwnerTenantUuid(), r.getAuthorizedMembers());
    // Set advisor org
    setReportPrimaryAdvisorOrg(r, false);
    // Set interlocutor org
    setReportPrimaryInterlocutorOrg(r, false);

    r.setReportText(
        Utils.isEmptyHtml(r.getReportText()) ? null : Utils.sanitizeHtml(r.getReportText()));

    final Report created = reportDao.insert(r, author);

    DaoUtils.saveCustomSensitiveInformation(author, ReportDao.TABLE_NAME, created.getUuid(),
        r.customSensitiveInformationKey(), r.getCustomSensitiveInformation());

    // Log the change
    auditTrailDao.logCreate(author, ReportDao.TABLE_NAME, created);

    if (created.getState() == ReportState.PUBLISHED) {
      // Also send the report to the archive
      reportDao.sendReportToArchive(created);
    }
    return created;
  }

  @GraphQLMutation(name = "updateReport")
  public Report updateReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "report") Report r,
      @GraphQLArgument(name = "sendEditEmail", defaultValue = "true") boolean sendEmail,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    r.checkAndFixCustomFields();
    Person editor = DaoUtils.getUserFromContext(context);
    // perform all modifications to the report and its tasks and steps in a single transaction,
    // returning the original state of the report
    final Report existing = executeReportUpdates(editor, r, force);

    if (sendEmail && existing.getState() == ReportState.PENDING_APPROVAL) {
      boolean canApprove = engine.canUserApproveStep(engine.getContext(), editor.getUuid(),
          existing.getApprovalStepUuid(), existing.getAdvisorOrgUuid()).join();
      if (canApprove) {
        ReportEditedEmail action = new ReportEditedEmail();
        action.setReport(existing);
        action.setEditor(editor);
        reportDao.sendEmailToReportAuthors(editor, action, existing);
      }
    }

    if (existing.getState() == ReportState.PUBLISHED) {
      // Also send the report to the archive
      reportDao.sendReportToArchive(existing);
    }

    // Return the report in the response; used in autoSave by the client form
    return r;
  }

  /**
   * Perform all modifications to the report and its tasks and steps, returning the original state
   * of the report. Should be wrapped in a single transaction to ensure consistency.
   *
   * @param editor the current user (for authorization checks)
   * @param r a Report object with the desired modifications
   * @param force whether to force the update
   * @return the report as it was stored in the database before this method was called.
   */
  private Report executeReportUpdates(Person editor, Report r, boolean force) {
    // Verify this person has access to edit this report
    // Either they are an author, or an approver for the current step.
    final Report existing = reportDao.getByUuid(r.getUuid(), editor);
    if (existing == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    DaoUtils.assertObjectIsFresh(r, existing, force);

    if (r.getReportPeople() == null
        || r.getReportPeople().stream().noneMatch(ReportPerson::isAuthor)) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Report must have at least one author");
    }

    // Certain properties may not be changed through an update request
    r.setState(existing.getState());
    r.setApprovalStepUuid(existing.getApprovalStepUuid());
    // The owner is never taken from the input
    r.setOwnerTenantUuid(existing.getOwnerTenantUuid());
    // Only *existing* authors who are still eligible can change a report!
    final boolean isAuthor = isEligibleAuthor(existing, editor);
    assertCanUpdateReport(r, editor, isAuthor);
    // TP-14: newly designated authors must be ANET users of the report's tenant
    assertNewAuthorsEligible(r, existing.loadAuthors(engine.getContext()).join());
    ResourceUtils.assertAllowedClassification(r.getClassification());

    // State should not change when report is being edited by an approver
    // State should change to draft when the report is being edited by one of the existing authors,
    // except when the editor is admin and is editing their own published report
    if (isAuthor) {
      if (hasAdminPrivilegesForReport(editor, r)
          && (r.getState() == ReportState.PUBLISHED || r.getState() == ReportState.CANCELLED)) {
        // Keep the existing release date
        r.setReleasedAt(existing.getReleasedAt());
      } else {
        // Set back to draft
        r.setState(ReportState.DRAFT);
        r.setApprovalStep(null);
        // Clear release date
        r.setReleasedAt(null);
      }
    }

    // Update the advisor org
    setReportPrimaryAdvisorOrg(r, false);
    // Update the interlocutor org
    setReportPrimaryInterlocutorOrg(r, false);

    r.setReportText(
        Utils.isEmptyHtml(r.getReportText()) ? null : Utils.sanitizeHtml(r.getReportText()));

    // begin DB modifications
    final int numRows = reportDao.update(r, editor);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process report update");
    }

    // Update report people:
    if (r.getReportPeople() != null) {
      // Fetch the people associated with this report
      final List<ReportPerson> existingPeople =
          reportDao.getPeopleForReport(engine.getContext(), r.getUuid()).join();
      // Find any differences and fix them.
      for (ReportPerson rp : r.getReportPeople()) {
        Optional<ReportPerson> existingPersonOpt =
            existingPeople.stream().filter(el -> el.getUuid().equals(rp.getUuid())).findFirst();
        if (existingPersonOpt.isPresent()) {
          ReportPerson reportPerson = existingPersonOpt.get();
          if (reportPerson.isPrimary() != rp.isPrimary()
              || reportPerson.isAttendee() != rp.isAttendee()
              || reportPerson.isAuthor() != rp.isAuthor()
              || reportPerson.isInterlocutor() != rp.isInterlocutor() || !Objects
                  .equals(reportPerson.getReportPositionUuid(), rp.getReportPositionUuid())) {
            reportDao.updatePersonOnReport(rp, r);
          }
          existingPeople.remove(reportPerson);
        } else {
          reportDao.addPersonToReport(rp, r);
        }
      }
      // Any report people left in existingPeople needs to be removed.
      for (ReportPerson rp : existingPeople) {
        reportDao.removePersonFromReport(rp, r);
      }
    }

    // Update Tasks:
    if (r.getTasks() != null) {
      final List<Task> existingTasks =
          reportDao.getTasksForReport(engine.getContext(), r.getUuid()).join();
      Utils.addRemoveElementsByUuid(existingTasks, r.getTasks(),
          newTask -> reportDao.addTaskToReport(newTask, r),
          oldTask -> reportDao.removeTaskFromReport(DaoUtils.getUuid(oldTask), r));
    }

    // Update ReportCommunities:
    if (r.getReportCommunities() != null) {
      final List<AuthorizationGroup> existingCommunities =
          reportDao.getCommunitiesForReport(engine.getContext(), r.getUuid()).join();
      Utils.addRemoveElementsByUuid(existingCommunities, r.getReportCommunities(),
          newCommunity -> reportDao.addCommunityToReport(newCommunity, r),
          oldCommunity -> reportDao.removeCommunityFromReport(DaoUtils.getUuid(oldCommunity), r));
    }

    // Update Tenants:
    if (r.getTenants() != null) {
      final List<Tenant> existingTenants =
          tenantDao.getTenantsForReport(engine.getContext(), r.getUuid()).join();
      final List<Tenant> newTenants =
          Boolean.TRUE.equals(r.getAllTenants()) ? List.of() : r.getTenants();
      Utils.addRemoveElementsByUuid(existingTenants, newTenants,
          newTenant -> reportDao.addTenantToReport(newTenant, r),
          oldTenant -> reportDao.removeTenantFromReport(DaoUtils.getUuid(oldTenant), r));
    }

    // Update AuthorizedMembers:
    if (r.getAuthorizedMembers() != null) {
      logger.debug("Editing authorized members for {}", r);
      final List<GenericRelatedObject> existingAuthorizedMembers =
          existing.loadAuthorizedMembers(engine.getContext()).join();
      Utils.updateElementsByKey(existingAuthorizedMembers, r.getAuthorizedMembers(),
          GenericRelatedObject::getRelatedObjectUuid, newRelatedObject -> {
            final List<GenericRelatedObject> newRelatedObjects = List.of(newRelatedObject);
            // TP-33: sensitive information is shared only within the report's tenant
            assertAuthorizedMembersInTenant(existing.getOwnerTenantUuid(), newRelatedObjects);
            reportDao.insertReportAuthorizedMembers(DaoUtils.getUuid(r), newRelatedObjects);
          }, oldRelatedObject -> {
            final List<GenericRelatedObject> oldRelatedObjects = List.of(oldRelatedObject);
            reportDao.deleteReportAuthorizedMembers(DaoUtils.getUuid(r), oldRelatedObjects);
          }, null);
    }

    DaoUtils.saveCustomSensitiveInformation(editor, ReportDao.TABLE_NAME, r.getUuid(),
        r.customSensitiveInformationKey(), r.getCustomSensitiveInformation());

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(editor, ReportDao.TABLE_NAME, r);
    // Update any subscriptions
    reportDao.updateSubscriptions(r, auditTrailUuid, false);

    // Return the report in the response; used in autoSave by the client form
    return existing;
  }

  private void assertCanUpdateReport(Report report, Person editor, boolean isAuthor) {
    if (hasAdminPrivilegesForReport(editor, report)) {
      // Admins can do *anything*
      return;
    }
    final String permError = "You do not have permission to edit this report. ";
    switch (report.getState()) {
      case DRAFT, REJECTED, APPROVED, CANCELLED:
        // Must be an author
        if (!isAuthor) {
          throw new ResponseStatusException(HttpStatus.FORBIDDEN,
              permError + "Must be an author of this report.");
        }
        break;
      case PENDING_APPROVAL:
        // Must be an author or the approver
        final boolean canApprove = engine.canUserApproveStep(engine.getContext(), editor.getUuid(),
            report.getApprovalStepUuid(), report.getAdvisorOrgUuid()).join();
        if (!isAuthor && !canApprove) {
          throw new ResponseStatusException(HttpStatus.FORBIDDEN,
              permError + "Must be an author of this report or a current approver.");
        }
        break;
      case PUBLISHED:
        // Must be an admin
        AnetAuditLogger.log(AuditTrail.getInstance(Instant.now(), null,
            "attempt to edit published report, forbidden", null, editor, ReportDao.TABLE_NAME,
            report));
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Cannot edit a published report");
      default:
        throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Unknown report state");
    }
  }

  @GraphQLMutation(name = "submitReport")
  public int submitReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String uuid) {
    Person user = DaoUtils.getUserFromContext(context);
    final Report r = reportDao.getByUuid(uuid, user);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    logger.debug("Attempting to submit report {}, which has advisor org {} and primary advisor {}",
        r, r.getAdvisorOrg(), r.getPrimaryAdvisor());

    // TP-19: only a currently eligible author submits; administrator status alone does not suffice
    if (!isEligibleAuthor(r, user)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN,
          "Cannot submit report unless you are one of its authors and a member of its tenant");
    }

    if (r.getState() != ReportState.DRAFT && r.getState() != ReportState.REJECTED) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Cannot submit report unless it is either Draft or Rejected");
    }

    if (!Boolean.TRUE.equals(r.getAllTenants())
        && Utils.isEmptyOrNull(r.loadTenants(engine.getContext()).join())) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "You must share the report with at least one Tenant");
    }

    // Update advisor org
    setReportPrimaryAdvisorOrg(r, true);
    // Update interlocutor org
    setReportPrimaryInterlocutorOrg(r, true);

    if (r.getEngagementDate() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing engagement date");
    }

    final int numRows = reportDao.submit(r, user);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "No records updated");
    }

    // Log the change
    auditTrailDao.logUpdate(user, ReportDao.TABLE_NAME, r, "report has been submitted");
    // GraphQL mutations *have* to return something, we return the report
    return numRows;
  }

  static class ReportComment {
    public String uuid;
    public Comment comment;

    public ReportComment(String uuid, Comment comment) {
      this.uuid = uuid;
      this.comment = comment;
    }
  }

  @GraphQLMutation(name = "approveReport")
  public int approveReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String uuid,
      @GraphQLArgument(name = "comment") Comment comment) {
    Person approver = DaoUtils.getUserFromContext(context);
    ReportComment reportComment = new ReportComment(uuid, comment);
    final Report r = reportDao.getByUuid(reportComment.uuid, approver);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    final ApprovalStep step = r.loadApprovalStep(engine.getContext()).join();
    if (step == null) {
      logger.info("Report UUID {} does not currently need an approval", r.getUuid());
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "This report is not pending approval");
    }

    // Verify that this user can approve for this step.
    final boolean canApprove = hasAdminPrivilegesForReport(approver, r) || engine
        .canUserApproveStep(engine.getContext(), approver.getUuid(), step, r.getAdvisorOrgUuid())
        .join();
    if (!canApprove) {
      logger.info("User {} cannot approve report UUID {} for step UUID {}", approver, r.getUuid(),
          step.getUuid());
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "User cannot approve report");
    }

    final int numRows = reportDao.approve(r, approver, step);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process report approval");
    }

    // Add the comment
    final Comment comment1 = reportComment.comment;
    if (comment1 != null && comment1.getText() != null && !comment1.getText().trim().isEmpty()) {
      comment1.setReportUuid(r.getUuid());
      comment1.setAuthorUuid(approver.getUuid());
      commentDao.insert(comment1);
    }

    // Log the change
    final String auditTrailUuid =
        auditTrailDao.logUpdate(approver, ReportDao.TABLE_NAME, r, "report has been approved");
    // Update any subscriptions
    reportDao.updateSubscriptions(r, auditTrailUuid, false);

    // GraphQL mutations *have* to return something
    return numRows;
  }

  /**
   * Administrators (of either type) have full privileges on the reports owned by the tenant they
   * act for; sharing a report with a tenant does not give that tenant's administrators these
   * privileges (TP-04).
   */
  private static boolean hasAdminPrivilegesForReport(Person approver, Report r) {
    if (r == null || approver == null) {
      return false;
    }
    return AuthUtils.isAdminFor(approver, r.getOwnerTenantUuid());
  }

  @GraphQLMutation(name = "rejectReport")
  public int rejectReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String uuid,
      @GraphQLArgument(name = "comment") Comment reason) {
    Person approver = DaoUtils.getUserFromContext(context);
    ReportComment reportComment = new ReportComment(uuid, reason);
    final Report r = reportDao.getByUuid(reportComment.uuid, approver);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    ApprovalStep step = r.loadApprovalStep(engine.getContext()).join();
    // Report can be rejected when pending approval or by an admin when pending approval or in
    // approved state
    if (step == null
        && !((r.getState() == ReportState.APPROVED) && hasAdminPrivilegesForReport(approver, r))) {
      logger.info("Report UUID {} does not currently need an approval", r.getUuid());
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "This report is not pending approval");
    } else if (step != null) {
      // Verify that this user can reject for this step.
      final boolean canReject = hasAdminPrivilegesForReport(approver, r) || engine
          .canUserRejectStep(engine.getContext(), approver.getUuid(), step, r.getAdvisorOrgUuid())
          .join();
      if (!canReject) {
        logger.info("User {} cannot request changes to report UUID {} for step UUID {}", approver,
            r.getUuid(), step.getUuid());
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "User cannot request changes to report");
      }
    }

    // Write the rejection action
    final ReportAction rejection = new ReportAction();
    rejection.setReportUuid(r.getUuid());
    if (step != null) {
      // Step is null when an approved report is being rejected by an admin
      rejection.setStepUuid(step.getUuid());
    }
    rejection.setPersonUuid(approver.getUuid());
    rejection.setType(ActionType.REJECT);
    rejection.setPlanned(ApprovalStep.isPlanningStep(step) || r.isFutureEngagement());
    reportActionDao.insert(rejection);

    // Update the report
    r.setApprovalStep(null);
    r.setState(ReportState.REJECTED);
    // Clear release date
    r.setReleasedAt(null);
    final int numRows = reportDao.update(r, approver);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process report change request");
    }

    // Add the comment
    final Comment reason1 = reportComment.comment;
    reason1.setReportUuid(r.getUuid());
    reason1.setAuthorUuid(approver.getUuid());
    commentDao.insert(reason1);

    sendReportRejectEmail(r, approver, reason1);

    // Log the change
    auditTrailDao.logUpdate(approver, ReportDao.TABLE_NAME, r,
        "report changes have been requested");
    // GraphQL mutations *have* to return something
    return numRows;
  }

  private void sendReportRejectEmail(Report r, Person rejector, Comment rejectionComment) {
    ReportRejectionEmail action = new ReportRejectionEmail();
    action.setReport(r);
    action.setRejector(rejector);
    action.setComment(rejectionComment);
    reportDao.sendEmailToReportAuthors(rejector, action, r);
  }

  @GraphQLMutation(name = "publishReport")
  public int publishReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String uuid) {
    Person user = DaoUtils.getUserFromContext(context);
    final Report r = reportDao.getByUuid(uuid, user);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    logger.debug("Attempting to publish report {}, which has advisor org {} and primary advisor {}",
        r, r.getAdvisorOrg(), r.getPrimaryAdvisor());

    // Only admins may publish a report
    if (!hasAdminPrivilegesForReport(user, r)) {
      logger.info("User {} cannot publish report UUID {}", user, r.getUuid());
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot publish this report");
    }

    final int numRows = reportDao.publish(r, user);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process report publication");
    }

    // Log the change
    final String auditTrailUuid =
        auditTrailDao.logUpdate(user, ReportDao.TABLE_NAME, r, "report has been published");
    // Update any subscriptions
    reportDao.updateSubscriptions(r, auditTrailUuid, false);

    // GraphQL mutations *have* to return something
    return numRows;
  }

  @GraphQLMutation(name = "unpublishReport")
  public Integer unpublishReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String uuid) {
    // TODO: Do we need a reason here (like with rejectReport)?
    final Person unpublisher = DaoUtils.getUserFromContext(context);
    final Report r = reportDao.getByUuid(uuid, unpublisher);
    if (!hasAdminPrivilegesForReport(unpublisher, r)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, UNAUTH_MESSAGE);
    }
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }

    if (r.getState() != ReportState.PUBLISHED) {
      logger.info("Report UUID {} cannot be unpublished", r.getUuid());
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "This report is not published");
    }

    // Write the unpublish action
    final ReportAction unpublish = new ReportAction();
    unpublish.setReportUuid(r.getUuid());
    unpublish.setPersonUuid(unpublisher.getUuid());
    unpublish.setType(ActionType.UNPUBLISH);
    unpublish.setPlanned(r.isFutureEngagement());
    reportActionDao.insert(unpublish);

    // Update the report
    final int numRows = reportDao.updateToDraftState(r);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process report unpublication");
    }

    // TODO: Do we need to send email?
    // Log the change
    auditTrailDao.logUpdate(unpublisher, ReportDao.TABLE_NAME, r, "report has been unpublished");
    // GraphQL mutations *have* to return something
    return numRows;
  }

  @GraphQLMutation(name = "addComment")
  public Comment addComment(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String reportUuid,
      @GraphQLArgument(name = "comment") Comment comment) {
    Person author = DaoUtils.getUserFromContext(context);
    comment.setReportUuid(reportUuid);
    comment.setAuthorUuid(author.getUuid());
    comment = commentDao.insert(comment);
    if (comment == null) {
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
          "Couldn't process adding new comment");
    }
    final Report r = reportDao.getByUuid(reportUuid, author);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    sendNewCommentEmail(author, r, comment);
    // GraphQL mutations *have* to return something
    return comment;
  }

  private void sendNewCommentEmail(Person user, Report r, Comment comment) {
    NewReportCommentEmail action = new NewReportCommentEmail();
    action.setReport(r);
    action.setComment(comment);
    reportDao.sendEmailToReportAuthors(user, action, r);
  }

  @GraphQLMutation(name = "emailReport")
  public Integer emailReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String reportUuid,
      @GraphQLArgument(name = "email") AnetEmail email) {
    Person user = DaoUtils.getUserFromContext(context);
    final Report r = reportDao.getByUuid(reportUuid, user);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }

    ReportEmail action = new ReportEmail();
    action.setReport(Report.createWithUuid(reportUuid));
    action.setSender(user);
    action.setComment(email.getComment());
    email.setAction(action);
    email.setTenantUuid(user.getCurrentTenantUuid());
    AnetEmailWorker.sendEmailAsync(email);
    // GraphQL mutations *have* to return something, we return an integer
    return 1;
  }

  @GraphQLMutation(name = "deleteReport")
  public Integer deleteReport(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "uuid") String reportUuid) {
    Person user = DaoUtils.getUserFromContext(context);
    final Report report = reportDao.getByUuid(reportUuid, user);
    if (report == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }

    assertCanDeleteReport(report, user);

    final int numRows = reportDao.delete(reportUuid);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Couldn't process report delete");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logDelete(user, ReportDao.TABLE_NAME, report);
    // Update any subscriptions
    reportDao.updateSubscriptions(report, auditTrailUuid, true);

    return numRows;
  }

  private void assertCanDeleteReport(Report report, Person user) {
    if (hasAdminPrivilegesForReport(user, report)) {
      return;
    }

    if (report.getState() == ReportState.DRAFT || report.getState() == ReportState.REJECTED) {
      // only an author may delete these reports
      if (isEligibleAuthor(report, user)) {
        return;
      }
    }
    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "You cannot delete this report");
  }

  @GraphQLQuery(name = "reportList")
  public CompletableFuture<AnetBeanList<Report>> search(@GraphQLRootContext GraphQLContext context,
      @GraphQLEnvironment ResolutionEnvironment env,
      @GraphQLArgument(name = "query") ReportSearchQuery query) {
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    return reportDao.search(context, Utils.getSubFields(env), query);
  }

  @GraphQLMutation(name = "updateReportAssessments")
  public int updateReportAssessments(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "reportUuid") String reportUuid,
      @GraphQLArgument(name = "assessments") List<Assessment> assessments) {
    final Person user = DaoUtils.getUserFromContext(context);
    // Do some sanity checks
    final Report r = reportDao.getByUuid(reportUuid, user);
    if (r == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Report not found");
    }
    for (final Assessment assessment : assessments) {
      final List<GenericRelatedObject> assessmentRelatedObjects =
          assessment.getAssessmentRelatedObjects();
      if (assessmentRelatedObjects == null || assessmentRelatedObjects.size() != 2) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "Assessment must have two related objects");
      }
      // Check that assessment refers to this report and an attendee or task
      final GenericRelatedObject groReport;
      final GenericRelatedObject groPersonOrTask;
      if (ReportDao.TABLE_NAME.equals(assessmentRelatedObjects.get(0).getRelatedObjectType())) {
        groReport = assessmentRelatedObjects.get(0);
        groPersonOrTask = assessmentRelatedObjects.get(1);
      } else {
        groReport = assessmentRelatedObjects.get(1);
        groPersonOrTask = assessmentRelatedObjects.get(0);
      }
      if (!checkReportPersonOrTask(r, groReport, groPersonOrTask)) {
        throw new ResponseStatusException(HttpStatus.FORBIDDEN,
            "Assessment must link to report and person or task");
      }
      ResourceUtils.checkAndFixAssessment(assessment);
    }

    // Load the existing assessments
    final List<Assessment> existingAssessments = r.loadAssessments(engine.getContext()).join();

    // Process the assessments
    final String authorUuid = DaoUtils.getUuid(user);
    final Set<String> authorizationGroupUuids = DaoUtils.getAuthorizationGroupUuids(user);
    Utils.updateElementsByUuid(existingAssessments, assessments,
        // Create new assessments:
        newAssessment -> {
          checkAssessmentPermission(assessmentDao, user, authorizationGroupUuids, newAssessment,
              UpdateType.CREATE);
          newAssessment.setAuthorUuid(authorUuid);
          // TP-34: an instant assessment is owned by the report's tenant
          newAssessment.setOwnerTenantUuid(r.getOwnerTenantUuid());
          assessmentDao.insert(newAssessment);
        },
        // Delete old assessments:
        oldAssessment -> {
          final String oldAssessmentUuid = DaoUtils.getUuid(oldAssessment);
          final Assessment existingAssessment =
              Utils.getByUuid(existingAssessments, oldAssessmentUuid);
          checkAssessmentPermission(assessmentDao, user, authorizationGroupUuids,
              existingAssessment, UpdateType.DELETE);
          assessmentDao.delete(oldAssessmentUuid);
        },
        // Update existing assessments:
        updatedAssessment -> {
          final Assessment existingAssessment =
              Utils.getByUuid(existingAssessments, DaoUtils.getUuid(updatedAssessment));
          checkAssessmentPermission(assessmentDao, user, authorizationGroupUuids, updatedAssessment,
              UpdateType.UPDATE);
          if (!JsonUtils.equals(updatedAssessment.getAssessmentValues(),
              existingAssessment.getAssessmentValues())) {
            updatedAssessment.setAuthorUuid(authorUuid);
            assessmentDao.update(updatedAssessment);
          }
        });

    return assessments.size();
  }

  @GraphQLQuery(name = "engagementsBetweenCommunities")
  public List<EngagementInformation> getEngagementsBetweenCommunities(
      @GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "query") EngagementsBetweenCommunitiesSearchQuery query) {
    return reportDao.getEngagementsBetweenCommunities(DaoUtils.getPrincipalFromContext(context),
        query.getAdvisorAuthorizationGroupUuid(), query.getInterlocutorAuthorizationGroupUuid(),
        query.getPlannedEngagements());
  }

  private boolean checkReportPersonOrTask(Report r, GenericRelatedObject groReport,
      GenericRelatedObject groPersonOrTask) {
    // Check report
    if (!ReportDao.TABLE_NAME.equals(groReport.getRelatedObjectType())) {
      return false;
    }
    // Check report uuid
    if (!Objects.equals(DaoUtils.getUuid(r), groReport.getRelatedObjectUuid())) {
      return false;
    }
    // TODO: What about e.g. CANCELLED or PUBLISHED reports?
    // Check task uuid
    if (TaskDao.TABLE_NAME.equals(groPersonOrTask.getRelatedObjectType())) {
      return checkRelatedObject(
          r.loadTasks(ApplicationContextProvider.getEngine().getContext()).join(), groPersonOrTask);
    }
    // Check person uuid
    if (PersonDao.TABLE_NAME.equals(groPersonOrTask.getRelatedObjectType())) {
      return checkRelatedObject(
          r.loadReportPeople(ApplicationContextProvider.getEngine().getContext()).join(),
          groPersonOrTask);
    }
    return false;
  }

  private boolean checkRelatedObject(final List<? extends AbstractCustomizableAnetBean> beans,
      GenericRelatedObject gro) {
    if (beans == null) {
      return false;
    }
    return beans.stream().anyMatch(b -> Objects.equals(b.getUuid(), gro.getRelatedObjectUuid()));
  }

  private void checkAssessmentPermission(final AssessmentDao assessmentDao, final Person user,
      final Set<String> authorizationGroupUuids, final Assessment assessment,
      final UpdateType updateType) {
    if (!assessmentDao.hasAssessmentPermission(user, authorizationGroupUuids, assessment,
        updateType)) {
      // Don't provide too much information, just say it is "denied"
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Permission denied");
    }
  }

  /**
   * TP-14: an author may perform author-controlled operations only while they are a member of the
   * report's tenant; moving to another tenant keeps the attribution, not the permission.
   */
  private static boolean isEligibleAuthor(Report report, Person user) {
    return report.isAuthor(user) && isMemberOfReportTenant(user, report);
  }

  private static boolean isMemberOfReportTenant(Person person, Report report) {
    return person != null && Boolean.TRUE.equals(person.getUser())
        && report.getOwnerTenantUuid() != null
        && report.getOwnerTenantUuid().equals(person.getTenantUuid());
  }

  /**
   * TP-14: a newly designated author must be an ANET user who is a member of the report's tenant.
   * Authors already on the report keep their attribution.
   */
  private void assertNewAuthorsEligible(Report r, List<ReportPerson> existingAuthors) {
    if (r.getReportPeople() == null) {
      return;
    }
    final Set<String> existingAuthorUuids =
        existingAuthors.stream().map(ReportPerson::getUuid).collect(Collectors.toSet());
    for (final ReportPerson reportPerson : r.getReportPeople()) {
      if (reportPerson.isAuthor() && !existingAuthorUuids.contains(reportPerson.getUuid())) {
        final Person person = engine.getPersonDao().getByUuid(reportPerson.getUuid());
        if (!isMemberOfReportTenant(person, r)) {
          throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
              (person == null ? "Unknown person" : person.getName())
                  + " cannot be an author of this report: authors must be ANET users of the"
                  + " report's tenant");
        }
      }
    }
  }

  /**
   * TP-33: a report's sensitive information can be shared with communities, people, positions and
   * organizations (AB#1049), which must belong to the report's tenant.
   */
  private static void assertAuthorizedMembersInTenant(String reportTenantUuid,
      List<GenericRelatedObject> authorizedMembers) {
    if (authorizedMembers == null) {
      return;
    }
    for (final GenericRelatedObject member : authorizedMembers) {
      if (!AUTHORIZED_MEMBER_TYPES.contains(member.getRelatedObjectType())) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            TenantUtils.AUTHORIZED_MEMBER_OUTSIDE_TENANT);
      }
      TenantUtils.assertSameTenant(reportTenantUuid, member.getRelatedObjectType(),
          member.getRelatedObjectUuid(), TenantUtils.AUTHORIZED_MEMBER_OUTSIDE_TENANT);
    }
  }

  /**
   * TP-18: the primary advisor's recorded position for this report must be in an organization of
   * the report's tenant, as it selects the report's approval route.
   */
  private static void assertAdvisorOrgInReportTenant(Report r) {
    TenantUtils.assertSameTenant(r.getOwnerTenantUuid(), OrganizationDao.TABLE_NAME,
        r.getAdvisorOrgUuid(), TenantUtils.ADVISOR_OUTSIDE_TENANT);
  }

  private void setReportPrimaryAdvisorOrg(Report r, boolean isSubmit) {
    if (isSubmit) {
      final ReportPerson primaryAdvisor = r.loadPrimaryAdvisor(engine.getContext()).join();
      // When submitting we enforce the dictionary option
      final Boolean optionalPrimaryAdvisor =
          (Boolean) dict.getDictionaryEntry("fields.report.reportPeople.optionalPrimaryAdvisor");
      if (primaryAdvisor == null && !Boolean.TRUE.equals(optionalPrimaryAdvisor)) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "Report missing primary interlocutor");
      }
      if (primaryAdvisor != null && primaryAdvisor.getReportPositionUuid() != null) {
        // And we validate position with history and assign organization
        r.setAdvisorOrgUuid(validateReportPositionAndGetOrganization(primaryAdvisor, r));
      }
    } else {
      // Just update the advisor org, no validation
      final ReportPerson primaryAdvisor = findPrimaryAttendee(r, false);
      if (primaryAdvisor != null && primaryAdvisor.getReportPositionUuid() != null) {
        final Position primaryAdvisorPosition =
            positionDao.getByUuid(primaryAdvisor.getReportPositionUuid());
        logger.debug("Updating advisor org for report {} based on {} at date {}", r, primaryAdvisor,
            r.getEngagementDate());
        r.setAdvisorOrgUuid(primaryAdvisorPosition.getOrganizationUuid());
      }
    }
    assertAdvisorOrgInReportTenant(r);
  }

  private void setReportPrimaryInterlocutorOrg(Report r, boolean isSubmit) {
    if (isSubmit) {
      final ReportPerson primaryInterlocutor =
          r.loadPrimaryInterlocutor(engine.getContext()).join();
      // When submitting we enforce the dictionary option
      final Boolean optionalPrimaryInterlocutor =
          (Boolean) dict.getDictionaryEntry("fields.report.reportPeople.optionalPrimaryPrincipal");
      if (primaryInterlocutor == null && !Boolean.TRUE.equals(optionalPrimaryInterlocutor)) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "Report missing primary interlocutor");
      }
      if (primaryInterlocutor != null && primaryInterlocutor.getReportPositionUuid() != null) {
        // Validate position with history and assign organization
        r.setInterlocutorOrgUuid(validateReportPositionAndGetOrganization(primaryInterlocutor, r));
      }
    } else {
      // Update the interlocutor org
      final ReportPerson primaryInterlocutor = findPrimaryAttendee(r, true);
      if (primaryInterlocutor != null && primaryInterlocutor.getReportPositionUuid() != null) {
        final Position primaryAdvisorPosition =
            positionDao.getByUuid(primaryInterlocutor.getReportPositionUuid());
        logger.debug("Updating interlocutor org for report {} based on {} at date {}", r,
            primaryInterlocutor, r.getEngagementDate());
        r.setInterlocutorOrgUuid(primaryAdvisorPosition.getOrganizationUuid());
      }
    }
  }

  private ReportPerson findPrimaryAttendee(Report r, boolean isInterlocutor) {
    if (r.getReportPeople() == null) {
      return null;
    }
    return r.getReportPeople().stream()
        .filter(p -> p.isAttendee() && p.isPrimary() && p.isInterlocutor() == isInterlocutor)
        .findFirst().orElse(null);
  }

  private String validateReportPositionAndGetOrganization(ReportPerson reportPerson, Report r) {
    // Check history is consistent with engagement date
    final Optional<PersonPositionHistory> reportPosition =
        reportPerson
            .loadPreviousPositions(
                engine.getContext())
            .join().stream()
            .filter(historyEntry -> historyEntry.getPositionUuid()
                .equals(reportPerson.getReportPositionUuid())
                && !historyEntry.getStartTime().isAfter(r.getEngagementDate())
                && (historyEntry.getEndTime() == null
                    || !historyEntry.getEndTime().isBefore(r.getEngagementDate())))
            .findFirst();
    if (reportPosition.isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Report position is not consistent with person history");
    }
    return reportPosition.get().loadPosition(engine.getContext()).join().getOrganizationUuid();
  }
}
