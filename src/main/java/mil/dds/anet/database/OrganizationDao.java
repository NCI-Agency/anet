package mil.dds.anet.database;

import graphql.GraphQLContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import mil.dds.anet.beans.ApprovalStep;
import mil.dds.anet.beans.AttachmentDetachment;
import mil.dds.anet.beans.EntityAvatar;
import mil.dds.anet.beans.MergedEntity;
import mil.dds.anet.beans.Organization;
import mil.dds.anet.beans.OrganizationTransferPreview;
import mil.dds.anet.beans.Person;
import mil.dds.anet.beans.Position;
import mil.dds.anet.beans.lists.AnetBeanList;
import mil.dds.anet.beans.search.OrganizationSearchQuery;
import mil.dds.anet.database.mappers.OrganizationMapper;
import mil.dds.anet.database.mappers.PositionMapper;
import mil.dds.anet.search.pg.PostgresqlOrganizationSearcher;
import mil.dds.anet.utils.DaoUtils;
import mil.dds.anet.utils.FkDataLoaderKey;
import mil.dds.anet.utils.SqDataLoaderKey;
import mil.dds.anet.utils.Utils;
import mil.dds.anet.views.ForeignKeyByDateFetcher;
import mil.dds.anet.views.ForeignKeyFetcher;
import mil.dds.anet.views.SearchQueryFetcher;
import org.apache.commons.lang3.tuple.ImmutablePair;
import org.jdbi.v3.core.Handle;
import org.jdbi.v3.sqlobject.customizer.Bind;
import org.jdbi.v3.sqlobject.customizer.BindBean;
import org.jdbi.v3.sqlobject.statement.SqlBatch;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Component
public class OrganizationDao
    extends AnetSubscribableObjectDao<Organization, OrganizationSearchQuery> {

  private static final String[] fields = {"uuid", "shortName", "longName", "status",
      "identificationCode", "profile", "app6context", "app6standardIdentity", "app6symbolSet",
      "app6hq", "app6amplifier", "app6entity", "app6entityType", "app6entitySubtype",
      "app6sectorOneModifier", "app6sectorTwoModifier", "createdAt", "updatedAt", "parentOrgUuid",
      "locationUuid", "customFields", "ownerTenantUuid"};
  public static final String TABLE_NAME = "organizations";
  public static final String ORGANIZATION_FIELDS =
      DaoUtils.buildFieldAliases(TABLE_NAME, fields, true);

  private final AdminDao adminDao;
  private final EmailAddressDao emailAddressDao;

  public OrganizationDao(DatabaseHandler databaseHandler, AdminDao adminDao,
      EmailAddressDao emailAddressDao) {
    super(databaseHandler);
    this.adminDao = adminDao;
    this.emailAddressDao = emailAddressDao;
  }

  @Override
  public Organization getByUuid(String uuid) {
    return getByIds(Arrays.asList(uuid)).get(0);
  }

  class SelfIdBatcher extends IdBatcher<Organization> {
    private static final String SQL = "/* batch.getOrgsByUuids */ SELECT " + ORGANIZATION_FIELDS
        + " from organizations where uuid IN ( <uuids> )";

    public SelfIdBatcher() {
      super(OrganizationDao.this.databaseHandler, SQL, "uuids", new OrganizationMapper());
    }
  }

  @Override
  public List<Organization> getByIds(List<String> uuids) {
    return new SelfIdBatcher().getByIds(uuids);
  }


  class OrganizationSearchBatcher
      extends SearchQueryBatcher<Organization, OrganizationSearchQuery> {
    public OrganizationSearchBatcher() {
      super(OrganizationDao.this);
    }
  }

  public List<List<Organization>> getOrganizationsBySearch(
      List<ImmutablePair<String, OrganizationSearchQuery>> foreignKeys) {
    return new OrganizationSearchBatcher().getByForeignKeys(foreignKeys);
  }

  public CompletableFuture<List<Organization>> getOrganizationsBySearch(GraphQLContext context,
      String uuid, OrganizationSearchQuery query) {
    return new SearchQueryFetcher<Organization, OrganizationSearchQuery>().load(context,
        SqDataLoaderKey.ORGANIZATIONS_SEARCH, new ImmutablePair<>(uuid, query));
  }

  class AdministratingPositionsBatcher extends ForeignKeyBatcher<Position> {
    private static final String SQL =
        "/* batch.getAdministratingPositionsForOrganization */ SELECT \"organizationAdministrativePositions\".\"organizationUuid\", "
            + PositionDao.POSITION_FIELDS + " FROM \"organizationAdministrativePositions\" "
            + "INNER JOIN positions on positions.uuid = \"organizationAdministrativePositions\".\"positionUuid\" "
            + "WHERE \"organizationAdministrativePositions\".\"organizationUuid\" IN ( <foreignKeys> ) ";

    public AdministratingPositionsBatcher() {
      super(OrganizationDao.this.databaseHandler, SQL, "foreignKeys", new PositionMapper(),
          "organizationUuid");
    }
  }

  public List<List<Position>> getAdministratingPositions(List<String> foreignKeys) {
    return new AdministratingPositionsBatcher().getByForeignKeys(foreignKeys);
  }

  @Override
  public Organization insertInternal(Organization org) {
    final Handle handle = getDbHandle();
    try {
      handle.createUpdate(
          "/* insertOrg */ INSERT INTO organizations (uuid, \"ownerTenantUuid\", \"shortName\", \"longName\", status, "
              + "\"identificationCode\", profile, app6context, \"app6standardIdentity\", "
              + "\"app6symbolSet\", app6hq, app6amplifier, app6entity, \"app6entityType\", "
              + "\"app6entitySubtype\", \"app6sectorOneModifier\", \"app6sectorTwoModifier\", "
              + "\"createdAt\", \"updatedAt\", \"parentOrgUuid\", \"locationUuid\", "
              + "\"customFields\") "
              + "VALUES (:uuid, :ownerTenantUuid, :shortName, :longName, :status, :identificationCode, :profile, "
              + ":app6context, :app6standardIdentity, :app6symbolSet, :app6hq, :app6amplifier, "
              + ":app6entity, :app6entityType, :app6entitySubtype, :app6sectorOneModifier, "
              + ":app6sectorTwoModifier, :createdAt, :updatedAt, :parentOrgUuid, "
              + ":locationUuid, :customFields)")
          .bindBean(org).bind("createdAt", DaoUtils.asLocalDateTime(org.getCreatedAt()))
          .bind("updatedAt", DaoUtils.asLocalDateTime(org.getUpdatedAt()))
          .bind("status", DaoUtils.getEnumId(org.getStatus()))
          .bind("parentOrgUuid", DaoUtils.getUuid(org.getParentOrg()))
          .bind("locationUuid", DaoUtils.getUuid(org.getLocation())).execute();
      final OrganizationBatch ob = handle.attach(OrganizationBatch.class);
      if (org.getAdministratingPositions() != null) {
        ob.insertOrganizationAdministratingPositions(org.getUuid(),
            org.getAdministratingPositions());
      }
      return org;
    } finally {
      closeDbHandle(handle);
    }
  }

  public interface OrganizationBatch {
    @SqlBatch("INSERT INTO \"organizationAdministrativePositions\" (\"organizationUuid\", \"positionUuid\") VALUES (:organizationUuid, :uuid)")
    void insertOrganizationAdministratingPositions(
        @Bind("organizationUuid") String organizationUuid,
        @BindBean List<Position> administratingPositions);
  }

  @Override
  public int updateInternal(Organization org) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate("/* updateOrg */ UPDATE organizations "
          + "SET \"shortName\" = :shortName, \"longName\" = :longName, status = :status, "
          + "\"identificationCode\" = :identificationCode, profile = :profile, "
          + "app6context = :app6context, \"app6standardIdentity\" = :app6standardIdentity, "
          + "\"app6symbolSet\" = :app6symbolSet, app6hq = :app6hq, app6amplifier = :app6amplifier, "
          + "app6entity = :app6entity, \"app6entityType\" = :app6entityType, "
          + "\"app6entitySubtype\" = :app6entitySubtype, \"app6sectorOneModifier\" = :app6sectorOneModifier, "
          + "\"app6sectorTwoModifier\" = :app6sectorTwoModifier, " + "\"updatedAt\" = :updatedAt, "
          + "\"parentOrgUuid\" = :parentOrgUuid, \"locationUuid\" = :locationUuid, \"customFields\" = :customFields "
          + "WHERE uuid = :uuid").bindBean(org)
          .bind("updatedAt", DaoUtils.asLocalDateTime(org.getUpdatedAt()))
          .bind("status", DaoUtils.getEnumId(org.getStatus()))
          .bind("parentOrgUuid", DaoUtils.getUuid(org.getParentOrg()))
          .bind("locationUuid", DaoUtils.getUuid(org.getLocation())).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int addPositionToOrganization(Position p, Organization o) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate(
          "/* addPositionToOrganization */ INSERT INTO \"organizationAdministrativePositions\" (\"organizationUuid\", \"positionUuid\") "
              + "VALUES (:organizationUuid, :positionUuid)")
          .bind("organizationUuid", o.getUuid()).bind("positionUuid", p.getUuid()).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  @Transactional
  public int removePositionFromOrganization(String positionUuid, Organization o) {
    final Handle handle = getDbHandle();
    try {
      return handle.createUpdate(
          "/* removePositionFromOrganization*/ DELETE FROM \"organizationAdministrativePositions\" "
              + "WHERE \"organizationUuid\" = :organizationUuid AND \"positionUuid\" = :positionUuid")
          .bind("organizationUuid", o.getUuid()).bind("positionUuid", positionUuid).execute();
    } finally {
      closeDbHandle(handle);
    }
  }

  public CompletableFuture<List<Position>> getAdministratingPositionsForOrganization(
      GraphQLContext context, String organizationUuid) {
    return new ForeignKeyFetcher<Position>().load(context,
        FkDataLoaderKey.ORGANIZATION_ADMINISTRATIVE_POSITIONS, organizationUuid);
  }

  @Override
  public AnetBeanList<Organization> search(OrganizationSearchQuery query) {
    return new PostgresqlOrganizationSearcher(databaseHandler).runSearch(query);
  }

  @Override
  public SubscriptionUpdateGroup getSubscriptionUpdate(Organization obj, String auditTrailUuid,
      boolean isDelete) {
    return getCommonSubscriptionUpdate(obj, TABLE_NAME, auditTrailUuid, "organizations.uuid",
        isDelete);
  }

  /** TP-40: what a merge redirects or removes, and whose owners it must not change. */
  private static final List<ForeignReference> MERGE_REFERENCES = List.of(
      ForeignReference.owned("organizations", "organizations", "parentOrgUuid"),
      ForeignReference.linked("tasks", "taskTaskedOrganizations", "taskUuid", "organizationUuid",
          "tasks"),
      ForeignReference.owned("reports", "reports", "advisorOrganizationUuid"),
      ForeignReference.owned("reports", "reports", "interlocutorOrganizationUuid"),
      ForeignReference.REPORT_AUTHORIZED_MEMBERS, ForeignReference.RELATED_ASSESSMENTS,
      ForeignReference.RELATED_NOTES, ForeignReference.RELATED_ATTACHMENTS,
      ForeignReference.RELATED_COMMUNITIES,
      ForeignReference.linked("events", "eventOrganizations", "eventUuid", "organizationUuid",
          "events"),
      ForeignReference.linked("events", "eventHostRelatedObjects", "eventUuid", "relatedObjectUuid",
          "events"),
      ForeignReference.owned("events", "events", "ownerOrgUuid"),
      ForeignReference.owned("events", "events", "adminOrgUuid"),
      ForeignReference.linked("event series", "eventSeriesHostRelatedObjects", "eventSeriesUuid",
          "relatedObjectUuid", "eventSeries"),
      ForeignReference.owned("event series", "eventSeries", "ownerOrgUuid"),
      ForeignReference.owned("event series", "eventSeries", "adminOrgUuid"));

  @Transactional
  public int mergeOrganizations(final Organization loserOrganization,
      final Organization winnerOrganization) {
    assertNoForeignReferences(OrganizationDao.TABLE_NAME, loserOrganization.getUuid(),
        MERGE_REFERENCES);
    final Handle handle = getDbHandle();
    try {
      final var loserOrganizationUuid = loserOrganization.getUuid();
      final var winnerOrganizationUuid = winnerOrganization.getUuid();
      final var existingLoserOrg = getByUuid(loserOrganizationUuid);
      final var existingWinnerOrg = getByUuid(winnerOrganizationUuid);
      final var context = engine().getContext();

      // Clear loser's identificationCode to prevent update conflicts (identificationCode must be
      // unique)
      handle
          .createUpdate("/* clearOrganizationIdentificationCode */ UPDATE organizations"
              + " SET \"identificationCode\" = NULL WHERE uuid = :loserOrganizationUuid")
          .bind("loserOrganizationUuid", loserOrganizationUuid).execute();

      // Update the winner's fields
      update(winnerOrganization);

      // Update approvalSteps (note that this may fail if reports are currently pending at one of
      // the approvalSteps that are going to be deleted):
      // - delete approvalSteps of loser
      final List<ApprovalStep> existingLoserPlanningApprovalSteps =
          existingLoserOrg.loadPlanningApprovalSteps(context).join();
      final List<ApprovalStep> existingLoserApprovalSteps =
          existingLoserOrg.loadApprovalSteps(context).join();
      Utils.updateApprovalSteps(loserOrganization, List.of(), existingLoserPlanningApprovalSteps,
          List.of(), existingLoserApprovalSteps);
      // - update approvalSteps of winner
      final List<ApprovalStep> existingWinnerPlanningApprovalSteps =
          existingWinnerOrg.loadPlanningApprovalSteps(context).join();
      final List<ApprovalStep> existingWinnerApprovalSteps =
          existingWinnerOrg.loadApprovalSteps(context).join();
      Utils.updateApprovalSteps(winnerOrganization, winnerOrganization.getPlanningApprovalSteps(),
          existingWinnerPlanningApprovalSteps, winnerOrganization.getApprovalSteps(),
          existingWinnerApprovalSteps);

      // Assign tasks to the winner
      updateM2mForMerge("taskTaskedOrganizations", "taskUuid", "organizationUuid",
          winnerOrganizationUuid, loserOrganizationUuid);
      // Move positions to the winner
      updateForMerge(PositionDao.TABLE_NAME, "organizationUuid", winnerOrganizationUuid,
          loserOrganizationUuid);
      // Move authorizationGroups to the winner
      updateM2mForMerge("authorizationGroupRelatedObjects", "authorizationGroupUuid",
          "relatedObjectUuid", winnerOrganizationUuid, loserOrganizationUuid);
      // Update parentOrg (of all sub-organizations) to the winner
      updateForMerge(OrganizationDao.TABLE_NAME, "parentOrgUuid", winnerOrganizationUuid,
          loserOrganizationUuid);
      // Update advisorOrganization of reports to the winner
      updateForMerge(ReportDao.TABLE_NAME, "advisorOrganizationUuid", winnerOrganizationUuid,
          loserOrganizationUuid);
      // Update interlocutorOrganization of reports to the winner
      updateForMerge(ReportDao.TABLE_NAME, "interlocutorOrganizationUuid", winnerOrganizationUuid,
          loserOrganizationUuid);
      // Move assessments to the winner
      updateM2mForMerge("assessmentRelatedObjects", "assessmentUuid", "relatedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);
      // Move notes to the winner
      updateM2mForMerge("noteRelatedObjects", "noteUuid", "relatedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);
      // Move attachments to the winner
      updateM2mForMerge("attachmentRelatedObjects", "attachmentUuid", "relatedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);
      // And update the avatar
      final EntityAvatarDao entityAvatarDao = engine().getEntityAvatarDao();
      entityAvatarDao.delete(OrganizationDao.TABLE_NAME, winnerOrganizationUuid);
      entityAvatarDao.delete(OrganizationDao.TABLE_NAME, loserOrganizationUuid);
      final EntityAvatar winnerEntityAvatar = winnerOrganization.getEntityAvatar();
      if (winnerEntityAvatar != null) {
        winnerEntityAvatar.setRelatedObjectType(OrganizationDao.TABLE_NAME);
        winnerEntityAvatar.setRelatedObjectUuid(winnerOrganizationUuid);
        entityAvatarDao.upsert(winnerEntityAvatar);
      }

      // Update authorizationGroupRelatedObjects
      updateM2mForMerge("authorizationGroupRelatedObjects", "authorizationGroupUuid",
          "relatedObjectUuid", winnerOrganizationUuid, loserOrganizationUuid);

      // Update event organizations
      updateM2mForMerge("eventOrganizations", "eventUuid", "organizationUuid",
          winnerOrganizationUuid, loserOrganizationUuid);

      // Update event owner organizations
      updateForMerge("events", "ownerOrgUuid", winnerOrganizationUuid, loserOrganizationUuid);

      // Update event hosts
      updateM2mForMerge("eventHostRelatedObjects", "eventUuid", "relatedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);

      // Update event admin organizations
      updateForMerge("events", "adminOrgUuid", winnerOrganizationUuid, loserOrganizationUuid);

      // Update eventSeries owner organizations
      updateForMerge("eventSeries", "ownerOrgUuid", winnerOrganizationUuid, loserOrganizationUuid);

      // Update eventSeries hosts
      updateM2mForMerge("eventSeriesHostRelatedObjects", "eventSeriesUuid", "relatedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);

      // Update eventSeries admin organizations
      updateForMerge("eventSeries", "adminOrgUuid", winnerOrganizationUuid, loserOrganizationUuid);

      // Update reportAuthorizedMembers
      updateM2mForMerge("reportAuthorizedMembers", "reportUuid", "relatedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);

      // Update organizationAdministrativePositions
      deleteForMerge("organizationAdministrativePositions", "organizationUuid",
          loserOrganizationUuid);
      Utils.addRemoveElementsByUuid(existingWinnerOrg.loadAdministratingPositions(context).join(),
          Utils.orIfNull(winnerOrganization.getAdministratingPositions(), new ArrayList<>()),
          newPos -> addPositionToOrganization(newPos, winnerOrganization),
          oldPos -> removePositionFromOrganization(DaoUtils.getUuid(oldPos), winnerOrganization));

      // Update emailAddresses
      emailAddressDao.updateEmailAddresses(OrganizationDao.TABLE_NAME, loserOrganizationUuid, null);
      emailAddressDao.updateEmailAddresses(OrganizationDao.TABLE_NAME, winnerOrganizationUuid,
          winnerOrganization.getEmailAddresses());

      // Update customSensitiveInformation for winner
      DaoUtils.saveCustomSensitiveInformation(Person.SYSTEM_USER, OrganizationDao.TABLE_NAME,
          winnerOrganizationUuid, winnerOrganization.customSensitiveInformationKey(),
          winnerOrganization.getCustomSensitiveInformation());
      // Delete customSensitiveInformation for loser
      deleteForMerge("customSensitiveInformation", "relatedObjectUuid", loserOrganizationUuid);

      // Update subscriptions
      updateM2mForMerge("subscriptions", "subscriberUuid", "subscribedObjectUuid",
          winnerOrganizationUuid, loserOrganizationUuid);
      // Update subscriptionUpdates
      updateForMerge("subscriptionUpdates", "updatedObjectUuid", winnerOrganizationUuid,
          loserOrganizationUuid);

      // Finally, delete loser
      final int nrDeleted =
          deleteForMerge(OrganizationDao.TABLE_NAME, "uuid", loserOrganizationUuid);
      if (nrDeleted > 0) {
        adminDao.insertMergedEntity(
            new MergedEntity(loserOrganizationUuid, winnerOrganizationUuid, Instant.now()));
      }
      return nrDeleted;
    } finally {
      closeDbHandle(handle);
    }
  }

  /**
   * TP-05, TP-11, TP-38: what prevents transferring the organization to the destination tenant, and
   * which attachments move along and which attachment links and avatars are removed. Positions
   * follow their organization; child organizations keep their owner.
   */
  @Transactional
  public OrganizationTransferPreview getTransferPreview(String organizationUuid,
      String destinationTenantUuid) {
    final Handle handle = getDbHandle();
    try {
      final List<String> blockers = new ArrayList<>();
      final Map<String, Object> args =
          Map.of("org", organizationUuid, "dest", destinationTenantUuid);
      // TP-05: current or historical assignments of ANET users
      handle
          .createQuery("/* transferBlockers.users */ SELECT DISTINCT pos.name AS position,"
              + " p.\"familyName\" AS familyname, p.\"givenName\" AS givenname"
              + " FROM \"peoplePositions\" pp JOIN positions pos ON pos.uuid = pp.\"positionUuid\""
              + " JOIN people p ON p.uuid = pp.\"personUuid\" WHERE pos.\"organizationUuid\" = :org"
              + " AND (p.\"user\" IS TRUE"
              + " OR EXISTS (SELECT 1 FROM users u WHERE u.\"personUuid\" = p.uuid))")
          .bindMap(args).mapToMap().forEach(
              row -> blockers.add(String.format("Position '%s' is or was held by ANET user %s %s",
                  row.get("position"), row.get("givenname"), row.get("familyname"))));
      // TP-05: recorded primary-advisor evidence in reports
      final int nrReports = handle
          .createQuery(
              "/* transferBlockers.reports */" + " SELECT COUNT(DISTINCT r.uuid) FROM reports r"
                  + " WHERE r.\"advisorOrganizationUuid\" = :org OR r.uuid IN ("
                  + " SELECT rp.\"reportUuid\" FROM \"reportPeople\" rp"
                  + " JOIN positions pos ON pos.uuid = rp.\"reportPositionUuid\""
                  + " WHERE pos.\"organizationUuid\" = :org AND rp.\"isPrimary\" IS TRUE"
                  + " AND rp.\"isInterlocutor\" IS NOT TRUE)")
          .bindMap(args).mapTo(Integer.class).one();
      if (nrReports > 0) {
        blockers.add(String.format(
            "%d report(s) record a primary advisor in this organization or its positions",
            nrReports));
      }
      // TP-38: bindings that would end up across tenants
      addBindingBlockers(handle, args, blockers);
      final List<AttachmentDetachment> transfers = new ArrayList<>();
      final List<AttachmentDetachment> detachments = new ArrayList<>();
      addAttachmentConsequences(handle, args, transfers, detachments);
      return new OrganizationTransferPreview(blockers, transfers, detachments);
    } finally {
      closeDbHandle(handle);
    }
  }

  private static void addBindingBlockers(Handle handle, Map<String, Object> args,
      List<String> blockers) {
    final String positionJoin = " JOIN positions pos ON pos.uuid = b.\"positionUuid\"";
    final String otherTenantPosition =
        " JOIN organizations po ON po.uuid = pos.\"organizationUuid\""
            + " AND po.uuid <> :org AND po.\"ownerTenantUuid\" <> :dest";
    addBlockers(handle, args, blockers,
        "Approval step '%s' of this organization has approver position '%s' of another tenant",
        "SELECT s.name AS a, pos.name AS b FROM \"approvalSteps\" s"
            + " JOIN approvers b ON b.\"approvalStepUuid\" = s.uuid" + positionJoin
            + otherTenantPosition + " WHERE s.\"relatedObjectUuid\" = :org");
    addBlockers(handle, args, blockers,
        "Approval step '%s' of another record has approver position '%s' of this organization",
        "SELECT s.name AS a, pos.name AS b FROM \"approvalSteps\" s"
            + " JOIN approvers b ON b.\"approvalStepUuid\" = s.uuid" + positionJoin
            + " WHERE pos.\"organizationUuid\" = :org AND s.\"relatedObjectUuid\" <> :org");
    addBlockers(handle, args, blockers,
        "This organization is administrated by position '%s' of another tenant%s",
        "SELECT pos.name AS a, '' AS b FROM \"organizationAdministrativePositions\" b"
            + positionJoin + otherTenantPosition + " WHERE b.\"organizationUuid\" = :org");
    addBlockers(handle, args, blockers,
        "Position '%s' of this organization administrates organization '%s'",
        "SELECT pos.name AS a, o.\"shortName\" AS b"
            + " FROM \"organizationAdministrativePositions\" b" + positionJoin
            + " JOIN organizations o ON o.uuid = b.\"organizationUuid\""
            + " WHERE pos.\"organizationUuid\" = :org AND o.uuid <> :org"
            + " AND o.\"ownerTenantUuid\" <> :dest");
    addBlockers(handle, args, blockers,
        "Position '%s' of this organization is responsible for objective '%s'",
        "SELECT pos.name AS a, t.\"shortName\" AS b FROM \"taskResponsiblePositions\" b"
            + positionJoin + " JOIN tasks t ON t.uuid = b.\"taskUuid\""
            + " WHERE pos.\"organizationUuid\" = :org AND t.\"ownerTenantUuid\" <> :dest");
    addBlockers(handle, args, blockers,
        "Position '%s' of this organization administrates community '%s'",
        "SELECT pos.name AS a, ag.name AS b"
            + " FROM \"authorizationGroupAdministrativePositions\" b" + positionJoin
            + " JOIN \"authorizationGroups\" ag ON ag.uuid = b.\"authorizationGroupUuid\""
            + " WHERE pos.\"organizationUuid\" = :org AND ag.\"ownerTenantUuid\" <> :dest");
    addBlockers(handle, args, blockers, "This organization administrates event '%s'%s",
        "SELECT name AS a, '' AS b FROM events"
            + " WHERE \"adminOrgUuid\" = :org AND \"ownerTenantUuid\" <> :dest");
    addBlockers(handle, args, blockers, "This organization administrates event series '%s'%s",
        "SELECT name AS a, '' AS b FROM \"eventSeries\""
            + " WHERE \"adminOrgUuid\" = :org AND \"ownerTenantUuid\" <> :dest");
    addBlockers(handle, args, blockers,
        "This organization is the default approval organization of tenant '%s'%s",
        "SELECT t.name AS a, '' AS b FROM \"tenantDefaultApprovalOrganizations\" d"
            + " JOIN tenants t ON t.uuid = d.\"tenantUuid\""
            + " WHERE d.\"organizationUuid\" = :org AND d.\"tenantUuid\" <> :dest");
  }

  private static void addBlockers(Handle handle, Map<String, Object> args, List<String> blockers,
      String format, String sql) {
    handle.createQuery("/* transferBlockers */ " + sql).bindMap(args).mapToMap()
        .forEach(row -> blockers.add(String.format(format, row.get("a"), row.get("b"))));
  }

  /**
   * TP-11: the uses of attachments of another tenant by the organization and its positions. An
   * attachment used by nothing else moves along with the organization; otherwise only these uses
   * are removed.
   */
  private static void addAttachmentConsequences(Handle handle, Map<String, Object> args,
      List<AttachmentDetachment> transfers, List<AttachmentDetachment> detachments) {
    final String moving = "((%1$s.\"relatedObjectType\" = '" + TABLE_NAME + "'"
        + " AND %1$s.\"relatedObjectUuid\" = :org) OR (%1$s.\"relatedObjectType\" = '"
        + PositionDao.TABLE_NAME + "' AND %1$s.\"relatedObjectUuid\" IN"
        + " (SELECT uuid FROM positions WHERE \"organizationUuid\" = :org)))";
    final String usedElsewhere = "(EXISTS (SELECT 1 FROM \"attachmentRelatedObjects\" o"
        + " WHERE o.\"attachmentUuid\" = a.uuid AND NOT " + String.format(moving, "o") + ")"
        + " OR EXISTS (SELECT 1 FROM \"entityAvatars\" o WHERE o.\"attachmentUuid\" = a.uuid"
        + " AND NOT " + String.format(moving, "o") + ")) AS elsewhere";
    for (final boolean avatar : List.of(false, true)) {
      handle
          .createQuery("/* transferAttachments */ SELECT x.\"attachmentUuid\" AS attachmentuuid,"
              + " COALESCE(a.caption, a.\"fileName\") AS caption,"
              + " x.\"relatedObjectType\" AS relatedobjecttype,"
              + " x.\"relatedObjectUuid\" AS relatedobjectuuid, " + usedElsewhere + " FROM \""
              + (avatar ? "entityAvatars" : "attachmentRelatedObjects") + "\" x"
              + " JOIN attachments a ON a.uuid = x.\"attachmentUuid\""
              + " WHERE a.\"ownerTenantUuid\" <> :dest AND " + String.format(moving, "x"))
          .bindMap(args).mapToMap()
          .forEach(row -> (Boolean.TRUE.equals(row.get("elsewhere")) ? detachments : transfers)
              .add(toDetachment(row, avatar)));
    }
  }

  private static AttachmentDetachment toDetachment(Map<String, Object> row, boolean avatar) {
    return new AttachmentDetachment(String.valueOf(row.get("attachmentuuid")),
        (String) row.get("caption"), (String) row.get("relatedobjecttype"),
        String.valueOf(row.get("relatedobjectuuid")), avatar);
  }

  /**
   * TP-07: transfers the organization (and so its positions) to the destination tenant, removing
   * moving the attachments only it uses and removing the other attachment links and avatars that
   * would no longer match (TP-11). Everything is checked again here, in the same transaction: the
   * transfer is refused while anything blocks it, or when the consequences differ from those
   * acknowledged.
   *
   * @return the consequences, as carried out
   */
  @Transactional
  public OrganizationTransferPreview transfer(String organizationUuid, String destinationTenantUuid,
      String acknowledgement) {
    final Handle handle = getDbHandle();
    try {
      // Serialize concurrent changes to this organization
      handle
          .createQuery("/* transferOrganization.lock */ SELECT uuid FROM organizations"
              + " WHERE uuid = :org FOR UPDATE")
          .bind("org", organizationUuid).mapTo(String.class).one();
      final OrganizationTransferPreview preview =
          getTransferPreview(organizationUuid, destinationTenantUuid);
      if (!preview.getBlockers().isEmpty()) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "The organization cannot be transferred: " + String.join("; ", preview.getBlockers()));
      }
      if (!preview.getAcknowledgement().equals(acknowledgement)) {
        throw new ResponseStatusException(HttpStatus.CONFLICT,
            "The consequences of the transfer have changed; please review them again");
      }
      handle
          .createUpdate("/* transferOrganization */ UPDATE organizations"
              + " SET \"ownerTenantUuid\" = :dest, \"updatedAt\" = :updatedAt WHERE uuid = :org")
          .bind("dest", destinationTenantUuid).bind("org", organizationUuid)
          .bind("updatedAt", DaoUtils.asLocalDateTime(DaoUtils.truncateForUpdatedAt(Instant.now())))
          .execute();
      preview.getTransfers().stream().map(AttachmentDetachment::getAttachmentUuid).distinct()
          .forEach(attachmentUuid -> handle
              .createUpdate("/* transferOrganization.attachment */ UPDATE attachments"
                  + " SET \"ownerTenantUuid\" = :dest WHERE uuid = :attachmentUuid")
              .bind("dest", destinationTenantUuid).bind("attachmentUuid", attachmentUuid)
              .execute());
      for (final AttachmentDetachment detachment : preview.getDetachments()) {
        handle
            .createUpdate("/* transferOrganization.detach */ DELETE FROM \""
                + (detachment.isAvatar() ? "entityAvatars" : "attachmentRelatedObjects") + "\""
                + " WHERE \"attachmentUuid\" = :attachmentUuid"
                + " AND \"relatedObjectType\" = :relatedObjectType"
                + " AND \"relatedObjectUuid\" = :relatedObjectUuid")
            .bind("attachmentUuid", detachment.getAttachmentUuid())
            .bind("relatedObjectType", detachment.getRelatedObjectType())
            .bind("relatedObjectUuid", detachment.getRelatedObjectUuid()).execute();
      }
      return preview;
    } finally {
      closeDbHandle(handle);
    }
  }
}
