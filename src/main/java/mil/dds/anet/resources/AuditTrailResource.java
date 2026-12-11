package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.List;
import mil.dds.anet.beans.AuditTrail;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.AuditTrailSearchQuery;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.ReportDao;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.Utils;
import org.springframework.stereotype.Component;

@Component
public class AuditTrailResource {

  private final AuditTrailDao dao;
  private final ReportDao reportDao;

  public AuditTrailResource(AuditTrailDao dao, ReportDao reportDao) {
    this.dao = dao;
    this.reportDao = reportDao;
  }

  @GraphQLQuery(name = "auditTrailList")
  public AnetBeanList<AuditTrail> search(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "query") AuditTrailSearchQuery query) {
    final Person user = DaoUtils.getUserFromContext(context);
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    if (!canReadEntity(user, query.getRelatedObjectUuid())) {
      return new AnetBeanList<>(query.getPageNum(), query.getPageSize(), List.of());
    }
    return dao.search(query);
  }

  /**
   * The history of an entity may only be read by those who can read the entity itself; of the
   * entities with history, only reports restrict who can read them.
   */
  private boolean canReadEntity(Person user, String relatedObjectUuid) {
    if (Utils.isEmptyOrNull(relatedObjectUuid) || AuthUtils.isPlatformAdmin(user)) {
      return true;
    }
    return reportDao.getByUuid(relatedObjectUuid, Person.SYSTEM_USER) == null
        || reportDao.getByUuid(relatedObjectUuid, user) != null;
  }

}
