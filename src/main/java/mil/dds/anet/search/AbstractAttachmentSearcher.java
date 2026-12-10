package mil.dds.anet.search;

import java.security.Principal;
import mil.dds.anet.beans.Attachment;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.WithStatus;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.AttachmentSearchQuery;
import mil.dds.anet.beans.search.ISearchQuery;
import mil.dds.anet.database.AttachmentDao;
import mil.dds.anet.database.DatabaseHandler;
import mil.dds.anet.database.mappers.AttachmentMapper;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.TenantUtils;
import org.jdbi.v3.core.Handle;
import org.springframework.transaction.annotation.Transactional;

public abstract class AbstractAttachmentSearcher
    extends AbstractSearcher<Attachment, AttachmentSearchQuery> implements IAttachmentSearcher {

  protected AbstractAttachmentSearcher(DatabaseHandler databaseHandler,
      AbstractSearchQueryBuilder<Attachment, AttachmentSearchQuery> qb) {
    super(databaseHandler, qb);
  }

  @Transactional
  @Override
  public AnetBeanList<Attachment> runSearch(AttachmentSearchQuery query) {
    final Handle handle = getDbHandle();
    try {
      buildQuery(query);
      return qb.buildAndRun(handle, query, new AttachmentMapper());
    } finally {
      closeDbHandle(handle);
    }
  }

  /**
   * TP-20: only attachments the searcher can access are found: those of their acting tenant, public
   * ones, and those linked to a record they can read (of those, only reports restrict reading).
   */
  private void addTenantClause(AttachmentSearchQuery query) {
    final Principal principal = query.getPrincipal();
    if (principal instanceof Person user && Person.isSystemUser(user)) {
      return;
    }
    final StringBuilder clause = new StringBuilder("(attachments.\"isPublic\" IS TRUE");
    final String actingTenantUuid = TenantUtils.findActingTenantUuid(principal);
    if (actingTenantUuid != null) {
      clause.append(" OR attachments.\"ownerTenantUuid\" = :actingTenantUuid");
      qb.addSqlArg("actingTenantUuid", actingTenantUuid);
    }
    clause.append(" OR EXISTS (SELECT 1 FROM \"attachmentRelatedObjects\" taro"
        + " WHERE taro.\"attachmentUuid\" = attachments.uuid"
        + " AND (taro.\"relatedObjectType\" <> 'reports' OR EXISTS (SELECT 1 FROM reports tr"
        + " WHERE tr.uuid = taro.\"relatedObjectUuid\" AND "
        + DaoUtils.getReportsWhereClause(principal, "tr") + "))))");
    qb.addWhereClause(clause.toString());
    qb.addSqlArgs(DaoUtils.getReportsParamsMap(principal));
  }

  @Override
  protected void buildQuery(AttachmentSearchQuery query) {
    qb.addSelectClause(AttachmentDao.ATTACHMENT_FIELDS);
    qb.addFromClause("attachments");
    addTenantClause(query);
    if (WithStatus.Status.INACTIVE.equals(query.getStatus())) {
      // Should never match
      qb.addWhereClause("FALSE");
    }

    if (query.getUser() != null && query.getSubscribed()) {
      // Should never match
      qb.addWhereClause("FALSE");
    }

    if (query.getEmailNetwork() != null) {
      // Should never match
      qb.addWhereClause("FALSE");
    }

    qb.addStringEqualsClause("mimeType", "attachments.\"mimeType\"", query.getMimeType());

    if (query.getClassification() != null) {
      if ("".equals(query.getClassification())) {
        qb.addIsNullOrEmptyClause("attachments.classification");
      } else {
        qb.addStringEqualsClause("classification", "attachments.classification",
            query.getClassification());
      }
    }

    qb.addStringEqualsClause("authorUuid", "attachments.\"authorUuid\"", query.getAuthorUuid());

    if (query.getRelatedObjectUuid() != null) {
      // Search for attachments related to a given object
      qb.addWhereClause("attachments.uuid IN"
          + " (SELECT aro.\"attachmentUuid\" FROM \"attachmentRelatedObjects\" aro"
          + " WHERE aro.\"relatedObjectUuid\" = :relatedObjectUuid)");
      qb.addSqlArg("relatedObjectUuid", query.getRelatedObjectUuid());
    }

    if (hasTextQuery(query)) {
      addTextQuery(query);
    }

    addOrderByClauses(qb, query);
  }

  protected void addOrderByClauses(AbstractSearchQueryBuilder<?, ?> qb,
      AttachmentSearchQuery query) {
    switch (query.getSortBy()) {
      case CREATED_AT:
        qb.addAllOrderByClauses(getOrderBy(query.getSortOrder(), "attachments_createdAt"));
        break;
      default:
        qb.addAllOrderByClauses(getOrderBy(query.getSortOrder(), "attachments_fileName"));
        break;
    }
    qb.addAllOrderByClauses(getOrderBy(ISearchQuery.SortOrder.ASC, "attachments_uuid"));
  }
}
