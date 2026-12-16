package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.List;
import mil.dds.anet.AnetObjectEngine;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.Person;
import mil.dds.anet.database.ApprovalStepDao;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.LocationDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.database.TaskDao;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.AbstractAnetBean;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class ApprovalStepResource {

  private final AnetObjectEngine engine;
  private final AuditTrailDao auditTrailDao;
  private final ApprovalStepDao dao;

  public ApprovalStepResource(AnetObjectEngine anetObjectEngine, AuditTrailDao auditTrailDao,
      ApprovalStepDao dao) {
    this.engine = anetObjectEngine;
    this.auditTrailDao = auditTrailDao;
    this.dao = dao;
  }

  @GraphQLQuery(name = "approvalStepInUse")
  public boolean isApprovalStepInUse(@GraphQLArgument(name = "uuid") String uuid) {
    return dao.isStepInUse(uuid);
  }

  /**
   * TP-16: an administrator sets the approval workflows of the tenant they act for on an
   * organization, objective or location, also when another tenant owns it. Nothing else on that
   * record changes, nor do the workflows of other tenants. A workflow that is not given stays as it
   * is.
   */
  @GraphQLMutation(name = "updateApprovalSteps")
  public Integer updateApprovalSteps(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "relatedObjectType") String relatedObjectType,
      @GraphQLArgument(name = "relatedObjectUuid") String relatedObjectUuid,
      @GraphQLArgument(name = "planningApprovalSteps") List<ApprovalStep> planningApprovalSteps,
      @GraphQLArgument(name = "approvalSteps") List<ApprovalStep> approvalSteps) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertAdministrator(user);
    final String tenantUuid = TenantUtils.getActingTenantUuid(user);
    final AbstractAnetBean relatedObject = getRelatedObject(relatedObjectType, relatedObjectUuid);
    TenantUtils.assertApproversInTenant(tenantUuid, planningApprovalSteps);
    TenantUtils.assertApproversInTenant(tenantUuid, approvalSteps);

    Utils.updateApprovalSteps(relatedObjectUuid, tenantUuid, planningApprovalSteps, approvalSteps);

    auditTrailDao.logUpdateForTenant(user, tenantUuid, relatedObjectType, relatedObject,
        "approval rules have been changed", null);
    return 1;
  }

  private AbstractAnetBean getRelatedObject(String relatedObjectType, String relatedObjectUuid) {
    final AbstractAnetBean relatedObject =
        switch (relatedObjectType == null ? "" : relatedObjectType) {
          case OrganizationDao.TABLE_NAME ->
            engine.getOrganizationDao().getByUuid(relatedObjectUuid);
          case TaskDao.TABLE_NAME -> engine.getTaskDao().getByUuid(relatedObjectUuid);
          case LocationDao.TABLE_NAME -> engine.getLocationDao().getByUuid(relatedObjectUuid);
          default -> throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
              "Approval rules can only be set on organizations, objectives and locations");
        };
    if (relatedObject == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Record not found");
    }
    return relatedObject;
  }

}
