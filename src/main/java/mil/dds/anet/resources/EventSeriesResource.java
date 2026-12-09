package mil.dds.anet.resources;

import graphql.GraphQLContext;
import io.leangen.graphql.annotations.GraphQLArgument;
import io.leangen.graphql.annotations.GraphQLMutation;
import io.leangen.graphql.annotations.GraphQLQuery;
import io.leangen.graphql.annotations.GraphQLRootContext;
import java.util.Objects;
import mil.dds.anet.beans.EventSeries;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.EventSeriesSearchQuery;
import mil.dds.anet.config.ApplicationContextProvider;
import mil.dds.anet.database.AuditTrailDao;
import mil.dds.anet.database.EventSeriesDao;
import mil.dds.anet.database.OrganizationDao;
import mil.dds.anet.utils.AuthUtils;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.TenantUtils;
import mil.dds.anet.utils.Utils;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
public class EventSeriesResource {

  private final AuditTrailDao auditTrailDao;
  private final EventSeriesDao dao;

  public EventSeriesResource(AuditTrailDao auditTrailDao, EventSeriesDao dao) {
    this.auditTrailDao = auditTrailDao;
    this.dao = dao;
  }

  public static boolean hasPermission(final Person user, final String eventSeriesUuid) {
    return hasPermission(user,
        ApplicationContextProvider.getEngine().getEventSeriesDao().getByUuid(eventSeriesUuid));
  }

  public static boolean hasPermission(final Person user, final EventSeries eventSeries) {
    // Only within the owning tenant (TP-04); without an owner it is new, and will be owned by the
    // acting tenant
    final String ownerTenantUuid = eventSeries.getOwnerTenantUuid();
    if (ownerTenantUuid != null && !AuthUtils.isInActingTenant(user, ownerTenantUuid)) {
      return false;
    }
    return AuthUtils.isTenantAdmin(user)
        || AuthUtils.canAdministrateOrg(user, eventSeries.getAdminOrgUuid());
  }

  public void assertPermission(final Person user, final EventSeries eventSeries) {
    if (!hasPermission(user, eventSeries)) {
      throw new ResponseStatusException(HttpStatus.FORBIDDEN, AuthUtils.UNAUTH_MESSAGE);
    }
  }

  @GraphQLQuery(name = "eventSeries")
  public EventSeries getByUuid(@GraphQLArgument(name = "uuid") String uuid) {
    final EventSeries es = dao.getByUuid(uuid);
    if (es == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Event series not found");
    }
    return es;
  }

  @GraphQLQuery(name = "eventSeriesList")
  public AnetBeanList<EventSeries> search(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "query") EventSeriesSearchQuery query) {
    query.setPrincipal(DaoUtils.getPrincipalFromContext(context));
    return dao.search(query);
  }

  @GraphQLMutation(name = "createEventSeries")
  public EventSeries createEventSeries(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "eventSeries") EventSeries eventSeries) {
    final Person user = DaoUtils.getUserFromContext(context);
    validateEventSeries(user, eventSeries);

    eventSeries.setDescription(Utils.isEmptyHtml(eventSeries.getDescription()) ? null
        : Utils.sanitizeHtml(eventSeries.getDescription()));

    eventSeries.setOwnerTenantUuid(TenantUtils.getActingTenantUuid(context));
    // TP-30: the administrative organization grants edit rights, so it must be the owner's
    TenantUtils.assertSameTenant(eventSeries.getOwnerTenantUuid(), OrganizationDao.TABLE_NAME,
        eventSeries.getAdminOrgUuid(), TenantUtils.ADMIN_ORG_OUTSIDE_TENANT);
    final EventSeries created = dao.insert(eventSeries);

    // Log the change
    auditTrailDao.logCreate(user, EventSeriesDao.TABLE_NAME, created);
    return created;
  }

  @GraphQLMutation(name = "updateEventSeries")
  public Integer updateEventSeries(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "eventSeries") EventSeries eventSeries,
      @GraphQLArgument(name = "force", defaultValue = "false") boolean force) {
    final Person user = DaoUtils.getUserFromContext(context);
    final EventSeries existing = dao.getByUuid(eventSeries.getUuid());
    assertPermission(user, existing);
    DaoUtils.assertObjectIsFresh(eventSeries, existing, force);
    // TP-30: the administrative organization grants edit rights, so it must be the owner's
    TenantUtils.assertSameTenant(existing.getOwnerTenantUuid(), OrganizationDao.TABLE_NAME,
        eventSeries.getAdminOrgUuid(), TenantUtils.ADMIN_ORG_OUTSIDE_TENANT);

    validateEventSeries(user, eventSeries);

    eventSeries.setDescription(Utils.isEmptyHtml(eventSeries.getDescription()) ? null
        : Utils.sanitizeHtml(eventSeries.getDescription()));

    final int numRows = dao.update(eventSeries);
    if (numRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process event series update");
    }

    // Log the change
    final String auditTrailUuid =
        auditTrailDao.logUpdate(user, EventSeriesDao.TABLE_NAME, eventSeries);
    // Update any subscriptions
    dao.updateSubscriptions(eventSeries, auditTrailUuid, false);

    // GraphQL mutations *have* to return something, so we return the number of updated rows
    return numRows;
  }

  private void validateEventSeries(final Person user, final EventSeries eventSeries) {
    if (eventSeries.getStatus() == null) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Event series status must not be empty");
    }
    if (eventSeries.getName() == null || eventSeries.getName().trim().isEmpty()) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Event Series name must not be empty");
    }
    assertPermission(user, eventSeries);
  }

  @GraphQLMutation(name = "mergeEventSeries")
  public Integer mergeEventSeries(@GraphQLRootContext GraphQLContext context,
      @GraphQLArgument(name = "loserUuid") String loserUuid,
      @GraphQLArgument(name = "winnerEventSeries") EventSeries winnerEventSeries) {
    final Person user = DaoUtils.getUserFromContext(context);
    AuthUtils.assertTenantAdministrator(user);

    final var loserEventSeries = dao.getByUuid(loserUuid);
    final var existingWinnerEventSeries = dao.getByUuid(DaoUtils.getUuid(winnerEventSeries));
    // TP-39: only event series of the same tenant can be merged
    TenantUtils.assertSameOwner(existingWinnerEventSeries, loserEventSeries);
    // TP-04: owned by the tenant the administrator acts for
    AuthUtils.assertTenantAdministratorForAll(user, loserEventSeries, existingWinnerEventSeries);
    // TP-30: the administrative organization grants edit rights, so it must be the owner's
    TenantUtils.assertSameTenant(existingWinnerEventSeries.getOwnerTenantUuid(),
        OrganizationDao.TABLE_NAME, winnerEventSeries.getAdminOrgUuid(),
        TenantUtils.ADMIN_ORG_OUTSIDE_TENANT);
    checkWhetherEventSeriesAreMergeable(winnerEventSeries, loserEventSeries);
    final var numberOfAffectedRows = dao.mergeEventSeries(loserEventSeries, winnerEventSeries);
    if (numberOfAffectedRows == 0) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND,
          "Couldn't process merge operation, error occurred while updating merged event series relation information.");
    }

    // Log the change
    final String auditTrailUuid = auditTrailDao.logUpdate(user, EventSeriesDao.TABLE_NAME,
        winnerEventSeries, "an event series has been merged into it", Utils.getElementDetails(
            "merged event series: ", EventSeriesDao.TABLE_NAME, loserEventSeries.getUuid()));
    // Update any subscriptions
    dao.updateSubscriptions(winnerEventSeries, auditTrailUuid, false);

    return numberOfAffectedRows;
  }

  private void checkWhetherEventSeriesAreMergeable(final EventSeries winnerEventSeries,
      final EventSeries loserEventSeries) {
    if (Objects.equals(DaoUtils.getUuid(loserEventSeries), DaoUtils.getUuid(winnerEventSeries))) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
          "Cannot merge identical event series.");
    }
  }

}
